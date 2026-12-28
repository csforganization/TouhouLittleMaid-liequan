"""Exercise the packaged mod's /tlm pack and debug branches on an isolated dedicated server."""

import argparse
import json
import os
import re
import shutil
from zipfile import ZipFile

from smoke import (HAND, TestClients, build_probe, client_session, entity_data_for, prepare_server,
                   require, server, verify)

MAIDS = '@e[type=touhou_little_maid:maid]'
FIRST = '@e[type=touhou_little_maid:maid,tag=first,limit=1]'
SECOND = '@e[type=touhou_little_maid:maid,tag=second,limit=1]'
MODEL = '"fabric:attachments"."touhou_little_maid:profile".model_id'
RELOAD = 'tlm pack reload'
ENABLE = 'tlm debug enable '
SPAWN = 'tlm debug spawn_maid "testdir:test" '
FARM = 'tlm debug set_farm 1'
STEAL = 'tlm debug steal_edible '
STICK = 'debug.touhou_little_maid.debug_stick.'
LOADED = 'Client model=true loads=1 lang=Client audio=true'
DEFAULT_PACK = 'touhou_little_maid-1.0.0'


def check_builtin(directory, artifact, *, client=False, legacy=None):
    root = directory / 'config/touhoulittlemaid-liequan/packs' / DEFAULT_PACK
    prefix = f'assets/touhou_little_maid/tlm_custom_pack/{DEFAULT_PACK}/'
    with ZipFile(artifact) as jar:
        files = {name.removeprefix(prefix) for name in jar.namelist() if name.startswith(prefix) and not name.endswith('/')}
        if not client:
            files = {p for p in files if re.fullmatch(r'assets/[^/]+/(maid_model\.json|settings/[^/]+\.yml)', p)}
        found = {p.relative_to(root).as_posix() for p in root.rglob('*') if p.is_file()}
        if legacy:
            found.remove(legacy.relative_to(root).as_posix())
            require(legacy.read_bytes() == b'old texture', 'Changed an existing client asset during server upgrade')
        require(files and files == found, f'Unexpected default pack contents: {sorted(files ^ found)[:5]}')
        for name in files:
            require((root / name).read_bytes() == jar.read(prefix + name), 'Default pack mismatch: ' + name)
    print('PASS built-in pack', 'client' if client else 'dedicated', len(files), 'files, byte for byte')
    return root


def simulate_upgrade(root):
    # Only change the default pack we just verified in this disposable fixture.
    unchanged, missing = sorted(root.glob('assets/*/maid_model.json'))[:2]
    os.utime(unchanged, (1000000000, 1000000000))
    stamp = unchanged.stat().st_mtime_ns
    missing.unlink()
    preset = next(root.glob('assets/*/settings/*.yml'))
    preset.write_bytes(b' ' * preset.stat().st_size)
    legacy = root / 'assets/touhou_little_maid/textures/entity/hakurei_reimu.png'
    legacy.parent.mkdir(parents=True, exist_ok=True)
    legacy.write_bytes(b'old texture')
    return unchanged, stamp, legacy


def model(domain, name):
    return json.dumps({'pack_name': domain, 'model_list': [{'model_id': domain + ':test', 'name': name}],
                       'icon': domain + ':textures/entity/test.png'})


def setting(domain, author):
    return json.dumps({'meta': {'author': author, 'model_id': [domain + ':test']}, 'setting': 'Fixture only'})


def packs(directory, artifact, name):
    root = directory / 'config/touhoulittlemaid-liequan/packs'
    config = directory / 'config/touhoulittlemaid-liequan/settings/nested'
    config.mkdir(parents=True, exist_ok=True)
    (config / 'test.yml').write_text(setting('testdir', 'Local' + name))
    folder = root / 'folder/assets/testdir'
    (folder / 'settings').mkdir(parents=True, exist_ok=True)
    (folder / 'maid_model.json').write_text(model('testdir', name))
    (folder / 'settings/test.yml').write_text(setting('testdir', 'Pack'))
    with ZipFile(root / 'classic.zip', 'w') as z:
        z.writestr('assets/classic/', '')
        z.writestr('assets/classic/maid_model.json', model('classic', name))
        z.writestr('assets/with-dash/', '')
        z.writestr('assets/with-dash/maid_model.json', model('with-dash', name))
        z.writestr('assets/plain/maid_model.json', model('plain', name))
    compact(root, artifact, name)


