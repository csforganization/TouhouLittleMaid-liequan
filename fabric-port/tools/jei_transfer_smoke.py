"""Exercise JEI transfer buttons with or without JEI on a fresh loopback server."""

import argparse
import re

from compat_smoke import COMMON
from menu_smoke import place, setup
from smoke import (BACKPACK, client_session, entity_data, entity_data_for, inventory_count, prepare_server,
                   require, server, verify)


def actions(client, *commands):
    for cmd in commands:
        client.command(cmd, 'TLM_TRANSFER done ' + re.escape(cmd) + '$')
        if cmd.startswith('SHOT '):
            require((client.cwd / 'screenshots' / (cmd.split()[1] + '.png')).is_file(), 'Missing ' + cmd)


def equip(game, owner, item, menu, kind):
    place(game, 'weapon.mainhand', 'touhou_little_maid:' + item)
    actions(owner, 'EQUIP ' + item, 'OPEN ' + menu, 'INSPECT ' + kind)
    require(entity_data(game, BACKPACK) == '"touhou_little_maid:' + menu + '"', 'Wrong backpack: ' + menu)


def swap(game, owner, slot, item, count):
    place(game, 'weapon.mainhand', f'minecraft:{item} {count}')
    actions(owner, f'SLOT 27 {item} {count}', f'SWAP {slot}', f'SLOT {slot} {item} {count}', 'SLOT 27 air 0')


def counts(game, **expected):
    actual = {key: inventory_count(game, 'minecraft:' + key) for key in expected}
    require(actual == expected, f'Wrong player items: {actual} != {expected}')


def no_drops(game):
    require(game.command('execute if entity @e[type=minecraft:item]', 'Test passed|Test failed')[0] == 'Test failed',
            'Unexpected dropped items')


def check_guest(game, guest, menu):
    def snapshot():
        return (entity_data_for(game, 'TlmGuest', 'Inventory'),
                *(entity_data(game, key) for key in ('Owner', BACKPACK, 'MaidInventory', 'equipment')))

    before = snapshot()
    actions(guest, 'VISIT ' + menu, 'DENIED')
    require(before == snapshot(), 'Guest changed maid inventory, equipment or owner')


def client_only_arrow(game, owner, kind, *materials):
    def snapshot():
        state = (entity_data_for(game, 'TlmTest', 'Inventory'), entity_data(game, 'MaidInventory'))
        return state if kind == 'craft' else (*state, entity_data(game, 'MaidBackpackState.furnace'))

    # In addition to the server inventories, check the non-persisted grid, result and cursor.
    slots = (*materials, *(f'SLOT {i} air 0' for i in range(60, 70 if kind == 'craft' else 63)))
    actions(owner, *slots)
    before = snapshot()
    # JEI 30.48 uses the synced altar-only map instead of loading vanilla recipes. Fuels use fuel values.
    actions(owner, 'HOVER')
    if kind == 'craft':
        actions(owner, 'SHOT no-server-craft', 'ARROW', 'INSPECT craft-empty')
    else:
        actions(owner, 'ARROW', 'PAGE fuel', 'SHOT no-server-tabs', 'BACK', 'INSPECT smelt',
                'SHOW fuel', 'HINT fuel', 'SHOT no-server-fuel')
        for phase in ('hover', 'click'):
            if phase == 'click':
                actions(owner, 'PLUS fuel')
            result = owner.command('TOOLTIP fuel', r'TLM_TRANSFER tooltip (.*)$')[1]
            require(result == 'USER_FACING allowsTransfer=false [转移物品, 服务器必须安装JEI。]',
                    f'fuel {phase}: unexpected JEI button state: {result}')
            owner.expect('TLM_TRANSFER done TOOLTIP fuel$')
        actions(owner, 'BACK', 'INSPECT smelt')
    actions(owner, *slots)
    require(before == snapshot(), f'{kind}: JEI interaction changed server state')
    no_drops(game)
    print(f'PASS: {kind} with ingredients present, no inventory, grid, cursor or drop changes')


