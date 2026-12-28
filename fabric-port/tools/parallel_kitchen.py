"""Verify interleaved, hat-bound and automatic wok cooking survives changes and a live restart."""
import argparse

from pack_fixture import require, run_probe
from kitchen_routes import rooms


def call(game, stage):
    result = game.command('tlm_parallel_' + stage, r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])


def pause(game):
    game.command('tick sprint 85', 'Sprint completed')
    call(game, 'pause')
    game.command('tick sprint 10', 'Sprint completed')


def finish(game):
    call(game, 'resume')
    game.command('tick sprint 680', 'Sprint completed')
    call(game, 'finish')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    run_probe('ParallelKitchenProbe', 'tlm_parallel_start', before=rooms, actions=pause, restart=finish,
              lithium=parser.parse_args().lithium)
