"""Check emoji packs, re-tracking and expiry, or transient vs persistent state across a server restart."""

import argparse
from contextlib import nullcontext
import json
import re
import shutil
import subprocess
from uuid import UUID
from zipfile import ZipFile

from model_smoke import request, shot
from smoke import (MAID, ROOT, build_probe, check_test_space, client_session, prepare_entity_chunk, prepare_server,
                   require, server, verify)

RESOURCE = 'data/touhou_little_maid/chat_bubble/kaomoji.json'


def weights(game):
    result = game.command('tlm_test_weights', r'TLM_WEIGHT config=(\S+)')
    require(result[1] == 'true/20/0/0', 'Fixture config was not loaded')
    failed = []
    for name in ('loaded', 'image', 'text', 'both', 'off'):
        row = game.expect(r'TLM_WEIGHT ' + name + r' before=(\S+) due=(.*?)(?: hurt=(.*))?$')
        before, due, hurt = row.groups()
        image = due == 'touhou_little_maid:emoji'
        text = due.startswith('text:') and len(due) > 5
        match = {'loaded': due == 'none' and hurt and re.fullmatch('text:.+', hurt),
                 'image': image and due == hurt, 'text': text and due == hurt,
                 'both': (image or text) and due == hurt, 'off': due == hurt == 'none'}
        if before != 'none' or not match[name]:
            failed.append(name)
    game.expect('TLM_WEIGHT restored')
    return failed


def pack(game, name, body):
    folder = game.cwd / 'world/datapacks' / name
    folder.mkdir()
    (folder / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': name,
                                                            'min_format': [107, 1], 'max_format': [107, 1]}}))
    path = folder / RESOURCE
    path.parent.mkdir(parents=True)
    path.write_text(body if isinstance(body, str) else json.dumps(body))
    return path


def layers(game, artifact):
    with ZipFile(artifact) as jar:
        raw = json.loads('\n'.join(s for s in jar.read(RESOURCE).decode().splitlines() if not s.strip().startswith('//')))
    base = {k: raw[k] + (raw['core'] if k in ('work', 'idle') else []) for k in ('work', 'idle', 'sleep', 'hurt')}
    require(list(map(len, base.values())) == [64, 64, 16, 8], 'Changed default kaomoji lists')
    failures = []

    def observe(label, expected, command='reload'):
        if command:
            game.command(command, r'Loaded \d+ advancements')
        actual = json.loads(game.command('tlm_test_faces', r'TLM_FACES (.+)')[1])
        hurt = game.expect('TLM_HURT (32|exception)')[1]
        print('Kaomoji', label, {k: len(v) for k, v in actual.items()}, 'hurt', hurt, 'exact', actual == expected)
        if actual != expected or hurt != '32':
            failures.append(label)

    observe('baseline', base, None)
    first = pack(game, 'low', {'core': ['shared'], 'idle': ['idle-low'], 'work': ['work-low'], 'hurt': ['hurt-low']})
    low = dict(base, idle=base['idle'] + ['idle-low', 'shared'], work=base['work'] + ['work-low', 'shared'],
               hurt=base['hurt'] + ['hurt-low'])
    observe('low', low)
    high = pack(game, 'high', {'idle': ['idle-high'], 'core': ['high-only'], 'sleep': ['zz']})
    stacked = dict(low, idle=low['idle'] + ['idle-high', 'high-only'], sleep=base['sleep'] + ['zz'])
    observe('stack', stacked)
    observe('repeat', stacked)
    high.write_text('{"idle":[')
    observe('syntax', low)
    high.write_text(json.dumps({'work': ['partial'], 'hurt': None}))
    observe('null-list', low)
    high.write_text(json.dumps({'idle': ['partial'], 'hurt': [None] * 32}))
    observe('null-entry', low)
    high.write_text(json.dumps({'core': [None], 'idle': [], 'work': []}))
    observe('null-core', low)
    high.write_text(json.dumps({'hurt': ['ok']}))
    observe('repaired', dict(low, hurt=low['hurt'] + ['ok']))
    first.write_text(json.dumps({'hurt': ['partial'], 'sleep': [None]}))
    observe('bad-lower', dict(base, hurt=base['hurt'] + ['ok']))
    observe('only-high', dict(base, hurt=base['hurt'] + ['ok']), 'datapack disable "file/low"')
    observe('removed', base, 'datapack disable "file/high"')
    errors = re.findall(r'Failed to load touhou_little_maid:chat_bubble/kaomoji.json from pack (\S+)',
                        game.log.read_text())
    if errors != ['file/high'] * 4 + ['file/low']:
        failures.append(f'pack diagnostics: {errors}')
    return failures