def client_only(game, owner):
    for instance, expected in ((game, []), (owner, ['30.48.0.244'])):
        jars = sorted(p.name for p in (instance.cwd / 'mods').glob('*.jar'))
        versions = re.findall(r'(?m)^\s*- jei (\S+)', instance.log.read_text(errors='replace'))
        print(f'{instance.role} mods: {jars}; JEI loaded: {versions}')
        require(versions == expected and (COMMON[-1].name in jars) == bool(expected), 'Wrong JEI installation')

    equip(game, owner, 'crafting_table_backpack', 'crafting_table_backpack', 'craft-empty')
    catalog = owner.command('CATALOG', r'TLM_TRANSFER catalog (.*)$')[1]
    owner.expect('TLM_TRANSFER done CATALOG$')
    require(re.fullmatch(r'server=false synced=true fallback=false total=54 altar=54/54 '
                         r'craft=0 smelt=0 fuel=[1-9]\d* fuelOnly=true', catalog), 'Wrong JEI catalog: ' + catalog)
    swap(game, owner, 59, 'oak_log', 1)
    place(game, 'inventory.0', 'minecraft:emerald 5')
    client_only_arrow(game, owner, 'craft', 'SLOT 0 emerald 5', 'SLOT 59 oak_log 1')
    # Recover with ordinary slot clicks, without issuing new items or invoking JEI again.
    actions(owner, 'CLICK 59', 'CLICK 61', 'SLOT 59 air 0', 'SLOT 61 oak_log 1', 'SLOT 60 oak_planks 4',
            'CLICK 60', 'CLICK 1', 'SLOT 1 oak_planks 4', 'SLOT 60 air 0', 'SLOT 61 air 0', 'CLOSE')
    counts(game, oak_log=0, oak_planks=4, emerald=5)
    require('oak_log' not in entity_data(game, 'MaidInventory'), 'Crafting log duplicated')
    no_drops(game)
    print('PASS: manual clicks, one stored oak log -> four planks in player inventory')

    equip(game, owner, 'furnace_backpack', 'furnace_backpack', 'smelt')
    swap(game, owner, 59, 'coal', 3)
    place(game, 'inventory.5', 'minecraft:raw_gold 2')
    client_only_arrow(game, owner, 'smelt', 'SLOT 5 raw_gold 2', 'SLOT 59 coal 3')
    actions(owner, 'CLICK 5', 'CLICK 60', 'SLOT 60 raw_gold 2', 'SLOT 5 air 0',
            'CLICK 59', 'CLICK 61', 'SLOT 59 air 0', 'SLOT 61 coal 2')
    game.command('tick sprint 420', 'Sprint completed')
    actions(owner, 'SLOT 60 air 0', 'SLOT 61 coal 2', 'SLOT 62 gold_ingot 2',
            'CLICK 62', 'CLICK 5', 'SLOT 5 gold_ingot 2', 'SLOT 62 air 0', 'CLOSE')
    counts(game, raw_gold=0, gold_ingot=2, coal=0, oak_planks=4, emerald=5)
    fuel = entity_data(game, 'MaidBackpackState.furnace.Items')
    require(fuel.count('id:') == 1 and 'minecraft:coal' in fuel and re.search(r'count: 2\b', fuel)
            and 'coal' not in entity_data(game, 'MaidInventory'), 'Incorrect remaining fuel: ' + fuel)
    no_drops(game)
    print('PASS: manual clicks, two raw gold -> two gold ingots; one coal burned, two left')


