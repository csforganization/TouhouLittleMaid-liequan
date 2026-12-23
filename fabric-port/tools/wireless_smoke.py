"""Isolated 26.2 wireless IO: count both endpoints, not just the filter markers."""

import argparse
from collections import Counter
import hashlib
import json
import re

from menu_smoke import OWNER, WIRELESS, actions, item_stack, place, setup
from smoke import (MAID, TestClients, client_session, entity_data, entity_data_for, inventory_count,
                   prepare_server, require, server, verify)

CHEST = (9, 80, 9)
FURNACE = (7, 80, 9)
LOCKED = (7, 80, 9)
FAR = (136, 80, 9)
GAP = 'MaidBaubleInventory.stacks[0]'
POS = 'touhou_little_maid:binding_pos'
ACCESS = 'touhou_little_maid:binding_access'
HOME = 'minecraft:overworld'
NETHER = 'minecraft:the_nether'
MASK = 'touhou_little_maid:slot_config_data'
OUT = 'touhou_little_maid:item_io_mode'
BLACK = 'touhou_little_maid:item_filter_mode'


def coords(pos):
    return ' '.join(map(str, pos))


def advance(game, ticks=120):
    game.command(f'tick sprint {ticks}', 'Sprint completed')


def isolate_nether(work):
    # The flat preset only flattens the Overworld. Lava can uproot plants in neighboring
    # Nether chunks long after setup, polluting the cross-dimension no-drops assertion.
    pack = work / 'server/world/datapacks/tlm_wireless'
    dimension = pack / 'data/minecraft/dimension/the_nether.json'
    dimension.parent.mkdir(parents=True)
    (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Wireless IO test terrain',
                                                          'min_format': [107, 1], 'max_format': [107, 1]}}))
    settings = {'biome': 'minecraft:nether_wastes', 'layers': [{'block': 'minecraft:bedrock', 'height': 1}],
                'features': False, 'lakes': False, 'structure_overrides': []}
    dimension.write_text(json.dumps({'type': NETHER, 'generator': {'type': 'minecraft:flat', 'settings': settings}}))


def check_no_drops(game, phase):
    items = '@e[type=minecraft:item]'
    result = game.command('execute if entity ' + items, r'Test passed\. Count: \d+|Test failed')
    if result[0] != 'Test failed':
        # Preserve the original failure even if an item despawns before the diagnostic command.
        game.send(f'execute as {items} run data get entity @s')
        game.command('time query gametime', r'The game time is \d+ tick')
        raise ValueError(f'{phase}: unexpected item drop ({result[0]}); inspect {game.log}')


def nether_room(game):
    prefix = f'execute in {NETHER} run '
    game.command(prefix + 'forceload add 0 0', 'to be force loaded')
    advance(game, 210)
    game.command(prefix + 'fill 5 78 5 12 84 12 minecraft:stone', 'Successfully filled|No blocks were filled')
    game.command(prefix + 'fill 6 80 6 11 83 11 minecraft:air', 'Successfully filled')
    # Wait for real entity ticking, not just a forceload ticket or a successful setblock.
    game.command(prefix + 'summon minecraft:armor_stand 6.5 81 6.5 {Tags:["ready"]}', 'Summoned new')
    for _ in range(20):
        advance(game, 30)
        status = game.command(prefix + 'data get entity @e[tag=ready,limit=1] Pos[1]',
                              'has the following entity data: (.*)|No entity was found')
        if status[1] == '80.0d':
            break
    else:
        raise ValueError('Nether platform not ticking')
    terrain = game.command(f'execute in {NETHER} if block 8 0 8 minecraft:bedrock if block 8 1 8 minecraft:air',
                           'Test passed|Test failed')
    require(terrain[0] == 'Test passed', 'Expected flat Nether test terrain')
    check_no_drops(game, 'Nether setup')
    game.command(prefix + f'setblock {coords(CHEST)} minecraft:chest[facing=north]', 'Changed the block')


def put(game, pos, slot, item, count):
    game.command(f'item replace block {coords(pos)} container.{slot} with minecraft:{item} {count}', 'Replaced')


def modify(game, field, value):
    game.command(f'data modify entity {MAID} {field} set value {json.dumps(value, separators=(",", ":"))}',
                 'Modified entity data|Nothing changed')


def stack(name, count=1):
    return {'id': 'minecraft:' + name, 'count': count}


