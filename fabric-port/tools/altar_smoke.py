"""Craft Forge reference recipes and Fabric variants with one reconnecting survival player."""

import json
import re

from advancement_checks import ALTAR, SPAWN, progression
from compare_recipes import expected_recipes, forge_recipes
from smoke import (EXPERIENCE, HAND, MAID, MAID_COUNT, POWER, TestClients, client_session, entity_data,
                   entity_data_for, inventory_count, prepare_entity_chunk, prepare_server, require, server, verify)
from sound_profile_smoke import VOICE, profile_tag
from storage_smoke import FILM, INFO, conflict, retry

POSTS = ('4 82 6', '11 82 6', '4 82 9', '11 82 9', '6 82 11', '9 82 11')
# Include the full 16x16 platform and preview target, not ambient drops on the plains at Y=-60.
PLATFORM_ITEMS = '@e[type=minecraft:item,x=8,y=80,z=8,distance=..16]'
UID = '[I; 26, 2, 28, 1234]'
MATERIALS = ('minecraft:lapis_lazuli', 'minecraft:gold_ingot', 'minecraft:redstone', 'minecraft:iron_ingot', 'minecraft:coal')
SAMPLES = {
    '#touhou_little_maid:altar/shulker_boxes': 'blue_shulker_box', '#touhou_little_maid:altar/bundles': 'red_bundle',
    '#c:chests/wooden': 'chest', '#c:crops/nether_wart': 'nether_wart', '#c:dusts/redstone': 'redstone',
    '#c:ender_pearls': 'ender_pearl', '#c:feathers': 'feather', '#c:gems/diamond': 'diamond',
    '#c:gems/emerald': 'emerald', '#c:gems/lapis': 'lapis_lazuli', '#c:glass_panes': 'glass_pane',
    '#c:gunpowders': 'gunpowder', '#c:ingots/gold': 'gold_ingot', '#c:ingots/iron': 'iron_ingot',
    '#c:nuggets/gold': 'gold_nugget', '#c:obsidians/normal': 'obsidian', '#c:rods/wooden': 'stick',
    '#c:storage_blocks/quartz': 'quartz_block', '#minecraft:fishes': 'cod', '#minecraft:planks': 'oak_planks',
    '#minecraft:wool': 'white_wool', '#minecraft:wool_carpets': 'red_carpet'
}
# A second member of each tag is added only by the temporary world, not by the mod.
EXTENDED_CAMERA = ('minecraft:smooth_quartz', 'minecraft:obsidian', 'minecraft:quartz_block',
                   'minecraft:smooth_quartz', 'minecraft:obsidian', 'minecraft:quartz_block')


def sample(key, result):
    if not key.startswith('#'):
        return key
    if key.startswith('#c:dyes/'):
        return 'minecraft:' + key.split('/')[-1] + '_dye'
    if key == '#touhou_little_maid:maid_bed':
        return 'touhou_little_maid:' + ('white' if 'pink' in result else 'pink') + '_maid_bed'
    return 'minecraft:' + SAMPLES[key]


def slot(game, column, field=FILM):
    result = game.command(f'data get block {POSTS[column]} {field}',
                          r'has the following block data: (.*)|Found no elements.*|The target block is not a block entity')
    require(result[1] is not None, f'Cannot read altar post {column}: {result[0]}')
    return result[1]


def posts(game, materials=()):
    for i in range(6):
        stack = slot(game, i)
        expected = materials[i] if i < len(materials) else None
        ok = f'id: "{expected}"' in stack and 'count: 1' in stack if expected else stack == '{}'
        require(ok, f'Post {i}: expected {expected}, got {stack}')


def request(game, client, command):
    client.send(command)
    client.expect(r'TLM_ALTAR done ' + re.escape(command) + '$', 20)
    # The probe acknowledges the send, not the action on the server.
    game.command('tick sprint 10', 'Sprint completed')


def click(game, client, column, item=None):
    if item:
        game.command(HAND + item, 'Replaced a slot')
    request(game, client, f'POST {column} {(item or "minecraft:air").split("[")[0]}')


def set_power(game, client, cost):
    game.command(f'tlm power set TlmTest {cost}', 'power point has changed')
    client.expect('TLM_ALTAR client power=' + re.escape(str(cost)) + '$', 10)


