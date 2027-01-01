"""Exercise server AI on the packaged JAR, with one owner, maid and Xvfb connection."""

import argparse
from contextlib import redirect_stdout
import hashlib
import math
import re
import sys

from smoke import (BACKPACK, HAND, MAID, TestClients, client_session, entity_data, entity_data_for,
                   inventory_count, prepare_server, require, server, verify)

TASK = '"fabric:attachments"."touhou_little_maid:task".task_id'
FAVOR = '"fabric:attachments"."touhou_little_maid:stats".favorability'
HIVE = '10 80 8'
FULL = 'beehive[honey_level=5]'
EMPTY = 'beehive[honey_level=0]'
TARGET = '@e[type=minecraft:husk,tag=subject,limit=1]'
STONE = '{count:64,id:"minecraft:stone"}'


def report(message):
    print(message)
    print(message, file=sys.__stdout__, flush=True)


def tick(game, ticks=400):
    game.command(f'tick sprint {ticks}', 'Sprint completed')


def match(game, condition):
    return game.command('execute if ' + condition, 'Test passed|Test failed')[0] == 'Test passed'


def block(game, pos, state):
    require(match(game, f'block {pos} minecraft:{state}'), f'Expected {state} at {pos}')


def place(game, pos, state):
    game.command(f'setblock {pos} {state}', 'Changed the block|Could not set the block')
    require(match(game, f'block {pos} {state}'), f'Fixture failed to place {state} at {pos}')


def merge(game, fields):
    game.command(f'data merge entity {MAID} {{{fields}}}', 'Modified entity data|Nothing changed')


def equip(game, main, off='air'):
    for hand, stack in [('mainhand', main), ('offhand', off)]:
        result = game.command(f'item replace entity {MAID} weapon.{hand} with {stack}',
                              'Replaced a slot|No targets accepted item|Incorrect argument|Invalid item')
        require(result[0] == 'Replaced a slot', f'Could not equip {stack}: {result[0]}')


def pack(game, *stacks):
    # Even a small pack has a 36-slot save representation; only the first twelve are accessible.
    require(len(stacks) <= 12, 'Too many active slots')
    slots = ','.join([*stacks, *(['{}'] * (36 - len(stacks)))])
    merge(game, 'MaidInventory:{stacks:[' + slots + ']}')


def stock(game):
    hands = game.command(f'data get entity {MAID} equipment',
                         r'has the following entity data: (.*)|Found no elements matching .*')[1] or '{}'
    bag = entity_data(game, 'MaidInventory.stacks')
    return hands, bag


def count(items, name):
    return sum(int(n) for n in re.findall(r'count: (\d+), id: "minecraft:' + re.escape(name) + '"', items))


def check_items(game, **expected):
    hands, bag = stock(game)
    whole = game.command(f'data get entity {MAID}', 'has the following entity data: (.*)')[1]
    for name, amount in expected.items():
        actual = count(hands, name) + count(bag, name)
        require(actual == amount and count(whole, name) == amount, f'{name}: expected {amount}, got {hands}, {bag}')
    return hands


def damage(game, item, value):
    hand = entity_data(game, 'equipment.mainhand')
    name = item if ':' in item else 'minecraft:' + item
    require(f'id: "{name}"' in hand and re.search(rf'"minecraft:damage": {value}\b', hand), hand)


def reset_pos(game, pos='9.1 80 8.5', meal=2400):
    game.command(f'tp {MAID} {pos} 0 0', 'Teleported')
    merge(game, f'NoAI:0b,Motion:[0d,0d,0d],FavorabilityManagerCounter:{{WorkMeal:{meal}}}')


def enable_test_rewards(work):
    config = work / 'server/config'
    config.mkdir(exist_ok=True)
    (config / 'touhoulittlemaid-liequan-server.toml').write_text(
        '[ActivityRewards]\nMaidActivityIntervalSeconds = 3600\nMaidActivityPowerChance = 0\nMaidActivityFavorChance = 100\n')


def favorability(game, maid=MAID):
    # The default stats attachment is lazy on a newly spawned maid.
    return int(entity_data_for(game, maid, FAVOR)) if match(game, f'data entity {maid} {FAVOR}') else 0


def check_rewards(game, before, expected):
    actual = favorability(game) - before
    require(actual == expected, f'Expected +{expected} favorability, got +{actual}')


