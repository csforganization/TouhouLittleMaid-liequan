"""Verify that walls stop harvesting, eating and lighting even in reach."""
import argparse
from kitchen_routes import rooms
from pack_fixture import require, run_probe


def prepare(game):
    rooms(game)
    game.command('time set midnight', 'Set minecraft:overworld')
    game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')


def check(game):
    game.command('tick sprint 780', 'Sprint completed')
    result = game.command('tlm_reach_check', r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    options = parser.parse_args()
    run_probe('WorkReachProbe', 'tlm_reach_start', sample=False, lithium=options.lithium, before=prepare, actions=check)
    print('PASS four workers, hidden hive left alone, alternate hive, detours, real visibility and equipment')
