"""Real tank, gourd, filtered liquid, interrupted hand operations and restart."""
import argparse

from kitchen_routes import rooms
from pack_fixture import require, run_probe
from smoke import prepare_entity_chunk
from task_smoke import tick
from utility_smoke import step


def run(game, restart=False):
    prepare_entity_chunk(game, '56 80 56')
    tick(game, 180 if restart else 1920)
    stage = 'reload' if restart else 'check'
    result = game.command('tlm_kitchen_tank_' + stage, r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])


def freeze(game):
    rooms(game)
    game.command('tick freeze', 'The game is frozen')


def draw(game):
    for second in (False, True):
        if second:
            game.command('tlm_kitchen_tank_second', 'TLM_PROBE PASS kitchen_tank second')
        for _ in range(22):
            step(game, 2)
            result = game.command('tlm_kitchen_tank_progress', r'TLM_PROBE timing full=(\w+) empty=(\w+)')
            game.expect('TLM_PROBE PASS kitchen_tank progress')
            if result[1] == 'true' and (not second or result[2] == 'true'):
                break
        else:
            raise AssertionError('Missed liquid transfer')
    game.command('tlm_kitchen_tank_save', 'TLM_PROBE PASS kitchen_tank save')


def settle(game):
    prepare_entity_chunk(game, '24 80 8')
    tick(game, 1800)
    result = game.command('tlm_kitchen_tank_settle', r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])


def inspect(game):
    tick(game, 2900)
    result = game.command('tlm_kitchen_tank_inspect', r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--lithium', action='store_true')
    parser.add_argument('--short', action='store_true')
    parser.add_argument('--edges', action='store_true')
    parser.add_argument('--restart', action='store_true')
    parser.add_argument('--milk', action='store_true')
    parser.add_argument('--containers', action='store_true')
    parser.add_argument('--standalone', action='store_true')
    parser.add_argument('--minimal', action='store_true', help='Use Cookery alone to supply milk and fluid containers')
    args = parser.parse_args()
    if args.minimal and (args.standalone or args.restart or not (args.containers or args.milk)):
        parser.error('--minimal needs --milk or --containers and excludes --standalone')
    optional = ('kaleidoscope_cookery-',) if args.minimal else ()
    if args.standalone and not args.containers:
        parser.error('--standalone needs --containers')
    if args.containers:
        run_probe('KitchenTankProbe', 'tlm_kitchen_tank_containers', sample=not (args.standalone or args.minimal),
                  optional=optional, lithium=args.lithium)
        print('PASS tank preview, input and output, named buckets and repeated wrong-liquid rollback')
        raise SystemExit
    if args.restart:
        run_probe('KitchenTankProbe', 'tlm_kitchen_tank_first', before=freeze, actions=draw, restart=settle, lithium=args.lithium)
        print('PASS concurrent empty and full drawn hands saved, resumed rice and retained equipment')
        raise SystemExit
    if args.milk:
        run_probe('KitchenTankProbe', 'tlm_kitchen_tank_milk', sample=not args.minimal,
                  optional=optional, lithium=args.lithium)
        print('PASS 12 treatment cases, real milk release, range, filters and withdrawal')
        raise SystemExit
    if args.edges:
        run_probe('KitchenTankProbe', 'tlm_kitchen_tank_edges', before=rooms, actions=inspect, lithium=args.lithium)
        print('PASS 16 station and inventory changes, no duplicate draws, dual orders and auto-select')
        raise SystemExit
    run_probe('KitchenTankProbe', 'tlm_kitchen_tank_start', before=rooms, actions=run, lithium=args.lithium,
              restart=None if args.short else lambda game: run(game, True))
    print('PASS 16 cooks, physical empty and filled buckets, equipment guards, partial tank, interruptions and conservation')