def honey(game):
    place(game, HIVE, FULL)
    equip(game, 'glass_bottle')
    reset_pos(game)
    tick(game)
    block(game, HIVE, EMPTY)
    check_items(game, honey_bottle=1, glass_bottle=0)
    reset_pos(game, meal=0)
    tick(game)
    block(game, HIVE, EMPTY)
    # A collector must reserve her own product even when the work meal is due.
    check_items(game, honey_bottle=1, glass_bottle=0)
    game.command(f'item replace entity {MAID} weapon.offhand with bread', 'Replaced a slot')
    reset_pos(game, meal=0)
    tick(game)
    check_items(game, honey_bottle=1, glass_bottle=0, bread=0)
    require(int(entity_data(game, 'FavorabilityManagerCounter.WorkMeal')) > 0, 'Meal cooldown did not restart')
    report('PASS: collector kept her honey, ate the other food and restarted the meal cooldown')

    equip(game, 'shears')
    for use in (1, 2):
        place(game, HIVE, FULL)
        reset_pos(game)
        tick(game)
        block(game, HIVE, EMPTY)
        check_items(game, honeycomb=3 * use, glass_bottle=0, honey_bottle=0)
        damage(game, 'shears', use)
    report('PASS: honeycomb 0 -> 3 -> 6; two charges of shears, both hives reset')

    place(game, HIVE, FULL)
    pack(game, *([STONE] * 12))
    for main, off, combs in [('shears', 'honeycomb 62', 62), ('shears', 'honeycomb 64', 64),
                             ('glass_bottle 2', 'stone 64', 0)]:
        equip(game, main, off)
        reset_pos(game)
        before = stock(game)
        tick(game)
        block(game, HIVE, FULL)
        require(stock(game) == before, 'Capacity failure changed hands or pack')
        check_items(game, honeycomb=combs, honey_bottle=0, stone=768 if combs else 832)
    # Consuming the last input makes its own hand available for the filled bottle.
    equip(game, 'glass_bottle', 'stone 64')
    reset_pos(game)
    tick(game)
    block(game, HIVE, EMPTY)
    check_items(game, glass_bottle=0, honey_bottle=1, stone=832)
    require(entity_data(game, 'equipment.mainhand.id') == '"minecraft:honey_bottle"', 'Last bottle not replaced')
    place(game, HIVE, FULL)
    # Positive control at exactly three remaining spaces, with no empty slots.
    equip(game, 'shears', 'honeycomb 61')
    reset_pos(game)
    tick(game)
    block(game, HIVE, EMPTY)
    check_items(game, honeycomb=64, stone=768)
    damage(game, 'shears', 1)
    report('PASS: stacked bottles and insufficient comb space rolled back, last bottle filled, exact fit 61 -> 64')


def animal(game, kind, pos='9.1 80 8.5'):
    game.command(f'summon {kind} 10.5 80 8.5 {{Tags:["subject"],NoAI:1b,PersistenceRequired:1b}}', 'Summoned new')
    reset_pos(game, pos)


def milk(game):
    # Test capacity, not random wandering between the three inventory snapshots.
    game.command('fill 8 79 7 11 82 9 glass hollow', 'Successfully filled')
    pen = '9.5 80 8.5'
    animal(game, 'cow', pen)
    pack(game, *([STONE] * 12))
    equip(game, 'bucket 2', 'stone 64')
    before = stock(game)
    tick(game)
    require(stock(game) == before, 'Full pack lost buckets')
    pack(game, *([STONE] * 11))
    reset_pos(game, pen)
    # Observe the intermediate action before a second fill can replace the last empty bucket.
    for _ in range(40):
        tick(game, 10)
        if match(game, f'data entity {MAID} MaidInventory.stacks[{{id:"minecraft:milk_bucket"}}]'):
            break
    check_items(game, bucket=1, milk_bucket=1, stone=768)
    require(entity_data(game, 'MaidInventory.stacks[11].id') == '"minecraft:milk_bucket"', 'First bucket misplaced')
    tick(game)
    check_items(game, bucket=0, milk_bucket=2, stone=768)
    require(entity_data(game, 'equipment.mainhand.id') == '"minecraft:milk_bucket"', 'Last bucket not replaced')
    pack(game)
    equip(game, 'bucket')
    reset_pos(game, pen)
    tick(game)
    check_items(game, bucket=0, milk_bucket=1)
    report('PASS: milk, no free space / one free slot and two buckets / last bucket')

    # Outside the honey job, the same work meal should actually consume the bottle.
    equip(game, 'honey_bottle')
    reset_pos(game, pen, meal=0)
    tick(game)
    check_items(game, honey_bottle=0, glass_bottle=1)
    require(int(entity_data(game, 'FavorabilityManagerCounter.WorkMeal')) > 0, 'Honey meal did not restart cooldown')
    report('PASS: a non-collector drank one honey bottle as a work meal and retained the empty bottle')


def shears(game):
    animal(game, 'sheep')
    merge_sheep = 'data merge entity @e[type=sheep,tag=subject,limit=1] {Color:0b}'
    game.command(merge_sheep, 'Modified entity data|Nothing changed')
    equip(game, 'shears')
    tick(game)
    damage(game, 'shears', 1)
    wool = count(' '.join(stock(game)), 'white_wool') + inventory_count(game, 'minecraft:white_wool')
    require(1 <= wool <= 3, f'Unexpected wool count: {wool}')
    report(f'PASS: shearing produced {wool} wool and used one durability')


def feed_animal(game):
    animal(game, 'cow')
    equip(game, 'wheat 3')
    tick(game, 200)
    check_items(game, wheat=2)
    require(int(entity_data_for(game, '@e[type=cow,tag=subject,limit=1]', 'InLove')) > 0, 'Cow not in love')
    report('PASS: one adult cow fed, wheat 3 -> 2')


