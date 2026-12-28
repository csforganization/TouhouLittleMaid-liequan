"""Compare normalized Forge → Fabric recipe signatures. This does not run the game."""

import argparse
import json
from collections import Counter
from pathlib import Path
from zipfile import ZipFile

from verify_jar import FORGE_ROOT, MOD_ID, ROOT, require, verify

BED_COLORS = ('pink', 'white', 'black', 'yellow', 'blue', 'green', 'purple')


def ingredient(value):
    if isinstance(value, str):
        return value
    if 'item' in value:
        return value['item']
    tag = value['tag']
    if tag.startswith('forge:'):
        path = tag.removeprefix('forge:')
        # Forge 1.20.1's tag excludes crying obsidian; the parent #c:obsidians includes it.
        path = {'gunpowder': 'gunpowders', 'obsidian': 'obsidians/normal'}.get(path, path)
        tag = 'c:' + path
    return '#' + tag


def signature(recipe):
    kind = recipe['type']
    if kind == f'{MOD_ID}:altar_crafting':
        output = recipe['output']
        item = output.get('nbt', {}).get('Item', {})
        result = item['id'] if output['type'] == 'minecraft:item' else output['type']
        if result == f'{MOD_ID}:maid_bed':
            result = f'{MOD_ID}:pink_maid_bed'
        require(item.get('tag', {}) in ({}, {'Damage': 0}), f'Compare custom output data explicitly: {result}')
        count = item.get('Count', 1)
        kind = 'altar'
    else:
        item = recipe['result']
        result = item.get('item') or item['id']
        # The port reads these defaults from ItemChair.getData; the real table test checks the result.
        if 'nbt' in item:
            require(result == f'{MOD_ID}:chair' and item['nbt'] == {
                'ModelId': f'{MOD_ID}:cushion', 'MountedHeight': 0.0, 'TameableCanRide': True},
                f'Compare custom output NBT explicitly: {result}')
        require(not item.get('components'), f'Compare custom output components explicitly: {result}')
        count = item.get('count', 1)
        if kind == f'{MOD_ID}:altar_recipe':
            # For entity recipes the template is neither the actual drop nor the JEI display stack.
            if recipe['entity'] != 'minecraft:item':
                result, count = recipe['entity'], 1
            kind = 'altar'
    if 'pattern' in recipe:
        grid = {letter: ingredient(value) for letter, value in recipe['key'].items()}
        grid[' '] = None
        inputs = tuple(tuple(grid[c] for c in row) for row in recipe['pattern'])
    else:
        inputs = Counter(map(ingredient, recipe['ingredients']))
    return (kind, result), (count, recipe.get('power'), inputs)


def index(recipes):
    entries = {}
    for path, recipe in recipes:
        if recipe['type'] == 'forge:conditional':
            require(Path(path).stem == 'memorizable_gensokyo' and
                    recipe['recipes'][0]['conditions'] == [{'type': 'forge:mod_loaded', 'modid': 'patchouli'}],
                    f'Unexpected conditional: {path}')
            print('Excluded (Patchouli):', Path(path).name)
            continue
        key, value = signature(recipe)
        require(key not in entries, f'Multiple recipes for {key}; compare explicitly: {path}')
        entries[key] = value
    return entries


def forge_recipes():
    source = FORGE_ROOT / 'src/main/resources/data' / MOD_ID / 'recipes'
    require(source.is_dir(), 'Run from the checkout containing both the Forge and Fabric projects')
    return index((path, json.loads(path.read_bytes())) for path in sorted(source.rglob('*.json')))


def expected_recipes(forge):
    expected = dict(forge)
    require(len(forge) == 48, 'Review the Forge recipe baseline')
    for color in BED_COLORS:
        bed = f'{MOD_ID}:{color}_maid_bed'
        if color != 'pink':
            expected['altar', bed] = (1, 0.2, Counter({f'minecraft:{color}_wool': 3, '#minecraft:planks': 3}))
        expected['minecraft:crafting_shapeless', bed] = (
            1, None, Counter([f'#{MOD_ID}:maid_bed', f'#c:dyes/{color}']))
    for name, items in {
        'ibuki_gourd': 'heart_of_the_sea nautilus_shell sponge pumpkin cauldron hopper',
        'mini_hakkero': 'netherite_ingot blaze_rod fire_charge blast_furnace crying_obsidian comparator',
        'alice_doll': 'totem_of_undying armor_stand string red_wool observer crafter',
        'inventory_astrolabe': 'recovery_compass shulker_shell ender_eye lodestone amethyst_block hopper',
        'scarlet_chef_hat': ('white_wool kaleidoscope_cookery:kitchen_shovel enchanted_golden_apple '
                             'netherite_block nether_star heavy_core'),
        'recall_bell': 'bell recovery_compass echo_shard ender_eye ghast_tear nether_star',
    }.items():
        ingredients = Counter(key if ':' in key else 'minecraft:' + key for key in items.split())
        expected['altar', f'{MOD_ID}:{name}'] = (1, 'max', ingredients)
    return expected


def check_parity(forge, fabric, jar):
    expected = expected_recipes(forge)
    changed = [k for k in sorted(expected.keys() | fabric.keys()) if expected.get(k) != fabric.get(k)]
    require(not changed, f'Unexpected recipe differences ({len(changed)}): {changed}')
    beds = json.loads(jar.read(f'data/{MOD_ID}/tags/item/maid_bed.json'))
    require(Counter(beds['values']) == Counter(f'{MOD_ID}:{c}_maid_bed' for c in BED_COLORS), 'Wrong dye inputs')
    quartz = json.loads(jar.read('data/c/tags/item/storage_blocks/quartz.json'))
    require(quartz == {'values': ['minecraft:quartz_block']}, 'Incorrect or replacing quartz storage tag')
    print(f'PASS: {len(forge)} Forge recipes, {len(expected) - len(forge)} Fabric additions, bed and quartz tags')


def compare(artifact, check=False):
    forge = forge_recipes()
    with ZipFile(artifact) as jar:
        fabric = index((name, json.loads(jar.read(name))) for name in jar.namelist()
                       if name.startswith(f'data/{MOD_ID}/recipe/') and name.endswith('.json'))
    require(forge and fabric, 'No recipes found')
    for key in sorted(forge.keys() - fabric.keys()):
        print('Forge only:', *key)
    for key in sorted(fabric.keys() - forge.keys()):
        print('Fabric only:', *key)
    for key in sorted(forge.keys() & fabric.keys()):
        if forge[key] != fabric[key]:
            print('Changed:', *key, '\n  Forge: ', *forge[key], '\n  Fabric:', *fabric[key])
    for kind in sorted({kind for kind, _ in forge}):
        keys = [key for key in forge if key[0] == kind]
        matches = sum(forge[k] == fabric.get(k) for k in keys)
        print(f'{kind}: {matches}/{len(keys)} normalized Forge signatures matched')
    if check:
        with ZipFile(artifact) as jar:
            check_parity(forge, fabric, jar)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true', help='fail on drift, including the additional beds and dyes')
    args = parser.parse_args()
    compare(verify(), args.check)
