"""Dedicated test of mounted vs walking work, with no injected targets or attack calls."""
import re
import shutil

from smoke import build_probe, entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import match, tick
from task_target_smoke import OWNER, mob, setup, uid

# Half-block coordinates are explicit: from z=4.5 the rider also has a vertical offset.
LANES = [('attack', 'iron_sword', 5.5), ('attack', 'iron_sword', 11.5),
         ('ranged_attack', 'bow', 11.5), ('crossbow_attack', 'crossbow', 11.5)]


def spawn(game):
    # Four sight-isolated lanes. The second sword is too far away to reach its target until dismounted.
    for x in (0, 4, 8, 12, 15):
        game.command(f'fill {x} 80 0 {x} 85 15 stone', 'Successfully filled')
    for i, (task, weapon, z) in enumerate(LANES, 1):
        x = 4 * i - 2.5
        extra = (f'Owner:{OWNER},equipment:{{mainhand:{{id:"minecraft:{weapon}",count:1}}}},'
                 '"fabric:attachments":{"touhou_little_maid:task":{task_id:"touhou_little_maid:' + task + '",'
                 'schedule:"all",restrict_center:[I;8,80,8],restrict_radius:16},'
                 '"touhou_little_maid:backpack":{type:"touhou_little_maid:small_backpack"}}')
        if i > 2:
            extra += ',MaidInventory:{stacks:[{id:"minecraft:arrow",count:16}' + ',{}' * 35 + ']}'
        mob(game, 'pig', 4600+i, x, 4.5)
        mob(game, 'touhou_little_maid:maid', 4500+i, x, 4.5, extra, True)
        game.command(f'ride {uid(4500+i)} mount {uid(4600+i)}', 'started riding|now riding')
    tick(game, 60)


def observe(game, phase, released=False):
    game.send('tlm_activity')
    for i in range(1, 5):
        row = game.expect(rf'TLM_PHASE {i} (\w+) target=(\S+) walk=(\S+) bed=(\S+) pos=(\S+)|TLM_PHASE end')
        walking = released and i == 2
        require(row[1] == ('work' if walking else 'ride_work'), f'{phase} {i}: {row[0]}')
        if not walking:
            require(row[3] == '-' and row[5] == f'{4*i-3},80,4', f'Mounted movement: {row[0]}')
    game.expect('TLM_PHASE end')
    results = []
    for i, (_, weapon, _) in enumerate(LANES, 1):
        rider = uid(4500+i)
        walking = released and i == 2
        require(match(game, f'data entity {uid(4600+i)} Passengers') != walking, f'{phase}: passenger {i}')
        require(entity_data_for(game, rider, 'Owner') == OWNER, f'Owner changed: {i}')
        kills = int(entity_data_for(game, rider, 'KillRecord.TotalCount'))
        hand = entity_data_for(game, rider, 'equipment.mainhand')
        require(f'minecraft:{weapon}"' in hand, hand)
        damage = re.search(r'"minecraft:damage": (\d+)', hand)
        wear = int(damage[1]) if damage else 0
        arrows = int(entity_data_for(game, rider, 'MaidInventory.stacks[0].count')) if i > 2 else 0
        loaded = int('minecraft:arrow' in hand)
        if i > 2:
            require(wear + arrows + loaded == 16, f'{phase} {i}: {wear=} {arrows=} {loaded=}')
        else:
            require(wear == kills, f'{phase} {i}: {wear=} {kills=}')
        results.append((kills, wear, arrows, loaded))
    print('RIDERS', phase, results)
    return results


def run():
    jar = verify()
    work, port, cp = prepare_server(jar, 'tasks-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, jar, 'ActivityProbe', server_side=True, entrypoint='little_maid_extension')
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/activity-probe.jar')
    with server(work, cp, 'mounted', port) as game:
        setup(game)
        game.command('tick freeze', 'The game is frozen')
        spawn(game)
        initial = observe(game, 'ready')
        require(all(kills == wear == 0 for kills, wear, _, _ in initial), 'Attacked before targets')
        for i, (_, _, z) in enumerate(LANES, 1):
            mob(game, 'husk', 4700+i, 4*i-2.5, z, 'Health:1f')
            pos = entity_data_for(game, uid(4700+i), 'Pos')
            require(pos == f'[{4*i-2.5}d, 80.0d, {z}d]', pos)
        tick(game, 320)
        mounted = observe(game, 'mounted')
        require([row[0] for row in mounted] == [1, 0, 1, 1], f'Mounted: {mounted}')
        require(entity_data_for(game, uid(4702), 'Health') == '1.0f', 'Far target hurt')
    # setup() changes difficulty only for the running server. Peaceful would remove the surviving husk.
    props = directory / 'server.properties'
    settings = props.read_text()
    require(settings.splitlines().count('difficulty=peaceful') == 1, 'Review isolated server difficulty')
    props.write_text(settings.replace('difficulty=peaceful', 'difficulty=normal'))
    with server(work, cp, 'remount', port) as game:
        prepare_entity_chunk(game)
        game.command('tick freeze', 'The game is frozen')
        require(observe(game, 'restart') == mounted, 'Restart changed combat state')
        require(entity_data_for(game, uid(4702), 'Health') == '1.0f', 'Far target hurt after restart')
        game.command(f'ride {uid(4502)} dismount', 'stopped riding|dismounted')
        tick(game, 240)
        walking = observe(game, 'released', True)
        require(walking == [mounted[0], (1, 1, 0, 0), *mounted[2:]], f'Dismount: {walking}')
        require(not match(game, 'entity @e[type=minecraft:husk]'), 'Unexpected remaining target')
    print('PASS: mounted melee reach, bow and crossbow, restart, then walking pursuit; ammo and wear conserved')


if __name__ == '__main__':
    run()