def feed(game):
    favor = favorability(game)
    game.command('effect give TlmTest hunger 3 200 true', 'Applied effect')
    tick(game, 100)
    before = int(entity_data_for(game, 'TlmTest', 'foodLevel'))
    require(before < 20, 'Hunger fixture did not reduce food level')
    # Same food ID and hunger in all three cases. FOOD alone is not enough on 26.2.
    harmful = 'bread[consumable={on_consume_effects:[{type:"minecraft:apply_effects",' \
              'effects:[{id:"minecraft:weakness",duration:400}]}]}]'
    for stack in ('bread[!consumable]', harmful):
        equip(game, stack)
        reset_pos(game, '8.5 80 9.2')
        tick(game, 80)
        require(entity_data(game, 'equipment.mainhand.id') == '"minecraft:bread"'
                and int(entity_data_for(game, 'TlmTest', 'foodLevel')) == before
                and not match(game, 'data entity TlmTest active_effects[{id:"minecraft:weakness"}]'),
                f'Owner was fed a non-consumable or harmful stack: {stack}')
        check_rewards(game, favor, 0)
    equip(game, 'bread')
    reset_pos(game, '8.5 80 9.2')
    tick(game, 140)
    after = int(entity_data_for(game, 'TlmTest', 'foodLevel'))
    require(after == min(before + 5, 20), f'Owner food: {before} -> {after}')
    check_items(game, bread=0)
    report(f'PASS: rejected missing consumable and harmful effect; owner ate one plain bread, food level {before} -> {after}')


def check_drink_drops(game, drink_item, container):
    # Chickens on the terrain below the test platform can lay eggs during a tick sprint.
    for item in (drink_item, container):
        selector = f'@e[type=item,nbt={{Item:{{id:"minecraft:{item}"}}}}]'
        require(not match(game, 'entity ' + selector), f'Unexpected dropped {item} after feeding')


def selective_milk(game):
    favor = favorability(game)
    # Forge used isCurativeItem. In 26.2, the actual stack's remove_effects decides what milk can cure.
    game.command('effect give TlmTest saturation 1 10 true', 'Applied effect')
    tick(game, 30)
    require(entity_data_for(game, 'TlmTest', 'foodLevel') == '20', 'Owner should be full')
    for effect in ('weakness', 'speed'):
        game.command(f'effect give TlmTest {effect} 30 0 true', 'Applied effect')
    weakness = 'data entity TlmTest active_effects[{id:"minecraft:weakness"}]'
    speed = 'data entity TlmTest active_effects[{id:"minecraft:speed"}]'
    require(match(game, weakness) and match(game, speed), 'Missing selective milk controls')
    for target in ('poison', 'weakness'):
        equip(game, 'milk_bucket[consumable={on_consume_effects:[{type:"minecraft:remove_effects",'
                    'effects:["minecraft:' + target + '"]}]}]')
        reset_pos(game, '8.5 80 9.2')
        tick(game, 100)
        should_cure = target == 'weakness'
        require(match(game, weakness) != should_cure and match(game, speed), f'Wrong effect after {target} milk')
        check_rewards(game, favor, int(should_cure))
        expected = 'bucket' if should_cure else 'milk_bucket'
        require(entity_data(game, 'equipment.mainhand.id') == f'"minecraft:{expected}"', 'Wrong milk remainder')
        check_items(game, milk_bucket=int(not should_cure), bucket=int(should_cure))
        require(inventory_count(game, 'minecraft:bucket') == 0, 'Duplicated bucket in player inventory')
        check_drink_drops(game, 'milk_bucket', 'bucket')
    check_items(game, milk_bucket=0, bucket=1)
    game.command('effect clear TlmTest minecraft:speed', 'Removed effect')
    report('PASS: poison-only milk untouched; weakness-only milk cured weakness, retained speed and one bucket')


def drink(game, drink_item, ailment, container, amount, in_bag=False):
    favor = favorability(game)
    game.command('effect give TlmTest saturation 1 10 true', 'Applied effect')
    tick(game, 30)
    require(entity_data_for(game, 'TlmTest', 'foodLevel') == '20', 'Owner should be full')
    if in_bag:
        pack(game, STONE, f'{{count:{amount},id:"minecraft:{drink_item}"}}', *([STONE] * 10))
    else:
        equip(game, f'{drink_item} {amount}')
    reset_pos(game, '8.5 80 9.2')
    tick(game, 80)
    check_items(game, **{drink_item: amount, container: 0})
    check_rewards(game, favor, 0)
    game.command(f'effect give TlmTest {ailment} 30 0 true', 'Applied effect')
    effect = 'data entity TlmTest active_effects[{id:"minecraft:' + ailment + '"}]'
    require(match(game, effect), 'Missing initial effect: ' + ailment)
    reset_pos(game, '8.5 80 9.2')
    tick(game, 120)
    require(not match(game, effect), 'Effect not cured: ' + ailment)
    player = inventory_count(game, 'minecraft:' + container)
    require(player == 0, f'{ailment} cured; duplicate owner {container} count: {player}')
    # WorkGrip returns a single hand-held drink's container to the same hand. A remaining
    # stack takes precedence in that hand, so its empty bottle goes into the first free slot.
    check_items(game, **{drink_item: amount - 1, container: 1})
    slot = 'equipment.mainhand'
    if in_bag or amount > 1:
        slot = 'MaidInventory.stacks[1]' if in_bag else 'MaidInventory.stacks[0]'
    require(entity_data(game, slot + '.id') == f'"minecraft:{container}"', 'Feed remainder misplaced')
    check_drink_drops(game, drink_item, container)
    if amount > 1:
        require(entity_data(game, 'equipment.mainhand.id') == f'"minecraft:{drink_item}"', 'Remaining drink moved')
    if in_bag:
        check_items(game, stone=11 * 64)
    report(f'PASS: {ailment} cured with one {drink_item}, one {container} retained (owner={player})')


