"""Save real pre-tank-supply cooks in 1.7.11 and continue only permitted orders on the new build."""
import argparse
from collections import Counter
from hashlib import sha256
import json
from pathlib import Path
import re
import shutil
from unittest.mock import patch

import smoke
from kitchen_water_upgrade import K, POSITIONS, field, identity, maid, start
from pack_fixture import stage_work_mods
from smoke import prepare_entity_chunk, prepare_server, require, server, verify
from utility_smoke import no_drops

OLD = '26bec4383d864b2d2dc571e4b34306af5264bf3e90ebbb5b886440010f74bb4b'


def prepare(game, x):
    start(game, x)
    key = 'minecraft:lava_bucket' if x == 40 else 'minecraft:water_bucket'
    settings = {'enabled': x != 24, 'reserve': 1, 'filter': [key]}
    state = {'fabric:attachments': {'touhou_little_maid:backpack': {'type': 'touhou_little_maid:tank'}},
             'MaidBackpackState': {'tank': {'fluid': {'variant': {'fluid': 'minecraft:water'}, 'amount': 189945}}},
             'MaidAutomation': {'TANK': settings}}
    game.command('data merge entity ' + maid(x) + ' ' + json.dumps(state), 'Modified entity data')
    game.command('data modify entity ' + maid(x) + ' MaidBaubleInventory.stacks[1] set value '
                 '{id:"touhou_little_maid:ibuki_gourd"}', 'Modified entity data')


def snapshot(game, x):
    return (*identity(game, x), field(game, x, 'MaidAutomation.TANK'), field(game, x, 'MaidBaubleInventory.stacks[1]'))


def check(game, identities, old):
    for x in POSITIONS:
        require(snapshot(game, x) == identities[x], f'Hat, owner or rule changed {x}')
        amount = field(game, x, 'MaidBackpackState.tank.fluid.amount')
        done = 1 if old or x != 8 else 2
        require(int(amount.rstrip('Ll')) == (189945 if done == 1 else 108945), f'Wrong tank {x} {amount}')
        contents = field(game, x, 'MaidInventory.stacks')
        actual = Counter()
        for item, count in re.findall(r'\{id: "([^"]+)", count: (\d+)', contents):
            actual[item] += int(count)
        wanted = {'minecraft:diamond': x, 'minecraft:bucket': 1, K + 'stockpot_lid': 1, K + 'cooked_rice': done}
        if done == 1:
            wanted.update({K + 'rice': 1, 'minecraft:bowl': 1})
        require(actual == wanted, f'Expected {wanted} at {x}, found {contents}')
        print('PASS tank cook', x, 'meals', done, 'fluid', amount, 'settings', identities[x][3])
    no_drops(game)


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--reference', type=Path, required=True, help='Local 1.7.11+mc26.2 release')
    previous = parser.parse_args().reference
    require(sha256(previous.read_bytes()).hexdigest() == OLD, 'Expected the 1.7.11 release')
    current = verify()
    work, port, cp = prepare_server(previous, 'tank-upgrade-')
    mods = work / 'server/mods'
    stage_work_mods(mods, lithium=True)
    with patch.object(smoke, 'VERSION', '1.7.11+mc26.2'), server(work, cp, 'old', port) as game:
        game.command('forceload add 0 0 47 15', 'to be force loaded')
        for x in POSITIONS:
            prepare_entity_chunk(game, f'{x} 80 8')
        game.command('fill 0 78 0 47 79 15 minecraft:stone', 'Successfully filled')
        game.command('time set noon', 'Set minecraft:overworld')
        game.command('tick freeze', 'The game is frozen')
        for x in POSITIONS:
            prepare(game, x)
        identities = {x: snapshot(game, x) for x in POSITIONS}
        game.command('tick unfreeze', 'The game is running normally')
        game.command('tick sprint 1400', 'Sprint completed')
        check(game, identities, True)
    (mods / previous.name).rename(work / 'previous.jar')
    shutil.copyfile(current, mods / current.name)
    for phase in ('upgrade', 'resaved'):
        with server(work, cp, phase, port) as game:
            prepare_entity_chunk(game, '40 80 8')
            game.command('tick sprint 1400', 'Sprint completed')
            check(game, identities, False)
    print('PASS 1.7.11 to current, enabled, disabled, filtered, non-integral volumes, original hats and no double draw')


if __name__ == '__main__':
    run()
