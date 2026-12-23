"""Crafting backpack on an isolated dedicated server, without JEI. One JVM per player."""

from menu_smoke import CONFIG, OWNER, actions, place, setup
from smoke import (BACKPACK, MAID, TestClients, client_session, entity_data, entity_data_for,
                   prepare_server, require, server, verify)
from wireless_smoke import advance, counts

PACK = 'touhou_little_maid:crafting_table_backpack'
FILLER = 36 * 64
OPEN = ('OPEN crafting_table_backpack', 'SCREEN CRAFT 70', 'CRAFT', 'SLOT 59 5 emerald')
CLOSE = ('ESC', 'CLOSED')


def ground(game, **expected):
    # Read each stack in one command, including the case where multiple bucket drops have merged.
    game.send('execute as @e[type=minecraft:item] run data get entity @s Item')
    game.send('execute if entity @e[type=minecraft:item]')
    stacks = []
    while True:
        row = game.expect(r'has the following entity data: (.*)|Test passed. Count: (\d+)|Test failed')
        if not row[1]:
            require(len(stacks) == int(row[2] or 0), f'Unaccounted drops: {stacks}, {row[0]}')
            break
        stacks.append(row[1])
    actual = counts(','.join(stacks))
    require(actual == expected, f'Ground expected {expected}, got {stacks}')
    print('GROUND', actual)


def player(game, **expected):
    actual = counts(entity_data_for(game, 'TlmTest', 'Inventory'))
    require(actual == expected, f'Owner expected {expected}, got {actual}')
    print('OWNER', actual)


def maid(game, uid):
    require(entity_data(game, 'UUID') == uid and entity_data(game, 'Owner') == OWNER and
            entity_data(game, BACKPACK) == '"' + PACK + '"', 'Maid changed')
    require(entity_data(game, CONFIG) == '508L', 'Automatic pickup must stay off while counting drops')
    require(counts(entity_data(game, 'MaidInventory.stacks')) == {'emerald': 5} and
            entity_data(game, 'MaidInventory.stacks[17].count') == '5', 'Wrong maid contents')
    require(game.command(f'execute if data entity {MAID} equipment', 'Test passed|Test failed')[0] == 'Test failed',
            'Items leaked into maid equipment')


def clear(game, item='', *, user='TlmTest'):
    game.command(f'clear {user} {item}'.strip(), 'Removed|No items were found')


def insert(game, owner, slot, name, number=1):
    # Exchange hotbar 0 with a verified empty destination. Do not write to the transient grid.
    actions(owner, 'SLOT 27 0', f'SLOT {slot} 0')
    place(game, 'weapon.mainhand', f'minecraft:{name} {number}')
    actions(owner, f'SLOT 27 {number} {name}', f'INPUT SWAP {slot}', f'SLOT {slot} {number} {name}', 'SLOT 27 0')


def routing(game, owner):
    # The 1.20 Forge menu traverses player slots forwards only for ingredients, backwards for output/storage.
    insert(game, owner, 69, 'oak_log', 3)
    actions(owner, 'CRAFT 60=minecraft:oak_planks*4 69=minecraft:oak_log*3', 'INPUT QUICK_MOVE 69', 'CRAFT')
    player(game, oak_log=3)
    first = entity_data_for(game, 'TlmTest', 'Inventory[0].Slot')
    print('SHIFT grid -> player data slot', first)
    clear(game, 'minecraft:oak_log')
    insert(game, owner, 61, 'oak_log', 5)
    for target in ('inventory.0', 'hotbar.8'):
        place(game, target, 'minecraft:oak_log 60')
    actions(owner, 'SLOT 0 60 oak_log', 'SLOT 35 60 oak_log', 'INPUT QUICK_MOVE 61', 'CRAFT')
    player(game, oak_log=125)
    merged = tuple(int(entity_data_for(game, 'TlmTest', f'Inventory[{{Slot:{slot}b}}].count')) for slot in (9, 8))
    print('SHIFT grid -> main, hotbar', merged)
    require((first, merged) == ('9b', (64, 61)), f'Forge grid return expects main inventory first, got {first}, {merged}')
    clear(game, 'minecraft:oak_log')
    insert(game, owner, 63, 'oak_log', 5)
    place(game, 'inventory.0', 'minecraft:oak_log 62')
    game.command(f'give TlmTest minecraft:cobblestone {FILLER - 64}', 'Gave')
    actions(owner, 'SLOT 0 62 oak_log', 'SLOT 27 64 cobblestone', 'INPUT QUICK_MOVE 63', 'SLOT 0 64 oak_log',
            'CRAFT 60=minecraft:oak_planks*4 63=minecraft:oak_log*3')
    player(game, cobblestone=FILLER - 64, oak_log=64)
    ground(game)
    clear(game, 'minecraft:cobblestone')
    actions(owner, 'SLOT 1 0', 'INPUT QUICK_MOVE 63', 'CRAFT', 'SLOT 1 3 oak_log')
    player(game, oak_log=67)
    clear(game, 'minecraft:oak_log')
    print('PASS: grid returns prefer inventory slot 9, merge main first, leave 3 in grid then retry into slot 10')
    insert(game, owner, 65, 'oak_log', 3)
    actions(owner, 'SLOT 60 4 oak_planks', 'INPUT QUICK_MOVE 60', 'CRAFT', 'SLOT 35 12 oak_planks', 'SLOT 0 0')
    player(game, oak_planks=12)
    require(entity_data_for(game, 'TlmTest', 'Inventory[0].Slot') == '8b', 'Output did not prefer the hotbar')
    clear(game, 'minecraft:oak_planks')
    actions(owner, 'INPUT QUICK_MOVE 59', 'SLOT 35 5 emerald', 'SLOT 59 0', 'CRAFT')
    player(game, emerald=5)
    require(entity_data_for(game, 'TlmTest', 'Inventory[0].Slot') == '8b', 'Storage did not prefer the hotbar')
    actions(owner, 'INPUT PICKUP 35', 'INPUT PICKUP 59', 'SLOT 59 5 emerald', 'SLOT 35 0', 'CRAFT')
    player(game)
    ground(game)
    print('PASS: three logs -> twelve planks; result and regular storage prefer hotbar 8')


