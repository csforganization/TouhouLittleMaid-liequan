"""Dedicated-server checks for the six built-in menus outside the backpack tiers."""

import argparse
import hashlib
import json
import re

from smoke import (MAID, TestClients, client_session, entity_data, entity_data_for,
                   inventory_count, prepare_entity_chunk, prepare_server, require, server, verify)

OWNER = '[I; -958509891, 1506423831, -1353029792, -418543736]'
CONFIG = '"fabric:attachments"."touhou_little_maid:config".boolean_value'
TASK = '"fabric:attachments"."touhou_little_maid:task".task_id'
TARGETS = '"fabric:attachments"."touhou_little_maid:attack_list".attack_groups'
BAUBLE = 'minecraft:totem_of_undying'
BASKET = 'touhou_little_maid:picnic_basket'
WIRELESS = 'touhou_little_maid:wireless_io'
RETIRED = 'tlm_test:retired_mob'
NEUTRAL = ('bat', 'chicken', 'rabbit', 'pig', 'goat', 'squid')
OLD_TARGETS = {RETIRED: 'hostile', 'minecraft:cow': 'hostile', 'minecraft:sheep': 'friendly',
               **{'minecraft:' + name: 'neutral' for name in NEUTRAL}}


def setup(game):
    game.command('forceload add 0 0', 'to be force loaded')
    prepare_entity_chunk(game)
    game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
    game.command('summon touhou_little_maid:maid 8.5 80 8.5 {Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b,Owner:'
                 + OWNER + '}', 'Summoned new')
    require(entity_data(game, 'Owner') == OWNER and entity_data(game, CONFIG) == '509L', 'Wrong maid fixture')
    require(game.command(f'execute if data entity {MAID} equipment', 'Test passed|Test failed')[0] == 'Test failed',
            'Fixture must start unequipped')
    return entity_data(game, 'UUID')


def actions(client, *commands):
    for command in commands:
        if command.startswith('SHOT '):
            # Do not cover the tested slots with unrelated vanilla advancement toasts.
            client.command('CLEAR_TOASTS', 'TLM_MENU done CLEAR_TOASTS$')
        client.command(command, 'TLM_MENU done ' + re.escape(command) + '$')
        if command.startswith('SHOT '):
            require((client.cwd / 'screenshots' / (command.split()[1] + '.png')).is_file(), 'Screenshot failed')


def place(game, slot, stack):
    game.command(f'item replace entity TlmTest {slot} with {stack}', 'Replaced a slot')


def check_maid(game):
    require(entity_data(game, CONFIG) == '501L', 'Backpack visibility not saved')
    require(entity_data(game, TASK) == '"touhou_little_maid:attack"', 'Wrong task')
    require(entity_data(game, TARGETS + '."minecraft:cow"') == '"hostile"', 'Lost attack preference')
    require(BAUBLE in entity_data(game, 'MaidBaubleInventory.stacks[0]'), 'Lost equipped bauble')


def armor(game):
    # The selector identifies the maid. Its display name depends on the loaded model pack.
    result = game.command(f'attribute {MAID} minecraft:armor get',
                          r'The value of attribute Armor for entity .+ is (\d+(?:\.\d+)?)$')
    return float(result[1])


