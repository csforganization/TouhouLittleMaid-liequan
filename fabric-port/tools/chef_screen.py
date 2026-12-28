"""Open the chef grid from both a held hat and a maid task, using real pack recipes."""
import argparse
import json
import re
import shutil

from compat_smoke import CLOTH, COMMON
from menu_smoke import setup
from pack_fixture import CORE, stage_pack
from settings_screen import act
from smoke import (MAID, build_probe, client_runtime, client_session, entity_data, entity_data_for, fabric, prepare_server,
                   require, server, verify)

HAT = 'touhou_little_maid:scarlet_chef_hat'
RECIPE = 'farmersdelight:cooking/cooked_rice'


def grade(game, client):
    whiskey = 'kaleidoscope_tavern:barrel/whiskey'
    juice = 'kaleidoscope_tavern:pressing_tub/glow_berries_bucket'
    act(client, 'HAT', 'SEARCH ' + juice, 'GRID 1 ' + juice, 'GRADE 0', 'SNAP pressing',
        'SEARCH ' + whiskey, 'GRID 1 ' + whiskey, 'GRADE 6', 'SNAP barrel', 'SCALE 3', 'LAYOUT 320 240',
        'GRADE 6 next', 'GRADE 1 next', 'GRADE 2 next', 'GRADE 3', 'SNAP barrel_compact',
        'FRESH', 'GRADE 3', 'SCALE 2', 'LAYOUT 480 360', 'CHOOSE')
    client.expect('TLM_SETTINGS msg panel.touhou_little_maid.chef.selected')
    current = entity_data_for(game, 'TlmTest', 'SelectedItem')
    require(whiskey in current and re.search(r'LiequanBrewLevel"?\s*:\s*3', current), current)
    act(client, 'HAT', 'GRADE 3 next', 'GRADE 4 next', 'GRADE 5 next', 'GRADE 6', 'CLOSE', 'HAT', 'GRADE 3',
        'UNSELECT', 'GRID 40', 'CLOSE')
    game.command('item replace entity TlmTest weapon.mainhand with ' + HAT, 'Replaced a slot')
    print('PASS per-hat grades 1–6, default 6, refresh retains draft, apply persists 3, close cancels and compact layout')


def tap(game, client):
    # Use one real client for both the hat and empty-hand block interaction.
    recipe = 'kaleidoscope_cookery:stockpot/rice_1'
    game.command('setblock 9 79 9 minecraft:magma_block', 'Changed the block')
    game.command('setblock 9 80 9 kaleidoscope_cookery:stockpot', 'Changed the block')
    game.command('setblock 9 81 8 minecraft:water_cauldron[level=1]', 'Changed the block')
    game.command('setblock 9 81 9 kaleidoscope_tavern:tap[facing=south]', 'Changed the block')
    for stack in ('minecraft:bowl', 'kaleidoscope_cookery:rice', 'kaleidoscope_cookery:stockpot_lid'):
        game.command('give TlmTest ' + stack, 'Gave')
    act(client, 'BIND')
    client.expect('TLM_SETTINGS msg panel.touhou_little_maid.chef.bound')
    act(client, 'HAT', 'SEARCH ' + recipe, 'GRID 1 ' + recipe, 'STOCKPOT true', 'SNAP tap_chef')
    game.command('setblock 9 81 8 minecraft:cauldron', 'Changed the block')
    act(client, 'FRESH', 'STOCKPOT false', 'SNAP tap_gone')
    game.command('setblock 9 81 8 minecraft:water_cauldron[level=1]', 'Changed the block')
    act(client, 'FRESH', 'STOCKPOT true', 'CLOSE')
    game.command('clear TlmTest', 'Removed')
    # View the source, side attachment and receiver in the same frame.
    game.command('setblock 12 82 10 minecraft:stone_slab', 'Changed the block')
    game.command('tp TlmTest 12.5 82.5 10.5 112 44', 'Teleported')
    act(client, 'TAP_VIEW true', 'OPEN_TAP')
    game.command('tick sprint 60', 'Sprint completed')
    for pos, block in [('9 81 8', 'minecraft:water_cauldron[level=1]'),
                       ('9 80 9', 'kaleidoscope_cookery:stockpot{Status:1,SoupBaseId:"minecraft:water"}'),
                       ('9 81 9', 'kaleidoscope_tavern:tap[open=false]')]:
        require(game.command('execute if block ' + pos + ' ' + block, 'Test passed|Test failed')[0] == 'Test passed', block)
    require(game.command('clear TlmTest minecraft:bucket 0', 'Found|No items were found')[0] == 'No items were found',
            'Tap added a bucket to the interacting player')
    act(client, 'FIELD_SNAP tap_filled')
    game.command('setblock 9 80 9 minecraft:cauldron', 'Changed the block')
    act(client, 'OPEN_TAP')
    game.command('tick sprint 60', 'Sprint completed')
    for pos, depth in [('9 81 8', 1), ('9 80 9', 3)]:
        require(game.command(f'execute if block {pos} minecraft:water_cauldron[level={depth}]',
                             'Test passed|Test failed')[0] == 'Test passed', 'Water level ' + pos)
    act(client, 'FIELD_SNAP water_cauldron', 'TAP_VIEW false')
    for pos in ('9 81 9', '9 81 8', '9 80 9', '12 82 10'):
        game.command('setblock ' + pos + ' air', 'Changed the block')
    game.command('setblock 9 79 9 stone', 'Changed the block')
    game.command('tp TlmTest 8.5 80 10.5 180 20', 'Teleported')
    print('PASS empty hand tap, stockpot, cauldron, source preserved and updated water needs in the same client')