def extinguishing(game):
    place(game, '10 79 9', 'netherrack')
    place(game, '10 80 9', 'fire')
    game.command('summon wolf 10.5 80 8.5 {Tags:["subject"],NoAI:1b,Fire:400s}', 'Summoned new')
    wolf = '@e[type=wolf,tag=subject,limit=1]'
    require(entity_data_for(game, wolf, 'Fire') == '400s', 'Wolf was not on fire')
    equip(game, 'touhou_little_maid:extinguisher')
    reset_pos(game)
    tick(game, 40)
    block(game, '10 80 9', 'air')
    require(match(game, 'entity @e[type=touhou_little_maid:extinguishing_agent]'), 'No extinguishing agent')
    require(match(game, 'entity ' + wolf), 'Wolf did not survive')
    require(not match(game, 'data entity ' + wolf + ' Fire') or int(entity_data_for(game, wolf, 'Fire').rstrip('s')) <= 0,
            'Wolf still on fire')
    damage(game, 'touhou_little_maid:extinguisher', 1)
    report('PASS: extinguishing agent cleared wolf and persistent block fire')


def sitting(game, kind):
    # Ask the server for the live vehicle relation, not a serialized passenger snapshot.
    game.send('tag @e[tag=mount] remove mount')
    game.send(f'execute as {MAID} on vehicle run tag @s add mount')
    return match(game, f'entity @e[type=touhou_little_maid:{kind},tag=mount]')


def fishing(game):
    game.command('fill 9 76 3 16 78 13 stone', 'Successfully filled')
    game.command('fill 10 77 4 15 79 12 water', 'Successfully filled')
    game.command('summon touhou_little_maid:chair 9.5 80 8.5 {Tags:["subject"]}', 'Summoned new')
    game.command('tp TlmTest 6.5 80 11.5 180 20', 'Teleported')
    entity_data(game, 'Health')
    merge(game, 'Health:100f')
    nearby = '@e[type=item,x=9.5,y=80,z=8.5,distance=..12,limit=1]'
    require(not match(game, 'entity ' + nearby), 'Fishing area already contains drops')
    equip(game, 'fishing_rod')
    reset_pos(game, '8.5 80 8.5')
    chair = '@e[type=touhou_little_maid:chair,tag=subject,limit=1]'
    for _ in range(15):
        tick(game, 20)
        if sitting(game, 'chair'):
            break
    else:
        raise ValueError('No chair ride; maid=' + entity_data(game, 'Pos') + ' chair=' + entity_data_for(game, chair, 'Pos'))
    require(match(game, 'entity @e[type=touhou_little_maid:chair,tag=subject,tag=mount]'), 'Wrong chair')
    cast = False
    for _ in range(10):
        cast |= match(game, 'entity @e[type=touhou_little_maid:fishing_hook]')
        tick(game, 100)
        if '"minecraft:damage"' in entity_data(game, 'equipment.mainhand'):
            break
    require(cast, 'No bobber observed; still seated=' + str(sitting(game, 'chair')))
    damage(game, 'fishing_rod', 1)
    entity_data(game, 'Health')
    entity_data_for(game, 'TlmTest', 'Inventory')
    tick(game, 30)
    hands, bag = stock(game)
    if 'offhand:' in hands or 'id: ' in bag:
        loot = bag if 'id: ' in bag else entity_data(game, 'equipment.offhand')
    else:
        require(match(game, 'entity ' + nearby), 'No fishing loot')
        loot = entity_data_for(game, nearby, 'Item')
    require(sitting(game, 'chair'), 'Lost chair while fishing')
    report(f'PASS: chair, cast, retrieve, rod durability and loot: {loot[:100]}')


def board_games(game, client, play_rewards):
    favor = favorability(game)
    game.command(f'tp {MAID} 10.3 80 8.5', 'Teleported')
    game.command('tick unfreeze', 'The game is running normally')
    game.command(HAND + 'touhou_little_maid:gomoku', 'Replaced a slot')
    client.send('PLACE_BOARD')
    client.expect('TLM_TEST gomoku 0', 12)
    game.command('tick freeze', 'The game is frozen')
    require(match(game, 'block 8 80 8 touhou_little_maid:gomoku[part=center]'), 'Missing board center')
    reset_pos(game, '10.1 80 8.5')
    board = 'data get block 8 80 8 '
    read = r'has the following block data: (.*)'
    for _ in range(15):
        tick(game, 20)
        if sitting(game, 'sit'):
            break
    else:
        raise ValueError('No board ride; maid=' + entity_data(game, 'Pos') + ' seat=' + game.command(board + 'SitId', read)[1])
    seat = '@e[type=touhou_little_maid:sit,tag=mount,limit=1]'
    require(game.command(board + 'SitId', read)[1] == entity_data_for(game, seat, 'UUID'), 'Wrong seat UUID')
    tick(game, 100)
    require(sitting(game, 'sit'), 'Maid left board before player move')
    # The original two-point seat bonus is independent of playing a move.
    check_rewards(game, favor, 2)
    game.command('tick unfreeze', 'The game is running normally')
    client.send('PLAY_BOARD')
    client.expect('TLM_TEST gomoku 2', 20)
    game.command('tick freeze', 'The game is frozen')
    require(game.command(board + 'ChessCounter', read)[1] == '2' and game.command(board + 'PlayerTurn', read)[1] == '1b',
            'Expected player turn after AI reply')
    # SNBT on the console abbreviates the complete byte array; query the cells directly.
    x, y, color = (int(game.command(board + 'LatestChessPoint.' + field, read)[1]) for field in ('x', 'y', 'type'))
    require(0 <= x < 15 and 0 <= y < 15 and color == 2, f'Invalid AI reply: {x},{y},{color}')
    require(game.command(board + 'ChessData[112]', read)[1] == '1b' and
            game.command(board + f'ChessData[{15 * x + y}]', read)[1] == '2b', 'Expected one stone each')
    check_rewards(game, favor, 2 + int(play_rewards))
    report('PASS: Gomoku placed from hand, maid seated, owner played black, AI replied white, turn returned')


