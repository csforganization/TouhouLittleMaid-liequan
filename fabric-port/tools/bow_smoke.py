"""Check the packaged bow task against each actual generated arrow, including a restart."""

import shutil

from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify


def exercise(game, mode):
    result = game.command('tlm_bow_' + mode, r'TLM_BOW (done|failed)=\w+|Unexpected error|Command failed')
    require(result[1] == 'done', f'{mode} failed: {game.log}')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'BowProbe', server_side=True, extra_mixins=['BowOriginMixin'])
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/bow-probe.jar')
    with server(work, cp, 'shots', port) as game:
        game.command('forceload add 0 0 15 15', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
        game.command('fill 11 80 6 11 84 10 stone', 'Successfully filled')
        for difficulty in ('easy', 'normal', 'hard'):
            game.command('difficulty ' + difficulty, 'difficulty has been set to ' + difficulty.title())
            exercise(game, 'hits')
        exercise(game, 'pickup')
    with server(work, cp, 'reload', port) as game:
        prepare_entity_chunk(game)
        exercise(game, 'reload')
    rows = [dict(pair.split('=') for pair in line.split('TLM_SHOT ')[1].split())
            for line in (work / 'shots.log').read_text().splitlines() if 'TLM_SHOT ' in line]
    matrix = {(str(d), str(a), kind) for d in (1, 2, 3) for a in (1, 2, 4)
              for kind in ('plain', 'power', 'infinity', 'spectral', 'partial')}
    require({(r['difficulty'], r['attack'], r['kind']) for r in rows} == matrix
            and len({r['arrow'] for r in rows}) == len(rows) == len(matrix), 'Missing or duplicate shots')
    wrong = [r for r in rows if float(r['launch']) != float(r['raw']) * int(r['attack']) / 2]
    print(f'Bow: {len(rows)} hits, {len(wrong)} launch mismatches; pickup + restart OK')
    require(not wrong, f'Lost vanilla arrow damage: {wrong[:1]}')
    print('PASS: bow scaling, Power III, Infinity, ammo, wear, two collectors and restart')


if __name__ == '__main__':
    run()