def capacity(game):
    # Bit i is set only if the key still resolves to the original object inserted at i.
    # Per-insertion offsets are in ms. A rejected insertion has no deadline.
    cases = {'distinct': ('11', '01', [15000, 20000]),
             'same': ('11', '01', [15000, 15001]),
             'dense': ('11111', '01111', list(range(15000, 15005))),
             'reject': ('111110', '011110', [5000, 15000, 20000, 25000, 30000, -1]),
             'replace': ('011111', '011111', [5000, 15000, 20000, 25000, 30000, 35000]),
             'protected': ('011111', '011111', [5000, 15000, 20000, 25000, 30000, 15001]),
             'evicted': ('011111', '011111', list(range(15000, 15006)))}
    errors = []
    for name, (kept, after, offsets) in cases.items():
        pattern = rf'TLM_CAPACITY {name} (.*)'
        result = game.command('tlm_test_capacity', pattern) if name == 'distinct' else game.expect(pattern)
        line = result[1]
        match = re.fullmatch(r'start=(\d+) keys=(\[[-\d, ]+\]) (.*)', line)
        if not match:
            errors.append(f'{name}: {line}')
            continue
        keys = json.loads(match[2])
        expected_keys = [int(match[1]) + offset if offset != -1 else -1 for offset in offsets]
        count = kept.count('1')
        expected = f'count={count} dirty={count} snapshot={count} kept={kept} after={after}'
        if keys != expected_keys or match[3] != expected:
            errors.append(f'{name}: {line}')
    return errors


def read_server(game):
    return game.command('tlm_test_bubble', r'TLM_BUBBLE ticks=(\d+) id=(\d+) key=(\d+) snapshot=(-?\d+) value=(.*)')


def read_client(client, entity, condition):
    command = f'BUBBLE {entity} {condition}'
    data = client.command(command, r'TLM_MODEL bubble key=(\d+) type=(\S+)')
    client.expect('TLM_MODEL done ' + command + '$')
    return data.groups()


def stacked(game, client, entity, near):
    state = game.command('tlm_test_stack', rf'TLM_STACK id={entity} added=(\[.*?\]) retained=(\[.*?\]) snapshot=(-?\d+)')
    added, retained = json.loads(state[1]), json.loads(state[2])
    require(len(added) == 6 and added == sorted(set(added)) and added[0] > 0
            and retained == added[1:] and state[3] == '5', 'Bad six-to-five replacement')

    def check_keys(expected):
        command = f'STACK {entity} {len(expected)}'
        actual = client.command(command, r'TLM_MODEL stack keys=(\[.*\])')
        client.expect('TLM_MODEL done ' + command + '$')
        require(json.loads(actual[1]) == expected, 'Incorrect synchronized bubble keys: ' + actual[1])

    check_keys(retained)
    shot(client, 'stack')
    game.command('tp TlmTest 264.5 4 8.5', 'Teleported')
    request(client, f'BUBBLE {entity} gone')
    game.command(near, 'Teleported')
    check_keys(retained)
    shot(client, 'stack-returned')
    check_keys(retained)
    check_keys([])
    require(read_server(game).group(2, 3, 4, 5) == (entity, '0', '-1', 'none'), 'Server kept expired stack')
    shot(client, 'stack-expired')