def live_menu(game, client, pinyin, jei, reliable):
    """Keep a real menu open during add, same-ID replacement, removal and restoration."""
    pack = game.cwd / 'world/datapacks/chef_test'
    recipe = pack / 'data/summer_market/recipe/picnic.json'
    recipe.parent.mkdir(parents=True)
    (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Kitchen reload',
                                                           'min_format': [107, 1], 'max_format': [107, 1]}}))
    key = 'summer_market:picnic'
    act(client, 'HAT', 'SEARCH ' + key, 'BOOK_CHANGE ' + key + ' 0')
    if jei:
        act(client, 'START_RECIPE_TRACKING')
    tag = pack / 'data/summer_market/tags/item/orchard.json'
    tag.parent.mkdir(parents=True)
    variants = ['melon_slice', 'baked_potato', 'carrot', 'beetroot', 'sweet_berries', 'glow_berries',
                'potato', 'porkchop', 'cod', 'cooked_cod', 'salmon', 'cooked_salmon', 'beef', 'cooked_beef']
    # Both sources remain available, only one should appear when clicking this tag.
    for fruit, ingredient in [('chorus_fruit', 'beetroot'), ('dried_kelp', 'melon_slice')]:
        recipe.with_name('source_' + fruit + '.json').write_text(json.dumps({
            'type': 'minecraft:crafting_shapeless', 'ingredients': ['minecraft:' + ingredient, 'minecraft:sugar'],
            'result': {'id': 'minecraft:' + fruit}}))
    for item, amount in [('bread', 2), ('apple', 1)]:
        added = item == 'bread'
        values = variants + ['chorus_fruit' if added else 'dried_kelp']
        tag.write_text(json.dumps({'values': ['minecraft:' + name for name in values]}))
        recipe.write_text(json.dumps({'type': 'minecraft:crafting_shapeless',
                                      'ingredients': ['#summer_market:orchard', 'minecraft:sugar'],
                                      'result': {'id': 'minecraft:' + item, 'count': amount}}))
        game.command('reload', r'Loaded \d+ advancements')
        act(client, f'BOOK_CHANGE {key} 1 minecraft:{item} {amount}',
            f'FOOD_SEARCH minecraft:chorus_fruit {int(added)}', f'FOOD_SEARCH 紫颂果 {int(added)}',
            f'FOOD_SEARCH minecraft:dried_kelp {int(not added)}', 'FOOD_SEARCH minecraft:carrot 1',
            'SNAP recipe_' + item)
        if pinyin:
            act(client, f'FOOD_SEARCH zisongguo {int(added)}', f'FOOD_SEARCH zsg {int(added)}')
        name = '紫颂果' if added else '干海带'
        term = 'zsg' if added and pinyin else name
        act(client, f'PREVIEW_FOOD {term} {name}', 'SNAP match_' + item, 'PREVIEW_FOOD')
        act(client, 'FOOD_SOURCE ' + values[-1])
        if jei:
            act(client, f'RECIPE_SYNC {1 if added else 2} ' + values[-1])
    game.command('datapack disable "file/chef_test"', r'Loaded \d+ advancements')
    act(client, 'BOOK_CHANGE ' + key + ' 0', 'CLOSE')
    if jei:
        act(client, 'RECIPE_SYNC 3 -')
    game.command('datapack enable "file/chef_test"', r'Loaded \d+ advancements')
    game.command('tick sprint 20', 'Sprint completed')
    act(client, 'CLOSED_BOOK', 'HAT', 'SEARCH ' + key, 'GRID 1 ' + key, 'CLOSE')
    if reliable:
        act(client, 'HAT', 'SEARCH ' + key, 'BOOK_CHANGE ' + key + ' 1 minecraft:apple 1')
        for action, expected in [('remove', '0'), ('restore', '1 minecraft:apple 1')]:
            result = game.command('tlm_live_' + action, r'TLM_PROBE (PASS|FAIL).*')
            require(result[1] == 'PASS', result[0])
            act(client, 'BOOK_CHANGE ' + key + ' ' + expected)
        act(client, 'FOOD_SEARCH minecraft:dried_kelp 1', 'FOOD_SOURCE dried_kelp', 'CLOSE')
        print('PASS Reliable Recipes live removal and undo in an open kitchen without /reload')
    require('LiequanRecipe' not in entity_data_for(game, 'TlmTest', 'SelectedItem'), 'Refresh selected a recipe')


