"""Packaged 26.2 utility backpacks: server tick boundaries and live menu conservation."""

import argparse
import hashlib
import json
import re
import time

from menu_smoke import OWNER, actions, place, setup
from smoke import (BACKPACK, EXPERIENCE, MAID, TestClients, client_session, entity_data,
                   entity_data_for, inventory_count, prepare_server, require, server, verify)
from wireless_smoke import advance, counts, modify, stack

OVEN = '@e[type=touhou_little_maid:maid,tag=tlm_oven,limit=1]'
FURNACE = 'MaidBackpackState.furnace'
TANK = 'MaidBackpackState.tank'
BUCKET = 81_000
BOTTLE = 27_000


def no_drops(game):
    require(game.command('execute if entity @e[type=minecraft:item]', 'Test passed|Test failed')[0] == 'Test failed',
            'Unexpected item drop')


def check_slots(snbt, expected):
    # ContainerHelper saves the slot on the stack, not the index of an item in the sparse list.
    slots = {}
    for row in re.findall(r'\{([^{}]*)\}', snbt):
        index = re.search(r'Slot: (\d+)', row)
        if index:
            key = int(index[1])
            require(key not in slots and 'components:' not in row, 'Unexpected stack ' + row)
            slots[key] = (re.search(r'id: "minecraft:([a-z_]+)"', row)[1], int(re.search(r'count: (\d+)', row)[1]))
    require(slots == expected and len(slots) == snbt.count('id: "'), f'Expected {expected}, got {snbt}')


def oven(game, field):
    return entity_data_for(game, OVEN, field)


def step(game, ticks):
    # Sprint unfreezes the world before it starts counting. Only step has an exact frozen tick budget.
    def now():
        return int(game.command('time query gametime', r'The game time is (\d+) tick')[1])
    start = now()
    game.command(f'tick step {ticks}', f'Stepping {ticks} tick')
    deadline = time.monotonic() + 20
    current = start
    while current < start + ticks and time.monotonic() < deadline:
        time.sleep((start + ticks - current) / 100)  # sample at the requested 100 TPS, not every console tick
        current = now()
    require(current == start + ticks, f'Expected {ticks} world ticks, advanced by {current - start}')


def burn(game, ticks, slots, *, lit, progress, xp, duration=None):
    step(game, ticks)
    check_slots(oven(game, FURNACE + '.Items'), slots)
    actual = tuple(int(oven(game, FURNACE + '.' + field)) for field in ('lit_time', 'cooking_progress', 'lit_duration'))
    require(actual[:2] == (lit, progress) and (duration is None or duration == actual[2]), f'Wrong furnace timers {actual}')
    require(int(oven(game, EXPERIENCE)) == xp, 'Maid smelting XP changed')


