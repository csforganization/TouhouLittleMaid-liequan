"""Plant and harvest actual Farmer's Delight mushrooms with a full backpack and live tag changes."""
import argparse
import json

from compat_smoke import COMMON
from farm_work import before, check
from pack_fixture import require, run_probe


def grow(game):
    check(game, 'colonies')
    check(game, 'cuts')
    root = game.cwd / 'world/datapacks/test_mushrooms'
    root.mkdir(parents=True)
    (root / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Temporary mushroom tags',
                                                          'min_format': [107, 1], 'max_format': [107, 1]}}))
    for mod, name, block in [('farmersdelight', 'grows_mushroom_colonies', 'minecraft:mycelium'),
                             ('touhou_little_maid', 'maid_farm_excluded', 'minecraft:red_mushroom')]:
        tags = root / 'data' / mod / 'tags/block'
        tags.mkdir(parents=True)
        (tags / (name + '.json')).write_text(json.dumps({'values': [block]}))
    game.command('reload', r'Loaded \d+ advancements')
    require(game.command('tlm_field_filter', r'TLM_PROBE (PASS|FAIL).*')[1] == 'PASS', 'failed to start filtered plots')
    check(game, 'restore')
    game.command('datapack disable "file/test_mushrooms"', r'Loaded \d+ advancements')
    check(game, 'persist')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    parser.add_argument('--baseline', action='store_true', help='Only the pinned Farmer’s Delight fixture')
    args = parser.parse_args()
    run_probe('FarmWorkProbe', 'tlm_field_spores', before=before, actions=grow, restart=lambda g: check(g, 'persist'),
              sample=not args.baseline, lithium=args.lithium, dependencies=COMMON[:1] if args.baseline else ())
    print('PASS both mushrooms, rich soil, low shelves, colonies, plain bags, boxed shears, knives, soil and exclusion reload, restart')
