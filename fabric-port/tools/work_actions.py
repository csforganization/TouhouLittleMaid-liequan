"""Observe actual work items, action spacing, interrupted tea service and transaction rollback."""
import argparse

from pack_fixture import require, run_probe


def prepare(game):
    game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')
    game.command('time set noon', 'Set minecraft:overworld')


def stage(game, ticks, name):
    game.command(f'tick sprint {ticks}', 'Sprint completed')
    res = game.command('tlm_work_actions_' + name, r'TLM_PROBE (PASS|FAIL).*')
    require(res[1] == 'PASS', res[0])


def interrupt(game):
    stage(game, 1100, 'paused')
    game.command('reload', r'Loaded \d+ advancements')
    stage(game, 150, 'cups')
    stage(game, 150, 'full')


def finish(game):
    stage(game, 160, 'restart')
    stage(game, 520, 'finish')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    options = parser.parse_args()
    run_probe('WorkActionProbe', 'tlm_work_actions_start', before=prepare, actions=interrupt, restart=finish,
              lithium=options.lithium)
    print('PASS real seed, temporary interaction rollback, harvest and replant, four pods, twelve buckets, twelve cups, switch, reload, full and restart')