def furnace_boundaries(game):
    # Stats are lazy on a fresh NoAI entity. Seed a nonzero sentinel so an accidental reset fails the check.
    game.command('summon touhou_little_maid:maid 2.5 80 2.5 {Tags:["tlm_oven"],NoAI:1b,PersistenceRequired:1b,Owner:'
                 + OWNER + ',"fabric:attachments":{"touhou_little_maid:stats":'
                 '{hunger:0,favorability:0,experience:11,struck_by_lightning:0b}}}', 'Summoned new')
    advance(game, 30)
    uid = oven(game, 'UUID')
    game.command('tick freeze', 'The game is frozen')
    game.command('tick rate 100', 'Set the target tick rate to 100')
    xp = int(oven(game, EXPERIENCE))
    require(xp == 11, 'Missing initial XP sentinel')
    raw = ('raw_gold', 2)
    lava = ('lava_bucket', 1)
    bucket = ('bucket', 1)

    def seed(slots, lit=0, duration=0, progress=0):
        items = [dict(stack(name, number), Slot=i) for i, (name, number) in slots.items()]
        state = dict(Items=items, lit_time=lit, lit_duration=duration, cooking_progress=progress, cooking_total_time=200)
        data = {'fabric:attachments': {'touhou_little_maid:backpack': {'type': 'touhou_little_maid:furnace_backpack'}},
                'MaidBackpackState': {'furnace': state}}
        game.command(f'data merge entity {OVEN} ' + json.dumps(data), 'Modified entity data')
        require(oven(game, BACKPACK) == '"touhou_little_maid:furnace_backpack"', 'Not a furnace')
        check_slots(oven(game, FURNACE + '.Items'), slots)

    for output in [('gold_ingot', 64), ('iron_ingot', 1)]:
        blocked = {0: raw, 1: lava, 2: output}
        seed(blocked, progress=123)
        burn(game, 10, blocked, lit=0, progress=0, xp=xp)
    seed({0: raw, 1: lava, 2: ('gold_ingot', 63)})
    burning = {0: raw, 1: bucket, 2: ('gold_ingot', 63)}
    burn(game, 1, burning, lit=20000, progress=1, xp=xp, duration=20000)
    full = {0: ('raw_gold', 1), 1: bucket, 2: ('gold_ingot', 64)}
    burn(game, 199, full, lit=19801, progress=0, xp=xp + 1)
    burn(game, 201, full, lit=19600, progress=0, xp=xp + 1)
    print('PASS: blocked outputs keep fuel; lava leaves a bucket; 63 -> 64, exactly one gold and one XP')
    seed({0: ('wet_sponge', 1), 1: lava})
    step(game, 200)
    check_slots(oven(game, FURNACE + '.Items'), {1: ('water_bucket', 1), 2: ('sponge', 1)})
    xp = int(oven(game, EXPERIENCE))
    print('PASS: the empty bucket from the lava collected exactly one wet sponge worth of water')
    seed({0: raw, 1: ('stick', 1)})
    burn(game, 100, {0: raw}, lit=1, progress=100, xp=xp, duration=100)
    burn(game, 3, {0: raw}, lit=0, progress=94, xp=xp)
    burn(game, 60, {0: raw}, lit=0, progress=0, xp=xp)
    seed({0: raw, 1: bucket}, 1, 100, 100)
    burn(game, 1, {0: raw, 1: bucket}, lit=0, progress=0, xp=xp)
    print('PASS: stick -> 100 ticks; empty fuel cools 100 -> 94 -> 0, occupied non-fuel resets immediately')
    # A saved timer larger than the signed-short menu property, not a new fuel registration.
    seed({0: raw}, 80001, 100000, 99)
    burn(game, 1, {0: raw}, lit=80000, progress=100, xp=xp, duration=100000)
    game.command('tick rate 20', 'Set the target tick rate to 20')
    no_drops(game)
    return uid, xp


def resume_oven(game, uid, xp):
    advance(game, 450)
    require(oven(game, 'UUID') == uid and oven(game, 'Owner') == OWNER, 'Oven maid changed')
    check_slots(oven(game, FURNACE + '.Items'), {2: ('gold_ingot', 2)})
    lit = int(oven(game, FURNACE + '.lit_time'))
    require(65535 < lit < 80000 and int(oven(game, FURNACE + '.lit_duration')) == 100000, 'Truncated server timer')
    require(int(oven(game, EXPERIENCE)) == xp + 2, 'Expected two more smelting XP after restart')
    print(f'PASS: reloaded 80000/100000 lit ticks at half cook -> {lit}/100000, two gold and two maid XP')
    no_drops(game)


def player(game, **expected):
    actual = counts(entity_data_for(game, 'TlmTest', 'Inventory'))
    require(actual == expected, f'Player expected {expected}, got {actual}')
    no_drops(game)


