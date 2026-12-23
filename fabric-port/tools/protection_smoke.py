"""Exercise six damage types, two death callbacks and multiple copies in the same handler."""
import re
import shutil

from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify
from utility_smoke import step


def inspect(work, baseline=False):
    text = (work / 'hit.log').read_text() + (work / 'reload.log').read_text()
    rows = re.findall(r'TLM_WEAR (\w+) (\d+) ([\d.]+) (\d+) (\d+) (-?\d+) (\w+) (\w+)', text)
    expected = {(stage, i) for stage in ['before', 'after', 'tick', 'reload'] for i in range(9)}
    expected.update((stage, 8) for stage in ('wear', 'broken', 'damage'))
    drift = {}
    for stage, index, hp, first, second, slot, present, neighbor in rows:
        i = int(index)
        expected.remove((stage, i))
        before = stage == 'before'
        remain = {'before': 2, 'after': 2, 'wear': 1}.get(stage, 0) if i == 8 else 0
        require(int(first) == before and int(second) == remain and neighbor == 'true', f'Slot mismatch {stage} {i}')
        health = float(hp)
        if i == 7 and not before:
            require(health == 1 if stage == 'after' else 1 <= health <= 20, 'Totem did not save maid')
        elif i == 8 and stage in ('damage', 'tick', 'reload'):
            require(0 < health < 20, 'Unexpected protection after breaking both items')
        else:
            require(health == 20, f'Unexpected health {stage} {i}: {hp}')
        actual = (int(slot), present == 'true')
        wanted = (1, True) if before else (2, True) if remain else (-1, False)
        if actual != wanted:
            drift[stage, i] = actual
    require(not expected, f'Missing checks: {expected}')
    callback, = re.findall(r'TLM_CONTINUE (.+)', text)
    print('Protection:', len(rows), 'snapshots, query mismatches:', sorted(drift.items()), 'continuation:', callback)
    if baseline:
        require(all(drift.get(('after', i)) == (1, True) for i in range(9)) and not any(k == 'reload' for k, i in drift),
                'Missing old stale query or bad restart')
    else:
        require(not drift and callback == 'AB true false false true 1 -1', 'Broken item still indexed or replacement lost')


def run(*, baseline=False):
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'ProtectionProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/protection-probe.jar')
    for stage in ('hit', 'reload'):
        with server(work, cp, stage, port) as game:
            if stage == 'hit':
                game.command('forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game)
            game.command('tick freeze', 'The game is frozen')
            if stage == 'hit':
                game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
                game.command('tlm_protect_hit', 'TLM_PROTECT hit')
                step(game, 4)
                game.command('tlm_protect_tick', 'TLM_PROTECT tick')
            else:
                game.command('tlm_protect_reload', 'TLM_PROTECT reload')
    inspect(work, baseline)
    print('CONTROL: stale slot queries' if baseline else 'PASS: six protections, elixir, totem, duplicate order and restart')


if __name__ == '__main__':
    run()
