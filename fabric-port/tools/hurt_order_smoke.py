"""Run the real damage chain with a test-only listener, then reload the equipment."""
import json
import re
import shutil
from math import isclose

from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify
from utility_smoke import step


def rows(work, stage):
    result = [json.loads(line) for line in re.findall(r'TLM_HURT (\{.*\})', (work / (stage + '.log')).read_text())]
    by_name = {r['case']: r for r in result}
    require(len(result) == len(by_name) == 15 and {r['id'] for r in result} == set(range(6900, 6915)), stage)
    return by_name


def inspect(work, baseline=False):
    hits = rows(work, 'hit')
    saved = rows(work, 'reload')
    for name, r in hits.items():
        s = saved[name]
        require(all(s[k] == r[k] for k in ['id', 'wear', 'guard', 'armor', 'absorb']) and r['hp'] <= s['hp'] <= 20,
                f'{name} reload: {r} -> {s}')
        require(r['armor'] == (0 if name in ('PLAYER', 'LIGHT', 'RESIST', 'ABSORB_GUARD') else 6), str(r))
        require(r['start'] == (4 if name in ('PLAYER', 'LIGHT', 'CANCEL', 'ZERO', 'NEGATIVE', 'PARTIAL',
                                           'ABSORB_GUARD', 'ATTACK_CANCEL') else 0), str(r))
        print('HIT', name, r['order'], r.get('hurt'), r.get('damage'), 'armor wear', r['wear'], 'guard',
              r['guard'], 'HP', r['hp'], 'absorption', r['absorb'], 'stat', r['stat'])
    require(hits['ATTACK_CANCEL']['order'] == 'A' and hits['ATTACK_CANCEL']['wear'] == 0, 'Attack cancel')
    if baseline:
        require(hits['CANCEL']['wear'] > 0 and hits['CANCEL']['guard'] == 0 and hits['EDIT']['damage'] == 4,
                'Old order not reproduced')
        return
    for name, r in hits.items():
        if name != 'ATTACK_CANCEL':
            require(r['attack'] == r['hurt'] == r['original'] == r['amount'] and r['wearAtHurt'] == 0, str(r))
        if name in ('CANCEL', 'ZERO', 'NEGATIVE', 'ATTACK_CANCEL'):
            require(r['hp'] == 20 and r['wear'] == 0 and r['absorb'] == 4 and r['guard'] == 1, str(r))
            require(name == 'ATTACK_CANCEL' or r['order'] == 'AHF', str(r))
        elif name in ('GUARD', 'ABSORB_GUARD', 'LIGHT'):
            require(r['order'] == 'AHF' and r['hp'] == 20 and r['guard'] == 0, str(r))
        else:
            require(r['order'] == 'AHDF' and r['damage'] > 0, str(r))
            loss = {'LATE_CANCEL': 0, 'LATE_EDIT': 1}.get(name, r['damage'])
            require(isclose(r['hp'], 20 - loss, abs_tol=1e-5), str(r))
    full = hits['FULL']
    require(full['wear'] == hits['GUARD']['wear'] == 3 and full['damage'] < hits['RESIST']['damage'] < 12,
            'Expected armor plus resistance')
    require(hits['FOUR']['damage'] == hits['EDIT']['damage'] < 4 and hits['EDIT']['wear'] == hits['FOUR']['wear'] == 1,
            'Edited damage must match direct four-point hit')
    require(hits['LATE_EDIT']['damage'] == hits['LATE_CANCEL']['damage'] == full['damage']
            and hits['LATE_CANCEL']['wear'] == hits['LATE_EDIT']['wear'] == 3, 'Late damage hook')
    require(isclose(hits['PARTIAL']['damage'], full['damage'] - 4, abs_tol=1e-5)
            and hits['PARTIAL']['absorb'] == hits['PLAYER']['absorb'] == 0, 'Partial absorption')
    require(hits['LIGHT']['absorb'] == hits['ABSORB_GUARD']['absorb'] == 2 and hits['LIGHT']['stat'] == 20
            and hits['PLAYER']['stat'] == 40 and hits['PLAYER']['damage'] == 8, 'Absorption statistics')


def run(*, baseline=False):
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'HurtOrderProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/hurt-probe.jar')
    for stage in ('hit', 'reload'):
        with server(work, cp, stage, port) as game:
            if stage == 'hit':
                game.command('forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game)
            game.command('tick freeze', 'The game is frozen')
            if stage == 'hit':
                game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
                game.command('tlm_hurt_prepare', 'TLM_HURT_READY prepare')
                step(game, 5)
            game.command('tlm_hurt_' + stage, 'TLM_HURT_READY ' + stage)
    inspect(work, baseline=baseline)
    print('CONTROL: late hurt event' if baseline else 'PASS: damage order, wear, callbacks, statistics and reload')


if __name__ == '__main__':
    run()