def equipment(owner, game, record):
    base_armor = armor(game)
    game.command('clear TlmTest', 'Removed|No items were found')
    for index, stack in enumerate(('minecraft:iron_helmet', 'minecraft:iron_sword', BAUBLE, 'minecraft:brick 7')):
        place(game, f'inventory.{index}', stack)
    # Bound the number of free slots even if a regression restores a source stack during QUICK_MOVE.
    game.command('give TlmTest minecraft:cobblestone 1984', 'Gave')
    place(game, 'weapon.mainhand', 'minecraft:air')
    actions(owner, 'OPEN', 'SCREEN MAIN 48', 'BAUBLES', 'SCREEN BAUBLE 52',
            'INPUT QUICK_MOVE 2', 'SLOT 42 1', 'INPUT QUICK_MOVE 0', 'SLOT 36 1',
            'INPUT QUICK_MOVE 1', 'SLOT 40 1', 'INPUT QUICK_MOVE 3', 'SLOT 41 7', 'SHOT BAUBLE')
    require(BAUBLE in entity_data(game, 'MaidBaubleInventory.stacks[0]'), 'Bauble did not take priority')
    for slot, item in (('head', 'iron_helmet'), ('mainhand', 'iron_sword'), ('offhand', 'brick')):
        require('minecraft:' + item in entity_data(game, 'equipment.' + slot)
                and inventory_count(game, 'minecraft:' + item) == 0, 'Wrong equipment transfer: ' + slot)
    equipped_armor = armor(game)
    actions(owner, 'INPUT QUICK_MOVE 36', 'SCREEN BAUBLE 52')
    helmets = inventory_count(game, 'minecraft:iron_helmet')
    remaining = entity_data(game, 'equipment')
    record(f'Helmet after one Shift: player={helmets}, maid={remaining}')
    require(helmets == 1 and 'iron_helmet' not in remaining, 'Helmet duplicated or lost')
    require(equipped_armor > base_armor and armor(game) == base_armor, 'Equipping/removing helmet left stale armor')
    actions(owner, 'INPUT QUICK_MOVE 40', 'SLOT 40 0')
    require(inventory_count(game, 'minecraft:iron_sword') == 1 and 'iron_sword' not in entity_data(game, 'equipment'),
            'Sword duplicated or lost')
    # Leave exactly two free units in one stack, no empty slot. The offhand must retain five.
    game.command('clear TlmTest', 'Removed')
    game.command('give TlmTest minecraft:cobblestone 2240', 'Gave')
    game.command('give TlmTest minecraft:brick 62', 'Gave')
    actions(owner, 'INPUT QUICK_MOVE 41', 'SLOT 41 5')
    require(inventory_count(game, 'minecraft:brick') == 64 and entity_data(game, 'equipment.offhand.count') == '5',
            'Partial transfer lost the offhand remainder')
    game.command('clear TlmTest minecraft:cobblestone', 'Removed')
    actions(owner, 'INPUT QUICK_MOVE 41', 'SLOT 41 0')
    require(inventory_count(game, 'minecraft:brick') == 69 and game.command(
        f'execute if data entity {MAID} equipment', 'Test passed|Test failed')[0] == 'Test failed', 'Offhand recovery')
    record('PASS: bauble priority, helmet and sword returned once; partial offhand 62+7 -> 64+5 -> 69+0')


def item_stack(game, item):
    return entity_data_for(game, 'TlmTest', 'Inventory[{id:"' + item + '"}]')


def check_items(game):
    basket = item_stack(game, BASKET)
    require('minecraft:bread' in basket and 'count: 5' in basket and 'minecraft:diamond' not in basket
            and inventory_count(game, 'minecraft:bread') == 0, 'Basket contents: ' + basket)
    io = item_stack(game, WIRELESS)
    require(io.count('minecraft:diamond') == 1 and io.count('minecraft:gold_ingot') == 1
            and 'item_io_mode": 1b' in io and 'item_filter_mode": 1b' in io, 'Wireless contents: ' + io)
    require(inventory_count(game, 'minecraft:diamond') == 3 and inventory_count(game, 'minecraft:gold_ingot') == 4,
            'Filter markers consumed or created real items')


