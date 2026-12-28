"""Exercise the paged OP browser, slot mapping and confirmation on a private 26.2 client."""
import json

from compat_smoke import CLOTH
from menu_smoke import OWNER, setup
from settings_screen import act
from smoke import client_session, entity_data_for, prepare_server, require, server, verify

TARGET = '@e[type=touhou_little_maid:maid,tag=browser_target,limit=1]'


def old_photo(game, number, name, *, early_liequan=False, incomplete=False):
    # 1.0.24 saved all four inventories on photos. Earlier Liequan carriers
    # with MaidAutomation but no directory entry still need explicit OP registration.
    groups = {kind: {'stacks': [{} for _ in range(size)]} for kind, size in (
        ('MaidInventory', 36), ('MaidBaubleInventory', 30), ('MaidTaskInventory', 9), ('MaidHideInventory', 1))}
    groups['MaidInventory']['stacks'][0] = {'id': 'minecraft:apple', 'count': 6}
    if incomplete:
        groups = {'MaidInventory': {'stacks': groups['MaidInventory']['stacks'][:1]}}
    if early_liequan:
        groups['MaidAutomation'] = {}
    body = json.dumps(groups, separators=(',', ':'))[1:-1]
    game.command('item replace entity TlmTest weapon.mainhand with touhou_little_maid:photo[touhou_little_maid:maid_info='
                 '{id:"touhou_little_maid:maid",Owner:[I;0,0,0,55],UUID:[I;0,0,0,' + str(number)
                 + '],CustomName:"' + name + '",' + body + '}]', 'Replaced')
    return entity_data_for(game, 'TlmTest', 'SelectedItem')