def output_limit(game, owner, xp):
    game.command('clear TlmTest touhou_little_maid:smart_slab_init', 'Removed|No items were found')
    player(game)
    game.command('tp TlmTest 2.5 80 4.5 180 20', 'Teleported')
    actions(owner, 'OPEN furnace_backpack', 'SCREEN FURNACE 63', 'SLOT 62 2 gold_ingot')
    start = int(oven(game, FURNACE + '.lit_time'))
    owner.send('FIRE')
    flame = int(owner.expect(r'TLM_UTILITY fire=(\d+)')[1])
    owner.expect('TLM_MENU done FIRE')
    end = int(oven(game, FURNACE + '.lit_time'))
    require(65535 < end <= start and end * 13 // 100000 <= flame <= start * 13 // 100000,
            f'Wrong flame height: {start} -> {end}, displayed={flame}')
    place(game, 'inventory.0', 'minecraft:gold_ingot 63')
    game.command('give TlmTest minecraft:cobblestone 2240', 'Gave')
    player(game, gold_ingot=63, cobblestone=2240)
    actions(owner, 'SLOT 0 63 gold_ingot', 'SLOT 27 64 cobblestone', 'INPUT QUICK_MOVE 62',
            'SLOT 0 64 gold_ingot', 'INPUT QUICK_MOVE 62', 'SLOT 62 1 gold_ingot', 'SHOT FURNACE')
    player(game, gold_ingot=64, cobblestone=2240)
    check_slots(oven(game, FURNACE + '.Items'), {2: ('gold_ingot', 1)})
    game.command('clear TlmTest minecraft:cobblestone', 'Removed')
    actions(owner, 'SLOT 27 0', 'INPUT QUICK_MOVE 62', 'SLOT 62 0')
    player(game, gold_ingot=65)
    place(game, 'weapon.mainhand', 'minecraft:bucket 4')
    actions(owner, 'SLOT 27 4 bucket', 'INPUT SWAP 61', 'SLOT 61 1 bucket', 'SLOT 27 3 bucket')
    check_slots(oven(game, FURNACE + '.Items'), {1: ('bucket', 1)})
    actions(owner, 'INPUT QUICK_MOVE 61', 'SLOT 61 0', 'ESC', 'CLOSED')
    player(game, gold_ingot=65, bucket=4)
    require(int(oven(game, EXPERIENCE)) == xp + 2 and oven(game, FURNACE + '.Items') == '[]', 'XP or fuel replay')
    print(f'PASS: lit {start} -> {end} flame {flame}; player filled 63 -> 64, full retry left 1, then 65; 4 buckets -> 3+1 -> 4')
    game.command('clear TlmTest', 'Removed')
    game.command('tp TlmTest 8.5 80 10.5 180 20', 'Teleported')


def tank_snapshot(game):
    return tuple(entity_data(game, field) for field in ('UUID', 'Owner', BACKPACK, 'MaidInventory', 'equipment', TANK))