def compact(root, artifact, name):
    # Typical archives written by zip tools contain files but no directory records.
    src = 'assets/touhou_little_maid/tlm_custom_pack/touhou_little_maid-1.0.0/assets/'
    with ZipFile(root / 'compact.zip', 'w') as z, ZipFile(artifact) as jar:
        z.writestr('assets/test-zip/maid_model.json', model('test-zip', name))
        z.writestr('assets/test-zip/lang/en_us.json', json.dumps({'tlm.admin.zip': name}))
        z.writestr('assets/test-zip/settings/test.yml', setting('test-zip', name))
        z.writestr('assets/test-zip/maid_sound.json', json.dumps({'pack_name': 'Sample'}))
        z.writestr('assets/test.zip/maid_sound.json', json.dumps({'pack_name': 'Empty'}))
        z.writestr('assets/test-zip/sounds/maid/mode/idle1.ogg', jar.read(src + 'littlemaid_peco/sounds/maid/mode/idle1.ogg'))
        for folder, ext in [('models', 'json'), ('textures', 'png')]:
            path = folder + '/entity/'
            z.writestr('assets/test-zip/' + path + 'test.' + ext, jar.read(src + 'touhou_little_maid/' + path + 'hakurei_reimu.' + ext))


def state(game, failures, **expected):
    current = game.command('tlm_test_state', 'TLM_ADMIN state (.+)')[1]
    pairs = dict(item.split('=', 1) for item in current.split())
    for key, value in expected.items():
        if pairs[key] != str(value):
            failures.append(f'{key}: expected {value}, got {pairs[key]}')


def check_packs(game, failures, name, **expected):
    state(game, failures, default='true', folder=name, zip=name, classic=name, implicit=name, explicit=name, preset=name,
          local='Local' + name, **expected)


def result(game, command, expected):
    game.send('scoreboard players set #test admin -1')
    game.send('execute store result score #test admin run ' + command)
    score = game.command('scoreboard players get #test admin', r'#test has (-?\d+) \[admin\]')[1]
    require(int(score) == expected, f'{command} returned {score}, expected {expected}')


def passed(game, check):
    return game.command('execute if ' + check, 'Test passed|Test failed')[0] == 'Test passed'


def console(game, artifact, failures):
    game.command('scoreboard objectives add admin dummy', 'Created new objective')
    check_packs(game, failures, 'First', debug='false', steal='false')
    packs(game.cwd, artifact, 'Second')
    result(game, RELOAD, 1)
    check_packs(game, failures, 'Second')
    result(game, ENABLE + 'true', 0)
    # Forge returns SINGLE_SUCCESS for both no-ops when debugging is off, even on the console.
    result(game, SPAWN + '2', 1)
    result(game, FARM, 1)
    require(not passed(game, 'entity ' + MAIDS), 'Debug-off spawned maids')
    for flag in ('true', 'false'):
        result(game, STEAL + flag, 1)
        state(game, failures, debug='false', steal=flag)
    print('Checked console result codes, debug-off no-ops and independent steal flag')


def request(client, action, key=None):
    client.command(action, 'TLM_ADMIN done ' + re.escape(action) + '$')
    if key:
        client.expect('TLM_ADMIN key=' + key + '$')


def local(client, action, failures, expected):
    row = client.command(action, 'TLM_ADMIN local=(.+)')[1]
    if row != expected:
        failures.append(f'{action}: {row}, expected {expected}')
    client.expect(f'TLM_ADMIN done {action}$')


def owner(game, target):
    field = game.command('data get entity ' + target + ' Owner',
                         r'has the following entity data: (\[I; .+\])|Found no elements matching .*|No entity was found')
    return field[1]


