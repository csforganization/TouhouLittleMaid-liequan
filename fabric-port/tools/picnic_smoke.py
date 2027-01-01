"""Picnic basket -> 5x5 mat -> returned basket. Two loopback clients, no server-side test mod."""

import re

from menu_smoke import BASKET, CONFIG, actions, place, setup
from smoke import (MAID, TestClients, await_insert, client_session, entity_data, entity_data_for,
                   prepare_server, require, server, verify)
from storage_transfer import GUEST, HOST, count, items
from wireless_smoke import advance

APPLE = 'minecraft:apple[minecraft:custom_data={picnic:42}]'
NAMED = (BASKET + '[minecraft:custom_name="LQ_Picnic_Name",minecraft:custom_data={LQPicnicTest:207},'
         'minecraft:lore=["Lunch"],minecraft:custom_model_data={strings:["lunch_model"]},'
         'minecraft:item_name="Lunch basket",minecraft:item_model="minecraft:chest",'
         'minecraft:container=[{slot:6,item:{id:"minecraft:carrot",count:3}}]]')
SHARD = 'minecraft:amethyst_shard[minecraft:custom_name="Former food",minecraft:custom_data={legacy:207}]'
LEGACY = (BASKET + '[minecraft:container=[{slot:1,item:{id:"minecraft:amethyst_shard",count:6,'
          'components:{"minecraft:custom_name":"Former food","minecraft:custom_data":{legacy:207}}}},'
          '{slot:7,item:{id:"minecraft:baked_potato",count:7}}]]')
SPARSE = {0: ('bread', 2), 4: ('bread', 5), 8: ('apple', 3)}
DROPS = '@e[type=minecraft:item]'
OPEN = ('USE BASKET', 'SCREEN BASKET 45')
CLOSE = ('ESC', 'CLOSED')


def check_menu(owner, expected, *extra):
    commands = []
    for i in range(9):
        name, amount = expected.get(i, ('', 0))
        commands.append(f'SLOT {i} {amount} {name}'.strip())
    actions(owner, *commands, *extra, *CLOSE)


def basket(game):
    items(game, HOST, BASKET, 1)
    stack = entity_data_for(game, HOST, 'SelectedItem')
    require(all(value in stack for value in (BASKET, 'LQ_Picnic_Name', 'LQPicnicTest: 207', '"Lunch"',
                                             'lunch_model', 'Lunch basket', 'minecraft:chest')),
            'Lost basket identification or appearance: ' + stack)
    require('minecraft:apple' not in stack or 'picnic: 42' in stack, 'Missing original apple tag: ' + stack)
    print('BASKET', stack)
    return stack


def mat(game, *viewers):
    raw = game.command('data get block 8 80 8 StorageItem.stacks', r'has the following block data: (.*)')[1]
    print('CENTER', raw)
    slots = {}
    # The fixture has one nested component, with no arrays or adjacent compounds inside it.
    rows = raw[2:-2].split('}, {')
    require(len(rows) == 9 and raw.count('picnic: 42') == raw.count('minecraft:apple'), raw)
    for i, row in enumerate(rows):
        if row:
            name = re.search(r'id: "minecraft:(\w+)"', row)[1]
            slots[i] = (name, int(re.search(r'count: (\d+)', row)[1]))
    for client in viewers:
        actions(client, 'MAT VIEW' + ''.join(f' {i}=minecraft:{item}*{n}' for i, (item, n) in slots.items()))
    return slots


def empty(game, player):
    require(entity_data_for(game, player, 'Inventory') == '[]', 'Unexpected inventory: ' + player)


def pack(game, owner):
    for i, stack in enumerate(('minecraft:bread 2', 'minecraft:bread 5', APPLE + ' 3')):
        place(game, f'inventory.{i}', stack)
    actions(owner, 'SELECT 0', *OPEN)
    for src, dst in enumerate(SPARSE, 9):
        actions(owner, f'INPUT PICKUP {src}', f'INPUT PICKUP {dst}', f'SLOT {src} 0')
    check_menu(owner, SPARSE, 'SHOT BASKET')
    require(entity_data_for(game, HOST, 'Inventory').count('Slot: ') == 1, 'Food remained outside basket')
    return basket(game)


