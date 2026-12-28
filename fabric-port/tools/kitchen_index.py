"""Compare automatic candidates to exhaustive ingredient checks in the local kitchen pack."""
import argparse
import json
from unittest.mock import patch

import pack_fixture
import smoke
from load_fixture import select_build


def changes(game):
    pack = game.cwd / 'world/datapacks/ingredient_index'
    folder = pack / 'data/tlm_index/recipe'
    folder.mkdir(parents=True)
    (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Food index probe',
                                                            'min_format': [107, 1], 'max_format': [107, 1]}}))
    tags = folder.parent / 'tags/item'
    tags.mkdir(parents=True)
    for name, rule in [('tag', '#tlm_index:fish'), ('special', {'fabric:type': 'fabric:components', 'base': 'minecraft:cod',
                                                              'components': {'minecraft:enchantment_glint_override': True}})]:
        entry = {'type': 'farmersdelight:cooking', 'cookingtime': 60, 'experience': 0.1,
                 'ingredients': [{'fabric:type': 'fabric:any', 'ingredients': [rule, 'minecraft:beetroot']}],
                 'result': {'id': 'minecraft:cooked_cod'}}
        (folder / (name + '.json')).write_text(json.dumps(entry))
    for phase, item in [('initial', 'cod'), ('replaced', 'salmon'), ('removed', '')]:
        if item:
            (tags / 'fish.json').write_text(json.dumps({'values': ['minecraft:' + item]}))
            game.command('reload', r'Loaded \d+ advancements')
        else:
            game.command('datapack disable "file/ingredient_index"', r'Loaded \d+ advancements')
        result = game.command('tlm_food_index_' + phase, r'TLM_PROBE (PASS|FAIL) .*')
        smoke.require(result[1] == 'PASS', result[0])


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    options, artifact, version = select_build(parser)
    with patch.object(smoke, 'VERSION', version), patch.object(pack_fixture, 'verify', lambda: artifact):
        pack_fixture.run_probe('KitchenIndexProbe', 'tlm_food_index_base', actions=changes, lithium=options.lithium)
    print('PASS', version, 'candidate order vs exact stacks, unions, tag replacement, custom components, removal')