def exercise(owner, game, record):
    require(entity_data_for(game, 'TlmTest', 'UUID') == OWNER, 'Incorrect offline identity')
    equipment(owner, game, record)
    # Inventory slot 35 is menu slot 26. The extra five went into hotbar slot 8 (menu slot 35).
    require(entity_data_for(game, 'TlmTest', 'Inventory[{Slot:35b}].count') == '64' and
            entity_data_for(game, 'TlmTest', 'Inventory[{Slot:8b}].count') == '5', 'Unexpected starting brick stacks')
    actions(owner, 'TAB 2', 'SCREEN CONFIG 36', 'HIDE', 'CHECK_CONFIG',
            'SLOT 26 64', 'SLOT 35 5', 'INPUT QUICK_MOVE 26', 'SLOT 26 0', 'SLOT 35 64',
            'TAB 1', 'SCREEN DEFAULT 36', 'SHOT DEFAULT',
            'SLOT 27 5', 'INPUT QUICK_MOVE 27', 'SLOT 27 0', 'TASKS', 'ATTACK', 'SCREEN ATTACK 36',
            'ADD', 'NEXT', 'SHOT ATTACK', 'ESC', 'CLOSED')
    require(inventory_count(game, 'minecraft:brick') == 69, 'Config inventory hotbar transfer changed total')
    check_maid(game)
    record('PASS: settings click, idle task tab, attack switch, target addition/arrow and Escape saved on server')
    actions(owner, 'OPEN', 'SCREEN MAIN 48', 'WRONG_PAGE', 'SCREEN MAIN 48')
    check_maid(game)
    record('PASS: owner cannot overwrite settings or targets from the main inventory tab')
    actions(owner, 'TAB 1', 'SCREEN ATTACK 36', 'NEXT', 'TAB 2',
            'SCREEN CONFIG 36', 'SHOT CONFIG', 'FOCUS_DOWNLOAD', 'SHOT CONFIG_TIP')
    tab = entity_data(game, TARGETS + '."minecraft:cow"')
    actions(owner, 'TAB 1', 'SCREEN ATTACK 36', 'ADD', 'FOCUS', 'ESC', 'CLOSED')
    focused = entity_data(game, TARGETS + '."minecraft:cow"')
    record(f'Attack target: after tab={tab}, after focused Escape={focused}')
    require((tab, focused) == ('"friendly"', '"neutral"'), 'Attack edits lost on tab switch or focused Escape')
    actions(owner, 'OPEN', 'SCREEN MAIN 48', 'TAB 1', 'SCREEN ATTACK 36', 'PREVIOUS', 'SCREEN ATTACK 36')
    require(entity_data(game, TARGETS + '."minecraft:cow"') == '"friendly"', 'Previous arrow not saved')
    actions(owner, 'DELETE', 'SCREEN ATTACK 36')
    require(entity_data(game, TARGETS) == '{}', 'Target not deleted while menu open')
    actions(owner, 'ADD', 'NEXT', 'ESC', 'CLOSED', 'STALE', 'DENIED')
    check_maid(game)
    record('PASS: live previous/delete, re-add, closed owner cannot re-open tabs or overwrite preferences')
    game.command('clear TlmTest', 'Removed')
    for slot, item in (('hotbar.0', BASKET), ('hotbar.1', WIRELESS), ('inventory.0', 'minecraft:bread 5'),
                       ('inventory.1', 'minecraft:diamond 3'), ('inventory.2', 'minecraft:gold_ingot 4')):
        place(game, slot, item)
    actions(owner, 'SELECT 0', 'USE BASKET', 'SCREEN BASKET 45', 'INPUT PICKUP 36', 'SLOT 36 1',
            'INPUT SWAP 9', 'SLOT 9 5', 'INPUT QUICK_MOVE 10', 'SLOT 10 3', 'INPUT QUICK_MOVE 9',
            'SLOT 0 5', 'SHOT BASKET', 'ESC', 'CLOSED', 'SELECT 1', 'USE WIRELESS', 'SCREEN WIRELESS 45',
            'INPUT PICKUP 28', 'SLOT 28 1', 'INPUT SWAP 1', 'SLOT 1 3', 'INPUT QUICK_MOVE 1', 'SLOT 36 1',
            'INPUT PICKUP 2', 'INPUT PICKUP 37', 'INPUT PICKUP 2', 'SLOT 37 1', 'SLOT 2 4',
            'MODES 18', 'MODES 16', 'CHECK_MODES', 'SHOT WIRELESS', 'ESC', 'CLOSED')
    check_items(game)
    record('PASS: basket food restriction; held slot/SWAP protection; two virtual filters, direction and blacklist')


def expect_targets(game, expected):
    actual = json.loads(entity_data(game, TARGETS))
    require(actual == expected, f'Attack list: expected {expected}, got {actual}')


def target_pages(owner, game, record):
    first = 'ROWS cow ' + ' '.join(NEUTRAL)
    expect_targets(game, OLD_TARGETS)
    actions(owner, first, 'SHOT ATTACK_FIRST', 'PAGE NEXT', 'ROWS sheep', 'SHOT ATTACK_LAST',
            'PAGE PREVIOUS', first, 'PAGE NEXT', 'ROWS sheep', 'DELETE', first,
            'PAGE NEXT', first, 'SHOT ATTACK_SINGLE', 'ADD ' + RETIRED, first)
    expect_targets(game, {k: v for k, v in OLD_TARGETS.items() if k != 'minecraft:sheep'})
    actions(owner, *(['DELETE'] * 7), 'ROWS', 'PAGE NEXT', 'ROWS', 'SHOT ATTACK_EMPTY')
    expect_targets(game, {RETIRED: 'hostile'})
    actions(owner, 'ADD', 'ROWS cow', 'NEXT', 'ROWS cow')
    expect_targets(game, {RETIRED: 'hostile', 'minecraft:cow': 'hostile'})
    record('PASS: 8 registered + 1 missing: 7+1 rows, delete last -> 7, no phantom page, empty -> add cow; old ID retained')


