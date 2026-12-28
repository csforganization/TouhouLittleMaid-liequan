"""Change a real Farmer's Delight cooking pot recipe after its first ingredient was inserted."""
import argparse
import json
import re

from compat_smoke import resident
from pack_fixture import stage_work_mods
from smoke import entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from utility_smoke import step

DISH = 'farmersdelight:cooked_rice'
TESTS = ['unchanged', 'removed', 'replaced', 'new_vessel', 'new_input', 'lost_tag', 'expanded_tag', 'tampered']
FIRST = ['emerald', 'diamond', 'quartz', 'flint', 'iron_nugget', 'lapis_lazuli', 'gold_nugget', 'copper_ingot']
RESUME = {'unchanged', 'expanded_tag'}
OTHER = 'minecraft:amethyst_shard'


def worker(tag):
    return '@e[type=touhou_little_maid:maid,tag=' + tag + ',limit=1]'


def read(game, tag, field):
    return entity_data_for(game, worker(tag), field)


def pan(game, index):
    return game.command(f'data get block {5 + index * 11} 80 6', r'has the following block data: (.*)')[1]


def recipe(folder, index, changed):
    name = TESTS[index]
    path = folder / (name + '.json')
    if changed and name == 'removed':
        path.unlink()
        return
    second = 'minecraft:gold_ingot' if name == 'new_input' and changed else 'minecraft:sugar'
    if name in ('lost_tag', 'expanded_tag'):
        second = '#summer_market:' + name
        tags = folder.parent / 'tags/item'
        tags.mkdir(parents=True, exist_ok=True)
        values = ['minecraft:sugar']
        if changed:
            values = ['minecraft:honeycomb'] if name == 'lost_tag' else values + ['minecraft:honeycomb']
        (tags / (name + '.json')).write_text(json.dumps({'values': values}))
    result = 'minecraft:mushroom_stew' if name == 'replaced' and changed else DISH
    contents = {'type': 'farmersdelight:cooking', 'cookingtime': 120, 'experience': 0.35,
                'ingredients': ['minecraft:' + FIRST[index], second], 'result': {'id': result}}
    if name == 'new_vessel' and changed:
        contents['container'] = {'id': 'minecraft:glass_bottle'}
    path.write_text(json.dumps(contents))


def start(game, index):
    name = TESTS[index]
    x = 4 + index * 11
    game.command(f'setblock {x + 1} 79 6 minecraft:magma_block', 'Changed the block')
    game.command(f'setblock {x + 1} 80 6 farmersdelight:cooking_pot', 'Changed the block')
    resident(game, name, 'cooking', x, 6)
    recipe_id = 'summer_market:' + name
    hat = {'id': 'touhou_little_maid:scarlet_chef_hat', 'components': {'minecraft:custom_data': {
        'LiequanRecipe': recipe_id, 'LiequanResult': DISH, 'LiequanStation': {
            'dimension': 'minecraft:overworld', 'pos': [x + 1, 80, 6]}}}}
    data = {'NoAI': False, 'MaidBaubleInventory': {'stacks': [hat]}, 'MaidInventory': {
        'stacks': [{'id': 'minecraft:' + item, 'count': 1} for item in (FIRST[index], 'sugar', 'bowl', 'glass_bottle', 'gold_ingot')]}}
    game.command('data merge entity ' + worker(name) + ' ' + json.dumps(data), 'Modified entity data')


def stock(game, tag):
    data = read(game, tag, 'MaidInventory.stacks')
    return re.findall(r'id: "([^"]+)"', data)