def equip(game, pos, *, markers=(), blacklist=False, export=False, disabled=(), legacy=False):
    components = {POS: list(pos), OUT: export, BLACK: blacklist}
    if not legacy:
        components[ACCESS] = {'dimension': HOME, 'owner': json.loads(OWNER.replace('[I;', '['))}
    if markers:
        components['minecraft:container'] = [{'slot': i, 'item': stack(name)} for i, name in enumerate(markers)]
    if disabled:
        components[MASK] = [i in disabled for i in range(38)]
    modify(game, GAP, {'id': WIRELESS, 'count': 1, 'components': components})
    require(WIRELESS in entity_data(game, GAP), 'Wireless IO was not equipped')


def counts(snbt):
    # Only simple vanilla stacks are used here. Never parse the bauble (it has nested markers).
    items = Counter()
    for row in re.findall(r'\{([^{}]+)\}', snbt):
        name = re.search(r'id: "minecraft:([a-z_]+)"', row)
        if name:
            number = re.search(r'count: (\d+)', row)
            items[name[1]] += int(number[1]) if number else 1
    require(snbt.count('id: "') == len(re.findall(r'id: "minecraft:[a-z_]+"', snbt)), 'Unexpected stack: ' + snbt)
    return dict(items)


def endpoints(game, pos, expected_block, expected_maid, record, label, hands=None):
    contents = game.command(f'data get block {coords(pos)} Items', r'has the following block data: (.*)|Found no elements matching Items')[1]
    require(contents is not None, 'Missing block inventory')
    equipment = game.command(f'data get entity {MAID} equipment', r'has the following entity data: (.*)|Found no elements matching equipment')[1]
    actual = (counts(contents), counts(entity_data(game, 'MaidInventory.stacks')), counts(equipment or '{}'))
    expected = (expected_block, expected_maid, hands or {})
    record(f'{label}: block, backpack, equipment = {actual}')
    require(actual == expected, f'{label}: expected {expected}, got {actual}')


def transfer(game, record):
    game.command('forceload add 128 0', 'to be force loaded')
    advance(game)
    for pos, kind in ((CHEST, 'chest'), (FAR, 'barrel'), (FURNACE, 'furnace')):
        game.command(f'setblock {coords(pos)} minecraft:{kind}', 'Changed the block')
    put(game, FAR, 0, 'emerald', 4)
    equip(game, FAR, blacklist=True)
    advance(game, 210)
    endpoints(game, FAR, {'emerald': 4}, {}, record, 'Loaded but out of range')
    put(game, CHEST, 0, 'diamond', 7)
    put(game, CHEST, 1, 'gold_ingot', 4)
    equip(game, CHEST)
    advance(game)
    endpoints(game, CHEST, {'diamond': 7, 'gold_ingot': 4}, {}, record, 'Empty allowlist')
    equip(game, CHEST, blacklist=True, disabled=range(38))
    advance(game)
    endpoints(game, CHEST, {'diamond': 7, 'gold_ingot': 4}, {}, record, 'All slots disabled')
    modify(game, 'MaidInventory.stacks[1]', stack('diamond', 62))
    equip(game, CHEST, markers=['diamond'], disabled=[0, 2, 3, 4, 5, 36, 37])
    advance(game, 210)
    endpoints(game, CHEST, {'diamond': 5, 'gold_ingot': 4}, {'diamond': 64}, record, 'Two free units; full next period')
    require(entity_data(game, 'MaidInventory.stacks[1].count') == '64', 'Failed to top up stack')
    equip(game, CHEST, markers=['gold_ingot'], blacklist=True, disabled=[0])
    advance(game)
    endpoints(game, CHEST, {'gold_ingot': 4}, {'diamond': 69}, record, 'Denylist and disabled slot 0')
    require(entity_data(game, 'MaidInventory.stacks[2].count') == '5', 'First enabled slot not used')
    # Suspend transfers while preparing a chest with only two free units.
    equip(game, CHEST)
    put(game, CHEST, 0, 'diamond', 62)
    for slot in range(2, 27):
        put(game, CHEST, slot, 'stone', 64)
    game.command(f'item replace entity {MAID} weapon.mainhand with minecraft:diamond 3', 'Replaced')
    game.command(f'item replace entity {MAID} weapon.offhand with minecraft:diamond 4', 'Replaced')
    equip(game, CHEST, markers=['diamond'], export=True, disabled=[1, 2, 36])
    advance(game, 210)
    full = {'diamond': 64, 'gold_ingot': 4, 'stone': 1600}
    endpoints(game, CHEST, full, {'diamond': 69}, record, 'Two exported, then full', {'diamond': 5})
    require(entity_data(game, 'equipment.mainhand.count') == '3' and entity_data(game, 'equipment.offhand.count') == '2',
            'Wrong hand disabled')
    # The bottom exposes both stacks. Vanilla allows taking the output, but not the coal in the fuel slot.
    put(game, FURNACE, 1, 'coal', 7)
    put(game, FURNACE, 2, 'gold_ingot', 3)
    equip(game, FURNACE, blacklist=True)
    advance(game, 210)
    check_furnace(game, record, 'Sided extraction')