def restore(owner, game, record):
    check_maid(game)
    check_items(game)
    actions(owner, 'SELECT 2', 'OPEN', 'SCREEN MAIN 48', 'TAB 2', 'SCREEN CONFIG 36', 'CHECK_CONFIG',
            'TAB 1', 'SCREEN ATTACK 36', 'CHECK_ATTACK')
    target_pages(owner, game, record)
    actions(owner, 'TAB 0', 'SCREEN MAIN 48', 'BAUBLES',
            'SCREEN BAUBLE 52', 'SLOT 42 1', 'INPUT QUICK_MOVE 42', 'SLOT 42 0', 'ESC', 'CLOSED')
    require(inventory_count(game, BAUBLE) == 1 and BAUBLE not in entity_data(game, 'MaidBaubleInventory'),
            'Bauble not returned exactly once')
    actions(owner, 'SELECT 0', 'USE BASKET', 'SCREEN BASKET 45', 'SLOT 0 5', 'INPUT QUICK_MOVE 0',
            'SLOT 0 0', 'ESC', 'CLOSED', 'SELECT 1', 'USE WIRELESS', 'SCREEN WIRELESS 45', 'CHECK_MODES',
            'SLOT 36 1', 'SLOT 37 1', 'INPUT PICKUP 36', 'INPUT PICKUP 37', 'SLOT 36 0', 'SLOT 37 0', 'ESC', 'CLOSED')
    require('minecraft:bread' not in item_stack(game, BASKET) and inventory_count(game, 'minecraft:bread') == 5,
            'Bread not returned exactly once')
    io = item_stack(game, WIRELESS)
    for name, count in (('minecraft:diamond', 3), ('minecraft:gold_ingot', 4)):
        require(name not in io and inventory_count(game, name) == count, 'Filter removal produced or lost ' + name)
    record('PASS: restarted server and reconnected owner read all settings, removed bauble, food and markers')