def paid(game, client, remaining=0.0):
    client.expect('TLM_ALTAR client power=' + re.escape(str(remaining)) + '$', 10)
    require(entity_data_for(game, 'TlmTest', POWER) == f'{remaining}f', 'Wrong server balance')
    posts(game)


def platform_drops(game):
    return int(game.command('execute if entity ' + PLATFORM_ITEMS, r'Test passed. Count: (\d+)|Test failed')[1] or 0)


def collect(game, result):
    # Bring any ground output into pickup range; never grant a copy of the expected result.
    game.send('tp ' + PLATFORM_ITEMS + ' TlmTest')
    game.command('tick sprint 40', 'Sprint completed')
    require(inventory_count(game, result) == 1, f'Expected exactly one {result}')
    require(platform_drops(game) == 0, 'Extra dropped item after synthesis')


def setup_altar(game, client):
    game.command('tp TlmTest 8 80 8 180 0', 'Teleported')
    request(game, client, 'TAGS DEFAULT')
    game.send('clear TlmTest')
    game.send('tlm maid_num set TlmTest 1')
    game.send('tlm power set TlmTest 0')
    click(game, client, -1, 'touhou_little_maid:hakurei_gohei')
    require(all(slot(game, i, 'CanPlaceItem') == '1b' for i in range(6)), 'Missing ingredient posts')
    click(game, client, 0, 'touhou_little_maid:maid_backpack_middle')
    click(game, client, 1, 'minecraft:furnace')
    posts(game, ['touhou_little_maid:maid_backpack_middle', 'minecraft:furnace'])
    click(game, client, 1)
    require(inventory_count(game, 'minecraft:furnace') == 1, 'Withdrawal failed')
    set_power(game, client, 1.2)
    request(game, client, 'POST 1 minecraft:furnace')
    paid(game, client, 1.0)
    collect(game, 'touhou_little_maid:furnace_backpack')
    print('PASS: gohei formed six posts, power refusal, withdrawal, furnace backpack and synchronized cost')


def refused_revival(game, client):
    client.expect(r'TLM_ALTAR refused message\.touhou_little_maid\.altar\.craft_failed')
    progression(game)
    require(entity_data_for(game, 'TlmTest', POWER) == '1.0f', 'Conflict consumed power')
    posts(game, (*MATERIALS, 'touhou_little_maid:film'))
    require(slot(game, 5, FILM + '.' + INFO + '.UUID') == UID, 'Changed film identity')
    require(slot(game, 5, f'{FILM}.{INFO}.{VOICE}') == '"custom-test"', 'Conflict changed film voice')
    require(game.command('execute if entity @e[type=touhou_little_maid:maid]', 'Test passed|Test failed')[0]
            == 'Test failed', 'Conflict created a replacement maid')
    click(game, client, 5)
    require(inventory_count(game, 'touhou_little_maid:film') == 1, 'Film not recoverable')


