"""Distinguish bauble saves from a real death, including cooldowns, tomb ownership and restart."""
import re
import shutil
from uuid import UUID

from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify
from storage_transfer import MAIDS, TOMBS, count


def inspect(work, baseline=False):
    drift = []
    for stage, ids, deaths in [('hit', [3, 4], [0, 1, 2, 2, 3, 4] if baseline else [3, 4]),
                               ('reload', [2], [2]), ('settled', [], [])]:
        t = (work / (stage + '.log')).read_text()
        for key, expected in [('DEATH', deaths), ('GRAVE', ids)]:
            actual = [UUID(v).int - 7100 for v in re.findall('TLM_' + key + r' ([\da-f-]+)', t)]
            require(actual == expected, f'{stage} {key}: {actual}')
            print(stage, key, actual)
        rows = re.findall(r'TLM_RESCUE (\w+) (\d+) ([\d.]+) (\d+) (\w+) (\d+)', t)
        require(len(rows) == {'hit': 11, 'reload': 6, 'settled': 0}[stage], str(rows))
        for name, mid, hp, points, ready, slots in rows:
            i = int(mid) - 7100
            if name == 'before':
                require((hp, points, ready, slots) == ('20.0', '42', 'true', ['110', '101', '111', '100', '111'][i]), str(rows))
                continue
            dead = i >= 3 or (name == 'finish' and i == 2)
            if dead:
                require((hp, points, ready) == ('0.0', '40', 'false'), str(rows))
                continue
            require(slots == ('101' if i == 2 and name == 'after' else '100'), str(rows))
            if name in ('after', 'second'):
                require(float(hp) == (1 if name == 'second' or i == 1 else 20), str(rows))
            require(0 < float(hp) <= 20, str(rows))
            if (points, ready) != ('42', 'true'):
                require((points, ready) == ('40', 'false'), str(rows))
                drift.append((name, i))
    print('Rescued but penalized:', drift)
    require(len(drift) == (9 if baseline else 0), str(drift))


def run(*, baseline=False):
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'RescueProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/rescue-probe.jar')
    for stage in ('hit', 'reload', 'settled'):
        with server(work, cp, stage, port) as game:
            if stage == 'hit':
                game.command('forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game)
            game.command('tick freeze', 'The game is frozen')
            if stage == 'hit':
                game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
                game.command('tlm_rescue_hit', 'TLM_RESCUE_READY hit')
            elif stage == 'reload':
                require(count(game, MAIDS) == 3 and count(game, TOMBS) == 2, 'First restart')
                game.command('tlm_rescue_reload', 'TLM_RESCUE_READY reload')
                game.command('tlm_rescue_finish', 'TLM_RESCUE_READY finish')
            else:
                require(count(game, MAIDS) == 2, 'Unexpected survivor count')
            require(count(game, TOMBS) == (2 if stage == 'hit' else 3), 'Unexpected grave count')
            require(count(game, '@e[type=minecraft:item]') == 0, 'Loose items')
    inspect(work, baseline)
    print('CONTROL: death on rescue' if baseline else 'PASS: no death penalty on rescue, actual deaths once, two restarts')


if __name__ == '__main__':
    run()
