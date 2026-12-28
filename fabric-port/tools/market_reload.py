"""Add an unfamiliar registered crop and meals to an existing world. Change their tags, then uninstall."""
import argparse
import json
import shutil
from pathlib import Path
from zipfile import ZipFile

from pack_fixture import stage_work_mods
from smoke import build_probe, entity_data, prepare_entity_chunk, prepare_server, require, server, verify


def check(game, name, ticks=0):
    if ticks:
        game.command(f'tick sprint {ticks}', 'Sprint completed')
    result = game.command('tlm_market_' + name, r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS' and 'market=' + name in result[0], result[0])


def run(sample, lithium):
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'market-')
    directory = work / 'server'
    example = Path(__file__).resolve().parents[1] / 'examples/maid-work-tags'
    tags = directory / 'world/datapacks/tlm_market'
    shutil.copytree(example, tags)
    mods = directory / 'mods'
    api, = mods.glob('fabric-api-*.jar')
    stage_work_mods(mods, sample=sample, lithium=lithium)
    build_probe(directory, cp, api, artifact, 'MarketProbe', server_side=True, entrypoint='main')
    with server(work, cp, 'before', port) as game:
        game.command('datapack list enabled', 'file/tlm_market')
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 78 0 15 79 15 minecraft:stone', 'Successfully filled')
        for wall in ('0 80 0 0 80 15', '15 80 0 15 80 15', '1 80 0 14 80 0', '1 80 15 14 80 15'):
            game.command('fill ' + wall + ' minecraft:oak_fence', 'Successfully filled')
        game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')
        game.command('time set noon', 'Set minecraft:overworld')
        hat = {'id': 'touhou_little_maid:scarlet_chef_hat', 'components': {'minecraft:custom_data': {
            'LiequanRecipe': 'summer_market:pie', 'LiequanResult': 'summer_market:pie'}}}
        worker = {'Tags': ['tlm_test'], 'NoAI': True, 'PersistenceRequired': True, 'MaidBaubleInventory': {'stacks': [hat]}}
        game.command('summon touhou_little_maid:maid 11.5 80 6.5 ' + json.dumps(worker), 'Summoned new')
        uuid = entity_data(game, 'UUID')
    addon = mods / 'summer-market.jar'
    shutil.copyfile(directory / 'probe.jar', addon)
    with ZipFile(addon, 'a') as mod:
        def resource(path, data):
            mod.writestr('data/summer_market/' + path + '.json', json.dumps(data))
        for item, source in [('pie', 'minecraft:sugar'), ('herb', 'minecraft:stick')]:
            resource('recipe/' + item, {'type': 'minecraft:crafting_shapeless', 'ingredients': [
                'summer_market:fruit', source], 'result': {'id': 'summer_market:' + item}})
        resource('recipe/alternate', {'type': 'minecraft:crafting_shapeless',
                                      'ingredients': ['summer_market:fruit', 'minecraft:sugar'],
                                      'result': {'id': 'minecraft:golden_carrot'}})
        resource('recipe/roast', {'type': 'minecraft:smelting', 'ingredient': 'summer_market:fruit',
                                  'result': {'id': 'summer_market:pie'}, 'cookingtime': 100})
        resource('loot_table/blocks/vine', {
            'type': 'minecraft:block', 'pools': [{'rolls': 1, 'entries': [{'type': 'minecraft:item',
                                                                          'name': 'summer_market:fruit'}]}]})
    with server(work, cp, 'added', port) as game:
        prepare_entity_chunk(game)
        require(entity_data(game, 'UUID') == uuid, 'Existing worker lost')
        check(game, 'new')
        check(game, 'planted', 560)
        for key, item in [('block/maid_farm_excluded', 'summer_market:vine'),
                          ('block/maid_hand_pick_crops', 'minecraft:sweet_berry_bush'),
                          ('item/maid_cooking_ingredients', 'summer_market:herb'),
                          ('item/maid_plantable_seeds', 'summer_market:desert_seed'),
                          ('item/maid_farm_products', 'summer_market:fruit'),
                          ('item/maid_drinks', 'summer_market:extract')]:
            dest = tags / ('data/touhou_little_maid/tags/' + key + '.json')
            data = json.loads(dest.read_text())
            require(data['replace'] is False and len(data['values']) == 1, key)
            value = data['values'][0]
            require(value['required'] is False and value['id'].startswith('example_mod:'), key)
            value['id'] = item
            dest.write_text(json.dumps(data))
        game.command('reload', r'Loaded \d+ advancements')
        check(game, 'exclude')
        check(game, 'tagged', 560)
        game.command('datapack disable "file/tlm_market"', r'Loaded \d+ advancements')
        check(game, 'picked', 560)
        check(game, 'reset')
        check(game, 'harvest', 560)
    with server(work, cp, 'restart', port) as game:
        prepare_entity_chunk(game)
        require(entity_data(game, 'UUID') == uuid, 'Worker changed during restart')
        check(game, 'resumed', 80)
        game.command('datapack enable "file/tlm_market"', r'Loaded \d+ advancements')
    require(addon.resolve() == addon and addon.parent == work / 'server/mods', str(addon))
    addon.unlink()
    with server(work, cp, 'removed', port) as game:
        prepare_entity_chunk(game)
        game.command('datapack list enabled', 'file/tlm_market')
        require('missing following references' not in game.log.read_text(), 'Uninstalled optional tag entry')
        require(entity_data(game, 'UUID') == uuid, 'Worker lost after removing item definitions')
        items = entity_data(game, 'MaidInventory.stacks')
        require('diamond' in items and 'summer_market' not in items, items)
        require('summer_market:pie' in entity_data(game, 'MaidBaubleInventory.stacks[0]'), 'Lost selected recipe id')
        game.command('tick sprint 80', 'Sprint completed')
    print('PASS registered mod installed, tag reload, harvest/replant, meals, star supply, restart and uninstall')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--sample', action='store_true')
    parser.add_argument('--lithium', action='store_true')
    args = parser.parse_args()
    run(args.sample, args.lithium)
