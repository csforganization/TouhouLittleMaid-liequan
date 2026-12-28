"""Exercise physical utensil loans, placed oil pots, basins and storage, also across a restart."""
import argparse
from pack_fixture import require, run_probe
from kitchen_routes import rooms


def call(game, stage):
    result = game.command('tlm_utensil_' + stage, r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])


def kitchens(game):
    rooms(game)
    game.command('forceload add 0 64 63 95', 'to be force loaded')
    game.command('tick sprint 80', 'Sprint completed')
    game.command('fill 0 79 64 63 79 95 minecraft:stone', 'Successfully filled')


def cook(game):
    game.command('tick sprint 24', 'Sprint completed')
    call(game, 'save')


def finish(game):
    game.command('tick sprint 980', 'Sprint completed')
    call(game, 'finish')


def resume(game):
    call(game, 'resume')
    finish(game)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    parser.add_argument('--short', action='store_true')
    parser.add_argument('--minimal', action='store_true', help='Use Cookery without the rest of the work pack')
    args = parser.parse_args()
    run_probe('UtensilProbe', 'tlm_utensil_start', before=kitchens, actions=finish if args.short else cook,
              restart=None if args.short else resume, lithium=args.lithium, sample=not args.minimal,
              optional=('kaleidoscope_cookery-',) if args.minimal else ())