def check_furnace(game, record, label):
    endpoints(game, FURNACE, {'coal': 7}, {'diamond': 69, 'gold_ingot': 3}, record, label, {'diamond': 5})
    require(entity_data(game, 'MaidInventory.stacks[0].count') == '3', 'Output did not use first free slot')


def furnace_reload(game, record):
    check_furnace(game, record, 'Sided extraction after restart')
    # A short stored mask must not be indexed as if all 38 bits were present. Slot 0 stays at three.
    modify(game, f'{GAP}.components."{MASK}"', [True])
    put(game, FURNACE, 2, 'gold_ingot', 2)
    advance(game)
    endpoints(game, FURNACE, {'coal': 7}, {'diamond': 69, 'gold_ingot': 5}, record, 'New output after restart', {'diamond': 5})
    require(entity_data(game, 'MaidInventory.stacks[0].count') == '3' and entity_data(game, 'MaidInventory.stacks[3].count') == '2',
            'Short mask was ignored')
    put(game, FURNACE, 2, 'diamond', 3)
    advance(game)
    endpoints(game, FURNACE, {'coal': 7}, {'diamond': 72, 'gold_ingot': 5}, record, 'Short mask: top up existing stack', {'diamond': 5})
    require(entity_data(game, 'MaidInventory.stacks[2].count') == '8', 'Failed to merge compatible stacks')
    put(game, FURNACE, 2, 'coal', 3)
    advance(game, 210)
    endpoints(game, FURNACE, {'coal': 7}, {'diamond': 72, 'gold_ingot': 5, 'coal': 3}, record,
              'Only the same-item output is extractable', {'diamond': 5})
    equip(game, FURNACE, blacklist=True, disabled=range(37))
    put(game, FURNACE, 2, 'diamond', 63)
    advance(game, 210)
    endpoints(game, FURNACE, {'coal': 7, 'diamond': 1}, {'diamond': 72, 'gold_ingot': 5, 'coal': 3}, record,
              'Only offhand enabled: 62 fit, one left', {'diamond': 67})
    require(entity_data(game, 'equipment.mainhand.count') == '3' and entity_data(game, 'equipment.offhand.count') == '64',
            'Import used wrong hand')


def settings(snbt, *, export=False, gold_marker=False):
    expected = ', '.join('1b' if i in (0, 36) else '0b' for i in range(38))
    require(ACCESS in snbt and f'dimension: "{HOME}"' in snbt and 'owner: ' + OWNER in snbt
            and f'"{POS}": [I; 9, 80, 9]' in snbt and f'"{MASK}": [{expected}]' in snbt
            and (f'"{OUT}": 1b' in snbt) == export and f'"{BLACK}": 1b' not in snbt
            and snbt.count('minecraft:diamond') == 1 and snbt.count(WIRELESS) == 1, 'Wireless state: ' + snbt)
    # These fixture markers are plain stacks. The container codec can omit a count of one.
    markers = re.search(r'"minecraft:container": (\[[^]]*\])', snbt)
    expected_markers = {'diamond': 1, 'gold_ingot': 1} if gold_marker else {'diamond': 1}
    require(markers and counts(markers[1]) == expected_markers, f'Expected filters {expected_markers}: {snbt}')


def check_samples(game, phase):
    # Inventory indices, not menu indices. Check both the original slots and the whole player inventory.
    for slot, item, expected in ((9, 'minecraft:diamond', 3), (2, 'minecraft:gold_ingot', 5)):
        source = entity_data_for(game, 'TlmTest', f'Inventory[{{Slot:{slot}b,id:"{item}"}}].count')
        total = inventory_count(game, item)
        require(source == str(expected) and total == expected,
                f'{phase}: expected {expected} {item} in slot {slot} only, got slot={source}, total={total}')
    check_no_drops(game, phase)


def inspect_binding(client, state, name):
    actions(client, f'IO_VIEW {state} {name}')
    require((client.cwd / 'screenshots' / (name + '.png')).is_file(), f'Missing {name} frame')


