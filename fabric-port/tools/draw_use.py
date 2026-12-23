"""Isolate charge ownership from natural targeting and projectile flight."""
import re
import shutil
from collections import namedtuple

from menu_smoke import OWNER
from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import tick

Sample = namedtuple('Sample', 'state hand use elapsed main wear ammo effect charging loaded shot')


def records(work):
    rows = {}
    for name in ('draw', 'reload'):
        for line in re.findall(r'TLM_DRAW (.*)', (work / (name + '.log')).read_text()):
            i, t, *fields = line.split()
            key = int(i), int(t)
            require(key not in rows, f'Duplicate: {key}')
            rows[key] = Sample(*fields)
    return rows


def inspect(work):
    rows = records(work)
    expected = {11: (20, 'minecraft:arrow'), 12: (30, 'minecraft:trident'),
                13: (20, 'touhou_little_maid:danmaku'), 15: (20, 'minecraft:arrow')}
    for i in range(1, 36):
        group = (i - 1) // 5
        shots = [(t, r.shot) for (n, t), r in rows.items() if n == i and r.shot != '-']
        start, early, end, reload = (rows[i, t] for t in (0, 5, 76, 100))
        print('DRAW', i, start.state, start.hand, early.hand, end.hand, shots, reload.wear, reload.ammo, reload.effect, reload.loaded)
        if i == 14:
            require(rows[i, 25].loaded == 'true' and len(shots) == 1 and 25 < shots[0][0] < 75
                    and shots[0][1] == 'minecraft:arrow', f'Crossbow charge/fire: {shots}')
        else:
            require(shots == ([expected[i]] if i in expected else []), f'Unexpected projectiles: {i}, {shots}')
        require((start.state == 'RUNNING') == (group not in (0, 4, 5)), f'Wrong start: {i}')
        require(end.state == 'STOPPED' and reload.hand == '-' and reload.charging == 'false', f'Not stopped: {i}')
        if group in (1, 3, 6):
            require(early.state == 'STOPPED' and early.charging == 'false', f'Old task still active: {i}')
        if group == 3:
            require(early.hand == end.hand == 'MAIN_HAND' and early.elapsed == '0', f'Restarted draw lost: {i}')
        if group == 4:
            require(start.use == end.use == 'minecraft:shield' and end.elapsed == '76', f'Shield stopped: {i}')
        drank = group in (0, 1) or i in (29, 34)
        if drank:
            require(early.use == 'minecraft:potion' and early.hand == 'OFF_HAND', f'Interrupted drink: {i}')
        require((reload.effect == 'true') == drank and end.effect == reload.effect, f'Drink result: {i}')
        # The independent second use in 19 can load its own bolt without firing it.
        require(int(reload.wear) == len(shots) and (reload.loaded == 'true') == (i in (19, 29, 34)), f'Wear/load: {i}')
        require(int(reload.ammo) == (3 if i in (11, 14, 15, 19) else 4), f'Ammunition: {i}')
    print('PASS: 35 ranged action handoffs, 5 control shots, 12 drinks, 3 loaded crossbows after restart')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'DrawProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/draw-probe.jar')
    with server(work, cp, 'draw', port) as game:
        game.command('tick freeze', 'The game is frozen')
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('difficulty normal', 'difficulty has been set to Normal')
        game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
        for i in range(1, 36):
            z, x = divmod(i - 1, 7)
            data = f'UUID:[I;0,0,0,{10100+i}],Tags:["draw_test"],Owner:{OWNER},PersistenceRequired:1b,NoAI:1b'
            game.command(f'summon touhou_little_maid:maid {2*x+1}.5 80 {2*z+1}.5 ' + '{' + data + '}', 'Summoned new')
        tick(game, 4)
        game.command('tlm_draw', 'TLM_DRAW_BEGIN')
        tick(game, 82)
    with server(work, cp, 'reload', port) as game:
        prepare_entity_chunk(game)
        game.command('tlm_draw_reload', 'TLM_DRAW_RELOAD')
    inspect(work)


if __name__ == '__main__':
    run()