def crafting(game, owner, guest):
    equip(game, owner, 'crafting_table_backpack', 'crafting_table_backpack', 'craft')
    # A server-side JEI installation alone does not guarantee a visible crafting category.
    actions(owner, 'CATALOG', 'HIDE craft', 'INSPECT craft-empty', 'HOVER', 'SHOT hidden-craft',
            'ARROW', 'INSPECT craft-empty', 'MARK')
    game.command('reload', r'Loaded \d+ recipes')
    actions(owner, 'RELOADED', 'INSPECT craft', 'HOVER', 'SHOT craft-arrow', 'ARROW', 'PAGE craft', 'BACK', 'INSPECT craft')
    print('PASS: hidden crafting category removes the target; a new JEI manager restores the working arrow after reload')
    # Eight available ingots plus one in the maid's hand must not make a block.
    swap(game, owner, 40, 'iron_ingot', 1)
    swap(game, owner, 59, 'iron_ingot', 6)
    place(game, 'inventory.0', 'minecraft:iron_ingot 2')
    actions(owner, 'SLOT 0 iron_ingot 2', 'SHOW craft iron_block', 'HINT craft 1', 'SHOT missing',
            'PLUS craft 1', 'PAGE craft 1', 'BACK', 'SLOT 60 air 0', 'SLOT 59 iron_ingot 6', 'SLOT 40 iron_ingot 1')
    counts(game, iron_ingot=2, iron_block=0)
    require('minecraft:iron_ingot' in entity_data(game, 'equipment.mainhand'), 'Hand was consumed')
    check_guest(game, guest, 'crafting_table_backpack')

    # All player slots occupied. Changing recipes must merge displaced logs back into maid storage.
    swap(game, owner, 42, 'oak_log', 2)
    swap(game, owner, 61, 'oak_log', 3)
    place(game, 'inventory.0', 'minecraft:iron_ingot 3')
    game.command('give TlmTest minecraft:cobblestone 2240', 'Gave')
    counts(game, iron_ingot=3, cobblestone=2240)
    actions(owner, 'SLOT 0 iron_ingot 3', 'SLOT 27 cobblestone 64', 'SHOW craft iron_block',
            'HINT craft 0', 'SHOT transfer', 'PLUS craft 0', 'SLOT 60 iron_block 1',
            *(f'SLOT {i} iron_ingot 1' for i in range(61, 70)), 'SLOT 59 air 0', 'SLOT 40 iron_ingot 1',
            'SLOT 42 oak_log 5', 'SHOT grid', 'TAKE 60', 'SLOT 60 air 0')
    counts(game, iron_block=1, iron_ingot=0, oak_log=0, cobblestone=2240)
    stored = entity_data(game, 'MaidInventory')
    require('iron_ingot' not in stored and stored.count('minecraft:oak_log') == 1 and 'count: 5' in stored,
            'Grid return did not merge: ' + stored)
    no_drops(game)
    game.command('clear TlmTest minecraft:cobblestone', 'Removed')
    actions(owner, 'SHOW craft oak_planks', 'PLUS craft 0', 'SLOT 60 oak_planks 4', 'SLOT 42 oak_log 4', 'CLOSE')
    counts(game, oak_planks=0, oak_log=1, iron_block=1)
    require('count: 4' in entity_data(game, 'MaidInventory'), 'Missing remaining logs')
    require(entity_data(game, 'equipment.mainhand.count') == '1', 'Held ingot changed')
    no_drops(game)
    print('PASS: missing one denied, full player inventory, 3+6 ingots -> 1 block; 2+3 logs -> 4 stored + 1 returned')


