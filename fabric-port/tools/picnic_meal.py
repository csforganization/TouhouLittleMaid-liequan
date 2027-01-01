"""Dedicated-only picnic POI, four seats, home meals and TNT, using the packaged mod alone."""

import json

from menu_smoke import OWNER
from picnic_smoke import BASKET, DROPS, advance, count, mat
from smoke import entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import match

PAD = 'touhou_little_maid:picnic_mat'
MAIDS = '@e[type=touhou_little_maid:maid]'
SEATS = '@e[type=touhou_little_maid:sit]'
FAVOR = '"fabric:attachments"."touhou_little_maid:stats".favorability'
CENTER = '[I; 8, 80, 8]'
FOOD = '{id:"minecraft:apple",count:11,components:{"minecraft:custom_data":{picnic:42}}}'
DROP = '@e[type=minecraft:item,limit=1]'


def pad(game):
    base = '{CenterPos:' + CENTER
    # Placed baskets can keep the initial container in components even after the maids have eaten.
    components = ('components:{"minecraft:custom_name":"Meal basket","minecraft:custom_data":{LQPicnicTest:207},'
                  '"minecraft:repair_cost":9,"minecraft:container":[{slot:8,item:' + FOOD + '}]}')
    game.command('fill 6 80 6 10 80 10 ' + PAD + '[part=side]' + base + '}', 'Successfully filled 25 block')
    game.command('setblock 8 80 8 ' + PAD + '[part=center]' + base + ',' + components +
                 ',StorageItem:{stacks:[' + '{},' * 8 + FOOD + ']}}', 'Changed the block')
    require(mat(game) == {8: ('apple', 11)}, 'Missing tagged food at 8')


def blast(game, pos):
    game.command(f'summon minecraft:tnt {pos} {{fuse:2s}}', 'Summoned new')
    require(count(game, '@e[type=minecraft:tnt]') == 1, 'No TNT')
    fuse = entity_data_for(game, '@e[type=minecraft:tnt,limit=1]', 'fuse')
    require(fuse in ('2', '2s'), 'Unexpected fuse ' + fuse)
    advance(game, 20)
    require(not count(game, '@e[type=minecraft:tnt]') and not count(game, SEATS), 'TNT or seats remain')
    require(match(game, 'blocks 6 80 6 10 80 10 6 87 6 all'), 'Not all 25 positions returned to air')


def spawn(game):
    # Omit Brain deliberately: the task attachment alone must select the day shift on first load.
    for i, (x, z) in enumerate(((4, 8), (8, 4), (12, 8), (8, 12), (5, 5))):
        game.command(f'summon touhou_little_maid:maid {x}.5 80 {z}.5 ' +
                     '{Tags:["guest' + str(i) + '"],Owner:' + OWNER + ',Invulnerable:1b,MaidSchedulePos:{Work:' +
                     CENTER + ',Idle:' + CENTER + ',Sleep:' + CENTER + ',Dimension:"minecraft:overworld",Configured:1b},'
                     '"fabric:attachments":{"touhou_little_maid:config":{boolean_value:510L,pickup_type:"all",sound_freq:1f},'
                     '"touhou_little_maid:task":{task_id:"touhou_little_maid:idle",schedule:"day",restrict_center:' +
                     CENTER + ',restrict_radius:8}}}', 'Summoned new')
    require(count(game, MAIDS) == 5, 'Missing diners')


def seating(game):
    require(count(game, MAIDS) == 5, 'Lost maid')
    seats = count(game, SEATS)
    slots = mat(game)
    print('DINING: seats', seats, 'food', slots)
    require(seats == 4 and slots == {8: ('apple', 7)}, 'Expected four occupied seats and exactly four portions eaten')
    mounted = {}
    for i in range(5):
        maid = f'@e[type=touhou_little_maid:maid,tag=guest{i},limit=1]'
        seat = f'@e[type=touhou_little_maid:sit,tag=seat{i},limit=1]'
        game.send(f'tag {seat} remove seat{i}')
        game.send(f'execute as {maid} on vehicle run tag @s add seat{i}')
        # Drain both tag replies before any data query; the initial removal can return "No entity was found".
        seated = count(game, seat)
        uid = entity_data_for(game, maid, 'UUID')
        require(entity_data_for(game, maid, 'Owner') == OWNER, 'Wrong owner')
        require('minecraft:apple' not in entity_data_for(game, maid, 'MaidInventory.stacks') and
                not match(game, f'data entity {maid} equipment'), 'Food moved to a hand or bag')
        if not seated:
            require(not match(game, f'data entity {maid} FavorabilityManagerCounter.HomeMeal'), 'Unseated maid ate')
            continue
        vehicle = entity_data_for(game, seat, 'UUID')
        require(entity_data_for(game, seat, 'AssociatedBlockPos') == CENTER and
                entity_data_for(game, seat, 'SitJoyType') == '"OnHomeMeal"', 'Not a picnic seat')
        timers = 'FavorabilityManagerCounter.'
        meal = int(entity_data_for(game, maid, timers + 'HomeMeal'))
        sit = int(entity_data_for(game, maid, timers + 'OnHomeMeal'))
        points = int(entity_data_for(game, maid, FAVOR))
        require(0 < meal <= 1200 and 0 < sit <= 24000 and points > 0, 'No meal or seating credit')
        mounted[uid] = (vehicle, points, meal, sit)
    ids = tuple(game.command(f'data get block 8 80 8 SitIds[{i}]', 'has the following block data: (.*)')[1]
                for i in range(4))
    require(len(mounted) == len(set(ids)) == 4 and set(ids) == {m[0] for m in mounted.values()}, 'Wrong seat IDs')
    print('RIDES', mounted)
    return ids, mounted