def compare(game, uuids):
    for i, name in enumerate(TESTS):
        require(read(game, name, 'UUID') == uuids[i], 'Changed maid ' + name)
        items = stock(game, name)
        expected = ['minecraft:gold_ingot', 'minecraft:glass_bottle']
        if name in RESUME:
            expected.append(DISH)
        else:
            expected += ['minecraft:sugar', 'minecraft:bowl']
            block = pan(game, i)
            item = OTHER if name == 'tampered' else 'minecraft:' + FIRST[i]
            require(block.count(item) == 1 and 'minecraft:sugar' not in block, 'Changed in-pot ingredient ' + block)
        require(sorted(items) == sorted(expected), f'{name} inventory {items}, expected {expected}')
        require('summer_market:' + name in read(game, name, 'MaidBaubleInventory.stacks[0]'), 'Lost binding ' + name)
        require(game.command('execute unless data entity ' + worker(name) + ' CookingJobs',
                             'Test passed|Test failed')[0] == 'Test passed', 'Stale job ' + name)


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    args = parser.parse_args()
    work, port, cp = prepare_server(verify(), 'kitchen-reload-')
    stage_work_mods(work / 'server/mods', sample=False, optional=('FarmersDelight-',), lithium=args.lithium)
    pack = work / 'server/world/datapacks/tlm_orders'
    folder = pack / 'data/summer_market/recipe'
    folder.mkdir(parents=True)
    (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Test cooking orders',
                                                           'min_format': [107, 1], 'max_format': [107, 1]}}))
    for i in range(len(TESTS)):
        recipe(folder, i, False)
    with server(work, cp, 'orders', port) as game:
        game.command('forceload add 0 0 95 15', 'to be force loaded')
        prepare_entity_chunk(game)
        prepare_entity_chunk(game, '92 80 8')
        game.command('fill 0 78 0 95 79 15 minecraft:stone', 'Successfully filled')
        game.command('time set noon', 'Set minecraft:overworld')
        game.command('tick freeze', 'The game is frozen')
        for i in range(len(TESTS)):
            start(game, i)
        # Workers stagger their first search and now take out the ingredients before insertion.
        # Reload in the actual one-ingredient window, never after a fixed number of animation ticks.
        step(game, 5)
        for tick in range(5, 16):
            partial = game.command('execute if entity @e[type=touhou_little_maid:maid,nbt={CookingJobs:[{added:1}]}]',
                                   r'Test passed\. Count: (\d+)|Test failed')
            if partial[1] == str(len(TESTS)):
                print('All eight first ingredients inserted at tick', tick)
                break
            step(game, 1)
        else:
            raise AssertionError('No common window with exactly one ingredient: ' +
                                 str([read(game, name, 'CookingJobs') for name in TESTS]))
        uuids = []
        for i, name in enumerate(TESTS):
            uuids.append(read(game, name, 'UUID'))
            job = read(game, name, 'CookingJobs[0]')
            require('added: 1' in job and re.search('recipeDefinition: "[0-9a-f]{64}"', job), 'Wrong partial order ' + job)
            require('minecraft:' + FIRST[i] in pan(game, i), 'Empty pot ' + name)
            recipe(folder, i, True)
            if name == 'tampered':
                game.command(f'data modify block {5 + i * 11} 80 6 Inventory.Items[0].id set value "{OTHER}"',
                             'Modified block data')
                require(OTHER in pan(game, i), 'Failed to replace pot contents')
        game.command('reload', r'Loaded \d+ advancements')
        # Reload discards the old preview. Allow the configured 5–10 ticks and one 4-tick draw after revalidation.
        step(game, 10)
        for elapsed in range(10, 15):
            unchanged = game.command('execute if entity @e[type=touhou_little_maid:maid,nbt={CookingJobs:[{added:2}]}]',
                                     r'Test passed\. Count: (\d+)|Test failed')
            if unchanged[1] == str(len(RESUME)):
                print('Both revalidated orders resumed at +', elapsed)
                break
            if elapsed < 14:
                step(game, 1)
        for i, name in enumerate(TESTS):
            if name in RESUME:
                require('added: 2' in read(game, name, 'CookingJobs[0]'), 'Unchanged pot did not resume')
            else:
                require('minecraft:sugar' in stock(game, name), 'Stale order consumed more after reload ' + name)
        game.command('tick unfreeze', 'The game is running normally')
        game.command('tick sprint 340', 'Sprint completed')
        compare(game, uuids)
    with server(work, cp, 'resumed', port) as game:
        prepare_entity_chunk(game)
        prepare_entity_chunk(game, '92 80 8')
        game.command('tick sprint 300', 'Sprint completed')
        compare(game, uuids)
    print('PASS eight live pots, unchanged and extended tag resumed, removed/changed/tampered stopped, restart conserved stock')


if __name__ == '__main__':
    run()