def binding_preview(owner, game, record):
    game.command(f'setblock {coords(CHEST)} minecraft:chest[facing=north]', 'Changed the block')
    game.command(f'setblock {coords(LOCKED)} minecraft:barrel' + '{lock:{items:"minecraft:stick"}}', 'Changed the block')
    game.command(f'data get block {coords(LOCKED)} lock', 'minecraft:stick')
    place(game, 'hotbar.0', WIRELESS)
    actions(owner, 'SELECT 0', 'CROUCH true', 'BIND ' + coords(LOCKED), 'CROUCH false', 'IO_DENIED 1')
    require(POS not in item_stack(game, WIRELESS), 'Bound a locked container')
    # Old stacks have coordinates, a reverse filter and a mask, but no dimension or binding player.
    mask = ','.join('1b' if i in (0, 36) else '0b' for i in range(38))
    place(game, 'hotbar.0', f'{WIRELESS}[{POS}=[I;9,80,9],{OUT}=true,{MASK}=[{mask}],'
          'minecraft:container=[{slot:0,item:{id:"minecraft:diamond",count:1}}]]')
    inspect_binding(owner, 'legacy', 'legacy')
    actions(owner, 'IO_INVENTORY', 'IO_HOVER', 'SHOT IO_OLD', 'ESC', 'CLOSED')
    original = item_stack(game, WIRELESS)
    game.command('setblock 10 80 9 minecraft:chest[facing=north,type=right]{lock:{items:"minecraft:stick"}}',
                 'Changed the block')
    game.command('execute if block 9 80 9 minecraft:chest[type=left]', 'Test passed')
    actions(owner, 'CROUCH true', 'BIND ' + coords(CHEST), 'CROUCH false', 'IO_DENIED 2')
    require(item_stack(game, WIRELESS) == original and ACCESS not in original, 'Locked neighbor replaced binding')
    game.command('setblock 10 80 9 minecraft:air', 'Changed the block')
    actions(owner, 'CROUCH true', 'BIND ' + coords(CHEST), 'CROUCH false')
    inspect_binding(owner, 'bound', 'bound')
    actions(owner, 'IO_INVENTORY', 'IO_HOVER', 'SHOT IO_BOUND', 'ESC', 'CLOSED')
    settings(item_stack(game, WIRELESS), export=True)
    actions(owner, 'CROUCH true', 'BIND ' + coords(LOCKED), 'CROUCH false', 'IO_DENIED 3')
    settings(item_stack(game, WIRELESS), export=True)
    record('PASS: old settings preserved; locked barrel and remote double-chest half denied; original re-bound')

    nether_room(game)
    game.command(f'execute in {NETHER} run tp TlmTest 8.5 80 10.5 215 36', 'Teleported')
    inspect_binding(owner, 'away', 'nether')
    game.command('tp TlmTest 8.5 80 10.5 215 36', 'Teleported')
    inspect_binding(owner, 'bound', 'returned')
    settings(item_stack(game, WIRELESS), export=True)
    record('PASS: authentic bound hand and tooltip survived level changes, red box 1 -> 0 -> 1')


def shift_filters(owner, game, record):
    # Main hand (27) is protected. A different hotbar stack (29) should mark the next free slot.
    actions(owner, 'USE WIRELESS', 'SCREEN WIRELESS 45', 'SLOT 36 1 minecraft:diamond', 'SLOT 37 0',
            'INPUT QUICK_MOVE 27', 'SLOT 27 1 ' + WIRELESS, 'SLOT 37 0', 'SLOT 29 5 minecraft:gold_ingot',
            'INPUT QUICK_MOVE 29', 'SLOT 37 1 minecraft:gold_ingot', 'SLOT 29 5 minecraft:gold_ingot',
            'SLOT 38 0', 'ESC', 'CLOSED', 'BOUND ' + coords(CHEST))
    settings(item_stack(game, WIRELESS), gold_marker=True)
    check_samples(game, 'Added hotbar filter')
    # An empty-cursor Shift on a virtual marker must not give its item to the player.
    actions(owner, 'USE WIRELESS', 'SCREEN WIRELESS 45', 'SLOT 36 1 minecraft:diamond',
            'SLOT 37 1 minecraft:gold_ingot', 'INPUT QUICK_MOVE 37', 'SLOT 37 0', 'SLOT 36 1 minecraft:diamond',
            'SLOT 0 3 minecraft:diamond', 'SLOT 29 5 minecraft:gold_ingot', 'ESC', 'CLOSED', 'BOUND ' + coords(CHEST))
    require(inventory_count(game, WIRELESS) == 1, 'Shift changed the number of wireless baubles')
    settings(item_stack(game, WIRELESS))
    check_samples(game, 'Cleared hotbar filter')
    record('PASS: bound Shift filters 1 -> 2 -> 1 across reopen; held slot protected, diamond x3 and gold x5 unmoved')


