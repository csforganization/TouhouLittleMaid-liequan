"""Resume a meal started in a disposable 1.5.0 world with an old hat and a real cooking pot."""
import argparse
from hashlib import sha256
from pathlib import Path
from shutil import copyfile
from unittest.mock import patch

import smoke
from compat_smoke import resident
from pack_fixture import stage_pack
from smoke import MAID, entity_data, prepare_entity_chunk, prepare_server, require, server, verify

OLD = 'fee2e38ee2f78d895b8a1f3ca71e04035b1aff53af0d97d432fa28f5cafa7ce7'
RECIPE = 'farmersdelight:cooking/cooked_rice'


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--reference', type=Path, required=True, help='Local 1.5.0+mc26.2 JAR')
    reference = parser.parse_args().reference
    require(sha256(reference.read_bytes()).hexdigest() == OLD, 'Expected the 1.5.0 fixture')
    current = verify()
    work, port, cp = prepare_server(reference, 'cook-upgrade-')
    mods = work / 'server/mods'
    stage_pack(mods, ('FarmersDelight-',))
    with patch.object(smoke, 'VERSION', '1.5.0+mc26.2'):
        with server(work, cp, 'previous', port) as game:
            game.command('forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game)
            game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
            game.command('setblock 9 79 8 minecraft:magma_block', 'Changed the block')
            game.command('setblock 9 80 8 farmersdelight:cooking_pot', 'Changed the block')
            resident(game, 'tlm_test', 'cooking', 8, 8)
            data = ('{NoAI:0b,MaidBaubleInventory:{stacks:[{id:"touhou_little_maid:scarlet_chef_hat",'
                    'components:{"minecraft:custom_data":{LiequanRecipe:"' + RECIPE + '",LiequanStation:'
                    '{dimension:"minecraft:overworld",pos:[I;9,80,8]}}}}]},MaidInventory:{stacks:'
                    '[{id:"farmersdelight:rice"},{id:"minecraft:bowl",count:3},{id:"minecraft:diamond",count:5}]}}')
            game.command(f'data merge entity {MAID} ' + data, 'Modified entity data')
            game.command('tick sprint 35', 'Sprint completed')
            game.command('tick freeze', 'The game is frozen')
            job = entity_data(game, 'CookingJobs[0]')
            require(RECIPE in job and 'added: 1' in job and 'goal:' not in job, 'Not an old running job: ' + job)
            maid = entity_data(game, 'UUID')
    (mods / reference.name).rename(work / 'previous.jar')
    copyfile(current, mods / current.name)
    for step in ('upgraded', 'resaved'):
        with server(work, cp, step, port) as game:
            prepare_entity_chunk(game)
            game.command('tick sprint 450', 'Sprint completed')
            require(entity_data(game, 'UUID') == maid, 'Different maid')
            hat = entity_data(game, 'MaidBaubleInventory.stacks[0]')
            require('LiequanStation' in hat and RECIPE in hat, 'Hat binding changed')
            bag = entity_data(game, 'MaidInventory.stacks')
            require('farmersdelight:cooked_rice' in bag and 'farmersdelight:rice' not in bag, bag)
            for item, amount in [('minecraft:bowl', 2), ('minecraft:diamond', 5), ('farmersdelight:cooked_rice', 1)]:
                require(entity_data(game, 'MaidInventory.stacks[{id:"' + item + '"}].count') == str(amount), bag)
            result = game.command(f'execute unless data entity {MAID} CookingJobs', 'Test passed|Test failed')
            require(result[0] == 'Test passed', 'Stale job')
    print('PASS 1.5.0 meal carried through upgrade, one serving, same hat binding, inventory and UUID on reload')


if __name__ == '__main__':
    run()