def remove(game, breaker, how, *others):
    actions(breaker, 'MAT BREAK ' + how, 'MAT GONE')
    for other in others:
        actions(other, 'MAT GONE')
    advance(game, 30)
    n = count(game, DROPS)
    print('BASKETS ON GROUND', n)
    require(n == 1, f'Expected exactly one returned basket, found {n} drops')
    stack = entity_data_for(game, '@e[type=minecraft:item,limit=1]', 'Item')
    print('RETURN', stack)
    require(BASKET in stack, 'Wrong drop')
    return stack


def collect(game, owner, dropped, expected):
    empty(game, HOST)
    game.command(f'tp {DROPS} {HOST}', 'Teleported')
    await_insert(game, BASKET)
    require(count(game, DROPS) == 0 and basket(game) == dropped, 'Picked up a different stack')
    actions(owner, *OPEN)
    check_menu(owner, expected, 'SHOT BASKET_RETURN' if expected == SPARSE else 'SLOT 36 1')
    require(basket(game) == dropped, 'Menu changed contents')


def legacy_food(game, owner):
    # A mod upgrade can remove FOOD from an existing stack. Both halves must remain retrievable.
    game.command(f'clear {HOST} touhou_little_maid:smart_slab_init', 'Removed|No items were found')
    empty(game, HOST)
    place(game, 'hotbar.0', LEGACY)
    actions(owner, 'SELECT 0', *OPEN, 'SLOT 1 6 amethyst_shard', 'SLOT 7 7 baked_potato',
            'INPUT PICKUP 1 1', 'INPUT PICKUP 9', 'SLOT 9 3 amethyst_shard', 'SLOT 1 3 amethyst_shard',
            'INPUT PICKUP 7 1', 'INPUT PICKUP 10', 'SLOT 10 4 baked_potato', 'SLOT 7 3 baked_potato', *CLOSE)
    left = entity_data_for(game, HOST, 'SelectedItem')
    print('AFTER SPLIT', left)
    items(game, HOST, SHARD, 3)
    items(game, HOST, 'minecraft:baked_potato', 4)
    require('Former food' in left and 'legacy: 207' in left and 'slot: 1' in left and 'slot: 7' in left
            and left.count('count: 3,') == 2, 'Lost split remainder: ' + left)
    actions(owner, *OPEN, 'SLOT 1 3 amethyst_shard', 'SLOT 7 3 baked_potato',
            'INPUT QUICK_MOVE 9', 'SLOT 9 3 amethyst_shard', 'SLOT 1 3 amethyst_shard',
            'INPUT PICKUP 9', 'INPUT PICKUP 2', 'INPUT PICKUP 9', 'SLOT 2 0', 'SLOT 9 3 amethyst_shard',
            'INPUT QUICK_MOVE 10', 'SLOT 10 0', 'SLOT 7 7 baked_potato', *CLOSE)
    # Only two of the old stack can fit. Shift-click once more with no room left.
    place(game, 'inventory.0', SHARD + ' 62')
    game.command(f'give {HOST} minecraft:cobblestone {34 * 64}', 'Gave')
    actions(owner, *OPEN, 'INPUT QUICK_MOVE 1', 'SLOT 9 64 amethyst_shard', 'SLOT 1 1 amethyst_shard',
            'INPUT QUICK_MOVE 1', 'SLOT 1 1 amethyst_shard', *CLOSE)
    items(game, HOST, SHARD, 64)
    game.command(f'clear {HOST} minecraft:cobblestone', 'Removed')
    actions(owner, *OPEN, 'SLOT 1 1 amethyst_shard', 'INPUT QUICK_MOVE 1', 'SLOT 1 0', *CLOSE)
    items(game, HOST, SHARD, 65)
    left = entity_data_for(game, HOST, 'SelectedItem')
    require('amethyst_shard' not in left and 'slot: 7' in left and 'count: 7,' in left, left)
    game.command(f'clear {HOST}', 'Removed')
    print('PASS: old non-food split 3+3, food split 3+4, refused new non-food, partial and full Shift transfer')