def legacy_revival(game, client):
    owner = entity_data_for(game, 'TlmTest', 'UUID')
    # Older films may have the only copy of a stack rejected by a changed blacklist.
    old = ('{id:"touhou_little_maid:maid",Tags:["tlm_test"],NoAI:1b,Owner:' + owner + ',UUID:' + UID +
           ',MaidInventory:{stacks:[{id:"minecraft:diamond",count:3}' + ',{}' * 35 + ']},"fabric:attachments":'
           '{' + profile_tag('custom-test') + ','
           '"touhou_little_maid:stats":{struck_by_lightning:0b,favorability:42,experience:17,hunger:0}}}')
    for i, item in enumerate(MATERIALS):
        click(game, client, i, item)
    conflict(game, UID)
    click(game, client, 5, 'touhou_little_maid:film[touhou_little_maid:maid_info=' + old + ']')
    refused_revival(game, client)
    retry(game)

    # Reuse that exact film. This UUID has no maid index, and no visible claimant in either dimension.
    nether = 'execute in minecraft:the_nether run '
    pos = '2056 80 2056'
    stand = '@e[type=minecraft:armor_stand,tag=tlm_hidden,x=2056,y=80,z=2056,distance=..2,limit=1]'
    require(game.command(nether + 'execute if loaded ' + pos, 'Test passed|Test failed')[0] == 'Test failed',
            'Remote Nether chunk already loaded')
    game.command(nether + 'summon minecraft:armor_stand 2056.5 80 2056.5 {Tags:["tlm_hidden"],NoGravity:1b,UUID:'
                 + UID + '}', 'Summoned new')
    require(game.command(nether + 'execute if entity ' + stand, 'Test passed|Test failed')[0] == 'Test failed',
            'Expected a hidden UUID claimant')
    request(game, client, 'POST 5 touhou_little_maid:film')
    refused_revival(game, client)
    game.command(nether + 'forceload add 2056 2056', 'to be force loaded')
    prepare_entity_chunk(game, pos, prefix=nether)
    require(game.command(nether + f'data get entity {stand} UUID', r'has the following entity data: (.*)')[1] == UID,
            'Lost Nether UUID claimant')
    game.command(nether + 'kill ' + stand, 'Killed')
    game.command(nether + 'forceload remove 2056 2056', 'Unmarked chunk')
    request(game, client, 'POST 5 touhou_little_maid:film')
    paid(game, client, 0.5)
    progression(game, ALTAR)
    require(entity_data_for(game, 'TlmTest', MAID_COUNT) == '1', 'Changed owner count')
    require(entity_data(game, 'UUID') == UID and entity_data(game, 'Owner') == owner, 'Replaced identity')
    require(entity_data(game, EXPERIENCE) == '0', 'Legacy film restored already dropped XP')
    require(entity_data(game, VOICE) == '"custom-test"', 'Legacy film lost custom voice')
    require(entity_data(game, 'MaidInventory.stacks[{id:"minecraft:diamond"}].count') == '3',
            'Legacy film lost untransferred inventory')
    require(entity_data(game, '"fabric:attachments"."touhou_little_maid:stats".favorability') == '42',
            'Film lost favorability')
    game.command(f'tp {MAID} 1.5 80 1.5 0 0', 'Teleported')
    print('PASS: six materials and power preserved on visible and hidden Nether conflicts, same film revived at exact cost')


def finish_item(game, client, result, cost, materials, rejected=None):
    last = len(materials) - 1
    if rejected:
        posts(game, [*materials[:-1], rejected])
        require(entity_data_for(game, 'TlmTest', POWER) == f'{cost}f', f'Charged wrong inputs: {result}')
        require(inventory_count(game, result) == 0, f'Crafted with wrong material: {result}')
        require(platform_drops(game) == 0, f'Dropped an item for rejected inputs: {result}')
        click(game, client, last)
        require(inventory_count(game, rejected) == 1, f'Could not recover wrong material: {result}')
        posts(game, materials[:-1])
    click(game, client, last, materials[-1])
    paid(game, client)
    collect(game, result)


def altar_items(game, client, recipes):
    # Replace just one ingredient at a time. The same five items must still work on correction.
    bad = {'extinguisher': ('minecraft:iron_ingot', 'minecraft:orange_dye'),
           'camera': ('minecraft:quartz_block', 'minecraft:smooth_quartz'),
           'recall_bell': ('minecraft:recovery_compass', 'minecraft:compass'),
           'ibuki_gourd': ('minecraft:heart_of_the_sea', 'minecraft:prismarine_crystals'),
           'mini_hakkero': ('minecraft:netherite_ingot', 'minecraft:netherite_scrap'),
           'alice_doll': ('minecraft:totem_of_undying', 'minecraft:gold_ingot'),
           'inventory_astrolabe': ('minecraft:recovery_compass', 'minecraft:compass'),
           'mute_bauble': ('minecraft:clay_ball', 'minecraft:white_wool'),
           'nimble_fabric': ('minecraft:white_wool', 'minecraft:ender_pearl')}
    checked = 1  # Furnace backpack already checked at insufficient and sufficient power.
    for (kind, result), (count, cost, inputs) in recipes.items():
        if kind != 'altar' or result in ('touhou_little_maid:maid', 'touhou_little_maid:box',
                                         'minecraft:lightning_bolt', 'touhou_little_maid:furnace_backpack'):
            continue
        if result == 'touhou_little_maid:scarlet_chef_hat':
            continue  # This world deliberately has no Kaleidoscope Cookery.
        require(count == 1, f'Review result count: {result}')
        name = result.split(':')[1]
        if cost == 'max':
            cost = 5.0  # This world uses the default player cap.
        # Interleave inputs to exercise the old 1+1 shortcut and unordered six-post matching.
        materials = [sample(k, result) for i in range(max(inputs.values())) for k in inputs if i < inputs[k]]
        wrong = bad.get(name)
        if name.endswith('_maid_bed'):
            wrong = (materials[0], 'minecraft:red_wool')
            materials[1] = 'minecraft:birch_planks'
        elif 'minecraft:obsidian' in materials and not wrong:
            wrong = ('minecraft:obsidian', 'minecraft:crying_obsidian')
        if wrong:
            materials.remove(wrong[0])
            materials.append(wrong[0])
        game.send('clear TlmTest')
        set_power(game, client, cost)
        for i, item in enumerate(materials[:-1]):
            click(game, client, i, item)
        if wrong:
            posts(game, materials[:-1])
            click(game, client, len(materials) - 1, wrong[1])
        finish_item(game, client, result, cost, materials, wrong and wrong[1])
        print('PASS: altar', name, 'cost', cost, 'rejected', wrong and wrong[1])
        checked += 1
    require(checked == 51, f'Unexpected altar item count: {checked}')


