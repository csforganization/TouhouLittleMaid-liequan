"""Hot reload actual furnace recipes, including a Fabric component match, without recreating the worker."""
import argparse
import json

from pack_fixture import run_probe, require


def exercise(game):
    pack = game.cwd / 'world/datapacks/tlm_furnace'
    data = pack / 'data/test'
    (data / 'recipe').mkdir(parents=True)
    (data / 'tags/item').mkdir(parents=True)
    (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Backpack furnace fixture',
                                                           'min_format': [107, 1], 'max_format': [107, 1]}}))
    (data / 'tags/item/raw.json').write_text(json.dumps({'values': ['minecraft:diamond']}))
    for phase, (ingredient, output) in enumerate((
        ('#test:raw', 'copper_ingot'),
        ('#test:raw', 'gold_ingot'),
        ({'fabric:type': 'fabric:components', 'base': 'minecraft:emerald',
          'components': {'minecraft:enchantment_glint_override': True}}, 'copper_ingot'),
        (None, None),
    ), 2):
        if ingredient is not None:
            (data / 'recipe/probe.json').write_text(json.dumps({
                'type': 'minecraft:smelting', 'ingredient': ingredient, 'cookingtime': 80,
                'result': {'id': 'minecraft:' + output}
            }))
        game.command('reload' if ingredient else 'datapack disable "file/tlm_furnace"', r'Loaded \d+ advancements')
        result = game.command('tlm_furnace_reload', r'TLM_PROBE (PASS|FAIL).*')
        require(result[1] == 'PASS' and f'furnace_reload={phase}' in result[0], result[0])


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    parser.add_argument('--sample', action='store_true')
    options = parser.parse_args()
    run_probe('FurnaceReloadProbe', 'tlm_furnace_reload', actions=exercise, sample=options.sample, lithium=options.lithium)