def idle(game, client):
    game.send('fillbiome 0 76 0 15 87 15 snowy_plains')
    require(match(game, 'biome 8 80 8 snowy_plains'), 'Missing snowy biome')
    game.command('fill 0 80 0 15 80 15 snow', 'Successfully filled')
    reset_pos(game, '8.5 80 5.5')
    tick(game, 220)
    client.expect('TLM_TEST snowball spawned', 8)
    report('PASS: idle snowball fight replicated to the owner')


def torch(game):
    favor = favorability(game)
    game.command('fill -2 85 -2 18 85 18 stone', 'Successfully filled')
    pack(game, '{count:4,id:"minecraft:torch"}')
    reset_pos(game)
    tick(game, 600)
    left = count(' '.join(stock(game)), 'torch')
    removed = game.command('fill -2 80 -2 18 80 18 air replace torch',
                           r'Successfully filled (\d+) block|No blocks were filled')[1]
    require(removed and int(removed) + left == 4, f'Placed {removed}, left {left} torches')
    check_rewards(game, favor, 1)
    report(f'PASS: placed {removed} torches, {left} remaining')


def crops(game, task):
    pos = '10 80 8'
    if task == 'farm':
        place(game, '10 79 8', 'farmland[moisture=7]')
        place(game, pos, 'wheat[age=7]')
        reset_pos(game)
        tick(game)
        block(game, pos, 'wheat[age=0]')
        check_items(game, wheat=1)
    elif task == 'sugar_cane':
        place(game, '11 78 8', 'stone')
        place(game, '11 79 8', 'water')
        place(game, '10 79 8', 'dirt')
        equip(game, 'sugar_cane 2')
        reset_pos(game)
        tick(game)
        block(game, pos, 'sugar_cane')
        check_items(game, sugar_cane=1)
        place(game, '10 81 8', 'sugar_cane')
        reset_pos(game)
        tick(game)
        block(game, pos, 'sugar_cane')
        block(game, '10 81 8', 'air')
        check_items(game, sugar_cane=2)
    elif task == 'melon':
        place(game, '11 79 8', 'farmland[moisture=7]')
        place(game, pos, 'melon')
        place(game, '11 80 8', 'attached_melon_stem[facing=west]')
        place(game, '10 80 10', 'melon')
        reset_pos(game)
        tick(game)
        block(game, pos, 'air')
        block(game, '10 80 10', 'melon')
        require(count(' '.join(stock(game)), 'melon_slice') >= 3, 'Missing melon slices')
    elif task == 'cocoa':
        place(game, pos, 'jungle_log')
        equip(game, 'cocoa_beans 4')
        reset_pos(game)
        tick(game)
        for face in ('10 80 7', '10 80 9', '9 80 8', '11 80 8'):
            block(game, face, 'cocoa[age=0]')
        check_items(game, cocoa_beans=0)
        place(game, '9 80 8', 'cocoa[age=2,facing=east]')
        reset_pos(game, '8.4 80 8.5')
        tick(game)
        block(game, '9 80 8', 'cocoa[age=0]')
        check_items(game, cocoa_beans=2)
    elif task == 'grass':
        place(game, '10 79 8', 'grass_block')
        place(game, pos, 'short_grass')
        place(game, '10 79 9', 'grass_block')
        place(game, '10 80 9', 'poppy')
        reset_pos(game)
        tick(game)
        block(game, pos, 'air')
        block(game, '10 80 9', 'air')
        check_items(game, poppy=1)
    elif task == 'snow':
        place(game, pos, 'snow[layers=2]')
        equip(game, 'iron_shovel')
        reset_pos(game)
        tick(game)
        block(game, pos, 'air')
        damage(game, 'iron_shovel', 1)
    report('PASS: crop world and inventory effects: ' + task)


def enchanted_gohei(game, case):
    # Compare shots from the same distance. Normal combat() still exercises strafing.
    speed = f'attribute {MAID} minecraft:movement_speed modifier'
    game.command(speed + ' add tlm_test:fixed_shooter -1 add_multiplied_total', 'Added modifier')
    try:
        check_first_volley(game, case)
    finally:
        game.command(speed + ' remove tlm_test:fixed_shooter', 'Removed modifier')