def fixtures(game):
    setup(game)
    stacks = ['diamond', 'emerald', 'book', 'cooked_beef', 'red_tulip', 'apple', 'iron_ingot', 'gold_ingot', 'honey_bottle',
              'carrot', 'sugar', 'wheat', 'egg', 'milk_bucket', 'bread', 'potato', 'pumpkin', 'cocoa_beans', 'redstone',
              'amethyst_shard', 'torch', 'water_bucket', 'feather', 'flint', 'arrow', 'bone', 'cod', 'clock', 'compass',
              'ender_pearl', 'name_tag', 'lead', 'string', 'bowl', 'clay_ball', 'coal']
    inv = [{'id': 'minecraft:' + item, 'count': 7 if i == 0 else 1 if 'bucket' in item else 1 + (i * 7) % 12}
           for i, item in enumerate(stacks)]
    charms = [{'id': 'touhou_little_maid:' + s, 'count': 1} for s in
              ['ibuki_gourd', 'mini_hakkero', 'alice_doll', 'scarlet_chef_hat', 'inventory_astrolabe', 'mute_bauble']]
    attached = {'touhou_little_maid:stats': {'hunger': 13, 'favorability': 72, 'experience': 158, 'struck_by_lightning': False},
                'touhou_little_maid:task': {'task_id': 'touhou_little_maid:farm', 'restrict_center': [4, 80, 5],
                                              'restrict_radius': 12, 'schedule': 'all'}}
    game.command('summon touhou_little_maid:maid 4 80 5 {Owner:' + OWNER + ',UUID:[I;-2147483648,0,0,11],'
                 'CustomName:"Aster",Tags:["browser_target"],NoAI:1b,PersistenceRequired:1b,MaidInventory:{stacks:'
                 + json.dumps(inv) + '},MaidBaubleInventory:{stacks:' + json.dumps(charms) + '},'
                 '"fabric:attachments":' + json.dumps(attached) + '}', 'Summoned new')
    game.command(f'item replace entity {TARGET} weapon.mainhand with minecraft:iron_hoe'
                 '[minecraft:custom_name="Aster Tool",minecraft:damage=12,minecraft:enchantments={"minecraft:unbreaking":1}]', 'Replaced')
    for i, name in enumerate(['Clover', 'Maple', 'Sakura', 'Momo', 'Pearl', 'Willow', 'Amber']):
        owner = OWNER if i < 2 else f'[I;0,0,0,{i + 7}]'
        game.command('summon touhou_little_maid:maid 5 80 5 {Owner:' + owner + ',CustomName:"' + name
                     + '",NoAI:1b,PersistenceRequired:1b}', 'Summoned new')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'browser-')
    with server(work, cp, 'admin', port) as game:
        fixtures(game)
        with client_session(work, artifact, port, game, 'BROWSER', extras=(CLOTH,), probe='SettingsProbe') as client:
            game.command('clear TlmTest', 'Removed|No items were found')
            game.command('op TlmTest', 'Made TlmTest a server operator')
            act(client, 'TREE op', 'ADMIN', 'PRESS owners', 'BROWSE 0 9 0 0 -1 43', 'LAYOUT 480 360', 'SNAP browser',
                'TOOL_ICON', 'BOOKMARK', 'HIT 装备', 'HIT Aster Tool', 'SNAP tool', 'HIT 饰品', 'SNAP charms', 'HIT 背包', 'SNAP bag', 'SCALE 3', 'LAYOUT 320 240',
                'SNAP small_bag', 'ROLL right -1', 'ROLL right 1', 'HIT 全部', 'LOCAL', 'SCALE 2', 'LAYOUT 480 360',
                'ROLL left -1', 'BROWSE 0 9 6 -1 -1 -1', 'ROLL left 1', 'BROWSE 0 9 0 -1 -1 -1',
                'HIT 主人', 'BROWSE 1 6 0 -1 -1 -1', 'LAYOUT 480 360', 'SNAP owners', 'BOOKMARK',
                'SCALE 3', 'LAYOUT 320 240', 'SNAP small_owners', 'LOCAL', 'SCALE 2', 'HIT 查看名下女仆', 'BROWSE 2 4 0 0 -1 43',
                'HIT >', 'BROWSE 2 4 0 1 -1 0', 'HIT < TlmTest', 'BROWSE 1 6 0 -1 -1 -1',
                'HIT 女仆', 'BROWSE 0 9 0 -1 -1 -1', 'FIND 灵梦', 'BROWSE 0 1 0 -1 -1 -1', 'HIT 博丽灵梦',
                'BROWSE 0 1 0 0 -1 0', 'FIND ZZZZ', 'BROWSE 0 0 0 -1 -1 -1', 'SNAP empty', 'FIND aSTer', 'BROWSE 0 1 0 -1 -1 -1',
                'HIT Aster', 'BROWSE 0 1 0 0 -1 43', 'HIT 钻石', 'HIT 删除物品', 'BROWSE 0 1 0 0 1 43',
                'LAYOUT 480 360', 'SNAP delete', 'HIT 取消', 'BROWSE 0 1 0 0 -1 43')
            require('diamond' in entity_data_for(game, TARGET, 'MaidInventory.stacks'), 'Cancel deleted item')
            act(client, 'HIT 完全删除', 'BROWSE 0 1 0 0 -4 43', 'LAYOUT 480 360', 'SNAP purge',
                'SCALE 3', 'LAYOUT 320 240', 'SNAP small_purge', 'HIT 取消', 'BROWSE 0 1 0 0 -1 43',
                'HIT 删女仆', 'BROWSE 0 1 0 0 -4 43', 'SCALE 2')
            game.command('data modify entity ' + TARGET + ' MaidInventory.stacks[1].count set value 6', 'Modified entity data')
            act(client, 'HIT 确认删除女仆', 'BROWSE 0 1 0 0 -1 43')
            require(entity_data_for(game, TARGET, 'MaidInventory.stacks[1].count') == '6', 'Stale purge removed replacement')
            act(client, 'HIT 钻石', 'HIT 删除物品', 'BROWSE 0 1 0 0 1 43')
            game.command('data modify entity ' + TARGET + ' MaidInventory.stacks[0].count set value 4', 'Modified entity data')
            act(client, 'HIT 确认操作', 'BROWSE 0 1 0 0 -1 43')
            require(entity_data_for(game, TARGET, 'MaidInventory.stacks[0].count') == '4', 'Stale deletion removed replacement')
            act(client, 'HIT 钻石', 'HIT 删除物品', 'BROWSE 0 1 0 0 1 43', 'HIT 确认操作', 'BROWSE 0 1 0 0 -1 42')
            stacks = entity_data_for(game, TARGET, 'MaidInventory.stacks')
            require('diamond' not in stacks and 'emerald' in stacks, 'Wrong slot removed')
            act(client, 'HIT 召回为照片', 'BROWSE 0 1 0 0 -2 42', 'SNAP recall')
            game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
            act(client, 'TREE user', 'HIT 确认操作')
            client.expect('TLM_SETTINGS msg panel.touhou_little_maid.expired')
            require(entity_data_for(game, TARGET, 'Owner') == OWNER, 'Deopped user recalled maid')
            game.command('op TlmTest', 'Made TlmTest a server operator')
            act(client, 'TREE op', 'ADMIN', 'PRESS owners', 'BROWSE 0 9 0 0 -1 42', 'HIT 召回为照片',
                'BROWSE 0 9 0 0 -2 42', 'HIT 确认操作', 'BROWSE 0 9 0 0 -1 42', 'LAYOUT 480 360', 'SNAP recalled', 'HIT 登记旧载体',
                'BROWSE 0 9 0 0 -3 42', 'SNAP registration', 'HIT 取消', 'BROWSE 0 9 0 0 -1 42', 'CLOSE',
                'CHECK hats 3', 'CLOSE')
            photo = entity_data_for(game, 'TlmTest', 'SelectedItem')
            require('touhou_little_maid:photo' in photo and 'LiequanGeneration: 1L' in photo and 'diamond' not in photo, photo)
            invalid = old_photo(game, 955, 'OldPear', incomplete=True)
            act(client, 'ADMIN', 'PRESS owners', 'BROWSE 0 9 0 0 -1 42', 'HIT 登记旧载体', 'BROWSE 0 9 0 0 -3 42',
                'HIT 确认操作')
            client.expect('TLM_SETTINGS msg message.touhou_little_maid.migration.invalid')
            client.expect('TLM_SETTINGS msg panel.touhou_little_maid.result.changed')
            act(client, 'BROWSE 0 9 0 0 -1 42')
            require(entity_data_for(game, 'TlmTest', 'SelectedItem') == invalid, 'Incomplete photo was modified')
            # Only an explicit confirmation may insert an unindexed Liequan photo. Retrying must not overwrite it.
            old_photo(game, 955, 'OldPear', early_liequan=True)
            act(client, 'HIT 登记旧载体', 'BROWSE 0 9 0 0 -3 42', 'HIT 确认操作')
            client.expect('TLM_SETTINGS msg panel.touhou_little_maid.result.success')
            act(client, 'BROWSE 0 10 0 0 -1 42', 'HIT 登记旧载体', 'BROWSE 0 10 0 0 -3 42', 'HIT 确认操作')
            client.expect('TLM_SETTINGS msg panel.touhou_little_maid.result.changed')
            act(client, 'BROWSE 0 10 0 0 -1 42', 'FIND OldPear', 'BROWSE 0 1 0 -1 -1 -1', 'HIT OldPear',
                'BROWSE 0 1 0 0 -1 1', 'HIT 苹果', 'HIT 完全删除', 'BROWSE 0 1 0 0 -4 1', 'HIT 确认删除女仆',
                'BROWSE 0 0 0 -1 -1 -1', 'HIT 登记旧载体', 'BROWSE 0 0 0 -1 -3 -1', 'HIT 确认操作')
            client.expect('TLM_SETTINGS msg panel.touhou_little_maid.result.changed')
            act(client, 'BROWSE 0 0 0 -1 -1 -1', 'FIND Clover', 'BROWSE 0 1 0 -1 -1 -1', 'HIT Clover',
                'BROWSE 0 1 0 0 -1 0', 'HIT 完全删除', 'BROWSE 0 1 0 0 -4 0')
            game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
            act(client, 'TREE user', 'HIT 确认删除女仆')
            client.expect('TLM_SETTINGS msg panel.touhou_little_maid.expired')
            clover = '@e[type=touhou_little_maid:maid,name=Clover,limit=1]'
            require(entity_data_for(game, clover, 'Owner') == OWNER, 'Deopped user purged maid')
            game.command('item replace entity ' + clover + ' weapon.mainhand with diamond 3', 'Replaced')
            game.command('op TlmTest', 'Made TlmTest a server operator')
            act(client, 'TREE op', 'ADMIN', 'PRESS owners', 'BROWSE 0 9 0 0 -1 42', 'FIND Clover',
                'BROWSE 0 1 0 -1 -1 -1', 'HIT Clover', 'BROWSE 0 1 0 0 -1 1', 'HIT 完全删除', 'BROWSE 0 1 0 0 -4 1',
                'HIT 确认删除女仆', 'BROWSE 0 0 0 -1 -1 -1', 'SNAP purged', 'FIND', 'BROWSE 0 8 0 -1 -1 -1',
                'CLOSE', 'CHECK hats 3', 'CLOSE')
            for target in (clover, '@e[type=touhou_little_maid:tombstone]', '@e[type=item]', '@e[type=experience_orb]'):
                require(game.command('execute if entity ' + target, 'Test failed|Test passed')[0] == 'Test failed',
                        'Purge left a maid or dropped assets ' + target)
            old_photo(game, 956, 'OldLime')
            act(client, 'ADMIN', 'PRESS owners', 'BROWSE 0 9 0 0 -1 42', 'FIND OldLime', 'BROWSE 0 1 0 -1 -1 -1',
                'HIT OldLime', 'BROWSE 0 1 0 0 -1 1', 'HIT 苹果')
            migrated = entity_data_for(game, 'TlmTest', 'SelectedItem')
            require('LiequanCarrierVersion: 1' in migrated and 'count: 6' in migrated, 'Missing converted photo or apples')
    print('PASS browser pages, filters, local grid, cancellation, stale and live deletes, deop, recall, registration, purge, stale inventory and OP rejection, no drops or re-registration and settings return')
    print('PASS incomplete photo preserved, unindexed Liequan photo registered once, 1.0.24 layout auto-registered')


if __name__ == '__main__':
    run()