def in_world(game, session):
    pair = r'TLM_PAIR separate=(\w+) (.*)'
    default = game.command('tlm_test_pair', pair)
    control = game.expect(pair)
    expected = 'before=-1 dirty=1 active=1 removed=0 empty=-1 previous=1'
    require(control.groups() == ('true', expected), 'Separate snapshot control failed')
    failed = [] if default.groups() == ('false', expected) else ['first pairing']
    game.command('forceload add 0 0', 'to be force loaded')
    prepare_entity_chunk(game)
    game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
    game.command('summon touhou_little_maid:maid 8.5 80 8.5 {Tags:["tlm_test"],NoAI:1b}', 'Summoned new')
    game.command('tick sprint 80', 'Sprint completed')
    before = read_server(game)
    require(int(before[1]) >= 80 and before.group(3, 4, 5) == ('0', '-1', 'none'), 'Routine bubble with no weight')
    entity = before[2]
    near = 'tp TlmTest 8.5 80 13.5 180 0'
    with session as client:
        if client:
            game.command(near, 'Teleported')
            require(read_client(client, entity, 'present') == ('0', 'none'), 'Unexpected initial bubble')
            shot(client, 'before')
        game.command(f'damage {MAID} 1 minecraft:generic', r'Applied .* damage')
        after = read_server(game)
        require(after[2] == entity and after[3] != '0' and re.fullmatch('text:.+', after[5]), 'Missing injury bubble')
        if after[4] != '1':
            failed.append('in-world snapshot')
        if client:
            active = (after[3], 'touhou_little_maid:text')
            require(read_client(client, entity, 'active') == active, 'Bad live update')
            shot(client, 'hurt')
            game.command('tp TlmTest 264.5 4 8.5', 'Teleported')
            request(client, f'BUBBLE {entity} gone')
            game.command(near, 'Teleported')
            returned = read_client(client, entity, 'present')
            shot(client, 'returned')
            require(read_server(game).groups()[1:] == after.groups()[1:], 'Server changed during re-tracking')
            after_shot = read_client(client, entity, 'present')
            if returned != active or after_shot != active:
                failed.append(f're-tracking: expected {active}, got {returned} then {after_shot}')
            else:
                require(read_client(client, entity, 'clear') == ('0', 'none'), 'Client kept expired text')
                require(read_server(game).group(3, 4, 5) == ('0', '-1', 'none'), 'Server kept expired text')
                shot(client, 'expired')
                stacked(game, client, entity, near)
    return failed


def samples(game, expected, *, seed=False):
    game.send('tlm_test_seed_bubbles' if seed else 'tlm_test_read_bubbles')
    keys = []
    for n, kinds in zip((6200, 6201), expected, strict=True):
        row = game.expect(r'TLM_RESTART (\S+) show=(\w+) memory=(\S+) snapshot=(-?\d+) now=(\d+) entries=\[(.*)\]$'
                          r'|An unexpected error occurred|Unknown or incomplete command')
        prefix = (str(UUID(int=n)), str(n == 6200).lower(), f'assistant:reply{n},user:ask{n}/summary{n}/{n - 6100}')
        require(row.group(1, 2, 3) == prefix, f'Wrong identity, visibility or history for {n}: {row[0]}')
        items = [entry.split('@') for entry in row[6].split(',') if entry]
        now = int(row[5])
        deadlines = [int(key) for _, key in items]
        ids = ['tlm_test_probe:marker' if kind == 'marker' else 'touhou_little_maid:' + kind for kind in kinds]
        require(int(row[4]) == (len(kinds) or -1) and [name for name, _ in items] == ids
                and deadlines == sorted(set(deadlines)) and all(t > now for t in deadlines),
                f'Unexpected live or serialized bubbles for {n}: {row[0]}')
        print('BUBBLES', n, 'server ms', now, 'snapshot', row[4], row[6] or 'empty')
        keys.extend(deadlines)
    return keys, now