def furnace(game, owner, guest):
    equip(game, owner, 'furnace_backpack', 'furnace_backpack', 'smelt')
    actions(owner, 'HIDE smelt', 'INSPECT smelt', 'ARROW', 'PAGE fuel', 'BACK',
            'HIDE fuel', 'INSPECT smelt-empty', 'ARROW', 'INSPECT smelt-empty',
            'RESTORE smelt', 'INSPECT smelt', 'ARROW', 'PAGE smelt', 'BACK', 'RESTORE fuel')
    actions(owner, 'HOVER', 'SHOT smelt-arrow', 'ARROW', 'PAGE smelt', 'SHOT furnace-tabs', 'BACK', 'INSPECT smelt')
    print('PASS: furnace target follows fuel only, neither, smelting only, and both in one open menu')
    swap(game, owner, 59, 'coal', 3)
    place(game, 'inventory.5', 'minecraft:raw_gold 2')
    actions(owner, 'SLOT 5 raw_gold 2', 'SHOW smelt', 'PLUS smelt 0', 'SLOT 60 raw_gold 1', 'SLOT 5 raw_gold 1',
            'SLOT 61 air 0', 'SLOT 62 air 0')
    counts(game, raw_gold=1, coal=0)
    key = 'MaidBackpackState.furnace.Items'
    first = entity_data(game, key)
    require('minecraft:raw_gold' in first and 'count: 1' in first and 'coal' not in first, first)
    check_guest(game, guest, 'furnace_backpack')
    require(first == entity_data(game, key), 'Guest changed furnace')
    actions(owner, 'SHOW smelt', 'MAX smelt 0', 'SLOT 60 raw_gold 2', 'SLOT 5 air 0',
            'SHOW fuel', 'HINT fuel 0', 'SHOT fuel', 'PLUS fuel 0', 'SLOT 59 coal 2', 'SLOT 61 air 0',
            'SHOW fuel', 'MAX fuel 0', 'SLOT 59 air 0', 'SLOT 61 coal 2', 'SHOT lit')
    counts(game, raw_gold=0, coal=0, gold_ingot=0)
    require('minecraft:coal' not in entity_data(game, 'MaidInventory'), 'Coal duplicated in storage')
    game.command('tick sprint 420', 'Sprint completed')
    items = entity_data(game, key)
    require('minecraft:gold_ingot' in items and 'minecraft:coal' in items and items.count('count: 2') == 2
            and 'raw_gold' not in items, 'Wrong furnace contents: ' + items)
    actions(owner, 'SLOT 60 air 0', 'SLOT 61 coal 2', 'SLOT 62 gold_ingot 2', 'TAKE 62', 'SLOT 62 air 0')
    counts(game, gold_ingot=2, raw_gold=0, coal=0)
    require('gold_ingot' not in entity_data(game, key), 'Output remained after pickup')
    no_drops(game)
    print('PASS: 2 raw gold -> 2 gold ingots, 3 coal -> 1 burned + 2 left; guest denied on both menus')


def specific_fuel(game, owner):
    # Ordinary smelting must leave the fuel alone; the second recipe requires a bucket in that same slot.
    place(game, 'inventory.5', 'minecraft:raw_gold')
    place(game, 'inventory.6', 'minecraft:wet_sponge')
    actions(owner, 'SLOT 5 raw_gold 1', 'SLOT 6 wet_sponge 1', 'SHOW smelt', 'PLUS smelt 0',
            'SLOT 60 raw_gold 1', 'SLOT 61 coal 2', 'SHOW sponge', 'HINT smelt 1', 'SHOT missing-bucket',
            'PLUS smelt 1', 'PAGE smelt 1', 'BACK', 'SLOT 60 raw_gold 1', 'SLOT 61 coal 2')
    place(game, 'inventory.7', 'minecraft:bucket 2')
    actions(owner, 'SLOT 7 bucket 2', 'SHOW sponge', 'PLUS smelt 0', 'SLOT 60 wet_sponge 1', 'SLOT 61 bucket 1')
    counts(game, raw_gold=1, wet_sponge=0, bucket=1, coal=2)
    game.command('tick sprint 210', 'Sprint completed')
    actions(owner, 'SLOT 60 air 0', 'SLOT 61 water_bucket 1', 'SLOT 62 sponge 1', 'SHOT water',
            'TAKE 62', 'SLOT 62 air 0', 'TAKE 61', 'SLOT 61 air 0', 'CLOSE')
    counts(game, gold_ingot=2, raw_gold=1, coal=2, bucket=1, water_bucket=1, wet_sponge=0, sponge=1)
    no_drops(game)
    print('PASS: required bucket enforced; replaced input and coal returned; one dry sponge + one water bucket')


def change_server(owner, source, target, port):
    actions(owner, 'MARK')
    source.command('kick TlmTest tlm_jei_switch', 'TlmTest left the game')
    owner.send(f'REJOIN {port}')
    owner.expect(rf'Connecting to 127\.0\.0\.1, {port}\b')
    target.expect('TlmTest joined the game')
    target.command('tp TlmTest 8.5 80 10.5 180 20', 'Teleported')
    actions(owner, 'RELOADED')