def bind_and_wear(owner, game, record):
    binding_preview(owner, game, record)
    place(game, 'hotbar.0', WIRELESS)
    place(game, 'inventory.0', 'minecraft:diamond 3')
    place(game, 'hotbar.2', 'minecraft:gold_ingot 5')
    actions(owner, 'CROUCH true', 'BIND ' + coords(CHEST), 'BOUND ' + coords(CHEST), 'CROUCH false',
            'USE WIRELESS', 'SCREEN WIRELESS 45', 'SLOT 0 3 minecraft:diamond', 'INPUT QUICK_MOVE 0',
            'SLOT 36 1 minecraft:diamond', 'SLOT 0 3 minecraft:diamond', 'IO_SHORT', 'SCREEN WIRELESS 45')
    require(MASK not in item_stack(game, WIRELESS), 'A one-slot request replaced the mask')
    actions(owner, 'IO_EDIT', 'IO_STATE 0 false', 'IO_TOGGLE 0 true', 'IO_TOGGLE 36 true',
            'SHOT IO_SLOTS', 'IO_DONE', 'SCREEN WIRELESS 45', 'SLOT 36 1')
    settings(item_stack(game, WIRELESS))
    actions(owner, 'IO_EDIT', 'IO_STATE 0 true', 'IO_TOGGLE 0 false', 'IO_CANCEL', 'SCREEN WIRELESS 45',
            'IO_EDIT', 'IO_STATE 0 true', 'IO_TOGGLE 1 true', 'ESC', 'SCREEN WIRELESS 45', 'IO_EDIT',
            'IO_STATE 1 false', 'IO_STATE 36 true', 'IO_STATE 37 false', 'IO_CANCEL', 'SCREEN WIRELESS 45',
            'ESC', 'CLOSED', 'IO_STALE', 'DENIED')
    settings(item_stack(game, WIRELESS))
    check_samples(game, 'Added inventory filter')
    record('PASS: locked barrel refused, chest bound via Shift-use, marker copied, slots confirmed, Cancel/Esc discarded, stale requests ignored')
    shift_filters(owner, game, record)
    actions(owner, 'SELECT 1', 'OPEN', 'SCREEN MAIN 48', 'BAUBLES', 'SCREEN BAUBLE 52', 'INPUT QUICK_MOVE 27',
            'SLOT 42 1', 'SLOT 27 0')
    settings(entity_data(game, GAP))
    require(inventory_count(game, WIRELESS) == 0, 'Equipping duplicated the bauble')
    check_samples(game, 'Equipped')
    put(game, CHEST, 0, 'diamond', 7)
    put(game, CHEST, 1, 'gold_ingot', 4)
    advance(game, 210)
    endpoints(game, CHEST, {'diamond': 7, 'gold_ingot': 4}, {}, record, 'Owner viewing bauble menu')


def observe(owner, guest, game, record):
    actions(guest, 'GUEST', 'DENIED')
    game.command(f'item replace entity TlmGuest hotbar.0 with {WIRELESS}[{POS}=[I;9,80,9],'
                 + ACCESS + '={dimension:"' + HOME + '",owner:' + OWNER + '}]', 'Replaced a slot')
    actions(guest, 'SELECT 0')
    inspect_binding(guest, 'foreign', 'other-owner')
    actions(guest, 'SELECT 1', 'CHEST ' + coords(CHEST), 'SCREEN CHEST 63', 'SLOT 0 7', 'SLOT 1 4')
    actions(owner, 'ESC', 'CLOSED')
    advance(game, 210)
    actions(guest, 'SCREEN CHEST 63', 'SLOT 0 7')
    endpoints(game, CHEST, {'diamond': 7, 'gold_ingot': 4}, {}, record, 'Only guest viewing chest')
    game.command('data merge block 9 80 9 {lock:{items:"minecraft:stick"}}', 'Modified block data')
    actions(guest, 'ESC', 'CLOSED')
    place(game, 'hotbar.1', 'minecraft:stick')
    game.command('execute if items entity TlmTest weapon.mainhand minecraft:stick', 'Test passed')
    advance(game, 210)
    endpoints(game, CHEST, {'diamond': 7, 'gold_ingot': 4}, {}, record, 'Owner holds the key, bauble does not')
    place(game, 'hotbar.1', 'minecraft:air')
    game.command('data remove block 9 80 9 lock', 'Modified block data')
    advance(game, 210)
    endpoints(game, CHEST, {'gold_ingot': 4}, {'diamond': 7}, record, 'Both closed; only marked diamonds imported')
    actions(owner, 'OPEN', 'SCREEN MAIN 48', 'SLOT 42 0', 'SLOT 43 7', 'ESC', 'CLOSED')
    actions(guest, 'CHEST ' + coords(CHEST), 'SCREEN CHEST 63', 'SLOT 0 0', 'SLOT 1 4', 'ESC', 'CLOSED')
    settings(entity_data(game, GAP))