def harvest(game, client):
    # Same owner, client, maid and dependency set as the cookbook check.
    game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')
    game.command('time set 1800', 'Set minecraft:overworld')
    game.send('weather clear')
    game.command('fill 0 79 0 15 79 15 grass_block', 'Successfully filled')
    game.command('fill 4 79 4 12 79 12 dirt_path', 'Successfully filled')
    game.command('fill 5 79 5 11 79 11 spruce_log[axis=x]', 'Successfully filled')
    game.command('fill 6 79 6 10 79 10 farmland[moisture=7]', 'Successfully filled')
    game.command('fill 6 80 6 10 80 10 wheat[age=7]', 'Successfully filled')
    for line in ('3 80 3 3 80 13', '4 80 3 13 80 3'):
        game.command(f'fill {line} oak_fence', 'Successfully filled')
    for x, z in ((3, 3), (3, 8), (8, 3), (13, 3), (3, 13)):
        game.command(f'setblock {x} 81 {z} lantern', 'Changed the block')
    game.command('setblock 12 82 12 stone', 'Changed the block')
    game.command('tp TlmTest 12.5 83 12.5 135 34', 'Teleported')
    game.command(f'tp {MAID} 8.5 80 8.5 -45 0', 'Teleported')
    game.command(f'data merge entity {MAID} ' + '{MaidInventory:{stacks:[]},MaidBaubleInventory:{stacks:[]},'
                 'MaidSchedulePos:{Work:[I;8,80,8],Idle:[I;8,80,8],Sleep:[I;8,80,8],Dimension:"minecraft:overworld"},'
                 '"fabric:attachments":{"touhou_little_maid:config":{boolean_value:511L,pickup_type:"all",sound_freq:1.0f},'
                 '"touhou_little_maid:task":{task_id:"touhou_little_maid:farm",restrict_center:[I;8,80,8],'
                 'restrict_radius:12,schedule:"all"}}}', 'Modified entity data')
    game.command(f'item replace entity {MAID} weapon.mainhand with kaleidoscope_cookery:sickle', 'Replaced')
    act(client, 'FIELD', 'FIELD_SNAP ripe')
    game.command(f'data merge entity {MAID} {{NoAI:0b}}', 'Modified entity data')
    game.command('tick sprint 20', 'Sprint completed')
    game.command('tick freeze', 'The game is frozen')
    act(client, 'FIELD', 'FIELD_SNAP reaped')
    require(entity_data(game, 'MaidInventory.stacks[{id:"minecraft:wheat"}].count') == '25', 'Missing wheat')
    tool = entity_data(game, 'equipment.mainhand')
    require('kaleidoscope_cookery:sickle' in tool and '"minecraft:damage": 1' in tool, tool)
    game.command('tick unfreeze', 'The game is running normally')
    print('PASS visible sickle in hand, 25 wheat harvested with one durability')


