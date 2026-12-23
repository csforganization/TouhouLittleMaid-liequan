"""Exercise reel and removal boundaries on a packaged mod in an isolated dedicated server."""
import re
import shutil

from fishing_ai import install_table, pool
from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import match


def inspect(work):
    rows = re.findall(r'TLM_CAST (\d+) (.+)', (work / 'reel.log').read_text())
    require([int(i) for i, _ in rows] == list(range(1, 19)), 'Incomplete hook fixtures')
    failures = []
    for number, row in rows:
        i = int(number)
        rolled = int(i <= 6 or i >= 14 and i != 15)
        award = int(rolled and i not in (2, 18))
        drops = int(award and i not in (4, 16))
        damage = {2: 0, 3: 3, 14: 2, 17: 2, 18: 2}.get(i, rolled)
        expected = dict(rolls=rolled, events=rolled, awards=award, drops=drops, emerald=0 if i == 3 else drops,
                        gold=2 if i == 3 else 0, xp=drops, damage=damage, old=0 if i == 17 else damage,
                        repeat=0, removed='true', owner='true')
        actual = dict(entry.split('=') for entry in row.split())
        require(actual.keys() == expected.keys(), row)
        diff = {k: (actual[k], v) for k, v in expected.items() if actual[k] != str(v)}
        if diff:
            failures.append((i, diff))
    print('Differences:', failures)
    require(not failures, 'Fishing lifecycle mismatch')
    print('PASS: 18 cases, one reel, active hook, rod swaps, canceled and edited catches, XP and durability')


def run():
    jar = verify()
    work, port, cp = prepare_server(jar, 'tasks-')
    directory = work / 'server'
    install_table(directory)
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, jar, 'FishingProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/fishing-probe.jar')
    with server(work, cp, 'reel', port) as game:
        game.command('tick freeze', 'The game is frozen')
        game.command('forceload add 0 0 47 47', 'to be force loaded')
        for x in (4, 20, 36):
            for z in (8, 16, 32):
                prepare_entity_chunk(game, f'{x} 80 {z}')
        game.command('fill 0 74 0 47 79 47 stone', 'Successfully filled')
        pool(game, 8, False)
        result = game.command('tlm_fish', 'TLM_FISH (done|failed)|Unexpected error|Command failed')
        require(result[1] == 'done', str(game.log))
        require(not match(game, 'entity @e[type=touhou_little_maid:fishing_hook]'), 'Active hook after test')
    inspect(work)


if __name__ == '__main__':
    run()