def named_basket(game, owner):
    empty(game, HOST)
    place(game, 'hotbar.0', NAMED)
    actions(owner, 'SELECT 0')
    original = basket(game)
    carrots = {6: ('carrot', 3)}
    actions(owner, 'MAT PLACE', 'CLOSED')
    require(mat(game, owner) == carrots, 'Expected three carrots at 6')
    returned = remove(game, owner, 'CENTER SURVIVAL')
    require(returned == original, 'Named basket did not survive center break')
    collect(game, owner, returned, carrots)
    actions(owner, 'MAT PLACE', 'CLOSED')
    require(mat(game, owner) == carrots, 'Reopened basket changed')
    actions(owner, 'CROUCH true', 'MAT TAKE', 'CROUCH false', 'CLOSED')
    require(mat(game, owner) == {}, 'The last stack was not taken')
    items(game, HOST, 'minecraft:carrot', 3)
    game.command(f'clear {HOST} minecraft:carrot', 'Removed')
    returned = remove(game, owner, 'CORNER SURVIVAL')
    require('slot: ' not in returned and 'minecraft:carrot' not in returned, 'Removed carrots reappeared')
    collect(game, owner, returned, {})
    print('PASS: named basket, survival center and corner, slot 6 emptied and no duplicated carrots')


def shared(game, owner, guest):
    game.command(f'clear {GUEST} touhou_little_maid:smart_slab_init', 'Removed|No items were found')
    empty(game, GUEST)
    actions(owner, 'MAT PLACE', 'CLOSED')
    empty(game, HOST)
    require(mat(game, owner, guest) == SPARSE, 'Re-placing the recovered basket changed it')
    expected = SPARSE.copy()

    def feed(name, amount):
        empty(game, GUEST)
        item = APPLE if name == 'apple' else 'minecraft:' + name
        game.command(f'item replace entity {GUEST} weapon.mainhand with {item} {amount}', 'Replaced a slot')
        actions(guest, f'MAT FEED {name} {amount}', 'CLOSED')

    feed('diamond', 2)
    items(game, GUEST, 'minecraft:diamond', 2)
    game.command(f'clear {GUEST} minecraft:diamond', 'Removed')
    game.command(f'item replace entity {GUEST} weapon.offhand with minecraft:stick', 'Replaced a slot')
    actions(guest, 'CROUCH true', 'MAT TAKE', 'CROUCH false', 'CLOSED')
    require(mat(game, owner, guest) == expected, 'Accepted non-food or extracted with offhand occupied')
    game.command(f'clear {GUEST} minecraft:stick', 'Removed')
    print('PASS: rejected diamonds and left food in place while crouching with occupied offhand')
    feed('apple', 4)
    expected[8] = ('apple', 7)
    empty(game, GUEST)
    require(mat(game, guest, owner) == expected, 'Food must stack before filling a gap')
    actions(guest, 'CROUCH true', 'MAT TAKE', 'CROUCH false', 'CLOSED')
    del expected[8]
    require(mat(game, owner, guest) == expected, 'Did not take last occupied slot')
    items(game, GUEST, APPLE, 7)
    actions(guest, 'MAT FEED apple 7', 'CLOSED')
    expected[1] = ('apple', 7)
    require(mat(game, owner, guest) == expected, 'Food did not fill first gap')
    print('PASS: guest stacked matching tagged apples at 8, took last stack and returned it at 1')
    feed('carrot', 62)
    expected[2] = ('carrot', 62)
    for slot in (3, 5, 6, 7, 8):
        feed('potato', 64)
        expected[slot] = ('potato', 64)
    require(mat(game, owner, guest) == expected, 'Full grid mismatch')
    feed('carrot', 5)
    expected[2] = ('carrot', 64)
    for retry in range(2):
        if retry:
            actions(guest, 'MAT FEED carrot 3', 'CLOSED')
        items(game, GUEST, 'minecraft:carrot', 3)
        require(mat(game, owner, guest) == expected and not count(game, DROPS), 'Partial or full insertion lost food')
    print('PASS: guest 62 + 5 -> 64 and 3, retry refused, both clients and server agree')
    actions(guest, 'SELECT 1', 'CLOSED')
    game.command(f'gamemode creative {GUEST}', 'Set .* game mode|Set the game mode')
    stack = remove(game, guest, 'CENTER CREATIVE', owner)
    items(game, GUEST, 'minecraft:carrot', 3)
    items(game, GUEST, BASKET, 0)
    collect(game, owner, stack, expected)
    print('PASS: creative guest broke center; survival player retrieved one full basket')
    return stack


