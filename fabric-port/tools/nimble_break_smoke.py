"""Reload a wind charge with the last use equipped, then an arrow with the broken slot empty."""
import re
import shutil

from smoke import MAID, build_probe, entity_data, entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from storage_transfer import count
from utility_smoke import step

SLOTS = 'MaidBaubleInventory.stacks'
CLOTH = 'touhou_little_maid:nimble_fabric'
NEIGHBOR = 'touhou_little_maid:fire_protect_bauble'
ORIGIN = '8.5 80 8.5'
ARROW = '@e[type=minecraft:arrow,tag=test_shot]'
ONE = ARROW[:-1] + ',limit=1]'


def wear(game, damage):
    game.command(f'data modify entity {MAID} {SLOTS}[1] set value '
                 f'{{id:"{CLOTH}",count:1,components:{{"minecraft:damage":{damage}}}}}', 'Modified entity data')
    check(game, damage)


def check(game, damage):
    require(NEIGHBOR in entity_data(game, SLOTS + '[0]'), 'Neighbor bauble lost')
    stack = entity_data(game, SLOTS + '[1]')
    if damage is None:
        require(stack == '{}' and CLOTH not in entity_data(game, SLOTS), 'Broken cloth still equipped')
    else:
        require(CLOTH in stack and f'"minecraft:damage": {damage}' in stack and 'count: 1' in stack,
                'Unexpected durability: ' + stack)


def shoot(game, projectile):
    game.command(f'summon minecraft:{projectile} 8.5 80.7 6.5 '
                 '{Motion:[0.0d,0.0d,1.0d],NoGravity:1b,Tags:["test_shot"]}', 'Summoned new')


def setup(game):
    game.command('forceload add 0 0', 'to be force loaded')
    prepare_entity_chunk(game)
    game.command('tick freeze', 'The game is frozen')
    game.command('fill -16 79 -16 31 79 31 stone', 'Successfully filled')
    game.command(f'summon touhou_little_maid:maid {ORIGIN} '
                 '{Tags:["tlm_test"],PersistenceRequired:1b,NoAI:1b,UUID:[I;0,0,0,6511]}', 'Summoned new')
    game.command(f'data modify entity {MAID} {SLOTS}[0] set value {{id:"{NEIGHBOR}",count:1}}', 'Modified entity data')
    wear(game, 63)
    shoot(game, 'wind_charge')
    require(entity_data(game, 'Health') == '20.0f', 'Invalid pre-hit health')


def observed_server():
    artifact = verify()
    work, port, cp = prepare_server(artifact)
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'NimbleLoadProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/load-probe.jar')
    return work, port, cp


def health_trace(work, stage, initial, losses=()):
    text = (work / (stage + '.log')).read_text()
    require(re.findall(r'TLM_INITIAL (\d+) ([\d.]+)', text) == [('0', str(float(initial)))],
            f'{stage}: expected {initial} HP before the first tick')
    changes = re.findall(r'TLM_CHANGE (\d+) ([\d.]+) ([\d.]+)', text)
    hp, last, hits = initial, 0, []
    for tick, before, after in changes:
        require(int(tick) > last and float(before) == hp, f'Discontinuous health trace: {changes}')
        last = int(tick)
        if float(after) < hp:
            hits.append(hp - float(after))
        else:
            require(float(after) == hp + 1 <= 20, f'Unexpected regeneration: {changes}')
        hp = float(after)
    require(tuple(hits) == losses, f'{stage}: unexpected damage {changes}')
    print('LOADED', initial, 'then', changes, 'ending', int(hp))
    return hp


def deflect(game):
    require(not count(game, ARROW), 'Old projectile')
    shoot(game, 'arrow')
    uid = entity_data_for(game, ONE, 'UUID')
    step(game, 2)
    require(entity_data(game, 'Health') == '20.0f', 'Initial hit was not canceled')
    require(entity_data(game, 'Pos') != '[8.5d, 80.0d, 8.5d]', 'No dodge movement')
    require(count(game, ARROW) == 1 and entity_data_for(game, ONE, 'UUID') == uid, 'Lost deflected arrow')
    vz = float(entity_data_for(game, ONE, 'Motion[2]').rstrip('d'))
    require(-0.11 < vz < -0.08, f'Unexpected rebound: {vz}')
    return uid, vz


def exhaust(game):
    prepare_entity_chunk(game)
    game.command('tick freeze', 'The game is frozen')
    check(game, None)
    require(entity_data(game, 'Health') == '20.0f' and entity_data(game, 'Pos') != '[8.5d, 80.0d, 8.5d]', 'Wind charge')
    game.command(f'tp {MAID} {ORIGIN}', 'Teleported')
    wear(game, 62)
    for expected in (63, None):
        print('DEFLECT', *deflect(game))
        check(game, expected)
        # Only the first collision belongs to this test. The return path has its own paired control.
        game.command('kill ' + ARROW, 'Killed')
        step(game, 23)
        game.command(f'tp {MAID} {ORIGIN}', 'Teleported')


def run():
    work, port, cp = observed_server()
    with server(work, cp, 'ready', port) as game:
        setup(game)
    with server(work, cp, 'impact', port) as game:
        exhaust(game)
        shoot(game, 'arrow')
        require(count(game, ARROW) == 1, 'Expected one arrow in flight')
        print('INFLIGHT', entity_data_for(game, ONE, 'UUID'))
    with server(work, cp, 'unprotected', port) as game:
        prepare_entity_chunk(game)
        game.command('tick freeze', 'The game is frozen')
        check(game, None)
        require(not count(game, ARROW), 'Arrow still present after hit')
        hp = float(entity_data(game, 'Health').rstrip('f'))
    require(health_trace(work, 'unprotected', 20, (2,)) == hp, 'Wrong post-hit health')
    with server(work, cp, 'reload', port) as game:
        prepare_entity_chunk(game)
        game.command('tick freeze', 'The game is frozen')
        check(game, None)
        require(entity_data(game, 'UUID') == '[I; 0, 0, 0, 6511]', 'Wrong maid after reload')
        final = float(entity_data(game, 'Health').rstrip('f'))
    require(health_trace(work, 'reload', hp) == final, 'Health changed without a recorded heal')
    print('PASS: wind charge, two dodges, saved unprotected arrow hit exactly once, neighbor and reload')


if __name__ == '__main__':
    run()