def reload_tags(game, client, work):
    pack = work / 'server/world/datapacks/tlm_test_tags'
    tags = pack / 'data/c/tags/item'
    (tags / 'storage_blocks').mkdir(parents=True)
    (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Temporary ingredient extensions',
                                                          'min_format': [107, 1], 'max_format': [107, 1]}}))
    (tags / 'storage_blocks/quartz.json').write_text(json.dumps({'values': ['minecraft:smooth_quartz']}))
    (tags / 'leathers.json').write_text(json.dumps({'values': ['minecraft:rabbit_hide']}))
    game.command('reload', r'Loaded \d+ recipes')
    request(game, client, 'TAGS APPEND')
    print('PASS: 54 synchronized recipes, quartz and leather extensions visible after reload')
    return tags / 'storage_blocks/quartz.json'


def replace_quartz(game, client, quartz):
    # The same control must be detectable near the preview and left untouched below the platform.
    game.command('summon minecraft:item 2 81 4 {Tags:["tlm_scope"],Item:{id:"minecraft:egg",count:1}}', 'Summoned new')
    require(platform_drops(game) == 1, 'Did not detect an extra drop at the preview target')
    game.command('tp @e[type=minecraft:item,tag=tlm_scope] 8 -59 8', 'Teleported')
    require(platform_drops(game) == 0, 'Included an unrelated drop below the platform')
    normal, smooth = 'minecraft:quartz_block', 'minecraft:smooth_quartz'
    for phase, before, after in [('REPLACE', normal, smooth), ('DEFAULT', smooth, normal)]:
        game.send('clear TlmTest')
        set_power(game, client, 0.2)
        # Leave a previously valid offering on the altar while the server changes the tag.
        click(game, client, 5, before)
        posts(game, [None] * 5 + [before])
        if phase == 'REPLACE':
            quartz.write_text(json.dumps({'replace': True, 'values': [smooth]}))
            game.command('reload', r'Loaded \d+ recipes')
        else:
            game.command('datapack disable "file/tlm_test_tags"', r'Loaded \d+ recipes')
        request(game, client, 'TAGS ' + phase)
        posts(game, [None] * 5 + [before])
        materials = (after, 'minecraft:obsidian', after) * 2
        for i, item in enumerate(materials[:-1]):
            click(game, client, i, item)
        finish_item(game, client, 'touhou_little_maid:camera', 0.2, materials, before)
        print(f'PASS: {phase} kept six offerings and power, recovered {before}, accepted {after}: one camera for 0.2')
    require(game.command('execute if entity @e[type=minecraft:item,tag=tlm_scope,x=8,y=-60,z=8,distance=..3]',
                         'Test passed|Test failed')[0] == 'Test passed', 'Collected the distant control')
    print('PASS: local egg detected, same egg below platform untouched after both camera crafts')