def restart(work, port, cp):
    initial = (('emoji', 'waiting', 'text', 'image', 'progress'), ('waiting', 'marker'))
    with server(work, cp, 'before', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
        for n, x in ((6200, 6), (6201, 10)):
            game.command(f'summon touhou_little_maid:maid {x}.5 80 8.5 {{UUID:[I;0,0,0,{n}],NoAI:1b}}', 'Summoned new')
        game.command('tick freeze', 'The game is frozen')
        before, started = samples(game, initial, seed=True)
        game.command('save-all flush', 'Saved the game')
        persisted, saved = samples(game, initial)
        require(before == persisted and saved >= started, 'Saving changed the active set or clock moved backwards')

    # Keep the original region before restarting; run the offline JVMs later, outside the 15-second emoji window.
    source = work / 'server/world/dimensions/minecraft/overworld/entities/r.0.0.mca'
    copy = work / 'before/entities/r.0.0.mca'
    copy.parent.mkdir(parents=True)
    shutil.copyfile(source, copy)
    require(copy.read_bytes() == source.read_bytes(), 'Stopped entity region copy changed')
    with server(work, cp, 'after', port) as game:
        prepare_entity_chunk(game)
        _, restored = samples(game, ((), ()))
        require(saved < restored < min(before), f'Cannot exclude expiry or clock reversal: {saved}, {restored}, {before}')
        print('Remaining before earliest original expiry:', min(before) - restored, 'ms')
        game.command(f'damage {UUID(int=6200)} 1 minecraft:generic', 'Applied .* damage')
        single, _ = samples(game, (('text',), ()))
        game.command(f'damage {UUID(int=6201)} 1 minecraft:generic', 'Applied .* damage')
        after, _ = samples(game, (('text',), ('text',)))
        require(after[:1] == single and not set(after).intersection(before), 'Changed or stale injury bubble key')

    for stage, keys in (('before', before), ('after', before + after)):
        check_test_space()
        subprocess.run(['java', '-Xmx256m', '-XX:-UsePerfData', f'-Djava.io.tmpdir={work}', '-cp', '*',
                        str(ROOT / 'tools/CheckBubbleSave.java'), stage, *map(str, keys)], cwd=work, check=True, timeout=45)
    print('PASS: server codec round trips, seven transient entries, two histories, display flags and fresh injury text')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--client', action='store_true', help='check live, re-tracked and expired bubbles on Xvfb')
    mode.add_argument('--capacity-only', action='store_true', help='check simultaneous additions on a detached maid')
    mode.add_argument('--restart', action='store_true', help='check five built-ins and a test extension across a restart')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'emoji-')
    directory = work / 'server'
    mods = directory / 'mods'
    api, = mods.glob('fabric-api-*.jar')
    config_api, = mods.glob('forgeconfigapiport-fabric-*.jar')
    if args.restart:
        build_probe(directory, cp, api, artifact, 'BubbleRestartProbe', server_side=True, entrypoint='little_maid_extension')
    else:
        build_probe(directory, [*cp, config_api], api, artifact, 'EmojiProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', mods / 'emoji-probe.jar')
    config = directory / 'config'
    config.mkdir()
    with (config / 'touhoulittlemaid-liequan-common.toml').open('x') as settings:
        settings.write('[maid]\nEnableEmoji = true\nEmojiCheckRate = 20\nImageEmojiWeight = 0\nKaomojiEmojiWeight = 0\n')
    if args.restart:
        return restart(work, port, cp)
    if args.capacity_only:
        with server(work, cp, 'emoji', port) as game:
            failures = capacity(game)
        require(not failures, f'Capacity: {failures}')
        print('PASS: seven same-millisecond samples, deadlines, priority, identity, snapshots and removal')
        return
    with server(work, cp, 'emoji', port) as game:
        failed_weights = weights(game)
        failed_layers = layers(game, artifact)
        failed_sync = []
        if not failed_weights and not failed_layers:
            session = client_session(work, artifact, port, game, 'MODEL_OWNER') if args.client else nullcontext()
            failed_sync = in_world(game, session)
    require(not failed_weights and not failed_layers, f'Weights: {failed_weights}, layers: {failed_layers}')
    require(not failed_sync, f'Sync: {failed_sync}')
    print('PASS: five weight controls, twelve kaomoji snapshots, zero-weight world ticks, damage and pairing',
          'with single and stacked bubble re-tracking and expiry' if args.client else 'server only')


if __name__ == '__main__':
    run()