def check_first_volley(game, case):
    def vector(selector, field):
        raw = entity_data_for(game, selector, field)
        return tuple(float(value.rstrip('d')) for value in raw.strip('[]').split(', '))

    # Keep the two enderman shots identical except for Ender's Ender. Slowness confirms
    # an actual hit even if projectile immunity discards the damage.
    fan = case == 'danmaku_speedy'
    ender = case == 'danmaku_ender'
    item = 'touhou_little_maid:' + ('hakurei_gohei' if fan else 'sanae_gohei')
    enchants = '"touhou_little_maid:impeding":2'
    if ender:
        enchants += ',"touhou_little_maid:enders_ender":1'
    if fan:
        enchants += ',"touhou_little_maid:speedy":2,"minecraft:multishot":1'
    equip(game, item + '[minecraft:enchantments={' + enchants + '}]')
    game.command('tp TlmTest 12.5 80 8.5', 'Teleported')
    mob = 'husk' if fan else 'enderman'
    target = f'@e[type={mob},tag=subject,limit=1]'
    game.command(f'summon {mob} 8.5 80 15.5 {{Tags:["subject"],NoAI:1b,PersistenceRequired:1b}}', 'Summoned new')
    initial = float(entity_data_for(game, target, 'Health').rstrip('f'))
    require(initial == (20 if fan else 40), f'Incorrect {mob} starting health: {initial}')
    reset_pos(game, '8.5 80 8.5')
    for _ in range(120):
        tick(game, 1)
        shot = game.command('execute if entity @e[type=touhou_little_maid:danmaku]',
                            r'Test passed\. Count: (\d+)|Test failed')
        if shot[1]:
            break
    require(shot[1] == ('3' if fan else '1'), f'Unexpected first volley: {shot[0]}')
    shooter_pos = vector(MAID, 'Pos')
    target_pos = vector(target, 'Pos')
    # Speed zero does not prevent tiny displacements. Keep the origin within one projectile radius.
    require(math.dist(shooter_pos, (8.5, 80, 8.5)) <= 0.125 and target_pos == (8.5, 80, 15.5),
            f'Unexpected launch positions: {shooter_pos} -> {target_pos}')
    projectile = '@e[type=touhou_little_maid:danmaku,limit=1]'
    print('First projectile:', vector(projectile, 'Pos'))
    motion = vector(projectile, 'Motion')
    speed = math.hypot(*motion)
    require(abs(speed - (1.8 if fan else 0.6)) < 0.08, f'Unexpected launch speed {speed}: {motion}')
    damage(game, item, 1)
    merge(game, 'NoAI:1b')
    tick(game, 25)
    hp = float(entity_data_for(game, target, 'Health').rstrip('f'))
    print('After flight:', entity_data_for(game, target, 'Pos'))
    effect = 'active_effects[{id:"minecraft:slowness"}]'
    amplifier = entity_data_for(game, target, effect + '.amplifier')
    duration = int(entity_data_for(game, target, effect + '.duration'))
    require(amplifier.rstrip('b') == '2' and 775 <= duration <= 800, f'Unexpected slowness: {amplifier}, {duration}')
    require(hp < initial if fan or ender else hp == initial, f'Unexpected {mob} health {initial} -> {hp}')
    damage(game, item, 1)
    report(f'PASS: {case} x{shot[1]} speed={speed:.3f} wear=1 {mob} hp {initial}->{hp} '
           f'slowness amplifier={amplifier}, remaining={duration}')


def melee_hit(game, weapon, wear):
    # A 1 HP target dies on the first successful hit, independent of attack speed.
    equip(game, weapon)
    if wear is None:
        damage(game, 'iron_sword', 249)
    kills = int(entity_data(game, 'KillRecord.TotalCount'))
    reset_pos(game, '8.5 80 8.5')
    game.command('summon husk 8.5 80 10 {Tags:["subject"],Health:1f,NoAI:1b,PersistenceRequired:1b}', 'Summoned new')
    require(entity_data_for(game, TARGET, 'Health') == '1.0f', 'Expected a one-hit target')
    tick(game, 120)
    require(not match(game, 'entity ' + TARGET) and int(entity_data(game, 'KillRecord.TotalCount')) == kills + 1,
            f'Expected one kill with {weapon}')
    if wear is None:
        require('minecraft:iron_sword' not in ' '.join(stock(game)), 'Spent sword remained in equipment or backpack')
    else:
        damage(game, weapon, wear)
    report(f'PASS: one melee kill with {weapon}, damage={wear if wear is not None else "broken"}')