def reload_as_op(game, client, artifact, failures):
    request(client, 'TREE user')
    packs(game.cwd, artifact, 'Third')
    compact(client.cwd / 'config/touhoulittlemaid-liequan/packs', artifact, 'Client')
    for cmd in (RELOAD, ENABLE + 'true', SPAWN + '2', FARM, STEAL + 'true'):
        request(client, cmd, r'command\.unknown\.(command|argument)')
    check_packs(game, failures, 'Second', debug='false', steal='false')
    require(not passed(game, 'entity ' + MAIDS) and passed(game, 'block 8 79 10 stone'), 'Denied action leaked')
    game.command('op TlmTest', 'Made TlmTest a server operator')
    request(client, 'TREE op')
    request(client, RELOAD, 'commands.touhou_little_maid.pack.reload.start')
    check_packs(game, failures, 'Third')
    local(client, 'LOCAL', failures, '- model=false loads=0 lang=- audio=false')
    local(client, 'RELOAD', failures, LOADED)
    local(client, 'RELOAD', failures, LOADED)


def debug(game, client, failures):
    uuid = entity_data_for(game, 'TlmTest', 'UUID')
    request(client, SPAWN + '2')
    request(client, FARM)
    request(client, ENABLE + 'true', 'debug.touhou_little_maid.enable.true')
    require(not passed(game, 'entity ' + MAIDS) and passed(game, 'block 8 79 10 stone'), 'Debug-off changed world')
    state(game, failures, debug='true')
    result(game, SPAWN + '2', 0)
    result(game, FARM, 0)
    request(client, SPAWN + '0')
    request(client, 'tlm debug set_farm -1')
    request(client, STEAL + 'true')
    request(client, ENABLE + 'true', 'debug.touhou_little_maid.enable.true')
    state(game, failures, steal='true')
    require(not passed(game, 'entity ' + MAIDS) and passed(game, 'block 8 79 10 stone'), 'Invalid count changed world')
    # Spawn at the original height before the farm replaces the block under the player with water.
    request(client, SPAWN + '2')
    request(client, ENABLE + 'true', 'debug.touhou_little_maid.enable.true')
    result(game, 'execute if entity ' + MAIDS, 2)
    for tag, target in [('first', FIRST), ('second', SECOND)]:
        game.command(f'tag @e[type=touhou_little_maid:maid,tag=!first,limit=1] add {tag}', 'Added tag')
        require(owner(game, target) == uuid and entity_data_for(game, target, MODEL) == '"testdir:test"', 'Wrong owner or model')
        result(game, f'data merge entity {target} {{NoAI:1b}}', 1)
        require(entity_data_for(game, target, 'Pos[1]') == '80.0d' and
                entity_data_for(game, target, 'fall_distance') == '0.0d', 'Spawned off the testing platform')
    require(entity_data_for(game, FIRST, 'UUID') != entity_data_for(game, SECOND, 'UUID'), 'Duplicate fixture')
    result(game, 'setblock 8 78 10 stone', 1)
    request(client, FARM)
    request(client, ENABLE + 'true', 'debug.touhou_little_maid.enable.true')
    for x in (7, 8):
        for z in (9, 10):
            crop = ('water', 'lily_pad') if (x, z) == (8, 10) else ('farmland[moisture=7]', 'wheat[age=7]')
            for y, block in enumerate(crop, 79):
                require(passed(game, f'block {x} {y} {z} {block}'), f'Bad farm: {x} {y} {z} {block}')
    require(passed(game, 'block 9 79 10 stone'), 'Farm escaped bounds')
    # (8, 10) is now a lily pad over water. Stand on the adjacent stone during Shift interactions.
    game.command('tp TlmTest 9.5 80 10.5 180 20', 'Teleported')
    return stick_permissions(game, client, failures, uuid)


