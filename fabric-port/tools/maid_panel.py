"""Exercise server-side panels through an actual headless 26.2 client and verify permission changes."""
import tomllib

from admin_smoke import request
from smoke import TestClients, client_session, entity_data, entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'panel-')
    with TestClients() as clients:
        with server(work, cp, 'panel', port, clients=clients) as game:
            game.command('forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game)
            game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
            with client_session(work, artifact, port, game, 'ADMIN') as client:
                request(client, 'TREE user')
                request(client, 'tlm admin', r'command\.unknown\.(command|argument)')
                game.command('op TlmTest', 'Made TlmTest a server operator')
                request(client, 'TREE op')
                game.command('summon touhou_little_maid:maid 8 80 7 {NoAI:1b,NoGravity:1b,PersistenceRequired:1b,'
                             'Tags:["tlm_test"],Owner:[I;0,0,0,874],MaidInventory:{stacks:[{id:"minecraft:diamond",count:7}]}}',
                             'Summoned new')
                request(client, 'tlm admin')
                for button in ('全局规则', '女仆工作范围', '+1', '返回', '返回',
                               '玩家御币', '允许副手使用御币', '玩家御币 · 普通伤害', '+1', '返回',
                               '玩家御币 · 法术伤害', '-1', '返回', '随机散布', '-1', '返回', '返回',
                               '对局设置与奖励', '下一页', '羽球公平对战', '返回',
                               '玩法设置', '全服 P 点上限', '-1', '返回', '全服 P 点上限', '+1', '确认操作',
                               '烹饪动作间隔', '+1', '返回', '烹饪随机加时', '-1', '返回',
                               '女仆使用嬗变饭袋', '使用存量经验修补',
                               '存量修补间隔（秒）', '+1', '返回', '单次修补耐久下限', '+1', '返回',
                               '单次修补耐久上限', '+1', '返回', '下一页', '工作奖励', '游戏奖励',
                               '工作与游戏奖励间隔（秒）', '+10', '返回',
                               '掉落 P 点概率（%）', '+1', '返回',
                               '每次掉落 P 点下限', '+0.01', '返回', '每次掉落 P 点上限', '+0.01', '返回',
                               '增加好感度概率（%）', '+1', '返回', '每次增加好感度上限', '+1', '返回',
                               '每次增加好感度下限', '+1', '返回'):
                    request(client, 'PANEL ' + button)
                request(client, 'PANEL 上一页')
                request(client, 'PANEL 单次修补耐久下限')
                for _ in range(2):
                    request(client, 'PANEL +1')
                request(client, 'PANEL +1', 'panel.touhou_little_maid.op.activity_bounds')
                request(client, 'PANEL 返回')
                request(client, 'PANEL 下一页')
                request(client, 'PANEL 每次掉落 P 点下限')
                for _ in range(2):
                    request(client, 'PANEL +0.01')
                request(client, 'PANEL +0.01', 'panel.touhou_little_maid.op.activity_bounds')
                request(client, 'PANEL 返回')
                request(client, 'PANEL 每次增加好感度下限')
                request(client, 'PANEL +1', 'panel.touhou_little_maid.op.activity_bounds')
                request(client, 'PANEL 返回')
                request(client, 'PANEL 返回')
                for button in ('女仆附魔', '快速装填', '-1', '+0.1', '返回', '末影终结者',
                               '下一页', '允许弹道修正附魔生效', '弹道修正 · 每级每刻转角', '+0.01', '返回',
                               '弹道修正 · 累计转角上限', '-1', '返回', '返回', '女仆御币',
                               '小群弹数', '-1', '返回', '大群弹数', '-10', '返回', '射击间隔', '+1', '返回',
                               '下一页', '女仆御币 · 普通伤害', '+1', '返回', '女仆御币 · 法术伤害', '+1', '返回', '返回'):
                    request(client, 'PANEL ' + button)
                request(client, 'PANEL 玩法设置')
                request(client, 'PANEL 存量修补间隔（秒）')
                game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
                request(client, 'PANEL +1', 'panel.touhou_little_maid.expired')
                game.command('op TlmTest', 'Made TlmTest a server operator')
                request(client, 'TREE op')
                request(client, 'tlm admin')
                for button in ('女仆管理', '钻石', '删除物品', '确认操作'):
                    request(client, 'PANEL ' + button)
                require('diamond' not in entity_data(game, 'MaidInventory.stacks'), 'Stack survived deletion')
                request(client, 'PANEL 召回为照片')
                request(client, 'AWAIT 确认操作')
                game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
                request(client, 'PANEL 确认操作', 'panel.touhou_little_maid.expired')
                request(client, 'TREE user')
                require(entity_data(game, 'Owner') == '[I; 0, 0, 0, 874]', 'Recall after deop')
                game.command('op TlmTest', 'Made TlmTest a server operator')
                request(client, 'TREE op')
                request(client, 'tlm admin')
                for button in ('女仆管理', '召回为照片'):
                    request(client, 'PANEL ' + button)
                request(client, 'PANEL 确认操作', 'panel.touhou_little_maid.result.success')
                photo = entity_data_for(game, 'TlmTest', 'SelectedItem')
                require('touhou_little_maid:photo' in photo and 'LiequanGeneration: 1L' in photo and 'diamond' not in photo, photo)
                request(client, 'PANEL 完全删除')
                request(client, 'PANEL 确认删除女仆', 'panel.touhou_little_maid.result.success')
                request(client, 'PANEL 登记旧载体')
                request(client, 'PANEL 确认操作', 'panel.touhou_little_maid.result.changed')
        settings = work / 'server/config/touhoulittlemaid-liequan-server.toml'
        common = tomllib.loads(settings.with_name('touhoulittlemaid-liequan-common.toml').read_text())
        require(common['maid']['MaidWorkRange'] == 13, 'No-Cloth global rule not persisted on server')
        saved = tomllib.loads(settings.read_text())
        require([saved[k] for k in ('PlayerGoheiDamage', 'PlayerGoheiMagicDamage', 'MaidGoheiDamage', 'MaidGoheiMagicDamage')]
                == [7, 3, 0, 1], 'Damage settings not saved')
        require([saved[k] for k in ('MaidGoheiSmallGroupBullets', 'MaidGoheiLargeGroupBullets', 'MaidGoheiIntervalTicks',
                                    'MaidGoheiEndersEnder', 'PlayerGoheiIntervalTicks')] == [7, 22, 23, False, 10],
                'Maid gohei pages and player settings')
        require(saved['MaidGoheiQuickChargeTicksPerLevel'] == 4.1 and saved['PlayerGoheiQuickChargeTicksPerLevel'] == .5,
                'Separate quick charge values')
        require(saved['MaidGoheiTrajectoryCorrection'] is True, 'Maid correction switch not saved')
        require([saved[k + 'GoheiCorrection' + field] for k in ('Maid', 'Player')
                 for field in ('DegreesPerLevel', 'TotalDegrees')] == [.635, 29, .625, 30], 'Maid correction controls')
        require(saved['PlayerPowerLimit'] == 6, 'Staged limit changes or confirmation')
        require(saved['CookingActionIntervalTicks'] == 6 and saved['CookingActionRandomTicks'] == 4, 'Cooking interval')
        require(saved['AllowMaidLunchBag'] is False and saved['AllowPlayerGoheiOffhand'] is False, 'Config not persisted')
        require(saved['PlayerGoheiSpreadDegrees'] == 0.0 and saved['Games']['HANETSUKI_FairMode'] is False,
                'Spread or fair mode not persisted')
        require([saved[k] for k in ('MaidMendIntervalSeconds', 'MaidMendMin', 'MaidMendMax')] == [21, 5, 5],
                'No-Cloth mending fallback did not persist or reject invalid range')
        require(saved['MaidMendWithStoredXp'] is False, 'No-Cloth mending toggle was not persisted')
        require(saved['ActivityRewards']['MaidActivityIntervalSeconds'] == 70, 'No-Cloth activity cooldown not saved')
        require([saved['ActivityRewards'][k] for k in ('MaidActivityWorkEnabled', 'MaidActivityPlayEnabled',
                                                        'MaidActivityPowerChance',
                                                        'MaidActivityPowerMin', 'MaidActivityPowerMax',
                                                        'MaidActivityFavorChance', 'MaidActivityFavorMin',
                                                        'MaidActivityFavorMax')] == [False, False, 11, .07, .07, 11, 2, 2],
                'No-Cloth activity fallback did not persist or reject invalid range')
    print('PASS admin panel, no-Cloth repair/activity persistence and bounds, deop rejection, cooking settings, spread, fair mode, deletion, recall and invalid old photo')


if __name__ == '__main__':
    run()