def combat(game, task, case):
    weapon = {'attack': 'iron_sword', 'ranged_attack': 'bow', 'crossbow_attack': 'crossbow',
              'danmaku_attack': 'touhou_little_maid:hakurei_gohei', 'trident_attack': 'trident'}[task]
    rockets = case == 'fireworks'
    preloaded = case == 'crossbow_loaded'
    arrows = 16 if case in ('ranged_attack', 'crossbow_attack') else 1 if case == 'crossbow_last' else 0
    if arrows:
        pack(game, f'{{count:{arrows},id:"minecraft:arrow"}}')
    rocket = 'firework_rocket[fireworks={flight_duration:1,explosions:[{shape:"small_ball",colors:[I;16711680]}]}] 4'
    equip(game, 'crossbow[charged_projectiles=[{id:"minecraft:arrow"}]]' if preloaded else weapon,
          rocket if rockets else 'air')
    if rockets:
        require('small_ball' in entity_data(game, 'equipment.offhand') and entity_data(game, 'equipment.offhand.count') == '4',
                'Expected four explosive rockets')
    elif preloaded:
        require('minecraft:arrow' in entity_data(game, 'equipment.mainhand'), 'Crossbow not preloaded')
    elif arrows:
        check_items(game, arrow=arrows)
    reset_pos(game, '8.5 80 8.5')
    if rockets:
        # The fixture checks the target explosion and ammo accounting, not splash
        # damage to the owner; keep the shared maid alive for the next case.
        merge(game, 'Invulnerable:1b')
    game.command('fill -2 79 19 18 79 30 stone', 'Successfully filled|No blocks were filled')
    z = 10 if task == 'attack' else 15.5
    game.command('summon husk 8.5 80 ' + str(z) + ' {Tags:["subject"],NoAI:1b,PersistenceRequired:1b}', 'Summoned new')
    require(entity_data_for(game, TARGET, 'Health') == '20.0f', 'Wrong initial target health')
    trident = False
    for _ in range(10 if weapon == 'crossbow' else 8):
        tick(game, 40)
        if weapon == 'crossbow':
            equipment = entity_data(game, 'equipment.mainhand')
            if rockets:
                wear = re.search(r'"minecraft:damage": (\d+)', equipment)
                fired = int(wear[1]) // 3 if wear else 0
                loaded = int('minecraft:firework_rocket' in equipment)
                spare = int(entity_data(game, 'equipment.offhand.count')) if match(game, f'data entity {MAID} equipment.offhand') else 0
                print(f'Rocket balance: {fired=} {loaded=} {spare=}')
                require(fired + loaded + spare == 4, f'Rocket mismatch: {fired=} {loaded=} {spare=}')
        if weapon == 'trident' and not trident:
            trident = match(game, 'entity @e[type=trident,nbt={pickup:2b}]')
        hp = game.command(f'data get entity {TARGET} Health', 'has the following entity data: (.*)|No entity was found')[1]
        if hp is None:
            break
    if case == 'crossbow_empty':
        require(hp == '20.0f' and 'minecraft:damage' not in equipment, 'Empty crossbow fired')
        report('PASS: unloaded crossbow with no spare ammunition did not fire')
        return
    require(hp is None or float(hp.rstrip('f')) < 20, f'No target damage with {weapon}: {stock(game)}')
    if weapon == 'trident':
        require(trident, 'No creative-only trident observed')
    ammo = 'none'
    if rockets:
        require('minecraft:firework_rocket' not in ' '.join(stock(game)), 'Unspent or loaded rocket left')
        damage(game, 'crossbow', 12)
        ammo = '4 -> 0'
    elif preloaded or arrows == 1:
        require('minecraft:arrow' not in ' '.join(stock(game)), 'Last arrow not fired')
        damage(game, 'crossbow', 1)
        ammo = '1 preloaded -> 0' if preloaded else '1 -> 0'
    elif arrows:
        remaining = count(' '.join(stock(game)), 'arrow')
        require(remaining < 16, 'Ammunition not consumed')
        ammo = f'16 -> {remaining}'
    if rockets:
        merge(game, 'Invulnerable:0b')
    report(f'PASS: {weapon} explosive={rockets}, hp 20 -> {hp or "dead"}, ammo {ammo}, creative trident={trident}')


CROPS = ('farm', 'sugar_cane', 'melon', 'cocoa', 'grass', 'snow')
MELEE_HITS = {'melee_axe': ('iron_axe', 2), 'melee_gohei': ('touhou_little_maid:hakurei_gohei', 2),
              'melee_break': ('iron_sword[damage=249]', None)}
CROSSBOW = ('crossbow_attack', 'fireworks', 'crossbow_last', 'crossbow_loaded', 'crossbow_empty')
ENCHANTED_GOHEI = ('danmaku_impeding', 'danmaku_ender', 'danmaku_speedy')
RANGED = ('ranged_attack', *CROSSBOW, 'danmaku_attack', *ENCHANTED_GOHEI, 'trident_attack')
WORK = {'honey': honey, 'milk': milk, 'shears': shears, 'torch': torch, 'feed_animal': feed_animal,
        'feed': feed, 'extinguishing': extinguishing, 'fishing': fishing}
DRINKS = {'feed_milk': ('milk_bucket', 'weakness', 'bucket', 1), 'feed_honey': ('honey_bottle', 'poison', 'glass_bottle', 1),
          'feed_stack': ('honey_bottle', 'poison', 'glass_bottle', 2),
          'feed_pack': ('milk_bucket', 'weakness', 'bucket', 1, True)}
CASES = (*WORK, *DRINKS, 'feed_selective', 'attack', *MELEE_HITS, *RANGED, *CROPS, 'board_games', 'idle')


