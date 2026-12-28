"""Save with a real mod, remove it, check neighbouring slots and nested items through a second save."""
import json

from pack_fixture import stage_pack
from smoke import MAID, entity_data, prepare_entity_chunk, prepare_server, require, server, verify


def run():
    work, port, cp = prepare_server(verify(), 'removed-items-')
    staged = stage_pack(work / 'server/mods', ('FarmersDelight-',))
    with server(work, cp, 'installed', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        tomato = {'id': 'farmersdelight:tomato', 'count': 2}
        gold = {'id': 'minecraft:gold_ingot', 'count': 4}
        bundle = {'id': 'minecraft:bundle', 'components': {'minecraft:bundle_contents': [tomato, gold]}}
        box = {'id': 'minecraft:shulker_box', 'components': {'minecraft:container': [
            {'slot': 1, 'item': tomato}, {'slot': 14, 'item': gold}, {'slot': 23, 'item': bundle}]}}
        hat = {'id': 'touhou_little_maid:scarlet_chef_hat', 'components': {'minecraft:custom_data': {
            'LiequanRecipe': 'farmersdelight:cooking/tomato_sauce', 'LiequanResult': 'farmersdelight:tomato_sauce',
            'LiequanStation': {'dimension': 'minecraft:overworld', 'pos': [8, 80, 9]}}}}
        job = {'slot': 0, 'dimension': 'minecraft:overworld', 'pos': [8, 80, 9],
               'recipe': 'farmersdelight:cooking/tomato_sauce', 'plan': [dict(tomato, count=1)], 'added': 1}
        data = {'Tags': ['tlm_test'], 'NoAI': True, 'PersistenceRequired': True, 'NoGravity': True,
                'MaidBaubleInventory': {'stacks': [hat]}, 'CookingJobs': [job],
                'MaidInventory': {'stacks': [tomato, box, bundle, gold]},
                'fabric:attachments': {'touhou_little_maid:backpack': {'type': 'touhou_little_maid:tank'}},
                'MaidBackpackState': {'tank': {'Items': [dict(tomato, Slot=0), dict(gold, Slot=1)],
                                               'fluid': {'variant': {'fluid': 'gone_mod:oil'}, 'amount': 81000}}}}
        game.command('summon touhou_little_maid:maid 8 80 8 ' + json.dumps(data), 'Summoned new')
        before = entity_data(game, 'MaidInventory.stacks')
        require(before.count('farmersdelight:tomato') == 4, before)
        require('farmersdelight:tomato' in entity_data(game, 'CookingJobs[0].plan'), 'No saved cooking job')
        uuid = entity_data(game, 'UUID')
    for path in staged:
        require(path.parent == work / 'server/mods' and path.name == 'sample-0.jar', str(path))
        path.unlink()
    for stage in ('removed', 'resaved'):
        with server(work, cp, stage, port) as game:
            prepare_entity_chunk(game)
            require(entity_data(game, 'UUID') == uuid, 'Missing or replaced maid')
            check = game.command(f'execute unless data entity {MAID} CookingJobs', 'Test passed|Test failed')
            require(check[0] == 'Test passed', 'Stale job after removing ingredients')
            kept = entity_data(game, 'MaidBaubleInventory.stacks[0]')
            require('scarlet_chef_hat' in kept and 'LiequanRecipe' in kept and 'LiequanStation' in kept, kept)
            after = entity_data(game, 'MaidInventory.stacks')
            tank = entity_data(game, 'MaidBackpackState.tank')
            require(entity_data(game, 'MaidInventory.stacks[0]') == '{}' and 'farmersdelight' not in after, after)
            require(after.count('gold_ingot') == 4 and 'slot: 14' in after and 'slot: 23' in after, after)
            require('gold_ingot' in tank and 'Slot: 1' in tank and 'gone_mod' not in tank and 'tomato' not in tank, tank)
            game.command('tick sprint 60', 'Sprint completed')
    print('PASS real mod uninstall, nested shulker box and bundles, tank, cooking job and old hat, two reloads')


if __name__ == '__main__':
    run()
