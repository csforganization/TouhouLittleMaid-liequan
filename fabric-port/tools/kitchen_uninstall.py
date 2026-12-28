"""Remove optional kitchens while actual cooks have borrowed tools in hand. Never touch a live install."""
from pathlib import Path
import re
import shutil

from pack_fixture import stage_work_mods
from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import match, tick
from utensils import call, kitchens
from utility_smoke import step


def cook(n):
    return f'@e[type=touhou_little_maid:maid,name=chef{n},limit=1]'


def snapshot(game, original=None):
    workers = {}
    for i in range(20):
        result = game.command('data get entity ' + cook(i), r'has the following entity data: (.*)|No entity was found')
        data = result[1]
        require(data is not None, f'Lost chef {i}')
        identity = re.search(r'UUID: (\[I;[^\]]+\])', data)
        require(identity and identity[1] not in workers.values(), f'Missing or duplicate UUID for chef {i}')
        workers[i] = identity[1]
        diamonds = re.findall(r'item: \{([^{}]*id: "minecraft:diamond"[^{}]*)\}', data)
        require(len(diamonds) == 1 and 'id: "minecraft:shulker_box"' in data, f'Changed nested stock of chef {i}')
        quantity = re.search(r'count: (\d+)', diamonds[0])
        require((int(quantity[1]) if quantity else 1) == i + 1, f'Changed diamond count for chef {i}')
        require(data.count('id: "minecraft:iron_sword"') == 1 and f'sword-{i}' in data, f'Changed weapon of chef {i}')
        require('touhou_little_maid:scarlet_chef_hat' in data and 'LiequanRecipe' in data
                and 'LiequanStation' in data, f'Lost hat for chef {i}')
        if original is not None:
            require(not any(key in data for key in ('CookingUtensils:', 'MaidWorkGrip:', 'CookingJobs:',
                                                     'id: "kaleidoscope_cookery:')), f'Stale cooking data for chef {i}')
            require(match(game, 'entity ' + cook(i)[:-1] + ',nbt={equipment:{mainhand:{id:"minecraft:iron_sword"}}}]'),
                    f'Unrestored hand for chef {i}')
    require(original is None or workers == original, 'Different identities')
    print('PASS', len(workers), 'unique cooks, named swords, hats and 210 diamonds in shulker boxes')
    return workers


def run():
    artifact = verify()
    root, port, cp = prepare_server(artifact, 'kitchen-uninstall-')
    directory = root / 'server'
    mods = directory / 'mods'
    api, = mods.glob('fabric-api-*.jar')
    staged = stage_work_mods(mods)
    build_probe(directory, [*cp, *mods.glob('forgeconfigapiport-*.jar'), *staged],
                api, artifact, 'UtensilProbe', server_side=True)
    probe = Path(shutil.copyfile(directory / 'probe.jar', mods / 'kitchen-probe.jar'))
    with server(root, cp, 'installed', port) as game:
        kitchens(game)
        game.command('tick freeze', 'The game is frozen')
        call(game, 'start')
        step(game, 24)
        for _ in range(24):
            if any(match(game, 'entity @e[type=touhou_little_maid:maid,nbt={MaidWorkGrip:{Item:"kaleidoscope_cookery:'
                         + name + '"},CookingUtensils:{}}]') for name in ('iron_kitchen_knife', 'kitchen_shovel')):
                break
            step(game, 2)
        else:
            raise AssertionError('No cook holding a real loan at save')
        call(game, 'save')
        saved = snapshot(game)
        print('PASS saved during a real loan with equipment from an optional mod')
    for index, path in enumerate([*staged, probe]):
        expected = f'sample-{index}.jar' if index < len(staged) else 'kitchen-probe.jar'
        require(path.resolve() == root / 'server/mods' / expected and path.is_file(), 'Unexpected fixture path')
        path.unlink()
    for name in ('removed', 'resaved'):
        with server(root, cp, name, port) as game:
            prepare_entity_chunk(game)
            prepare_entity_chunk(game, '56 80 89')
            tick(game, 250)
            snapshot(game, saved)
            require(not match(game, 'entity @e[type=minecraft:item]'), 'Unexpected dropped item')
    print('PASS unloaded cooking addons, recovered real equipment and removed stale loans through two restarts')


if __name__ == '__main__':
    run()