def crafting_table(game, client, recipes):
    game.command('setblock 8 80 6 minecraft:crafting_table', 'Changed the block')
    game.send('clear TlmTest')
    request(game, client, 'OPEN')
    checked = 0
    for (kind, result), (count, _, inputs) in recipes.items():
        if kind == 'altar':
            continue
        keys = [key for row in inputs for key in row] if kind == 'minecraft:crafting_shaped' else list(inputs.elements())
        game.send('clear TlmTest')
        if result == 'touhou_little_maid:entity_id_copy':
            game.command(HAND + 'minecraft:rabbit_hide', 'Replaced a slot')
            request(game, client, 'GRID 0 minecraft:rabbit_hide')
            game.command(HAND + 'minecraft:paper', 'Replaced a slot')
            request(game, client, 'GRID 1 minecraft:paper')
            request(game, client, 'TAKE minecraft:air')
            require(inventory_count(game, result) == 0, 'Accepted extra #c:leathers member')
            keys = ['minecraft:leather']  # swap the rabbit hide back out, keeping the same paper
        for i, key in enumerate(keys):
            if key:
                ingredient = sample(key, result)
                game.command(HAND + ingredient, 'Replaced a slot')
                request(game, client, f'GRID {i} {ingredient}')
        request(game, client, 'TAKE ' + result)
        require(inventory_count(game, result) == count, f'Wrong crafting result: {result}')
        if result == 'touhou_little_maid:entity_id_copy':
            require(inventory_count(game, 'minecraft:rabbit_hide') == 1, 'Rabbit hide missing on correction')
        print('PASS: table', result)
        checked += 1
    request(game, client, 'CLOSE')
    require(checked == 12, f'Unexpected crafting table recipe count: {checked}')


def special_outputs(game, client):
    game.send('clear TlmTest')
    game.send('weather clear')
    set_power(game, client, 0.2)
    for i, item in enumerate(('minecraft:gunpowder', 'minecraft:blaze_powder') * 3):
        click(game, client, i, item)
    paid(game, client)
    request(game, client, 'BOLT')
    progression(game, ALTAR)
    require(inventory_count(game, 'minecraft:cake') == 0, 'Cake before first box')
    passenger = boxed_maid(game, client)
    progression(game, ALTAR, SPAWN)
    require(inventory_count(game, 'minecraft:cake') == 1 and platform_drops(game) == 0, 'Expected only one cake')
    game.command('clear TlmTest minecraft:cake 1', 'Removed 1 item')
    return passenger


def boxed_maid(game, client):
    set_power(game, client, 0.5)
    for i, item in enumerate((*MATERIALS, 'minecraft:diamond')):
        click(game, client, i, item)
    paid(game, client)
    require(game.command('execute if entity @e[type=touhou_little_maid:box]', r'Test passed. Count: (\d+)|Test failed')[1]
            == '1', 'Expected one box')
    box = '@e[type=touhou_little_maid:box,limit=1]'
    require(entity_data_for(game, box, 'Passengers[0].id') == '"touhou_little_maid:maid"', 'Missing passenger')
    print('PASS: one box with maid passenger')
    return entity_data_for(game, box, 'Passengers[0].UUID')


def repeat_box(game, client):
    game.send('clear TlmTest')
    progression(game, ALTAR, SPAWN)
    set_power(game, client, 0.5)
    for i, item in enumerate((*MATERIALS, 'minecraft:diamond')):
        click(game, client, i, item)
    paid(game, client)
    require(game.command('execute if entity @e[type=touhou_little_maid:box]', r'Test passed. Count: (\d+)|Test failed')[1]
            == '2', 'Second box was not crafted')
    progression(game, ALTAR, SPAWN)
    require(inventory_count(game, 'minecraft:cake') == 0 and platform_drops(game) == 0, 'Repeat cake after restart')
    print('PASS: altar and box progression persisted; two paid boxes, only the first granted a cake')


