"""Automatic recipe memory, item and tag changes, saved templates and inventory rollback."""
import argparse
import json

from pack_fixture import require, run_probe


def write(game, phase):
    pack = game.cwd / 'world/datapacks/maid_crafting'
    data = pack / 'data/stock'
    (data / 'recipe').mkdir(parents=True, exist_ok=True)
    (data / 'tags/item').mkdir(parents=True, exist_ok=True)
    (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Template test',
                                                           'min_format': [107, 1], 'max_format': [107, 1]}}))
    output = {'id': 'minecraft:stick', 'count': 3}
    tag = 'emerald' if phase == 5 else 'diamond'
    (data / 'tags/item/base.json').write_text(json.dumps({'values': ['minecraft:' + tag]}))
    if phase == 2:
        output['id'] = 'minecraft:blaze_rod'
    if phase == 3:
        output['count'] = 2
    if phase == 4:
        output['components'] = {'minecraft:enchantment_glint_override': True}
    recipe = {'type': 'minecraft:crafting_shapeless', 'ingredients': ['#stock:base', 'minecraft:flint'],
              'result': output}
    target = data / 'recipe/memory.json'
    if phase == 6:
        target.unlink()
    else:
        target.write_text(json.dumps(recipe))
    if phase == 8:
        recipe['result'] = {'id': 'minecraft:blaze_rod'}
        (data / 'recipe/aaa.json').write_text(json.dumps(recipe))
    game.command('reload', r'Loaded \d+ advancements')


def exercise(game):
    for phase in range(2, 9):
        write(game, phase)
        result = game.command('tlm_craft_reload', r'TLM_PROBE (PASS|FAIL).*')
        require(result[1] == 'PASS' and f'craft_reload={phase}' in result[0], result[0])


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    parser.add_argument('--sample', action='store_true')
    options = parser.parse_args()
    run_probe('CraftingReloadProbe', 'tlm_craft_reload', before=lambda game: write(game, 1), actions=exercise,
              sample=options.sample, lithium=options.lithium)