def check_return(game, owner, original):
    require(entity_data(game, 'UUID') == original, 'Wrong maid on return')
    counts(game, oak_log=1, iron_block=1, gold_ingot=0, emerald=0)
    catalog = owner.command('CATALOG', r'TLM_TRANSFER catalog (.*)$')[1]
    owner.expect('TLM_TRANSFER done CATALOG$')
    require(re.fullmatch(r'server=true synced=true fallback=false total=\d+ altar=54/54 '
                         r'craft=[1-9]\d* smelt=[1-9]\d* fuel=[1-9]\d* fuelOnly=false', catalog), catalog)


def round_trip(artifact, game, port, owner):
    # Keep both players running; the guest stays on the first server throughout.
    original = entity_data(game, 'UUID')
    work, bare_port, cp = prepare_server(artifact, 'jei-transfer-')
    with server(work, cp, 'dedicated', bare_port) as bare:
        require(setup(bare) != original, 'Second server did not get a distinct maid')
        change_server(owner, game, bare, bare_port)
        client_only(bare, owner)
        change_server(owner, bare, game, port)
        check_return(game, owner, original)
    print('PASS: same owner reconnected twice, client-only limits and original JEI catalog restored')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--client-only', action='store_true', help='JEI on the owner client only; test manual recovery')
    mode.add_argument('--round-trip', action='store_true', help='Visit a second server without JEI before smelting')
    mode.add_argument('--altar', action='store_true', help='Check all six full-power altar displays including the linked chef hat')
    args = parser.parse_args()
    if args.altar:
        return altar_costs()
    exercise(args.client_only, round_trip if args.round_trip else None)


def check_altar_pages(owner, send=actions, capture='SHOT', close='BACK'):
    for item in ('scarlet_chef_hat', 'ibuki_gourd', 'mini_hakkero', 'alice_doll', 'inventory_astrolabe', 'recall_bell'):
        send(owner, 'ALTAR ' + item, capture + ' altar_' + item, close)
        require((owner.cwd / 'screenshots' / ('altar_' + item + '.png')).is_file(), 'Missing altar screenshot ' + item)
    require('Error drawing recipe' not in owner.log.read_text(), 'Recipe display error')
    print('PASS six full prices and 49 fixed prices in the JEI catalog, including Cookery')


def altar_costs():
    artifact = verify()
    extras = (*COMMON[:2], COMMON[-1])
    work, port, cp = prepare_server(artifact, 'jei-transfer-', extras)
    with server(work, cp, 'dedicated', port) as game:
        setup(game)
        with client_session(work, artifact, port, game, 'TRANSFER', extras=extras, probe='JeiTransferProbe') as owner:
            check_altar_pages(owner)


def exercise(client_only_mode=False, trip=None):
    artifact = verify()
    extras = (COMMON[-1],)  # JEI only, no other optional integrations.
    work, port, cp = prepare_server(artifact, 'jei-transfer-', () if client_only_mode else extras)
    with server(work, cp, 'dedicated', port) as game:
        setup(game)
        def session(role):
            return client_session(work, artifact, port, game, role, extras=extras, probe='JeiTransferProbe')

        with session('TRANSFER') as owner:
            if client_only_mode:
                client_only(game, owner)
            else:
                with session('FUNCTIONAL_GUEST') as guest:
                    crafting(game, owner, guest)
                    if trip is not None:
                        trip(artifact, game, port, owner)
                    equip(game, owner, 'ender_chest_backpack', 'ender_chest_backpack', 'ender')
                    actions(owner, 'CLOSE')
                    equip(game, owner, 'tank_backpack', 'tank', 'tank')
                    actions(owner, 'CLOSE')
                    furnace(game, owner, guest)
                    specific_fuel(game, owner)
    for log in work.glob('*.log'):
        errors = [line for line in log.read_text(errors='replace').splitlines()
                  if '/ERROR]' in line and re.search(r'(?i)recipe (view|transfer)|backpack|jei|touhou_little_maid', line)]
        require(not errors, f'Unexpected integration errors in {log}: {errors[:3]}')
    if client_only_mode:
        print('PASS: client-only JEI, no empty crafting target, fuel tab and denied transfer, manual crafting and smelting')
    else:
        print('PASS: JEI transfer on dedicated server, no arrows or transfers for ender chest or tank')


if __name__ == '__main__':
    run()
