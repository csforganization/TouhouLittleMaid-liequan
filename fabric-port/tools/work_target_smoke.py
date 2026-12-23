"""Dark-room search, changed site, new navigation and two different owners of one coordinate."""
import re
import shutil

from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify


def inspect(work):
    text = (work / 'target.log').read_text()
    rows = re.findall(r'TLM_TORCH id=(\d+) ran=(\w+) block=Block\{minecraft:(\w+)\} torches=(\d+) target=(\w+) walk=(\w+)', text)
    require([int(row[0]) for row in rows] == list(range(1, 7)), 'Incomplete torch cases')
    errors = []
    for i, ran, block, torches, target, walk in rows:
        expected = ('torch', 'gold_block', 'air', 'air', 'air', 'water')[int(i) - 1]
        count = {'1': '3', '4': '0'}.get(i, '4')
        if (ran, block, torches, target, walk) != ('false' if i == '5' else 'true', expected, count, 'false', 'new' if i == '5' else 'none'):
            errors.append('torch-' + i)
    if 'TLM_FOOD farm=false generic=false eat=true bites=1' not in text:
        errors.append('food')
    if 'TLM_WORK stolen=false arrived=true called=true bites=1' not in text:
        errors.append('work')
    if 'TLM_HANDOFF named=3 rerouted=4 staleCrop=clear callback=preserved' not in text:
        errors.append('handoff')
    print('Route differences:', errors)
    require(not errors, 'Invalid target or misplaced torch')
    print('PASS: eight torch searches, named stack, changed walk, stale crop, callback and food vs work')


def run():
    jar = verify()
    work, port, cp = prepare_server(jar, 'tasks-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, jar, 'WorkTargetProbe', server_side=True, entrypoint='little_maid_extension')
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/target-probe.jar')
    with server(work, cp, 'target', port) as game:
        game.command('tick freeze', 'The game is frozen')
        game.command('forceload add 0 0 31 31', 'to be force loaded')
        prepare_entity_chunk(game)
        prepare_entity_chunk(game, '23 80 11')
        game.command('fill 0 79 0 31 79 31 stone', 'Successfully filled')
        game.command('fill -10 86 -10 42 86 35 stone', 'Successfully filled')
        game.command('tick sprint 80', 'Sprint completed')
        result = game.command('tlm_work_target', r'TLM_ROUTE (done|failed)|Unexpected error|Command failed')
        require(result[1] == 'done', f'Invalid setup: {game.log}')
    inspect(work)


if __name__ == '__main__':
    run()