def mushrooms(game, client):
    # Same maid and kitchen client, no commands that place the actual mushrooms.
    from utility_smoke import step

    game.command('tick freeze', 'The game is frozen')
    # Let the actual sickle's sweep and wheat particles clear before the hand close-up.
    step(game, 42)
    game.command('fill 6 80 6 10 80 10 air', 'Successfully filled|No blocks were filled')
    game.command('fill 6 79 6 10 79 10 farmersdelight:rich_soil', 'Successfully filled')
    game.command('fill 6 79 8 10 79 8 spruce_log[axis=x]', 'Successfully filled')
    game.command(f'tp {MAID} 8.5 80 8.5 -45 0', 'Teleported')
    game.command('setblock 11 81 11 stone_slab', 'Changed the block')
    game.command('tp TlmTest 11.5 81.5 11.5 135 29', 'Teleported')
    stacks = [{'id': 'minecraft:' + color + '_mushroom', 'count': 10} for color in ('red', 'brown')]
    game.command(f'data merge entity {MAID} ' + json.dumps({'MaidInventory': {'stacks': stacks}}), 'Modified entity data')
    for _ in range(70):
        step(game, 2)
        held = entity_data(game, 'equipment.mainhand')
        if '_mushroom' in held:
            break
    else:
        raise AssertionError('No mushroom equipped')
    step(game, 1)
    name = 'red_mushroom' if 'red_mushroom' in held else 'brown_mushroom'
    act(client, f'WORK_HAND {name} {name}', 'FIELD_SNAP planting')
    game.command('tp TlmTest 12.5 83 12.5 135 34', 'Teleported')
    game.command('setblock 11 81 11 air', 'Changed the block')
    game.command('tick unfreeze', 'The game is running normally')
    for _ in range(15):
        game.command('tick sprint 100', 'Sprint completed')
        if '_mushroom' not in entity_data(game, 'MaidInventory.stacks') and 'sickle' in entity_data(game, 'equipment.mainhand'):
            break
    else:
        raise AssertionError('Mushrooms left unplanted ' + entity_data(game, 'MaidInventory.stacks'))
    game.command('tick freeze', 'The game is frozen')
    step(game, 8)
    act(client, 'MUSHROOMS', 'WORK_HAND sickle sickle', 'FIELD_SNAP mushrooms')
    game.command('tick unfreeze', 'The game is running normally')
    print('PASS client sees 10 red and 10 brown mushrooms planted by the same farmer and the central walkway untouched')


def work_messages(client):
    return re.findall(r'TLM_PROBE work message (\w+) fields=(\d+) maid=(\d+)', client.log.read_text())