def creative_preview(game, client, work):
    placeholder = 'touhou_little_maid:entity_placeholder'
    box = 'touhou_little_maid:spawn_box'
    boxed = 'touhou_little_maid:box'
    markers = {'c:storage_blocks/quartz': 'minecraft:item', 'minecraft:planks': 'minecraft:cow'}
    camera = 'touhou_little_maid:altar_recipe/camera'
    game.command('tp TlmTest 2.5 80 2.5 0 20', 'Teleported')
    game.send('clear TlmTest')

    def check_result(keys, creative, master, face, created, retained):
        boxes = game.command('execute if entity @e[type=touhou_little_maid:box]', r'Test passed. Count: (\d+)|Test failed')
        require(boxes[1] == ('3' if created else '2'), f'Unexpected preview spawn: {keys}, {creative}, {master}, {face}')
        require(inventory_count(game, placeholder) == 1 and inventory_count(game, 'touhou_little_maid:camera') == 0,
                'Lost preview or created a free altar item')
        require(platform_drops(game) == 0, 'Preview dropped an item')
        if retained is not None:
            require(entity_data_for(game, 'TlmTest', 'SelectedItem') == retained, 'Using preview changed the held stack')

    def use(keys, creative, master, *, face='UP', retained=None):
        # The held model is deliberately unrelated. Only the current server recipe can choose the output.
        if retained is None:
            stack = placeholder + '[minecraft:item_model="minecraft:light",minecraft:recipes=' + json.dumps(keys) + ']'
            game.command(HAND + stack, 'Replaced a slot')
        else:
            require(entity_data_for(game, 'TlmTest', 'SelectedItem') == retained, 'Reload changed the held preview')
        request(game, client, f'PREVIEW {creative} {master} {",".join(keys) or "none"} {face}')
        check_result(keys, creative, master, face, False, retained)

    def delayed(previous, current, *, revoke=False):
        client.command('WAIT_PREVIEW ' + previous, 'TLM_ALTAR waiting ' + re.escape(previous) + '$')
        if revoke:
            game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
        else:
            command = 'reload' if current != boxed else 'datapack disable "file/tlm_test_preview"'
            game.command(command, r'Loaded \d+ advancements')
            # Each revision contributes the held placeholder to a distinct tag. Loading logs alone
            # can precede application; check live server tag membership before releasing the click.
            for tag, phase in markers.items():
                result = game.command('execute if items entity TlmTest weapon.mainhand #' + tag,
                                      'Test passed|Test failed')[0]
                require((result == 'Test passed') == (phase == current), f'Unapplied preview pack: {tag} {result}')
        require(entity_data_for(game, 'TlmTest', 'SelectedItem') == held, 'Held stack changed during pause')
        print('PREVIEW server', current, 'master', not revoke, flush=True)
        client.command('USE_PREVIEW', 'TLM_ALTAR clicked with ' + re.escape(previous) + ' master=true')
        client.expect('TLM_ALTAR preview fence', 10)
        check_result([box], True, not revoke, 'UP', not revoke and current == boxed, held)
        request(game, client, 'MASTER False' if revoke else f'OUTPUT {box} {current}')
        print('PASS: stale preview', previous, '->', current, 'revoked', revoke, flush=True)

    use([box], False, False)
    game.command('gamemode creative TlmTest', 'Creative Mode')
    use([box], True, False)
    game.command('gamemode survival TlmTest', 'Survival Mode')
    game.command('op TlmTest', 'Made TlmTest a server operator')
    use([box], False, False)
    game.command('gamemode creative TlmTest', 'Creative Mode')
    for keys in ([], ['tlm_test:missing'], [camera], ['minecraft:stick'], [box, camera]):
        use(keys, True, True)
    use([box], True, True, face='NORTH')
    # Keep the SAME stack across all three changes, including a now-forbidden item recipe.
    game.command(HAND + placeholder + f'[minecraft:item_model="{box}",minecraft:recipes=["{box}"]]', 'Replaced a slot')
    held = entity_data_for(game, 'TlmTest', 'SelectedItem')
    request(game, client, f'OUTPUT {box} {boxed}')
    delayed(boxed, boxed, revoke=True)
    game.command('op TlmTest', 'Made TlmTest a server operator')
    request(game, client, 'MASTER True')
    pack = work / 'server/world/datapacks/tlm_test_preview'
    override = pack / 'data/touhou_little_maid/recipe/spawn_box.json'
    override.parent.mkdir(parents=True)
    (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Temporary same-key preview',
                                                          'min_format': [107, 1], 'max_format': [107, 1]}}))
    previous = boxed
    for entity in ('minecraft:item', 'minecraft:cow'):
        override.write_text(json.dumps({'type': 'touhou_little_maid:altar_recipe', 'entity': entity, 'power': 0.2,
                                        'ingredients': ['minecraft:sponge', 'minecraft:clock'],
                                        'result': {'id': 'touhou_little_maid:camera'}}))
        for tag, phase in markers.items():
            namespace, path = tag.split(':')
            marker = pack / 'data' / namespace / 'tags/item' / (path + '.json')
            marker.parent.mkdir(parents=True, exist_ok=True)
            marker.write_text(json.dumps({'values': [placeholder] if entity == phase else []}))
        delayed(previous, entity)
        previous = entity
        if entity == 'minecraft:item':
            use([box], True, True, retained=held)  # Also reject the synchronized item recipe.
        cows = game.command('execute if entity @e[type=minecraft:cow,x=2,y=80,z=4,distance=..2]',
                            r'Test passed. Count: (\d+)|Test failed')[1]
        require(cows == ('1' if entity == 'minecraft:cow' else None), f'Unexpected cow count for {entity}: {cows}')
    delayed(previous, boxed)
    nearby = '@e[type=touhou_little_maid:box,x=2,y=80,z=4,distance=..2,limit=1]'
    require(entity_data_for(game, nearby, 'Passengers[0].id') == '"touhou_little_maid:maid"', 'No new passenger')
    require(entity_data_for(game, 'TlmTest', POWER) == '0.0f', 'Creative preview changed power')
    print('PASS: same held spawn_box preview: item refused, one cow, restored one box with maid, stack and power unchanged')
    game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
    game.command('gamemode survival TlmTest', 'Survival Mode')
    print('PASS: creative operator and top face required, malformed, absent and item recipes rejected, one new boxed maid')


