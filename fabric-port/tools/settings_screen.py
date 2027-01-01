"""Use the real backpack, Cloth controls and server callbacks on an isolated private display."""
import json
import re
import tomllib

from compat_smoke import CLOTH
from menu_smoke import setup
from smoke import MAID, POWER, client_session, entity_data_for, prepare_server, require, server, verify


def act(client, *commands):
    for cmd in commands:
        client.command(cmd, 'TLM_SETTINGS done ' + re.escape(cmd) + '$')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'settings-')
    common = work / 'server/config/touhoulittlemaid-liequan-common.toml'
    common.parent.mkdir(exist_ok=True)
    common.write_text('[maid]\nMaidWorkRange = 14\n')
    with server(work, cp, 'settings', port) as game:
        setup(game)
        with client_session(work, artifact, port, game, 'OP_CONFIG', extras=(CLOTH,), probe='SettingsProbe') as client:
            game.command('clear TlmTest', 'Removed|No items were found')
            act(client, 'TREE user', 'RANGES 14', 'OPEN empty', 'GLOBAL', 'NOSHORTCUT', 'CLOSE')
            game.command('op TlmTest', 'Made TlmTest a server operator')
            act(client, 'TREE op', 'OPEN empty', 'GLOBAL', 'PRESS admin_shortcut', 'OP_READY', 'CHECK damage 6.0', 'CHECK_SAVE false true',
                'CHECK maid_damage -1.0', 'CHECK maid_magic_damage 0.0',
                'LAYOUT 480 360', 'SNAP admin', 'SHOWN cooking_interval', 'SHOWN cooking_random',
                'CHECK cooking_interval 5', 'CHECK cooking_random 5', 'BAD cooking_interval 4', 'BAD cooking_interval 61',
                'EDIT cooking_interval 5', 'BAD cooking_random -1', 'BAD cooking_random 60.5', 'EDIT cooking_random 5',
                'CHECK_SAVE false true', 'QUERY CookingAction', 'SHOWN cooking_interval', 'SHOWN cooking_random',
                'LAYOUT 480 360', 'SNAP cooking', 'CLICK 女仆御币', 'SHOWN maid_group_fire', 'SHOWN maid_bullets',
                'SHOWN maid_interval', 'SHOWN maid_range', 'HIDDEN maid_quick_charge', 'HIDDEN maid_correction',
                'LAYOUT 480 360', 'MAID_STATUS preview 1 3 2 8 6 32 22', 'SNAP maid_gohei',
                'CHECK maid_group_fire true', 'CHECK maid_bullets 1', 'CHECK maid_large_bullets 32',
                'CHECK maid_range 0', 'CHECK maid_lifetime 200', 'CHECK maid_speed 1.0', 'CHECK maid_interval 22',
                'BAD maid_bullets 0', 'BAD maid_bullets 33', 'EDIT maid_bullets 1', 'BAD maid_large_bullets 32.5',
                'EDIT maid_large_bullets 32', 'BAD maid_interval 2', 'EDIT maid_interval 22', 'BAD maid_range 193',
                'EDIT maid_range 0', 'CLICK 女仆附魔', 'HIDDEN maid_group_fire', 'HIDDEN quick_charge',
                'SHOWN maid_quick_charge', 'SHOWN maid_multishot', 'SHOWN maid_multishot_damage', 'SHOWN maid_speedy',
                'SHOWN maid_impeding_base', 'SHOWN maid_impeding_ticks', 'SHOWN maid_impeding_level', 'SHOWN maid_enders_ender',
                'SHOWN maid_correction', 'SHOWN maid_correction_rate', 'SHOWN maid_turn_limit',
                'CHECK maid_correction false', 'CHECK maid_correction_rate 0.625', 'CHECK maid_turn_limit 30.0',
                'LAYOUT 480 360', 'MAID_STATUS cadence 22 17 12 7', 'SNAP maid_enchants',
                'FOCUS maid_speedy', 'MAID_STATUS speed_preview 100 200', 'FOCUS maid_correction_rate', 'MAID_STATUS turn_off',
                'FOCUS maid_impeding_ticks', 'MAID_STATUS slow_preview 2 600 5 1200', 'CHECK_SAVE false true',
                'FOCUS maid_quick_charge', 'MAID_STATUS cadence 22 17 12 7',
                'CLICK +', 'CHECK maid_quick_charge 5.25', 'MAID_STATUS cadence 22 16.75 11.5 6.25', 'CHECK quick_charge 0.5',
                'CLICK 重置', 'CHECK maid_quick_charge 5.0', 'EDIT maid_quick_charge 400.0', 'MAID_STATUS cadence 22 3 3 3',
                'CLICK 重置', 'EDIT maid_correction true', 'CHECK_SAVE true false', 'MAID_STATUS turn_preview 0.625 2.5 30',
                'EDIT maid_turn_limit 1.25', 'MAID_STATUS turn_preview 0.625 1.25 1.25', 'EDIT maid_turn_limit 0.0',
                'MAID_STATUS turn_zero', 'EDIT maid_turn_limit 180.0', 'EDIT maid_correction_rate 15.0', 'MAID_STATUS turn_preview 8 20 180',
                'EDIT maid_correction_rate 0.625', 'EDIT maid_turn_limit 30.0',
                'CLICK 重置', 'CHECK maid_correction false', 'MAID_STATUS turn_off', 'CHECK_SAVE false true',
                'BAD maid_correction_rate -0.001', 'BAD maid_correction_rate 15.001', 'CHECK_SAVE false false',
                'CLICK 玩家附魔', 'CLICK 定位错误', 'FOCUSED maid_correction_rate', 'SHOWN maid_quick_charge',
                'EDIT maid_correction_rate 0.625', 'BAD maid_turn_limit -0.001', 'BAD maid_turn_limit 180.001',
                'EDIT maid_turn_limit 30.0', 'CHECK_SAVE false true', 'BAD maid_impeding_level 0',
                'EDIT maid_impeding_level 5', 'MAID_STATUS slow_preview 2 600 5 1200', 'EDIT maid_impeding_base 0',
                'EDIT maid_impeding_ticks 0', 'MAID_STATUS slow_off', 'EDIT maid_impeding_base 400', 'EDIT maid_impeding_ticks 200',
                'EDIT maid_multishot 31', 'MAID_STATUS multi_preview 1 32 1', 'CLICK 女仆御币',
                'MAID_STATUS preview 1 32 2 8 6 32 22', 'CLICK 女仆附魔', 'EDIT maid_multishot 2',
                'QUERY 女仆附魔', 'SHOWN maid_quick_charge', 'SHOWN maid_turn_limit', 'HIDDEN quick_charge',
                'HIDDEN maid_damage', 'LAYOUT 480 360', 'CLICK 女仆御币',
                'EDIT maid_small_at 6', 'CHECK_SAVE false false', 'MAID_STATUS thresholds', 'SNAP maid_invalid',
                'CLICK 玩家御币', 'CLICK 定位错误', 'FOCUSED maid_small_at', 'EDIT maid_small_at 2',
                'EDIT maid_large_at 4', 'EDIT maid_small_at 5', 'CHECK_SAVE false false', 'CLICK 定位错误',
                'FOCUSED maid_large_at', 'EDIT maid_large_at 6', 'EDIT maid_small_at 2', 'CHECK_SAVE false true',
                'FLIP maid_gohei false', 'MAID_STATUS single_preview 1 3 22', 'FLIP maid_gohei true',
                'CLICK >', 'LAYOUT 480 360', 'SHOWN maid_damage', 'SHOWN maid_magic_damage', 'SHOWN maid_speed',
                'SHOWN maid_inaccuracy', 'SHOWN maid_single_angle', 'SNAP maid_properties',
                'BAD maid_lifetime 201', 'EDIT maid_lifetime 200', 'BAD maid_small_angle 181', 'EDIT maid_small_angle 60.0',
                'CHECK maid_single_angle 15.0', 'CHECK maid_small_angle 60.0', 'CHECK maid_large_angle 120.0',
                'CHECK maid_quick_charge 5.0', 'CHECK maid_speedy 1.0', 'CHECK maid_multishot 2',
                'CHECK_SAVE false true', 'BAD maid_damage -0.5', 'BAD maid_damage -2', 'EDIT maid_damage -1.0',
                'BAD maid_magic_damage -1', 'EDIT maid_magic_damage 0.0', 'CHECK_SAVE false true',
                'QUERY MaidGoheiDamage', 'CLICK +', 'CHECK maid_damage 0.0', 'CLICK −', 'CHECK maid_damage -1.0',
                'CLICK 玩家御币', 'SHOWN magic_damage', 'CHECK magic_damage 4.0', 'CHECK gohei_offhand true', 'SHOWN gohei_offhand',
                'SHOWN hostile', 'SHOWN gohei_spread', 'CHECK gohei_spread 1.0', 'CHECK power 0.1',
                'CHECK side_damage 0.65', 'LAYOUT 480 360', 'SNAP gohei',
                'BAD magic_damage 2048.01', 'BAD magic_damage -1', 'EDIT magic_damage 4.0', 'CHECK_SAVE false true',
                'QUERY 散布', 'CLICK +', 'CHECK gohei_spread 1.25', 'CLICK 重置', 'CHECK gohei_spread 1.0',
                'BAD gohei_spread -0.1', 'BAD gohei_spread 15.01', 'CHECK_SAVE false false', 'EDIT gohei_spread 0.0',
                'CLICK 玩家附魔', 'CHECK quick_charge 0.5', 'SHOWN quick_charge',
                'LAYOUT 480 360', 'SNAP enchants', 'CLICK +', 'CHECK quick_charge 0.75', 'CHECK_SAVE true false',
                'CLICK 重置', 'CHECK quick_charge 0.5', 'CHECK_SAVE true false', 'BAD quick_charge -0.5',
                'CLICK 玩法设置', 'CHECK_SAVE false false', 'CLICK 定位错误', 'FOCUSED quick_charge', 'SNAP invalid',
                'EDIT quick_charge 0.625', 'CLICK 玩家御币', 'LAYOUT 480 360',
                'BAD interval 1.2', 'CHECK_SAVE false false', 'EDIT interval 17', 'QUERY QuickCharge', 'SHOWN quick_charge',
                'SNAP search', 'CLICK 对局设置', 'LAYOUT 480 360', 'SNAP games', 'EDIT gomoku_maid false', 'PAIR 37',
                'SHOWN hanetsuki_fair', 'CHECK hanetsuki_fair true', 'EDIT hanetsuki_fair false',
                'CLICK 女仆工作', 'LAYOUT 480 360', 'SNAP tasks', 'FLIP tasks false', 'CLICK 只看关闭', 'SNAP disabled',
                'CLICK 女仆饰品', 'LAYOUT 480 360', 'SNAP baubles', 'FLIP baubles false', 'SCALE 3', 'CLICK 玩家附魔',
                'LAYOUT 320 240', 'SNAP small_enchants', 'CLICK >', 'SHOWN turn_limit', 'LAYOUT 320 240',
                'CLICK 女仆御币', 'MAID_STATUS compact 1 3 2 8 6 32 22', 'LAYOUT 320 240', 'SNAP small_maid',
                'SHOWN maid_small_bullets', 'CLICK >', 'SHOWN maid_large_bullets', 'SHOWN maid_range', 'LAYOUT 320 240',
                'CLICK >', 'SHOWN maid_damage', 'SHOWN maid_speed', 'SHOWN maid_magic_damage', 'LAYOUT 320 240',
                'CLICK >', 'SHOWN maid_inaccuracy', 'LAYOUT 320 240', 'CLICK 女仆附魔', 'SHOWN maid_quick_charge',
                'SHOWN maid_speedy', 'LAYOUT 320 240', 'SNAP small_maid_quick',
                'CLICK >', 'SHOWN maid_impeding_base', 'SHOWN maid_enders_ender', 'MAID_STATUS slow_preview 2 600 5 1200',
                'LAYOUT 320 240', 'SNAP small_maid_slow',
                'CLICK >', 'SHOWN maid_correction', 'SHOWN maid_correction_rate', 'SHOWN maid_turn_limit',
                'LAYOUT 320 240', 'MAID_STATUS turn_off', 'SNAP small_maid_enchants', 'EDIT maid_correction true',
                'MAID_STATUS turn_preview 0.625 2.5 30', 'SNAP small_maid_turn', 'EDIT maid_correction false', 'BAD maid_turn_limit 181', 'CLICK 玩家御币',
                'CLICK 定位错误', 'FOCUSED maid_turn_limit', 'EDIT maid_turn_limit 30.0', 'SHOWN maid_correction',
                'CLICK 玩家御币', 'CLICK >', 'SHOWN gohei_spread', 'LAYOUT 320 240', 'SNAP small_spread',
                'CLICK 对局设置', 'CLICK >', 'SHOWN hanetsuki_fair', 'LAYOUT 320 240', 'SNAP small_fair', 'CLICK 玩法设置',
                'LAYOUT 320 240', 'SNAP small_admin', 'QUERY CookingAction', 'SHOWN cooking_interval', 'SHOWN cooking_random',
                'LAYOUT 320 240', 'SNAP small_cooking', 'QUERY', 'SCALE 2', 'CLICK 改动', 'LAYOUT 480 360', 'SNAP review',
                'SHOWN quick_charge', 'SHOWN interval', 'CHECK_SAVE true false', 'CLICK 玩家御币',
                'CHECK auto_power true', 'EDIT gohei_offhand false', 'EDIT damage 8.5', 'EDIT magic_damage 2.25',
                'EDIT maid_damage 3.5', 'EDIT maid_magic_damage 1.25', 'EDIT interval 17', 'EDIT bullets 3',
                'EDIT auto_power false', 'EDIT correction 1.5', 'EDIT hats 5', 'EDIT cooking_interval 13',
                'CLICK 女仆御币', 'EDIT maid_bullets 2', 'EDIT maid_small_bullets 4', 'EDIT maid_large_bullets 7',
                'EDIT maid_small_at 3', 'EDIT maid_large_at 8', 'EDIT maid_interval 30', 'EDIT maid_range 24',
                'QUERY MaidGoheiCorrectionDegreesPerLevel', 'CLICK +', 'CHECK maid_correction_rate 0.635',
                'CHECK correction 1.5', 'CLICK 重置', 'CHECK maid_correction_rate 0.625',
                'QUERY MaidGoheiCorrectionTotalDegrees', 'CLICK −', 'CHECK maid_turn_limit 29.0', 'CHECK turn_limit 30.0',
                'CLICK 重置', 'CHECK maid_turn_limit 30.0', 'CLICK 女仆御币',
                'MAID_STATUS preview 2 4 3 4 8 7 30', 'SNAP maid_edited',
                'CLICK >', 'EDIT maid_lifetime 60', 'EDIT maid_speed 1.25', 'EDIT maid_large_angle 75.0',
                'CLICK 女仆附魔', 'EDIT maid_correction true', 'EDIT maid_correction_rate 0.375', 'EDIT maid_turn_limit 17.5',
                'MAID_STATUS turn_preview 0.375 1.5 17.5', 'EDIT maid_speedy 0.25', 'MAID_STATUS speed_preview 25 50',
                'EDIT maid_quick_charge 2.25', 'MAID_STATUS cadence 30 27.75 25.5 23.25',
                'EDIT maid_enders_ender false', 'MAID_STATUS ender_off', 'EDIT maid_enders_ender true', 'MAID_STATUS ender_on',
                'EDIT maid_enders_ender false', 'EDIT maid_multishot 3', 'EDIT maid_multishot_damage 0.8',
                'MAID_STATUS multi_preview 2 5 0.8', 'EDIT maid_impeding_base 50',
                'EDIT maid_impeding_ticks 12', 'EDIT maid_impeding_level 3', 'MAID_STATUS slow_preview 2 62 3 98',
                'LAYOUT 480 360', 'SNAP maid_enchants_edited', 'QUERY 弹道修正', 'SHOWN correction', 'SHOWN turn_limit',
                'SHOWN maid_correction', 'SHOWN maid_correction_rate', 'SHOWN maid_turn_limit', 'SNAP maid_correction',
                'QUERY 极速', 'SHOWN speedy', 'SHOWN maid_speedy', 'SNAP maid_search',
                'CLICK 全局规则', 'LAYOUT 480 360', 'SHOWN maid.maid_work_range', 'SNAP global_rules',
                'CHECK maid.maid_work_range 14', 'BAD maid.maid_work_range 2', 'BAD maid.maid_work_range 65',
                'EDIT maid.maid_work_range 18', 'QUERY OwnerMaxMaidNum', 'SHOWN maid.owner_max_maid_num',
                'CHECK maid.owner_max_maid_num 2147483647', 'EDIT maid.owner_max_maid_num 23',
                'QUERY MaidGomokuOwnerLimit', 'SHOWN maid.maid_gomoku_owner_limit', 'EDIT maid.maid_gomoku_owner_limit false',
                'QUERY MaidMend', 'SHOWN mend_with_stored_xp', 'SHOWN mend_interval', 'SHOWN mend_min', 'SHOWN mend_max',
                'CHECK mend_with_stored_xp true', 'CHECK mend_interval 20', 'CHECK mend_min 2', 'CHECK mend_max 4',
                'LAYOUT 480 360', 'SNAP mending',
                'EDIT mend_with_stored_xp false', 'BAD mend_interval 0', 'BAD mend_interval 3601', 'EDIT mend_interval 3600',
                'BAD mend_min 0', 'BAD mend_min 65536', 'EDIT mend_min 4', 'CHECK_SAVE true false',
                'BAD mend_max 0', 'BAD mend_max 65536', 'EDIT mend_max 7', 'EDIT mend_min 5',
                'QUERY MaidActivity', 'SHOWN activity_work', 'SHOWN activity_play', 'SHOWN activity_interval',
                'SHOWN activity_power_chance', 'SHOWN activity_power_min', 'SHOWN activity_power_max',
                'SHOWN activity_favor_chance', 'SHOWN activity_favor_min', 'SHOWN activity_favor_max',
                'LAYOUT 480 360', 'SNAP activity', 'EDIT activity_work false', 'EDIT activity_play false',
                'CHECK activity_power_chance 10', 'CHECK activity_power_min 0.04', 'CHECK activity_power_max 0.06',
                'CHECK activity_favor_chance 10', 'CHECK activity_favor_min 1', 'CHECK activity_favor_max 1',
                'CHECK activity_interval 60', 'BAD activity_interval 0', 'BAD activity_interval 3601',
                'EDIT activity_interval 1', 'CHECK activity_interval 1', 'EDIT activity_interval 3600',
                'BAD activity_power_chance -1', 'BAD activity_power_chance 101', 'EDIT activity_power_chance 100',
                'BAD activity_power_min 0.0', 'BAD activity_power_min 5.01', 'BAD activity_power_min 0.015',
                'EDIT activity_power_min 0.03', 'BAD activity_power_max 0.0', 'BAD activity_power_max 5.01',
                'BAD activity_power_max 0.015', 'EDIT activity_power_max 0.07',
                'BAD activity_favor_chance -1', 'BAD activity_favor_chance 101', 'EDIT activity_favor_chance 0',
                'BAD activity_favor_min 0', 'BAD activity_favor_min 385', 'EDIT activity_favor_min 2',
                'BAD activity_favor_max 0', 'BAD activity_favor_max 385', 'EDIT activity_favor_max 9',
                'CHECK_SAVE true false',
                'EDIT cooking_random 0', 'SAVE_LOCAL')
            client.expect('TLM_SETTINGS msg panel.touhou_little_maid.saved')
            game.command('item replace entity TlmTest weapon.offhand with touhou_little_maid:sanae_gohei', 'Replaced a slot')
            game.command('tlm power set TlmTest 1', 'power point has changed')
            act(client, 'RANGES 18', 'OFFHAND false', 'FIELD_SNAP offhand_disabled')
            require(entity_data_for(game, 'TlmTest', POWER) == '1.0f', 'Offhand fired after OP disabled it')
            act(client, 'ADMIN', 'CHECK gohei_offhand false', 'CHECK damage 8.5', 'CHECK magic_damage 2.25',
                'CHECK maid.maid_work_range 18', 'CHECK maid.owner_max_maid_num 23', 'CHECK maid.maid_gomoku_owner_limit false',
                'CHECK maid_damage 3.5', 'CHECK maid_magic_damage 1.25', 'CHECK auto_power false',
                'CLICK 女仆御币', 'MAID_STATUS preview 2 5 3 4 8 7 30', 'CLICK 女仆附魔', 'MAID_STATUS cadence 30 27.75 25.5 23.25',
                'CHECK maid_correction true', 'CHECK maid_speedy 0.25', 'CHECK maid_multishot 3',
                'CHECK maid_multishot_damage 0.8', 'CHECK maid_impeding_base 50', 'CHECK maid_impeding_ticks 12',
                'CHECK maid_impeding_level 3', 'CHECK quick_charge 0.625', 'CHECK side_damage 0.65',
                'CHECK maid_large_angle 75.0', 'CHECK maid_quick_charge 2.25', 'CHECK maid_enders_ender false',
                'CHECK maid_correction_rate 0.375', 'CHECK maid_turn_limit 17.5',
                'QUERY MaidGoheiBaseBullets', 'CLICK 重置', 'CHECK maid_bullets 1',
                'CHECK interval 17', 'CHECK bullets 3', 'CHECK gohei_spread 0.0', 'CHECK hanetsuki_fair false',
                'CHECK cooking_interval 13', 'CHECK cooking_random 0', 'QUERY CookingActionRandom',
                'SHOWN cooking_random', 'CLICK 重置', 'CHECK cooking_random 5',
                'QUERY FairMode', 'SHOWN hanetsuki_fair', 'CLICK 重置', 'CHECK hanetsuki_fair true',
                'QUERY SpreadDegrees', 'SHOWN gohei_spread', 'CLICK 重置', 'CHECK gohei_spread 1.0',
                'CHECK correction 1.5', 'CHECK hats 5', 'CHECK quick_charge 0.625', 'CHECK gomoku_maid false',
                'CLICK 玩家附魔', 'CLICK 重置', 'CHECK quick_charge 0.5', 'QUERY 副手', 'SHOWN gohei_offhand',
                'CLICK 重置', 'CHECK gohei_offhand true', 'SAVE')
            client.expect('TLM_SETTINGS msg panel.touhou_little_maid.saved')
            act(client, 'OFFHAND true', 'FIELD_SNAP offhand_enabled')
            require(entity_data_for(game, 'TlmTest', POWER) == '0.9f', 'Offhand not restored')
            act(client, 'ADMIN', 'CHECK mend_interval 3600', 'CHECK mend_min 5', 'CHECK mend_max 7',
                'CHECK activity_work false', 'CHECK activity_play false', 'CHECK activity_interval 3600',
                'CHECK activity_power_chance 100', 'CHECK activity_power_min 0.03', 'CHECK activity_power_max 0.07',
                'CHECK activity_favor_chance 0', 'CHECK activity_favor_min 2', 'CHECK activity_favor_max 9',
                'EDIT mend_min 8', 'CHECK_SAVE false false', 'CLICK 定位错误', 'FOCUSED mend_min', 'EDIT mend_min 5',
                'EDIT activity_power_min 0.08', 'CHECK_SAVE false false', 'CLICK 定位错误', 'FOCUSED activity_power_min',
                'EDIT activity_power_min 0.03', 'EDIT activity_favor_min 10', 'CHECK_SAVE false false',
                'CLICK 定位错误', 'FOCUSED activity_favor_min', 'EDIT activity_favor_min 2', 'CHECK_SAVE false true',
                'CHECK quick_charge 0.5', 'CHECK gohei_offhand true', 'EDIT damage 2.0', 'EDIT magic_damage 0.0', 'EDIT maid_damage -1.0', 'EDIT maid_magic_damage 0.0',
                'EDIT mend_interval 100', 'EDIT mend_min 6', 'EDIT mend_max 8',
                'EDIT maid.maid_work_range 11', 'EDIT maid.owner_max_maid_num 13', 'EDIT maid.maid_gomoku_owner_limit true',
                'EDIT activity_work true', 'EDIT activity_play true', 'EDIT activity_interval 17',
                'EDIT activity_power_chance 50', 'EDIT activity_power_min 0.04', 'EDIT activity_power_max 0.08',
                'EDIT activity_favor_chance 50', 'EDIT activity_favor_min 1', 'EDIT activity_favor_max 3',
                'CHECK cooking_interval 13', 'CHECK cooking_random 5', 'EDIT cooking_interval 22', 'EDIT cooking_random 12', 'EDIT maid_large_bullets 32', 'EDIT maid_correction false',
                'EDIT maid_correction_rate 14.25', 'EDIT maid_turn_limit 0.0',
                'CLICK 玩家御币', 'EDIT gohei_offhand false', 'EDIT gohei_spread 15.0', 'EDIT hanetsuki_fair false')
            game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
            game.command('clear TlmTest', 'Removed|No items were found')
            act(client, 'TREE user', 'SAVE')
            client.expect('TLM_SETTINGS msg panel.touhou_little_maid.expired')
            act(client, 'RANGES 18')
            game.command('op TlmTest', 'Made TlmTest a server operator')
            act(client, 'TREE op', 'ADMIN', 'CHECK damage 8.5', 'CHECK magic_damage 2.25', 'CHECK maid_damage 3.5',
                'CHECK maid.maid_work_range 18', 'CHECK maid.owner_max_maid_num 23', 'CHECK maid.maid_gomoku_owner_limit false',
                'CHECK maid_magic_damage 1.25', 'CHECK maid_large_bullets 7', 'CHECK maid_correction true', 'CHECK cooking_interval 13', 'CHECK cooking_random 5',
                'CHECK mend_interval 3600', 'CHECK mend_min 5', 'CHECK mend_max 7',
                'CHECK activity_work false', 'CHECK activity_play false', 'CHECK activity_interval 3600',
                'CHECK activity_power_chance 100', 'CHECK activity_power_min 0.03', 'CHECK activity_power_max 0.07',
                'CHECK activity_favor_chance 0', 'CHECK activity_favor_min 2', 'CHECK activity_favor_max 9',
                'PRESS owners', 'BROWSE 0 1 0 0 -1 0',
                'CLOSE', 'CHECK hats 5', 'CLOSE')
            for pack, mode in (('tank', 'tank'), ('furnace_backpack', 'furnace'), ('crafting_table_backpack', 'craft')):
                state = {'fabric:attachments': {'touhou_little_maid:backpack': {'type': 'touhou_little_maid:' + pack}}}
                game.command(f'data merge entity {MAID} ' + json.dumps(state), 'Modified entity data')
                act(client, 'OPEN ' + pack, 'SNAP ' + mode, 'AUTO', 'DIALOG auto.' + mode)
    saved = tomllib.loads((work / 'server/config/touhoulittlemaid-liequan-server.toml').read_text())
    for folder, expected in [('server', [18, 23, False]), ('op_config', [12, 2147483647, True])]:
        common = tomllib.loads((work / folder / 'config/touhoulittlemaid-liequan-common.toml').read_text())
        require([common['maid'][k] for k in ('MaidWorkRange', 'OwnerMaxMaidNum', 'MaidGomokuOwnerLimit')] == expected,
                'Wrong global settings after save and deop in ' + folder)
    for key, value in {'MaidGoheiDamage': 3.5, 'MaidGoheiMagicDamage': 1.25, 'PlayerGoheiDamage': 8.5,
                       'PlayerGoheiMagicDamage': 2.25, 'PlayerGoheiIntervalTicks': 17, 'PlayerGoheiBaseBullets': 3,
                       'MaidGoheiTrajectoryCorrection': True, 'MaidGoheiCorrectionDegreesPerLevel': .375,
                       'MaidGoheiCorrectionTotalDegrees': 17.5, 'PlayerGoheiCorrectionTotalDegrees': 30.0,
                       'MaidGoheiBaseBullets': 1, 'MaidGoheiSmallGroupAt': 3, 'MaidGoheiLargeGroupAt': 8,
                       'MaidGoheiSmallGroupBullets': 4, 'MaidGoheiLargeGroupBullets': 7, 'MaidGoheiGroupFire': True,
                       'MaidGoheiIntervalTicks': 30, 'MaidGoheiRange': 24, 'MaidGoheiLifetimeTicks': 60,
                       'MaidGoheiSpeedMultiplier': 1.25, 'MaidGoheiLargeGroupAngle': 75.0, 'MaidGoheiEndersEnder': False,
                       'MaidGoheiQuickChargeTicksPerLevel': 2.25, 'MaidGoheiSpeedyBonusPerLevel': 0.25,
                       'MaidGoheiMultishotExtraBullets': 3, 'MaidGoheiMultishotDamageMultiplier': 0.8,
                       'MaidGoheiImpedingBaseTicks': 50, 'MaidGoheiImpedingTicksPerLevel': 12, 'MaidGoheiImpedingMaxLevel': 3,
                       'PlayerGoheiPowerCost': 0.1, 'PlayerGoheiMultishotDamageMultiplier': 0.65,
                       'PlayerGoheiAutoPower': False, 'AllowPlayerGoheiOffhand': True, 'PlayerGoheiSpreadDegrees': 1.0,
                       'PlayerGoheiCorrectionDegreesPerLevel': 1.5, 'ChefHatLimit': 5,
                       'CookingActionIntervalTicks': 13, 'CookingActionRandomTicks': 5,
                       'PlayerGoheiQuickChargeTicksPerLevel': 0.5}.items():
        require(saved[key] == value, f'{key} was {saved[key]}')
    require(saved['Games']['GOMOKU_MAID_Enabled'] is False and saved['Games']['GOMOKU_MAID_Experience'] == 37, 'Match settings')
    require(len(saved['DisabledTasks']) == len(saved['DisabledBaubles']) == 1, 'Catalog save')
    require(saved['Games']['HANETSUKI_FairMode'] is True, 'Fair mode reset')
    require([saved[k] for k in ('MaidMendIntervalSeconds', 'MaidMendMin', 'MaidMendMax')] == [3600, 5, 7],
            'Mending settings did not survive readback or changed after deop')
    require(saved['MaidMendWithStoredXp'] is False, 'Stored-XP mending toggle did not survive readback')
    require(saved['ActivityRewards']['MaidActivityIntervalSeconds'] == 3600, 'Activity cooldown lost or changed after deop')
    require([saved['ActivityRewards'][k] for k in ('MaidActivityWorkEnabled', 'MaidActivityPlayEnabled',
                                                    'MaidActivityPowerChance',
                                                    'MaidActivityPowerMin', 'MaidActivityPowerMax',
                                                    'MaidActivityFavorChance', 'MaidActivityFavorMin',
                                                    'MaidActivityFavorMax')] == [False, False, 100, .03, .07, 0, 2, 9],
            'Activity reward settings did not survive readback or changed after deop')
    print('PASS non-OP server-field filtering and personal controls, OP mending/activity bounds and precision, range-pair rejection, persisted readback, deop rejection, and existing settings coverage')


if __name__ == '__main__':
    run()
