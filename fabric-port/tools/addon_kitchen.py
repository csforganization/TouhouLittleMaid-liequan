"""Run real hotpot preparation and a full Drink Beer cycle with no spare slots and a world restart."""
import argparse
import re

from pack_fixture import require, run_probe
from parallel_kitchen import call, rooms


def pause(game):
    game.command('tick sprint 400', 'Sprint completed')
    call(game, 'brewing')
    trace = game.log.read_text()
    beans = re.findall(r'TLM_HAND use soybean .* count=(\d+)', trace)
    require(beans == ['2', '2'] and 'TLM_HAND INVALID' not in trace, 'Soybean feeds ' + str(beans))
    print('PASS two batches of two soybeans, actual work hand and facing')


def finish(game):
    game.send('tick sprint 24000')
    game.expect('Sprint completed', timeout=180)
    call(game, 'serve')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--tank', action='store_true', help='Supply the mill and beer keg through a tank backpack')
    parser.add_argument('--lithium', action='store_true')
    parser.add_argument('--short', action='store_true')
    args = parser.parse_args()
    command = 'tlm_parallel_backpacks' if args.tank else 'tlm_parallel_addons'
    run_probe('ParallelKitchenProbe', command, before=rooms, actions=pause, lithium=args.lithium,
              restart=None if args.short else finish,
              extra_mixins=('CookingHandProbeMixin',))