def stick_permissions(game, client, failures, uuid):
    game.command('tp ' + SECOND + ' 14.5 80 14.5', 'Teleported')
    game.command('tp ' + FIRST + ' 8.5 80 8.5', 'Teleported')
    game.command(HAND + 'minecraft:debug_stick', 'Replaced a slot')
    for flag, count in [('enable', 1), ('disable', 0), ('enable', 1)]:
        request(client, 'STICK', STICK + 'show_path_finder.' + flag)
        state(game, failures, forward=count, reverse=count)
    request(client, ENABLE + 'false', 'debug.touhou_little_maid.enable.false')
    state(game, failures, debug='false', steal='true', forward=0, reverse=0)
    request(client, ENABLE + 'true', 'debug.touhou_little_maid.enable.true')
    request(client, 'STICK', STICK + 'show_path_finder.enable')
    request(client, 'SHIFT', STICK + 'random_owner_uuid')
    changed = owner(game, FIRST)
    state(game, failures, forward=0, reverse=0)
    if changed in (None, uuid):
        failures.append('OP Shift + debug stick did not assign a new owner: ' + str(changed))
    game.command('tp ' + FIRST + ' 13.5 80 14.5', 'Teleported')
    game.command('tp ' + SECOND + ' 8.5 80 8.5', 'Teleported')
    request(client, 'STICK', STICK + 'show_path_finder.enable')
    state(game, failures, forward=1, reverse=1)
    game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
    request(client, 'TREE user')
    game.command('tick sprint 10', 'Sprint completed')
    state(game, failures, forward=0, reverse=0)
    request(client, 'STICK', STICK + 'denied')
    request(client, 'SHIFT', STICK + 'denied')
    request(client, ENABLE + 'false', r'command\.unknown\.(command|argument)')
    if owner(game, SECOND) != uuid:
        failures.append('Shift + debug stick changed owner after deop')
    state(game, failures, debug='true', forward=0, reverse=0)
    game.command('op TlmTest', 'Made TlmTest a server operator')
    request(client, 'TREE op')
    require(passed(game, 'entity @a[name=TlmTest,x=9.5,y=80,z=10.5,distance=..0.5]'), 'Left the interaction platform')
    request(client, 'STICK', STICK + 'show_path_finder.enable')
    state(game, failures, forward=1, reverse=1)
    return changed, uuid


def prepare_admin(artifact, prefix):
    work, port, cp = prepare_server(artifact, prefix)
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'AdminStateProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/state-probe.jar')
    packs(directory, artifact, 'First')
    return work, port, cp


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server-only', action='store_true')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_admin(artifact, 'admin-')
    failures = []
    with TestClients() as clients:
        with server(work, cp, 'console', port, clients=clients) as game:
            builtin = check_builtin(game.cwd, artifact)
            console(game, artifact, failures)
            print('Console differences:', failures)
            if not args.server_only:
                game.command('forceload add 0 0', 'to be force loaded')
                game.command('tick sprint 100', 'Sprint completed')
                game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
                with client_session(work, artifact, port, game, 'ADMIN') as client:
                    check_builtin(client.cwd, artifact, client=True)
                    reload_as_op(game, client, artifact, failures)
                    owners = debug(game, client, failures)
                state(game, failures, forward=0, reverse=0)
                game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
                print('Command differences:', failures)
        unchanged, stamp, legacy = simulate_upgrade(builtin)
        with server(work, cp, 'restart', port, clients=clients) as game:
            check_builtin(game.cwd, artifact, legacy=legacy)
            require(unchanged.stat().st_mtime_ns == stamp, 'Unmodified server data was rewritten')
            if args.server_only:
                check_packs(game, failures, 'Second', debug='false', steal='false', forward=0, reverse=0)
            else:
                game.command('tick sprint 100', 'Sprint completed')
                check_packs(game, failures, 'Third', debug='false', steal='false', forward=0, reverse=0)
                require((owner(game, FIRST), owner(game, SECOND)) == owners, 'Owner changed across restart')
                with client_session(work, artifact, port, game, 'ADMIN') as client:
                    request(client, 'TREE user')
                    request(client, RELOAD, r'command\.unknown\.(command|argument)')
                    local(client, 'LOCAL', failures, LOADED)
        if not args.server_only:
            require(clients.sessions == 2 and len(clients.players) == 1, 'Did not reuse headless JVM')
    require(not failures, str(failures))
    print('PASS: first boot, custom packs and local preset precedence, admin console' +
          ('' if args.server_only else ', command tree, user/OP/deop, model reload, spawn, farm, debug stick and restart'))


if __name__ == '__main__':
    run()