def far_worker(game, client):
    from utility_smoke import step

    # Stay vertically above the farm. The worker remains tracked in this same chunk.
    game.command('setblock 8 130 9 stone', 'Changed the block')
    game.command('tp TlmTest 8.5 131 9.5 0 90', 'Teleported')
    step(game, 3)
    act(client, 'FAR_WORKER')
    initial = work_messages(client)
    task = {'task_id': 'touhou_little_maid:collect_liquid', 'schedule': 'all',
            'restrict_radius': 12, 'restrict_center': [8, 80, 9]}
    data = {'fabric:attachments': {'touhou_little_maid:task': task}, 'MaidInventory': {'stacks': []}}
    game.command(f'data merge entity {MAID} ' + json.dumps(data).replace('[8, 80, 9]', '[I;8,80,9]'), 'Modified entity data')
    game.command(f'item replace entity {MAID} weapon.mainhand with minecraft:bucket', 'Replaced')
    step(game, 110)
    act(client, 'FAR_WORKER')
    items = entity_data(game, 'MaidInventory.stacks')
    if game.command(f'execute if data entity {MAID} equipment', 'Test passed|Test failed')[0] == 'Test passed':
        items += entity_data(game, 'equipment')
    require(items.count('"minecraft:water_bucket"') == 1 and '"minecraft:bucket"' not in items, items)
    require(work_messages(client) == initial, 'Work animation sent to a distant observer')
    print('PASS tracked client beyond 48 blocks received no work messages for a second actual draw')


def collector(game, client):
    # Change the working farmer to a collector. The player never touches this tap.
    from utility_smoke import step

    game.command('tick freeze', 'The game is frozen')
    seen = len(work_messages(client))
    game.command('fill 6 80 8 10 80 10 air', 'Successfully filled')
    game.command('fill 6 79 8 10 79 10 spruce_planks', 'Successfully filled')
    for pos, state in [('9 80 8', 'spruce_planks'), ('9 81 8', 'water_cauldron[level=2]'),
                       ('9 80 9', 'cauldron'), ('9 81 9', 'kaleidoscope_tavern:tap[facing=south]')]:
        game.command(f'setblock {pos} {state}', 'Changed the block')
    game.command('tp TlmTest 11.5 82.5 12.5 142 35', 'Teleported')
    game.command('setblock 11 82 12 stone_slab', 'Changed the block')
    game.command(f'tp {MAID} 7.5 80 9.5 -90 0', 'Teleported')
    data = {'fabric:attachments': {'touhou_little_maid:task': {
        'task_id': 'touhou_little_maid:collect_liquid', 'schedule': 'all', 'restrict_radius': 12}},
        'MaidInventory': {'stacks': []}}
    game.command(f'data merge entity {MAID} ' + json.dumps(data), 'Modified entity data')
    game.command(f'item replace entity {MAID} weapon.mainhand with minecraft:bucket', 'Replaced')

    def check_block(pos, state):
        return game.command(f'execute if block {pos} {state}', 'Test passed|Test failed')[0] == 'Test passed'

    for _ in range(40):
        step(game, 3)
        if check_block('9 81 9', 'kaleidoscope_tavern:tap[open=true]'):
            break
    else:
        raise AssertionError('Working maid never opened tap')
    require(check_block('9 80 9', 'minecraft:cauldron'), 'Tap filled too soon')
    step(game, 1)
    act(client, 'FLOWING air', 'WORK_HAND air air', 'FIELD_SNAP opening')
    step(game, 9)
    act(client, 'FLOWING bucket', 'WORK_HAND bucket bucket', 'FIELD_SNAP collecting')
    for _ in range(20):
        step(game, 3)
        if check_block('9 80 9', 'minecraft:cauldron') and check_block('9 81 9', 'kaleidoscope_tavern:tap[open=false]'):
            break
    else:
        raise AssertionError('No filled bucket')
    # The server can freeze on the exact action tick. Vanilla's next equipment update
    # still needs a simulation tick, even though the tap is already closed.
    step(game, 1)
    act(client, 'WORK_HAND water_bucket water_bucket', 'FIELD_SNAP filling')
    step(game, 14)
    act(client, 'WORK_HAND air air')
    require(check_block('9 80 9', 'minecraft:cauldron') and check_block('9 81 8', 'minecraft:water_cauldron[level=2]')
            and check_block('9 81 9', 'kaleidoscope_tavern:tap[open=false]'), 'Unexpected source, tap or sink')
    items = entity_data(game, 'MaidInventory.stacks')
    if game.command(f'execute if data entity {MAID} equipment', 'Test passed|Test failed')[0] == 'Test passed':
        items += entity_data(game, 'equipment')
    require(items.count('"minecraft:water_bucket"') == 1 and '"minecraft:bucket"' not in items, items)
    messages = work_messages(client)[seen:]
    require(not messages, str(messages))
    print('PASS real empty hand at tap, bucket, water bucket, stowed without any temporary overlays')
    print('PASS same visible farmer changed to liquid collection, opened tap, kept source at level 2, one bucket filled')