def run():
    artifact = verify()
    recipes = expected_recipes(forge_recipes())
    work, port, cp = prepare_server(artifact, 'altar-')
    with TestClients() as clients:
        with server(work, cp, 'altar-server', port, clients=clients) as game:
            game.command('forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game)
            game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
            game.command('place template touhou_little_maid:altar_south 4 80 4', 'Loaded template "touhou_little_maid:altar_south"')
            with client_session(work, artifact, port, game, 'ALTAR') as client:
                setup_altar(game, client)
                progression(game)
                legacy_revival(game, client)
                altar_items(game, client, recipes)
                quartz = reload_tags(game, client, work)
                crafting_table(game, client, recipes)
                passenger = special_outputs(game, client)
                set_power(game, client, 0.2)
                for i, item in enumerate(EXTENDED_CAMERA[:-1]):
                    click(game, client, i, item)
                posts(game, EXTENDED_CAMERA[:-1])
        with server(work, cp, 'altar-restart', port, clients=clients) as game:
            prepare_entity_chunk(game)
            require(entity_data(game, 'UUID') == UID and entity_data(game, VOICE) == '"custom-test"',
                    'Altar revival lost identity or custom voice on restart')
            posts(game, EXTENDED_CAMERA[:-1])
            require(entity_data_for(game, '@e[type=touhou_little_maid:box,limit=1]', 'Passengers[0].UUID') == passenger,
                    'Box passenger changed across restart')
            with client_session(work, artifact, port, game, 'ALTAR') as client:
                game.command('tp TlmTest 8 80 8 180 0', 'Teleported')
                request(game, client, 'TAGS APPEND')
                progression(game, ALTAR, SPAWN)
                require(inventory_count(game, 'minecraft:cake') == 0, 'Cake reissued on login')
                require(entity_data_for(game, 'TlmTest', POWER) == '0.2f', 'Unspent power changed across restart')
                click(game, client, 5, EXTENDED_CAMERA[-1])
                paid(game, client)
                collect(game, 'touhou_little_maid:camera')
                replace_quartz(game, client, quartz)
                repeat_box(game, client)
                creative_preview(game, client, work)
    require(clients.sessions == 2 and len(clients.players) == 1, 'Did not reuse player across restart')
    print('PASS: 54 altar and 12 table recipes, reloaded tags, five saved posts, boxed maid, one headless client JVM')


if __name__ == '__main__':
    run()