def check_drop(game, contents):
    require(count(game, DROPS) == 1, 'Expected one basket and no loose food')
    stack = entity_data_for(game, DROP, 'Item')
    print('PICNIC DROP', stack)
    # Match NBT by key: mods can change the order in which compound fields are printed.
    expected = {'id': BASKET, 'count': 1, 'components': {'minecraft:custom_name': 'Meal basket',
                'minecraft:custom_data': {'LQPicnicTest': 207}, 'minecraft:container': contents}}
    require(match(game, f'data entity {DROP} Item' + json.dumps(expected)) and 'minecraft:repair_cost' not in stack
            and not match(game, f'data entity {DROP} Item.components."minecraft:container"[{len(contents)}]'),
            'Wrong returned basket: ' + stack)
    return entity_data_for(game, DROP, 'UUID')


def returned(game):
    require(count(game, SEATS) == 0 and count(game, MAIDS) == 5, 'Bad removal')
    return check_drop(game, [{'slot': 8, 'item': {'id': 'minecraft:apple', 'count': 7,
                                                'components': {'minecraft:custom_data': {'picnic': 42}}}}])


def run():
    work, port, cp = prepare_server(verify(), 'picnic-')
    with server(work, cp, 'dinner', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        game.command('tick freeze', 'The game is frozen')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 obsidian', 'Successfully filled')
        game.command('gamerule minecraft:block_drops false', 'block_drops.*false')
        pad(game)
        blast(game, '10.5 80.1 10.5')
        require(not count(game, DROPS), 'Disabled block drops still produced a basket')
        print('PASS: corner blast, all 25 gone, block_drops=false left no item')
        game.command('gamerule minecraft:block_drops true', 'block_drops.*true')
        pad(game)
        game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')
        spawn(game)
        advance(game, 160)
        require(not count(game, SEATS) and mat(game) == {8: ('apple', 11)}, 'Day shift sat during work')
        game.command('time set night', 'Set minecraft:overworld to time marker minecraft:night')
        advance(game, 480)
        ids, rides = seating(game)
        require(not count(game, DROPS), 'Unexpected drops at the mat')
        print('PASS: five day-shift maids, zero working diners, four idle diners, 11 -> 7 tagged apples')
    with server(work, cp, 'dining-reload', port) as game:
        game.command('tick freeze', 'The game is frozen')
        prepare_entity_chunk(game)
        advance(game, 60)
        after, restored = seating(game)
        require(ids == after and rides.keys() == restored.keys(), 'Seat or maid identity changed')
        for uid, (seat, favor, meal, sit) in restored.items():
            original = rides[uid]
            require(original[:2] == (seat, favor) and meal < original[2] and sit < original[3], 'Meal replayed')
        print('PASS: four live mount pairs, positions, favor and decreasing cooldowns across reload')
        stored = game.command('data get block 8 80 8 components', r'has the following block data: (.*)')[1]
        require('Meal basket' in stored and 'LQPicnicTest: 207' in stored and 'minecraft:repair_cost' in stored
                and match(game, 'data block 8 80 8 components."minecraft:container"[{slot:8,item:' + FOOD + '}]'),
                'Missing original components: ' + stored)
        print('ORIGINAL COMPONENTS', stored)
        blast(game, '8.5 80.1 8.5')
        drop = returned(game)
    with server(work, cp, 'after-blast', port) as game:
        prepare_entity_chunk(game)
        require(returned(game) == drop and match(game, 'blocks 6 80 6 10 80 10 6 87 6 all'), 'Changed on restart')
    print('PASS: center blast, no seats, five maids, same single basket with seven marked apples after restart')


if __name__ == '__main__':
    run()