def targeting(owner, game, record):
    # Test fresh selections, not the continuation of a target already held by the brain.
    game.command('clear TlmTest', 'Removed|No items were found')
    game.command('difficulty normal', 'difficulty has been set to Normal')
    game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')
    game.command('fill 7 79 7 11 82 11 glass hollow', 'Successfully filled')
    game.command(f'item replace entity {MAID} weapon.mainhand with iron_sword', 'Replaced a slot')
    target = '@e[tag=subject,limit=1]'

    def sword_state():
        stack = entity_data(game, 'equipment.mainhand')
        require('id: "minecraft:iron_sword"' in stack, f'Unexpected weapon: {stack}')
        wear = re.search(r'"minecraft:damage": (\d+)', stack)
        return stack, int(wear[1]) if wear else 0

    def encounter(mob, expected, protected=False):
        game.command('tick freeze', 'The game is frozen')
        game.command(f'tp {MAID} 8.5 80 8.5 0 0', 'Teleported')
        name = ',CustomName:"MaidNoAttack Farm"' if protected else ''
        game.command(f'summon {mob} 10 80 8.5 {{Tags:["subject"],NoAI:1b,PersistenceRequired:1b{name}}}', 'Summoned new')
        if protected:
            require('MaidNoAttack Farm' in entity_data_for(game, target, 'CustomName'), 'Missing protected name')
        hp = entity_data_for(game, target, 'Health')
        initial, before = sword_state()
        game.command(f'data merge entity {MAID} {{NoAI:0b,Motion:[0d,0d,0d]}}', 'Modified entity data')
        game.command('tick sprint 120', 'Sprint completed')
        after = game.command(f'data get entity {target} Health', r'has the following entity data: (.*)|No entity was found')[1]
        weapon, wear = sword_state()
        if expected:
            require(after is None or float(after.rstrip('f')) < float(hp.rstrip('f')), f'No attack on {mob}')
            require(wear > before, f'Sword did not wear on {mob}: {before} -> {wear}')
        else:
            require(hp == after and initial == weapon, f'Unexpected attack on {mob}: {hp} -> {after}')
        game.command(f'data merge entity {MAID} {{NoAI:1b}}', 'Modified entity data')
        game.command(f'kill {target}', 'Killed|No entity was found')
        game.command('tick sprint 25', 'Sprint completed')
        game.command(f'tp {MAID} 8.5 80 8.5 0 0', 'Teleported')
        game.command('tick unfreeze', 'The game is running normally')
        record(f'PASS: {mob} protected={protected} attack={expected}, health {hp} -> {after or "dead"}, sword {before} -> {wear}')

    actions(owner, 'OPEN', 'SCREEN MAIN 48', 'TAB 1', 'SCREEN ATTACK 36', 'CHECK_ATTACK', 'ROWS cow', 'ESC', 'CLOSED')
    for attitude in ('friendly', 'neutral', 'hostile'):
        actions(owner, 'OPEN', 'SCREEN MAIN 48', 'TAB 1', 'SCREEN ATTACK 36', 'ROWS cow', 'NEXT', 'ESC', 'CLOSED')
        expect_targets(game, {RETIRED: 'hostile', 'minecraft:cow': attitude})
        record('Owner set cow: ' + attitude)
        if attitude == 'hostile':
            encounter('cow', False, protected=True)
        encounter('cow', attitude == 'hostile')
    encounter('husk', True)


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server-only', action='store_true', help='exercise only the isolated save fixture')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'menus-')
    with (work / 'checks.log').open('x') as log, TestClients() as clients:
        def record(message):
            print(message, flush=True)
            print(message, file=log, flush=True)

        record('SHA-256 ' + hashlib.sha256(artifact.read_bytes()).hexdigest())
        with server(work, cp, 'initial', port, clients=clients) as game:
            maid_id = setup(game)
            if args.server_only:
                base_armor = armor(game)
                game.command(f'item replace entity {MAID} armor.head with minecraft:iron_helmet', 'Replaced a slot')
                require('iron_helmet' in entity_data(game, 'equipment.head'), 'Missing equipped helmet')
            else:
                with client_session(work, artifact, port, game, 'MENU_OWNER') as owner:
                    exercise(owner, game, record)
                    with client_session(work, artifact, port, game, 'MENU_GUEST') as guest:
                        actions(guest, 'GUEST', 'DENIED')
                        check_maid(game)
                        record('PASS: concurrent guest denied bauble/settings/task menus and edits')
                # Simulate an unloaded entity provider on the next startup, not a malformed identifier.
                game.command(f'data modify entity {MAID} {TARGETS} set value ' + json.dumps(OLD_TARGETS), 'Modified entity data')
                expect_targets(game, OLD_TARGETS)
        with server(work, cp, 'reloaded', port, clients=clients) as game:
            game.command('tick sprint 100', 'Sprint completed')
            require(entity_data(game, 'UUID') == maid_id and entity_data(game, 'Owner') == OWNER,
                    'Maid identity changed across restart')
            if args.server_only:
                require('iron_helmet' in entity_data(game, 'equipment.head') and entity_data(game, CONFIG) == '509L',
                        'Server-only equipment/config did not survive restart')
                require(armor(game) > base_armor, 'Equipped helmet did not add armor after restart')
            else:
                with client_session(work, artifact, port, game, 'MENU_OWNER') as owner:
                    restore(owner, game, record)
        if not args.server_only:
            with server(work, cp, 'edited', port, clients=clients) as game:
                game.command('tick sprint 100', 'Sprint completed')
                require(entity_data(game, 'UUID') == maid_id and entity_data(game, 'Owner') == OWNER,
                        'Maid identity changed after editing')
                expect_targets(game, {RETIRED: 'hostile', 'minecraft:cow': 'hostile'})
                with client_session(work, artifact, port, game, 'MENU_OWNER') as owner:
                    targeting(owner, game, record)
        record(f'PASS: isolated save/reload, {clients.sessions} connections, {len(clients.players)} client JVMs')


if __name__ == '__main__':
    run()