def reverse(owner, game, record):
    endpoints(game, CHEST, {'gold_ingot': 4}, {'diamond': 7}, record, 'Equipped after restart')
    settings(entity_data(game, GAP))
    check_samples(game, 'Reloaded')
    actions(owner, 'SELECT 1', 'OPEN', 'SCREEN MAIN 48', 'SLOT 43 7', 'BAUBLES', 'SCREEN BAUBLE 52',
            'INPUT QUICK_MOVE 42', 'SLOT 42 0', 'SLOT 35 1', 'ESC', 'CLOSED', 'SELECT 8', 'BOUND ' + coords(CHEST),
            'USE WIRELESS', 'SCREEN WIRELESS 45', 'SLOT 36 1 minecraft:diamond', 'SLOT 37 0',
            'IO_EDIT', 'IO_STATE 0 true', 'IO_STATE 36 true',
            'IO_CANCEL', 'SCREEN WIRELESS 45', 'MODES 18', 'ESC', 'CLOSED')
    settings(item_stack(game, WIRELESS), export=True)
    require(inventory_count(game, WIRELESS) == 1 and WIRELESS not in entity_data(game, 'MaidBaubleInventory'),
            'Bauble was not returned exactly once')
    actions(owner, 'SELECT 1', 'OPEN', 'SCREEN MAIN 48', 'BAUBLES', 'SCREEN BAUBLE 52', 'INPUT QUICK_MOVE 35',
            'SLOT 42 1', 'SLOT 35 0', 'ESC', 'CLOSED')
    advance(game, 210)
    endpoints(game, CHEST, {'diamond': 7, 'gold_ingot': 4}, {}, record, 'Same bauble re-equipped in reverse')
    actions(owner, 'CHEST ' + coords(CHEST), 'SCREEN CHEST 63', 'SLOT 0 7', 'SLOT 1 4', 'ESC', 'CLOSED')
    settings(entity_data(game, GAP), export=True)
    require(inventory_count(game, WIRELESS) == 0, 'Duplicated bauble on restart')
    check_samples(game, 'Re-equipped in reverse')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server-only', action='store_true', help='run the server fixtures without clients')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'wireless-')
    if not args.server_only:
        isolate_nether(work)
    with (work / 'checks.log').open('x') as log, TestClients() as clients:
        def record(message):
            print(message, flush=True)
            print(message, file=log, flush=True)

        record('SHA-256 ' + hashlib.sha256(artifact.read_bytes()).hexdigest())
        with server(work, cp, 'initial', port, clients=clients) as game:
            maid_id = setup(game)
            if args.server_only:
                transfer(game, record)
            else:
                with client_session(work, artifact, port, game, 'MENU_OWNER') as owner:
                    bind_and_wear(owner, game, record)
                    with client_session(work, artifact, port, game, 'MENU_GUEST') as guest:
                        observe(owner, guest, game, record)
        with server(work, cp, 'reloaded', port, clients=clients) as game:
            advance(game, 210)
            require(entity_data(game, 'UUID') == maid_id and entity_data(game, 'Owner') == OWNER, 'Changed maid/owner')
            require(WIRELESS in entity_data(game, GAP), 'Lost wireless IO')
            if args.server_only:
                furnace_reload(game, record)
            else:
                with client_session(work, artifact, port, game, 'MENU_OWNER') as owner:
                    reverse(owner, game, record)
                require(clients.sessions == 3 and set(clients.players) == {'TlmTest', 'TlmGuest'}, 'Unexpected client sessions')
        record(f'PASS: wireless IO, {clients.sessions} connections, {len(clients.players)} client JVMs')


if __name__ == '__main__':
    run()