def run():
    jar = verify()
    work, port, cp = prepare_server(jar, 'picnic-')
    with TestClients() as clients:
        def boot(stage):
            return server(work, cp, stage, port, clients=clients)

        def join(game, guest=False):
            return client_session(work, jar, port, game, 'MENU_GUEST' if guest else 'MENU_OWNER')

        with boot('initial') as game:
            uid = setup(game)
            game.command(f'data modify entity {MAID} {CONFIG} set value 508L', 'Modified entity data')
            require(entity_data(game, CONFIG) == '508L', 'Pickup not disabled')
            game.command(f'tp {MAID} 8.5 80 13.5', 'Teleported')
            with join(game) as owner:
                game.command(f'tp {HOST} 8.5 80 11.5 180 30', 'Teleported')
                legacy_food(game, owner)
                named_basket(game, owner)
                before = pack(game, owner)
                game.command('setblock 6 80 6 minecraft:stone', 'Changed the block')
                actions(owner, 'MAT PLACE', 'CLOSED')
                require(basket(game) == before and not count(game, DROPS), 'Blocked placement consumed food')
                game.command('setblock 6 80 6 minecraft:air', 'Changed the block')
                actions(owner, 'MAT PLACE', 'CLOSED')
                empty(game, HOST)
                placed = mat(game, owner)
                actions(owner, 'SHOT PICNIC')
                print('PLACED', placed)
        with boot('reloaded') as game:
            advance(game)
            with join(game) as owner:
                game.command(f'tp {HOST} 8.5 80 11.5 180 30', 'Teleported')
                require(mat(game, owner) == placed, 'Center contents changed on reload')
                empty(game, HOST)
                returned = remove(game, owner, 'CORNER SURVIVAL')
                require(placed == SPARSE and returned == before,
                        f'Round trip changed: start={before}, placed={placed}, returned={returned}')
                collect(game, owner, returned, SPARSE)
                print('PASS: blocked placement, 25 positions, sparse stacks, restart, survival corner break and reopen')
                with join(game, True) as guest:
                    game.command(f'tp {GUEST} 10.5 80 11.5 135 35', 'Teleported')
                    final = shared(game, owner, guest)
        with boot('settled') as game:
            advance(game)
            with join(game) as owner:
                game.command(f'tp {HOST} 8.5 80 11.5 180 30', 'Teleported')
                actions(owner, 'MAT GONE')
                require(basket(game) == final and not count(game, DROPS), 'Reload changed recovered basket')
                require(entity_data(game, 'UUID') == uid and entity_data(game, CONFIG) == '508L' and
                        'minecraft:' not in entity_data(game, 'MaidInventory.stacks'), 'Maid picked up items')
    require(clients.sessions == 4 and set(clients.players) == {HOST, GUEST}, 'Unexpected client sessions')
    print('PASS: original basket contents saved, no remaining mat or loose food; 4 sessions, 2 client JVMs')


if __name__ == '__main__':
    run()