def close_cases(game, owner):
    insert(game, owner, 61, 'oak_log', 3)
    actions(owner, 'SLOT 60 4 oak_planks', 'INPUT PICKUP 60',
            'CRAFT cursor=minecraft:oak_planks*4 60=minecraft:oak_planks*4 61=minecraft:oak_log*2', *CLOSE)
    player(game, oak_log=2, oak_planks=4)
    ground(game)
    clear(game)
    actions(owner, *OPEN)
    insert(game, owner, 68, 'oak_log', 5)
    actions(owner, 'SLOT 60 4 oak_planks', 'TAB 2', 'SCREEN CONFIG 36')
    player(game, oak_log=5)
    actions(owner, 'TAB 0', 'SCREEN CRAFT 70', 'CRAFT', *CLOSE)
    player(game, oak_log=5)
    ground(game)
    clear(game)
    print('PASS: Escape returned cursor and unused inputs; tab switch refunded once, never the preview')


def collect(game, **expected):
    # Some original drops may already have been picked up on rejoin or as soon as space became available.
    game.command('tp @e[type=minecraft:item] TlmTest', 'Teleported|No entity was found')
    advance(game, 60)
    player(game, **expected)
    ground(game)


def partial(game, owner):
    actions(owner, *OPEN)
    insert(game, owner, 65, 'oak_log', 2)
    place(game, 'inventory.0', 'minecraft:oak_planks 62')
    game.command(f'give TlmTest minecraft:cobblestone {FILLER - 64}', 'Gave')
    actions(owner, 'SLOT 0 62 oak_planks', 'SLOT 27 64 cobblestone', 'SLOT 60 4 oak_planks', 'INPUT QUICK_MOVE 60',
            'SLOT 0 64 oak_planks', 'CRAFT 60=minecraft:oak_planks*4 65=minecraft:oak_log*1')
    advance(game, 20)
    player(game, cobblestone=FILLER - 64, oak_planks=64)
    ground(game, oak_planks=2)
    actions(owner, 'INPUT QUICK_MOVE 60', 'INPUT QUICK_MOVE 65', 'CRAFT 60=minecraft:oak_planks*4 65=minecraft:oak_log*1')
    player(game, cobblestone=FILLER - 64, oak_planks=64)
    ground(game, oak_planks=2)
    actions(owner, *CLOSE)
    ground(game, oak_planks=2, oak_log=1)
    clear(game, 'minecraft:cobblestone')
    collect(game, oak_planks=66, oak_log=1)
    clear(game)
    print('PASS: Shift result filled 62 -> 64 + 2 loose; full retries consumed nothing, one log refunded')