def tank(game, owner, amount, slots, **inventory):
    actions(owner, 'WATER ' + str(amount * 1000 // BUCKET))
    fluid = entity_data(game, TANK + '.fluid')
    if amount:
        require('minecraft:water' in fluid and f'amount: {amount}L' in fluid, 'Wrong water amount: ' + fluid)
    else:
        require('minecraft:water' not in fluid and not re.search(r'amount: [1-9]', fluid), 'Expected empty: ' + fluid)
    check_slots(entity_data(game, TANK + '.Items'), slots)
    contents = counts(entity_data(game, 'MaidInventory.stacks'))
    require(contents == inventory, f'Expected {inventory}, got {contents}')
    require(counts(entity_data(game, 'equipment')) == {'stone': 128}, 'Hands changed')
    no_drops(game)
    print(f'TANK amount={amount} slots={slots} stored={contents} hands=128 stone')


def add_liquid(game, owner, item='water_bucket', target_count=0):
    actions(owner, 'SLOT 27 0')
    place(game, 'weapon.mainhand', 'minecraft:' + item)
    actions(owner, 'SLOT 27 1 ' + item.split('[')[0], 'INPUT SWAP 60', 'SLOT 27 0', f'SLOT 60 {target_count}')


def fill(game, owner):
    place(game, 'weapon.mainhand', 'touhou_little_maid:tank_backpack')
    actions(owner, 'WEAR_TANK', 'OPEN tank', 'SCREEN TANK_BLOCKED 62', 'WATER 0')
    require(entity_data(game, BACKPACK) == '"touhou_little_maid:tank"', 'Wrong backpack')
    modify(game, 'MaidInventory.stacks', [stack('stone', 64)] * 18 + [{}] * 18)
    for hand in ['mainhand', 'offhand']:
        game.command(f'item replace entity {MAID} weapon.{hand} with minecraft:stone 64', 'Replaced')
    actions(owner, 'SLOT 40 64 stone', 'SLOT 41 64 stone', 'SLOT 59 64 stone')
    add_liquid(game, owner, target_count=1)
    tank(game, owner, 0, {0: ('water_bucket', 1)}, stone=1152)
    actions(owner, 'SLOT 60 1 water_bucket', 'SHOT TANK_BLOCKED', 'INPUT QUICK_MOVE 59', 'SLOT 59 0',
            'INPUT SWAP 60', 'SLOT 27 1 water_bucket', 'INPUT SWAP 60', 'SLOT 59 1 bucket', 'SLOT 60 0')
    tank(game, owner, BUCKET, {}, stone=1088, bucket=1)
    player(game, stone=64)
    # One empty bucket stays in output because there is nowhere for the water bucket to go.
    place(game, 'weapon.mainhand', 'minecraft:bucket 2')
    actions(owner, 'SLOT 27 2 bucket', 'INPUT SWAP 61', 'SLOT 61 1 bucket', 'SLOT 27 1 bucket',
            'INPUT PICKUP 27', 'INPUT PICKUP 0', 'SLOT 0 1 bucket')
    pending = {1: ('bucket', 1)}
    tank(game, owner, BUCKET, pending, stone=1088, bucket=1)
    print('PASS: both directions blocked when 18 slots and both hands full; retry put the one empty bucket in slot 59')
    for n in range(2, 10):
        add_liquid(game, owner)
        actions(owner, f'WATER {n * 1000}', f'SLOT 59 {n} bucket')
    tank(game, owner, 9 * BUCKET, pending, stone=1088, bucket=9)
    actions(owner, 'INPUT QUICK_MOVE 58', 'SLOT 58 0')
    for n in range(1, 4):
        add_liquid(game, owner, 'potion[minecraft:potion_contents={potion:"minecraft:water"}]')
        amount = 9 * BUCKET + n * BOTTLE
        tank(game, owner, amount, pending, stone=1024, bucket=9, glass_bottle=n)
        if n == 1:
            add_liquid(game, owner, target_count=1)
            tank(game, owner, amount, {0: ('water_bucket', 1), **pending}, stone=1024, bucket=9, glass_bottle=1)
            actions(owner, 'SHOT TANK_PARTIAL', 'INPUT SWAP 60', 'SLOT 27 1 water_bucket',
                    'INPUT PICKUP 27', 'INPUT PICKUP 1', 'SLOT 1 1 water_bucket')
    actions(owner, 'INPUT PICKUP 1', 'INPUT PICKUP 60', 'SLOT 60 1 water_bucket', 'INPUT QUICK_MOVE 57', 'SLOT 57 0')
    game.command(f'data merge entity {MAID} {{NoGravity:1b}}', 'Modified entity data')
    tank(game, owner, 10 * BUCKET, {0: ('water_bucket', 1), **pending}, stone=960, bucket=9, glass_bottle=3)
    actions(owner, 'SLOT 61 1 bucket', 'SHOT TANK_FULL')
    player(game, stone=192, bucket=1)
    print('PASS: nine buckets + three water bottles fill exactly 810000, whole bucket rejected at 756000 and 810000')
    return tank_snapshot(game)


def recover(game, owner):
    player(game, stone=192, bucket=1)
    actions(owner, 'SELECT 3', 'OPEN tank', 'SCREEN TANK_FULL 62', 'SLOT 60 1 water_bucket', 'SLOT 61 1 bucket',
            'SLOT 57 0', 'WATER 10000', 'INPUT PICKUP 61', 'INPUT PICKUP 61', 'SLOT 61 0', 'SLOT 57 1 water_bucket')
    pending = {0: ('water_bucket', 1)}
    tank(game, owner, 9 * BUCKET, pending, stone=960, bucket=9, glass_bottle=3, water_bucket=1)
    actions(owner, 'INPUT QUICK_MOVE 57', 'SLOT 57 0', 'INPUT PICKUP 58', 'INPUT PICKUP 61', 'INPUT PICKUP 58',
            'SLOT 58 2 glass_bottle', 'SLOT 57 1 potion', 'WATER 8666')
    require('minecraft:water' in entity_data(game, 'MaidInventory.stacks[15]'), 'Not a water bottle')
    require(entity_data(game, TANK + '.fluid.amount') == '702000L', 'Wrong bottle amount on extraction')
    check_slots(entity_data(game, TANK + '.Items'), pending)
    # Leave the rejected input on the cursor; closing must return it to the player.
    actions(owner, 'INPUT PICKUP 60', 'ESC', 'CLOSED')
    player(game, stone=192, bucket=1, water_bucket=2)
    require(entity_data(game, TANK + '.Items') == '[]', 'Rejected bucket remained on close')
    require(inventory_count(game, 'minecraft:water_bucket') == 2, 'Wrong bucket recovery count')
    print('PASS: manual output retry once after restart, one glass bottle drawn, Esc returned rejected input, no drops')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server-only', action='store_true', help='only run the dedicated-server smelting cases')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'utility-')
    print('SHA-256', hashlib.sha256(artifact.read_bytes()).hexdigest())
    with TestClients() as clients:
        with server(work, cp, 'initial', port, clients=clients) as game:
            maid_id = setup(game)
            hot = furnace_boundaries(game)
        with server(work, cp, 'resumed', port, clients=clients) as game:
            resume_oven(game, *hot)
            require(entity_data(game, 'UUID') == maid_id and entity_data(game, 'Owner') == OWNER, 'Changed maid/owner')
            if not args.server_only:
                with client_session(work, artifact, port, game, 'MENU_OWNER') as owner:
                    output_limit(game, owner, hot[1])
                    saved = fill(game, owner)
                    with client_session(work, artifact, port, game, 'MENU_GUEST') as guest:
                        game.command('clear TlmGuest touhou_little_maid:smart_slab_init', 'Removed|No items were found')
                        before = entity_data_for(game, 'TlmGuest', 'Inventory')
                        require(before == '[]', 'Expected an empty hand for the guest')
                        actions(guest, 'VISIT_TANK', 'DENIED')
                        require(before == entity_data_for(game, 'TlmGuest', 'Inventory'), 'Guest inventory changed')
                        require(tank_snapshot(game) == saved, 'Guest changed the tank')
                    actions(owner, 'WATER 10000', 'ESC', 'CLOSED')
                    player(game, stone=192, bucket=1)
                    require(tank_snapshot(game) == saved, 'Tank changed on close')
                    print('PASS: guest interact and open refused while owner menu active; blocked slots unchanged on close')
        if not args.server_only:
            with server(work, cp, 'retained', port, clients=clients) as game:
                advance(game, 120)
                require(tank_snapshot(game) == saved, 'Changed tank inventory or identity on restart')
                with client_session(work, artifact, port, game, 'MENU_OWNER') as owner:
                    recover(game, owner)
                final = tank_snapshot(game)
            with server(work, cp, 'settled', port, clients=clients) as game:
                advance(game, 120)
                require(tank_snapshot(game) == final, 'Final inventory or fluid changed across restart')
                require(oven(game, FURNACE + '.Items') == '[]' and int(oven(game, EXPERIENCE)) == hot[1] + 2,
                        'Oven output or XP repeated')
                no_drops(game)
                print('PASS: 702000 water, cleared machine slots and XP persisted after final restart')
            require(clients.sessions == 3 and set(clients.players) == {'TlmTest', 'TlmGuest'}, 'Unexpected client sessions')
    print(f'PASS: utility backpacks, {clients.sessions} connections, {len(clients.players)} client JVMs')


if __name__ == '__main__':
    run()