def select(game, client, task):
    # Reset only the disposable fixture. Task selection itself must go through the owner packet.
    # Keep scenarios independent: fireworks can injure the maid, and the self-heal task
    # is allowed to consume food from a later farming fixture in a shared session.
    merge(game, 'NoAI:1b,Health:20f,Fire:0s,Invulnerable:0b')
    game.command(f'tp {MAID} 8.5 80 8.5 0 0', 'Teleported')
    game.command('tp TlmTest 8.5 80 10.5 180 20', 'Teleported')
    game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')
    for selector in ('tag=subject', 'type=item', 'type=arrow', 'type=trident', 'type=firework_rocket',
                     'type=touhou_little_maid:danmaku'):
        game.command(f'kill @e[{selector}]', 'Killed|No entity was found')
    game.command('fill -2 80 -2 18 85 18 air', 'Successfully filled|No blocks were filled')
    game.command('fill -2 79 -2 18 79 18 stone', 'Successfully filled|No blocks were filled')
    game.command('clear TlmTest', 'Removed|No items were found')
    equip(game, 'air')
    pack(game)
    if entity_data(game, TASK) != f'"touhou_little_maid:{task}"':
        game.command('tick unfreeze', 'The game is running normally')
        client.send('TASK ' + task)
        client.expect('TLM_TEST synced ' + task + '$', 20)
        game.command('tick freeze', 'The game is frozen')
    require(entity_data(game, TASK) == f'"touhou_little_maid:{task}"', 'Client/server task mismatch')


def exercise(game, client, cases, *, play_rewards=True):
    game.command(HAND + 'minecraft:cake', 'Replaced a slot')
    tick(game, 40)
    client.expect('TLM_TEST tamed')
    game.command(HAND + 'touhou_little_maid:maid_backpack_small', 'Replaced a slot')
    client.expect('TLM_TEST synced honey')
    game.command('tick freeze', 'The game is frozen')
    uid = entity_data(game, 'UUID')
    owner = entity_data_for(game, 'TlmTest', 'UUID')
    require(entity_data(game, 'Owner') == owner and entity_data(game, BACKPACK) == '"touhou_little_maid:small_backpack"',
            'Missing initial owner or backpack')
    failures = []
    for case in cases:
        report('CASE: ' + case)
        task = 'crossbow_attack' if case in CROSSBOW else 'feed' if case in DRINKS or case == 'feed_selective' else case
        if case in ENCHANTED_GOHEI:
            task = 'danmaku_attack'
        elif case in MELEE_HITS:
            task = 'attack'
        select(game, client, task)
        # Each case starts a fresh observation window on the same fixture. Never reset between its actions.
        if play_rewards:
            merge(game, 'FavorabilityManagerCounter:{ActivityReward:0}')
        favor = favorability(game)
        try:
            if case in WORK:
                WORK[case](game)
            elif case == 'feed_selective':
                selective_milk(game)
            elif case in DRINKS:
                drink(game, *DRINKS[case])
            elif case == 'board_games':
                board_games(game, client, play_rewards)
            elif case == 'idle':
                idle(game, client)
            elif case in CROPS:
                crops(game, case)
            elif case in ENCHANTED_GOHEI:
                enchanted_gohei(game, case)
            elif case in MELEE_HITS:
                melee_hit(game, *MELEE_HITS[case])
            else:
                combat(game, task, case)
            if task == 'idle':
                check_rewards(game, favor, int(play_rewards))
            elif task in ('feed', 'feed_animal', 'extinguishing', 'attack', 'fishing', 'shears', 'farm', 'melon',
                          'snow', 'sugar_cane', 'grass', 'cocoa'):
                check_rewards(game, favor, 1)
            elif case in ENCHANTED_GOHEI or case in ('crossbow_last', 'crossbow_loaded', 'crossbow_empty'):
                check_rewards(game, favor, 0)
            print('REWARDS', case, favor, '->', favorability(game))
            require(entity_data(game, TASK) == f'"touhou_little_maid:{task}"', 'Task changed during test')
        except ValueError as error:
            failures.append(f'{case}: {error}')
            report('FAIL: ' + failures[-1])
        require(entity_data(game, 'UUID') == uid and entity_data(game, 'Owner') == owner, 'Maid or owner changed')
    require(not failures, '\n'.join(failures))


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('cases', nargs='*', help='default: ' + ', '.join(CASES))
    cases = parser.parse_args().cases or CASES
    require(all(case in CASES for case in cases), 'Unknown test case')
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    enable_test_rewards(work)
    with (work / 'checks.log').open('x', buffering=1) as output, redirect_stdout(output):
        print('SHA-256:', hashlib.sha256(artifact.read_bytes()).hexdigest())
        with TestClients() as clients, server(work, cp, 'server', port, clients=clients) as game:
            game.command('forceload add 0 0', 'to be force loaded')
            tick(game, 100)
            game.command('fill -2 79 -2 18 79 18 stone', 'Successfully filled')
            game.command('difficulty normal', 'difficulty has been set to Normal')
            game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')
            game.command('summon touhou_little_maid:maid 8.5 80 8.5 {Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b}',
                         'Summoned new')
            with client_session(work, artifact, port, game, 'WORK_HONEY') as client:
                exercise(game, client, cases)
        require(clients.sessions == len(clients.players) == 1, 'Expected one shared test connection')
    print(f'PASS: {len(cases)} cases with one maid and one owner connection; details: {work / "checks.log"}')


if __name__ == '__main__':
    run()
