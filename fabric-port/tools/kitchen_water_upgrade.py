"""Continue a real 1.7.3 soup order at each of three points, then add taps for the second meal."""
import argparse
from collections import Counter
from hashlib import sha256
import json
from pathlib import Path
import re
import shutil
from unittest.mock import patch

import smoke
from compat_smoke import block, resident
from pack_fixture import stage_work_mods
from smoke import entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from utility_smoke import no_drops, step

OLD = 'c6fa020f9be160368ac144db3628a97843c932915d7b845c7228e36e9558736f'
K = 'kaleidoscope_cookery:'
RECIPE = K + 'stockpot/rice_1'
POSITIONS = (8, 24, 40)


def maid(x):
    return f'@e[type=touhou_little_maid:maid,tag=chef_{x},limit=1]'


def field(game, x, path):
    return entity_data_for(game, maid(x), path)


def station(game, x):
    return game.command(f'data get block {x + 1} 80 8', r'has the following block data: (.*)')[1]


def start(game, x):
    game.command(f'setblock {x + 1} 79 8 minecraft:magma_block', 'Changed the block')
    game.command(f'setblock {x + 1} 80 8 {K}stockpot', 'Changed the block')
    resident(game, 'chef_' + str(x), 'cooking', x, 8)
    hat = {'id': 'touhou_little_maid:scarlet_chef_hat', 'components': {'minecraft:custom_data': {
        'LiequanRecipe': RECIPE, 'LiequanResult': K + 'cooked_rice',
        'LiequanStation': {'dimension': 'minecraft:overworld', 'pos': [x + 1, 80, 8]}}}}
    supplies = {K + 'rice': 2, 'minecraft:bowl': 2, K + 'stockpot_lid': 1,
                'minecraft:water_bucket': 1, 'minecraft:diamond': x}
    data = {'NoAI': False, 'MaidBaubleInventory': {'stacks': [hat]}, 'MaidInventory': {
        'stacks': [{'id': key, 'count': value} for key, value in supplies.items()]}}
    game.command('data merge entity ' + maid(x) + ' ' + json.dumps(data), 'Modified entity data')


def identity(game, x):
    return [field(game, x, key) for key in ('UUID', 'Owner', 'MaidBaubleInventory.stacks[0]')]


def verify_stock(game, identities, taps):
    for x in POSITIONS:
        require(identity(game, x) == identities[x], f'Changed identity or hat at {x}')
        done = 2 if taps and x != 40 else 1
        expected = {'minecraft:diamond': x, 'minecraft:bucket': 1, K + 'stockpot_lid': 1, K + 'cooked_rice': done}
        if done == 1:
            expected.update({K + 'rice': 1, 'minecraft:bowl': 1})
        contents = field(game, x, 'MaidInventory.stacks')
        # HotUntil differs between servings, so the same food can occupy several slots.
        actual = Counter()
        slots = re.findall(r'\{id: "([^"]+)", count: (\d+)', contents)
        require(len(slots) == contents.count('id: "'), 'Unknown stack data ' + contents)
        for item, count in slots:
            actual[item] += int(count)
        require(actual == expected, f'At {x}, expected {expected}, found {contents}')
        require(game.command(f'execute unless data entity {maid(x)} CookingJobs',
                             'Test passed|Test failed')[0] == 'Test passed', 'Stale job')
        block(game, f'{x + 1} 80 8', K + 'stockpot{Status:0}')
    if taps:
        for x, height in [(9, 1), (23, 3)]:
            block(game, f'{x} 81 7', f'minecraft:water_cauldron[level={height}]')
            block(game, f'{x} 81 8', 'kaleidoscope_tavern:tap[open=false]')
        block(game, '23 80 8', 'minecraft:cauldron')
    no_drops(game)


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--reference', type=Path, required=True, help='Local 1.7.3+mc26.2 JAR')
    reference = parser.parse_args().reference
    require(sha256(reference.read_bytes()).hexdigest() == OLD, 'Expected the 1.7.3 release')
    current = verify()
    work, port, cp = prepare_server(reference, 'cook-upgrade-')
    mods = work / 'server/mods'
    stage_work_mods(mods, lithium=True)
    with patch.object(smoke, 'VERSION', '1.7.3+mc26.2'), server(work, cp, 'old', port) as game:
        game.command('forceload add 0 0 47 15', 'to be force loaded')
        for x in POSITIONS:
            prepare_entity_chunk(game, f'{x} 80 8')
        game.command('fill 0 78 0 47 79 15 minecraft:stone', 'Successfully filled')
        game.command('time set noon', 'Set minecraft:overworld')
        game.command('tick freeze', 'The game is frozen')
        # 1.7.3 performs one action every five ticks. Stop once each pot has a distinct state.
        for x in POSITIONS:
            start(game, x)
            step(game, 5)
        identities = {x: identity(game, x) for x in POSITIONS}
        for x in POSITIONS:
            job = field(game, x, 'CookingJobs[0]')
            pot = station(game, x)
            require(RECIPE in job and 'started: 1b' in job and f'added: {int(x != 40)}' in job, job)
            require(('stockpot_lid' in pot) == (x == 8) and 'SoupBaseId: "minecraft:water"' in pot, pot)
            require('minecraft:bucket' in field(game, x, 'MaidInventory.stacks'), 'Missing returned bucket')
        print('PASS 1.7.3 saved with lid, rice added without lid, water only')
    (mods / reference.name).rename(work / 'previous.jar')
    shutil.copyfile(current, mods / current.name)
    with server(work, cp, 'upgrade', port) as game:
        prepare_entity_chunk(game)
        game.command('tick sprint 500', 'Sprint completed')
        verify_stock(game, identities, False)
        print('PASS all partial orders resumed once, old bucket returned and no water generated')
        game.command('setblock 23 80 8 minecraft:cauldron', 'Changed the block')
        for x, height in [(9, 1), (23, 3)]:
            game.command(f'setblock {x} 81 7 minecraft:water_cauldron[level={height}]', 'Changed the block')
            game.command(f'setblock {x} 81 8 kaleidoscope_tavern:tap[facing=south]', 'Changed the block')
        game.command('tick sprint 950', 'Sprint completed')
        verify_stock(game, identities, True)
    with server(work, cp, 'resaved', port) as game:
        prepare_entity_chunk(game)
        game.command('tick sprint 450', 'Sprint completed')
        verify_stock(game, identities, True)
    print('PASS 1.7.3 orders and new direct/bucket taps, dry control, 3 identities and inventories after restart')


if __name__ == '__main__':
    run()
