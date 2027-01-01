"""Use the installed sickle, including its enchantment and its original crop callbacks."""
import argparse
import json

from compat_smoke import COMMON
from pack_fixture import require, run_probe


def check(game):
    game.command('tick sprint 140', 'Sprint completed')
    require(game.command('tlm_sickle_check', r'TLM_PROBE (PASS|FAIL).*')[1] == 'PASS', 'Sickle AI failed')
    game.command('tick sprint 140', 'Sprint completed')
    require(game.command('tlm_sickle_follow', r'TLM_PROBE (PASS|FAIL).*')[1] == 'PASS', 'Follow failed')
    root = game.cwd / 'world/datapacks/test_sickle'
    tags = root / 'data/touhou_little_maid/tags/block'
    tags.mkdir(parents=True)
    (root / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Sickle protection',
                                                          'min_format': [107, 1], 'max_format': [107, 1]}}))
    (tags / 'maid_farm_excluded.json').write_text(json.dumps({'values': ['minecraft:wheat']}))
    (tags / 'maid_hand_pick_crops.json').write_text(json.dumps({'values': ['kaleidoscope_cookery:tea_tree']}))
    for command, stage in [('reload', 'tags'), ('datapack disable "file/test_sickle"', 'release')]:
        game.command(command, r'Loaded \d+ advancements')
        require(game.command('tlm_sickle_' + stage, r'TLM_PROBE (PASS|FAIL).*')[1] == 'PASS', 'Tags ' + stage)
    print('PASS real sickle, wear, one reward per 25-crop sweep, cooldown, break, both hands, Home, Follow, '
          'player control and dynamic crop tags')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--baseline', action='store_true', help='Use the two pinned local compile fixtures')
    baseline = parser.parse_args().baseline
    run_probe('SickleProbe', 'tlm_sickle_start', actions=check, sample=not baseline,
              dependencies=COMMON[:2] if baseline else ())