def cake(game, owner, guest, uid):
    actions(owner, *OPEN)
    recipe = ['milk_bucket'] * 3 + ['sugar', 'egg', 'sugar'] + ['wheat'] * 3
    for slot, item in enumerate(recipe, 61):
        insert(game, owner, slot, item)
    preview = 'CRAFT 60=minecraft:cake*1' + ''.join(f' {i}=minecraft:{name}*1' for i, name in enumerate(recipe, 61))
    actions(owner, preview, 'SHOT CRAFT')
    clear(game, 'touhou_little_maid:smart_slab_init', user='TlmGuest')
    require(entity_data_for(game, 'TlmGuest', 'Inventory') == '[]', 'Unexpected guest items')
    actions(guest, 'VISIT_CRAFT', 'DENIED')
    require(entity_data_for(game, 'TlmGuest', 'Inventory') == '[]', 'Guest took items')
    maid(game, uid)
    actions(owner, preview)
    game.command(f'give TlmTest minecraft:cobblestone {FILLER}', 'Gave')
    actions(owner, 'SLOT 27 64 cobblestone', 'INPUT QUICK_MOVE 60', preview, 'INPUT PICKUP 60',
            'CRAFT cursor=minecraft:cake*1 61=minecraft:bucket*1 62=minecraft:bucket*1 63=minecraft:bucket*1',
            'SHOT CRAFT_RESULT')
    player(game, cobblestone=FILLER)
    ground(game)
    print('PASS: guest refused with all nine inputs live, full Shift refused; click crafted one cake and three empty buckets')


def disconnect(game, owner, *, full):
    actions(owner, *OPEN)
    insert(game, owner, 67, 'spruce_log', 4)
    actions(owner, 'SLOT 60 4 spruce_planks')
    if full:
        game.command(f'give TlmTest minecraft:cobblestone {FILLER}', 'Gave')
        actions(owner, 'SLOT 27 64 cobblestone')
    actions(owner, 'INPUT PICKUP 60', 'CRAFT cursor=minecraft:spruce_planks*4 60=minecraft:spruce_planks*4 67=minecraft:spruce_log*3')
    player(game, **({'cobblestone': FILLER} if full else {}))
    ground(game)
    # The caller leaves the game here without sending Escape or a container close.


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'crafting-')
    with TestClients() as clients:
        with server(work, cp, 'initial', port, clients=clients) as game:
            uid = setup(game)
            # NoAI does not stop nearby item collection. Clear only ConfigData.PICKUP_FLAG.
            game.command(f'data modify entity {MAID} {CONFIG} set value 508L', 'Modified entity data')
            with client_session(work, artifact, port, game, 'MENU_OWNER') as owner:
                clear(game, 'touhou_little_maid:smart_slab_init')
                player(game)
                place(game, 'weapon.mainhand', 'touhou_little_maid:shrine')
                actions(owner, 'SHRINE_VIEW', 'SHRINE_HOVER', 'SHOT SHRINE', *CLOSE)
                place(game, 'weapon.mainhand', PACK)
                actions(owner, 'WEAR_CRAFT', 'OPEN crafting_table_backpack', 'SCREEN CRAFT 70', 'CRAFT')
                insert(game, owner, 59, 'emerald', 5)
                maid(game, uid)
                routing(game, owner)
                maid(game, uid)
                close_cases(game, owner)
                partial(game, owner)
                with client_session(work, artifact, port, game, 'MENU_GUEST') as guest:
                    cake(game, owner, guest, uid)
                actions(owner, *CLOSE)
                advance(game, 40)
                player(game, cobblestone=FILLER)
                ground(game, bucket=3, cake=1)
                clear(game, 'minecraft:cobblestone')
                collect(game, bucket=3, cake=1)
                clear(game)
                print('PASS: full Escape dropped one cake and three buckets; original drops recovered once')
                disconnect(game, owner, full=False)
            advance(game, 40)
            ground(game, spruce_log=3, spruce_planks=4)
            maid(game, uid)
            with client_session(work, artifact, port, game, 'MENU_OWNER') as owner:
                collect(game, spruce_log=3, spruce_planks=4)
                clear(game)
                print('PASS: disconnected with space; three logs and four planks loose then collected after reconnect')
                disconnect(game, owner, full=True)
            advance(game, 40)
            ground(game, spruce_log=3, spruce_planks=4)
            maid(game, uid)
        with server(work, cp, 'reloaded', port, clients=clients) as game:
            advance(game)
            ground(game, spruce_log=3, spruce_planks=4)
            maid(game, uid)
            with client_session(work, artifact, port, game, 'MENU_OWNER') as owner:
                player(game, cobblestone=FILLER)
                ground(game, spruce_log=3, spruce_planks=4)
                clear(game, 'minecraft:cobblestone')
                collect(game, spruce_log=3, spruce_planks=4)
                actions(owner, 'SELECT 7', *OPEN, *CLOSE)
                player(game, spruce_log=3, spruce_planks=4)
                ground(game)
                print('PASS: disconnected full; after restart only actual drops returned, grid empty on reopen')
        with server(work, cp, 'settled', port, clients=clients) as game:
            advance(game)
            maid(game, uid)
            ground(game)
        require(clients.sessions == 4 and len(clients.players) == 2, 'Expected four sessions in two JVMs')
    print('PASS: Forge routing, refunds, cursor, guest and persisted accounting; 3 boots, 4 sessions, 2 client JVMs')


if __name__ == '__main__':
    run()
