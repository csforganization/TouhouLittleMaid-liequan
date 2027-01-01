"""Upgrade an actual 1.7.12 world with stored maid XP and worn gear on an isolated dedicated server."""
import argparse
import json
import shutil
import tomllib
from hashlib import sha256
from pathlib import Path
from unittest.mock import patch

import smoke
from smoke import EXPERIENCE, entity_data, prepare_entity_chunk, prepare_server, require, server, verify

OLD = '619aea10e68cd6497bdb91bb496c3817b977fa5f43ae0263f94dcd1ba5a751aa'
SLOTS = ['equipment.mainhand', 'MaidBaubleInventory.stacks[0]', 'MaidInventory.stacks[0]']


def worn(item):
    return {'id': item, 'count': 1, 'components': {'minecraft:damage': 100, 'minecraft:enchantments': {'minecraft:mending': 1}}}


def snapshot(game):
    game.command('tick freeze', 'The game is frozen')
    damage = [int(entity_data(game, slot + '.components."minecraft:damage"')) for slot in SLOTS]
    return entity_data(game, 'UUID'), int(entity_data(game, EXPERIENCE)), damage


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--reference', required=True, type=Path, help='Local 1.7.12+mc26.2 release')
    previous = parser.parse_args().reference
    require(sha256(previous.read_bytes()).hexdigest() == OLD, 'Expected 1.7.12 release')
    current = verify()
    work, port, cp = prepare_server(previous, 'mending-upgrade-')
    mods = work / 'server/mods'
    config = work / 'server/config'
    config.mkdir(exist_ok=True)
    settings = config / 'touhoulittlemaid-liequan-server.toml'
    common = config / 'touhoulittlemaid-liequan-common.toml'
    settings.write_text('CookingActionIntervalTicks = 16\nPlayerPowerLimit = 8.5\n')
    common.write_text('[maid]\nMaidWorkRange = 18\nOwnerMaxMaidNum = 6\n')
    with patch.object(smoke, 'VERSION', '1.7.12+mc26.2'), server(work, cp, 'old', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        data = {'Tags': ['tlm_test'], 'Owner': [1, 2, 3, 4], 'PersistenceRequired': True, 'NoAI': True, 'NoGravity': True,
                'equipment': {'mainhand': worn('minecraft:iron_sword')},
                'MaidBaubleInventory': {'stacks': [worn('touhou_little_maid:fire_protect_bauble')]},
                'MaidInventory': {'stacks': [worn('minecraft:iron_pickaxe')]},
                'fabric:attachments': {'touhou_little_maid:stats': {'hunger': 20, 'favorability': 30,
                                                                     'experience': 200, 'struck_by_lightning': False}}}
        game.command('summon touhou_little_maid:maid 8 80 8 ' + json.dumps(data), 'Summoned new')
        game.command('tick sprint 2000', 'Sprint completed')
        identity, xp, damage = snapshot(game)
        require(xp == 200 and damage == [100, 100, 100], 'Unexpected 1.7.12 baseline')
    old = tomllib.loads(settings.read_text())
    require('MaidMendIntervalSeconds' not in old and 'ActivityRewards' not in old, 'Not an old config')
    (mods / previous.name).rename(work / 'previous.jar')
    shutil.copyfile(current, mods / current.name)
    with server(work, cp, 'upgraded', port) as game:
        prepare_entity_chunk(game)
        game.command('tick sprint 2000', 'Sprint completed')
        upgraded = snapshot(game)
        uid, left, (hand, bauble, bag) = upgraded
        repaired = 200 - hand - bauble
        require(uid == identity and bag == 100 and 10 <= repaired <= 24, 'Invalid repair or maid changed')
        require(repaired <= (xp - left) * 2 <= repaired + 6, 'XP spent outside the possible range')
    new = tomllib.loads(settings.read_text())
    require(all(new[k] == v for k, v in old.items()) and new['CookingActionIntervalTicks'] == 16
            and new['PlayerPowerLimit'] == 8.5, 'Legacy server settings changed')
    require(new['MaidMendWithStoredXp'] and new['MaidMendIntervalSeconds'] == 20
            and new['MaidMendMin'] == 2 and new['MaidMendMax'] == 4, 'New repair defaults missing')
    rewards = new['ActivityRewards']
    require(rewards['MaidActivityWorkEnabled'] and rewards['MaidActivityPlayEnabled']
            and rewards['MaidActivityIntervalSeconds'] == 60 and rewards['MaidActivityPowerChance'] == 10
            and rewards['MaidActivityPowerMin'] == 0.04 and rewards['MaidActivityPowerMax'] == 0.06
            and rewards['MaidActivityFavorChance'] == 10 and rewards['MaidActivityFavorMin'] == 1
            and rewards['MaidActivityFavorMax'] == 1, 'New activity defaults missing')
    rules = tomllib.loads(common.read_text())['maid']
    require(rules['MaidWorkRange'] == 18 and rules['OwnerMaxMaidNum'] == 6, 'Legacy common settings changed')
    settings.write_text(settings.read_text().replace('MaidMendWithStoredXp = true', 'MaidMendWithStoredXp = false'))
    with server(work, cp, 'resaved', port) as game:
        prepare_entity_chunk(game)
        game.command('tick sprint 2000', 'Sprint completed')
        require(snapshot(game) == upgraded, 'Lost repairs on restart or ignored disabled setting')
    print('PASS 1.7.12 upgrade, old settings, new defaults, same maid and backpack, stored XP and restart',
          'XP', left, 'hand damage', hand, 'bauble damage', bauble)


if __name__ == '__main__':
    run()
