"""Active (walking/riding factories) and passive shield use must not interrupt another action."""
import re
import shutil
from collections import namedtuple

from menu_smoke import OWNER
from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import tick

Row = namedtuple('Row', 'stage id age started hand using remaining main off hidden effect health')
ACTIVE = {1, 2, 3, 4, 5, 6, 10, 13, 14, 17, 18}
DRINK = {1, 2, 5, 6, 7, 8, 16}


def sample(game, step):
    require(game.command('tlm_shield_' + step, r'TLM_SHIELD_DONE (\w+)|[Uu]nexpected error|Command failed')[1] == step, step)


def records(work):
    raw = '\n'.join((work / f'{p}.log').read_text() for p in ('shield', 'reload'))
    rows = [Row(*s.split()) for s in re.findall(r'TLM_SHIELD (.*)', raw)]
    grid = {(int(r.id), r.stage): r for r in rows}
    require(len(grid) == len(rows) == 18 * 7 + len(ACTIVE) * 2, 'missing shield records')
    return grid, re.findall('TLM_DISARM (.*)', raw)


def inspect(work):
    grid, disarm = records(work)
    errors = [] if disarm == ['STOPPED'] else [('disarm', disarm)]
    for i in range(1, 19):
        before, exit_row, early, elapsed, consumed, expired, reload = [grid[i, p] for p in
                ('before', 'exit', 'early', 'elapsed', 'consumed', 'expired', 'reload')]
        print('SHIELD', i, 'started', exit_row.started, 'before/exit/early/elapsed/consumed/expired/reload',
              *(r.using.split(':')[-1] for r in (before, exit_row, early, elapsed, consumed, expired, reload)))
        if i in ACTIVE:
            expect = i in {3, 4, 5, 6, 14, 18}
            near = grid[i, 'near']
            if (near.started == 'true') != expect or (expect and near.using != 'minecraft:shield'):
                errors.append((i, 'start'))
        if i in DRINK:
            hand = 'MAIN_HAND' if i in (1, 2, 5) else 'OFF_HAND'
            if any(r.hand != hand or r.using != 'minecraft:potion' or int(r.remaining) != 32 - int(r.age) + int(before.age)
                   for r in (exit_row, early, elapsed)):
                errors.append((i, 'interrupted'))
            if any(r.effect != 'true' or r.hidden != '0' or r.off != 'minecraft:shield' or r.hand != '-'
                   for r in (consumed, expired, reload)):
                errors.append((i, 'consumption'))
        else:
            for r, ids in [(exit_row, {9, 10, 12, 13, 14, 15}), (early, {9, 10, 13, 14, 15}),
                           (elapsed, {9, 13, 15}), (consumed, {9, 13, 15}), (expired, {13, 15}), (reload, set())]:
                if (r.hand, r.using) != (('OFF_HAND', 'minecraft:shield') if i in ids else ('-', 'minecraft:air')):
                    errors.append((i, r.stage))
    require(not errors, str(errors))
    print('PASS: 18 shield use cases, task handoff, timed defence, consumables and restart')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'ShieldUseProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/shield-probe.jar')
    with server(work, cp, 'shield', port) as game:
        game.command('tick freeze', 'The game is frozen')
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('difficulty normal', 'difficulty has been set to Normal')
        game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
        for i in range(1, 19):
            x, z = 2 + (i - 1) % 6 * 2, 2 + (i - 1) // 6 * 4
            data = f'UUID:[I;0,0,0,{9900+i}],Tags:["shield_fixture"],Owner:{OWNER},PersistenceRequired:1b,NoAI:1b'
            game.command(f'summon touhou_little_maid:maid {x}.5 80 {z}.5 ' + '{' + data + '}', 'Summoned new')
        tick(game, 4)
        sample(game, 'begin')
        for stage, ticks in [('early', 3), ('elapsed', 12), ('consumed', 24), ('expired', 65)]:
            tick(game, ticks)
            sample(game, stage)
    with server(work, cp, 'reload', port) as game:
        prepare_entity_chunk(game)
        sample(game, 'reload')
    inspect(work)


if __name__ == '__main__':
    run()