def pressing(game, client):
    # Follow the same cook in the same world. Only the maid may touch the fruit or the tub.
    from utility_smoke import step

    tub = 'kaleidoscope_tavern:pressing_tub'
    product = 'kaleidoscope_tavern:glow_berries_bucket'
    recipe = tub + '/glow_berries_bucket'
    game.command('fill 6 80 8 10 81 10 air', 'Successfully filled|No blocks were filled')
    game.command('fill 6 79 8 10 79 10 spruce_planks', 'Successfully filled|No blocks were filled')
    game.command('setblock 9 80 9 ' + tub, 'Changed the block')
    if client:
        game.command('setblock 10 80 13 spruce_planks', 'Changed the block')
        game.command('tp TlmTest 10.4 81 13.4 166 20', 'Teleported')
    game.command(f'tp {MAID} 7.5 80 9.5 -90 0', 'Teleported')
    task = {'task_id': 'touhou_little_maid:cooking', 'schedule': 'all',
            'restrict_radius': 12, 'restrict_center': [8, 80, 9]}
    hat = {'id': HAT, 'components': {'minecraft:custom_data': {'LiequanRecipe': recipe, 'LiequanResult': product}}}
    data = {'fabric:attachments': {'touhou_little_maid:task': task}, 'MaidBaubleInventory': {'stacks': [hat]},
            'MaidInventory': {'stacks': [{'id': 'minecraft:glow_berries', 'count': 8}, {'id': 'minecraft:bucket'}]}}
    game.command(f'data merge entity {MAID} ' + json.dumps(data).replace('[8, 80, 9]', '[I;8,80,9]'), 'Modified entity data')
    game.command(f'item replace entity {MAID} weapon.mainhand with minecraft:iron_sword', 'Replaced')
    loaded = airborne = captured = False
    presses = 0
    for _ in range(160):
        step(game, 2)
        state = game.command('data get block 9 80 9', r'has the following block data: (.*)')[1]
        amount = int(re.search(r'\bamount: (\d+)L', state)[1])
        if not loaded:
            if '"minecraft:glow_berries"' not in state:
                require(not amount, 'Juice before berries')
                continue
            require(not amount and 'count: 8' in state, 'Instant juice ' + state)
            loaded = True
            if client:
                act(client, 'TUB 8', 'FIELD_SNAP tub_loaded')
        height = float(entity_data(game, 'Pos[1]').removesuffix('d'))
        if height > 81.15:
            airborne = True
            if client and not captured and presses >= 3 and height > 81.57:
                act(client, 'TUB ' + str(8 - presses), 'FIELD_SNAP tub_jump')
                captured = True
        if amount != presses * 10125:  # one bucket = 81000 Fabric transfer units
            presses += 1
            require(airborne and amount == presses * 10125, 'Skipped a physical press ' + state)
            airborne = False
            print('TUB verified landing', presses, amount // 81, 'mB')
            if presses == 8:
                require('"minecraft:glow_berries"' not in state, 'Unpressed berries left')
                if client:
                    act(client, 'TUB 0', 'FIELD_SNAP tub_full')
                break
    require(presses == 8 and (not client or captured), 'Did not observe eight jumps')
    step(game, 56)
    stock = entity_data(game, 'MaidInventory.stacks')
    require(stock.count('"' + product + '"') == 1 and '"minecraft:bucket"' not in stock
            and '"minecraft:glow_berries"' not in stock and 'iron_sword' in entity_data(game, 'equipment.mainhand'), stock)
    game.command('data get block 9 80 9 amount', 'has the following block data: 0L')
    print('PASS pressing tub, eight airborne jumps, one juice bucket, empty tub and original sword')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jech', action='store_true', help='Test pinyin for late additions to a large item tag')
    parser.add_argument('--jei', action='store_true', help='Test synchronized crafting recipes with JEI on both sides')
    parser.add_argument('--reliable', action='store_true', help='Remove and restore a recipe live with Reliable Recipes')
    parser.add_argument('--without-hotpot', action='store_true', help='Exercise the book without the optional recipe broadcaster')
    options = parser.parse_args()
    optional = []
    if options.jech:
        from pinyin_search import client_mod
        optional.append(client_mod())
    artifact = verify()
    shared = tuple(mod for mod in COMMON if options.jei and mod.name.startswith('jei-'))
    work, port, cp = prepare_server(artifact, 'chef-screen-', shared)
    names = tuple(mod for mod in CORE if not (options.without_hotpot and mod == 'kaleidoscope_grilling-'))
    if options.reliable:
        names += ('reliable_recipes-',)
    pack = stage_pack(work / 'server/mods', names)
    if options.reliable:
        directory = work / 'server'
        api, = (directory / 'mods').glob('fabric-api-*.jar')
        build_probe(directory, [*cp, pack[-1]], api, artifact, 'LiveRecipeProbe', server_side=True)
        shutil.copyfile(directory / 'probe.jar', directory / 'mods/live-test.jar')
    api, = (work / 'server/mods').glob('fabric-api-*.jar')
    extras = (*pack, CLOTH, *shared, *optional)
    build_probe(work, [*fabric('client'), *client_runtime()[1], *extras], api, artifact, 'SettingsProbe',
                extra_mixins=('WorkHandProbeMixin',))
    with server(work, cp, 'kitchen', port) as game:
        setup(game)
        game.command('setblock 9 80 9 farmersdelight:cooking_pot', 'Changed the block')
        with client_session(work, artifact, port, game, 'CHEF', extras=extras, probe='SettingsProbe') as client:
            game.command('clear TlmTest', 'Removed|No items were found')
            game.command('item replace entity TlmTest weapon.mainhand with ' + HAT, 'Replaced a slot')
            grade(game, client)
            live_menu(game, client, options.jech, options.jei, options.reliable)
            act(client, 'HAT', 'GRID 40', 'LAYOUT 480 360', 'SNAP book', 'SCALE 3', 'LAYOUT 320 240',
                'SNAP compact', 'DETAIL_SCROLL', 'SNAP compact_end', 'SCALE 2', 'LAYOUT 480 360', 'SCROLL', 'GRID 40',
                'SEARCH farmersdelight:cooking/dog_food', 'GRID 1 farmersdelight:cooking/dog_food',
                'SOURCE_NAME 1', 'GRID 1 kaleidoscope_cookery:millstone/bone_meal_from_bone',
                'SOURCE_RIGHT', 'GRID 1 farmersdelight:cooking/dog_food',
                'SOURCE 1', 'GRID 1 kaleidoscope_cookery:millstone/bone_meal_from_bone',
                'SOURCE 0', 'GRID 1 kaleidoscope_cookery:chopping_board/bone_from_cod',
                'LAYOUT 480 360', 'SNAP source')
            # Only counts have changed. A full recipe reload also shifts indices, without removing this path.
            game.command('give TlmTest minecraft:cod', 'Gave')
            act(client, 'FRESH', 'GRID 1 kaleidoscope_cookery:chopping_board/bone_from_cod', 'CHEF_PATH 2')
            game.command('datapack disable "file/chef_test"', r'Loaded \d+ advancements')
            act(client, 'CHEF_PATH_NEW 2', 'GRID 1 kaleidoscope_cookery:chopping_board/bone_from_cod',
                'SOURCE_BACK', 'GRID 1 kaleidoscope_cookery:millstone/bone_meal_from_bone', 'CHEF_PATH 1')
            game.command('datapack enable "file/chef_test"', r'Loaded \d+ advancements')
            act(client, 'CHEF_PATH_NEW 1', 'GRID 1 kaleidoscope_cookery:millstone/bone_meal_from_bone',
                'SOURCE_BACK', 'GRID 1 farmersdelight:cooking/dog_food', 'SEARCH ' + RECIPE,
                'GRID 1 ' + RECIPE, 'FRESH', 'GRID 1 ' + RECIPE, 'LAYOUT 480 360', 'SNAP missing', 'CHOOSE')
            client.expect('TLM_SETTINGS msg panel.touhou_little_maid.chef.selected')
            act(client, 'BIND')
            client.expect('TLM_SETTINGS msg panel.touhou_little_maid.chef.bound')
            held = entity_data_for(game, 'TlmTest', 'SelectedItem')
            require(RECIPE in held and 'LiequanStation' in held and 'LiequanResult' in held, held)
            game.command('give TlmTest farmersdelight:rice 2', 'Gave')
            game.command('give TlmTest minecraft:bowl 2', 'Gave')
            act(client, 'HAT', 'FILTER', 'GRID 1 ' + RECIPE, 'LAYOUT 480 360', 'SNAP stocked',
                'UNBIND', 'GRID 40', 'UNSELECT', 'GRID 40', 'CLOSE')
            cleared = entity_data_for(game, 'TlmTest', 'SelectedItem')
            require(RECIPE not in cleared and 'LiequanStation' not in cleared and 'LiequanResult' not in cleared, cleared)
            tap(game, client)
            data = {'fabric:attachments': {'touhou_little_maid:task': {'task_id': 'touhou_little_maid:cooking', 'schedule': 'all'}},
                    'MaidBaubleInventory': {'stacks': [{'id': HAT}, {'id': HAT}]},
                    'MaidInventory': {'stacks': [{'id': 'minecraft:bowl'}, {'id': 'farmersdelight:rice'}]}}
            game.command(f'data merge entity {MAID} ' + json.dumps(data), 'Modified entity data')
            act(client, 'OPEN empty', 'TASK', 'COOKBOOK', 'GRID 40', 'HAT_NEXT', 'GRID 40', 'SEARCH ' + RECIPE,
                'FILTER', 'GRID 1 ' + RECIPE, 'LAYOUT 480 360', 'SNAP maid',
                'BOOK_CHANGE ' + RECIPE + ' 1 farmersdelight:cooked_rice 1 2')
            game.command('datapack disable "file/chef_test"', r'Loaded \d+ advancements')
            act(client, 'GRID 1 ' + RECIPE, 'CHOOSE')
            client.expect('TLM_SETTINGS msg panel.touhou_little_maid.chef.selected')
            require(RECIPE in entity_data(game, 'MaidBaubleInventory.stacks[1]'), 'Wrong hat updated')
            require(RECIPE not in entity_data(game, 'MaidBaubleInventory.stacks[0]'), 'First hat changed')
            harvest(game, client)
            start = len(work_messages(client))
            mushrooms(game, client)
            messages = work_messages(client)[start:]
            require(not messages, 'Unexpected temporary planting hand overrides ' + str(messages))
            print('PASS real mushroom equipment and sickle restored, no temporary hand messages')
            collector(game, client)
            far_worker(game, client)
            pressing(game, client)
            game.command('tick unfreeze', 'The game is running normally')
    print('PASS real chef grid, compact rows, scroll, search, nested recipes, right click and back, supply filters, station binding and second worn hat')


if __name__ == '__main__':
    run()
