"""Brew real grades 1–6, use the mounted tap and tread fruit on a live server."""
import argparse
from pack_fixture import require, run_probe
from kitchen_routes import rooms


def call(game, stage):
    result = game.command('tlm_tavern_' + stage, r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])


def kitchen(game):
    rooms(game)
    if args.minimal:
        call(game, 'basic')
    if args.tank:
        call(game, 'tanks')


def brew(game):
    game.command('tick sprint 480' if args.tank else 'tick sprint 320', 'Sprint completed')
    call(game, 'trace')
    game.command('reload', r'Loaded \d+ advancements')
    game.command('tick sprint 1280', 'Sprint completed')
    call(game, 'check')


def finish(game):
    if args.minimal:
        call(game, 'basic')
    if args.tank:
        call(game, 'tanks')
    call(game, 'return' if args.handoff else 'continue' if args.intervene else 'resume')
    game.send('tick sprint 40300')
    game.expect('Sprint completed', timeout=400)
    call(game, 'finish')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--tank', action='store_true', help='Use one bucket to draw four batches of liquid from the tank backpack')
    parser.add_argument('--lithium', action='store_true')
    parser.add_argument('--intervene', action='store_true', help='Change targets before and after opening tap, replace tap and clear bottle spot')
    parser.add_argument('--handoff', action='store_true', help='Also change jobs while pressing and before/after opening the tap')
    parser.add_argument('--short', action='store_true')
    parser.add_argument('--minimal', action='store_true', help='Use only Cookery and Tavern for all six grades')
    args = parser.parse_args()
    mode = 'pause' if args.handoff else 'edges' if args.intervene else 'start'
    run_probe('TavernProbe', 'tlm_tavern_' + mode, before=kitchen, actions=brew,
              restart=None if args.short else finish, lithium=args.lithium, sample=not args.minimal,
              optional=('kaleidoscope_cookery-', 'kaleidoscope_tavern-') if args.minimal else ())
