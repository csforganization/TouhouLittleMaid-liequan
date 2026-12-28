"""Real tavern tap, stockpot, water collection, reload and action cadence in a disposable world."""
import argparse
import shutil

from compat_smoke import COMMON
from kitchen_routes import rooms
from pack_fixture import run_probe, stage_work_mods
from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import tick
from utility_smoke import step


def check(game, key):
    result = game.command('tlm_water_' + key, r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS' and result[0].endswith('water ' + key), result[0])


def run(lithium, standalone):
    artifact = verify()
    root, port, cp = prepare_server(artifact, 'liequan-')
    directory = root / 'server'
    mods = directory / 'mods'
    api, = mods.glob('fabric-api-*.jar')
    if standalone:
        extras = [shutil.copyfile(path, mods / path.name) for path in COMMON[:2]]
        extras.extend(stage_work_mods(mods, sample=False, lithium=lithium))
    else:
        extras = stage_work_mods(mods, lithium=lithium)
    build_probe(directory, [*cp, *mods.glob('forgeconfigapiport-*.jar'), *extras],
                api, artifact, 'KitchenWaterProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', mods / 'test-probe.jar')
    if standalone:
        with server(root, cp, 'standalone', port) as game:
            rooms(game)
            prepare_entity_chunk(game, '56 80 56')
            check(game, 'vanilla')
            tick(game, 2250)
            check(game, 'slow')
        print('PASS no tavern, standalone cauldron, bucket, prefilled and reserved soup, sealed pot and max delays')
        return
    with server(root, cp, 'open', port) as game:
        rooms(game)
        prepare_entity_chunk(game, '56 80 56')
        game.command('tick freeze', 'The game is frozen')
        check(game, 'manual')
        step(game, 12)
        check(game, 'interrupt')
    with server(root, cp, 'work', port) as game:
        prepare_entity_chunk(game, '56 80 56')
        check(game, 'resumed')
        tick(game, 450)
        check(game, 'inspect')
        tick(game, 3350)
        check(game, 'fixed')
        tick(game, 1650)
        check(game, 'check')
        game.command('tick freeze', 'The game is frozen')
        check(game, 'start_flow')
        step(game, 6)
        check(game, 'supply_flow')
        # Five ticks to notice the new stock, plus a turn/hand preparation. Still before the 30-tick tap delivery.
        step(game, 12)
        check(game, 'save_flow')
    with server(root, cp, 'verify', port) as game:
        prepare_entity_chunk(game, '56 80 56')
        check(game, 'reload')
        tick(game, 750)
        check(game, 'restart_flow')
        tick(game, 750)
        check(game, 'finish_flow')
        check(game, 'edge')
        tick(game, 750)
        check(game, 'edge_check')
        check(game, 'occupied')
        tick(game, 180)
        check(game, 'refill')
        tick(game, 1600)
        check(game, 'served')
    print('PASS 4 tap directions, 20 cooks, protected water, occupied cauldron, packed stock, unreachable taps, delays and 2 mid-flow restarts')


def shelf(game):
    tick(game, 510)
    check(game, 'shelf_check')
    print('PASS four low shelves, covered taps, exposed pot sides and intact buckets')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--lithium', action='store_true')
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--standalone', action='store_true', help='Run with Cookery and Farmer’s Delight only, no tavern')
    mode.add_argument('--shelf', action='store_true', help='Check partially visible pots under a low shelf')
    options = parser.parse_args()
    if options.shelf:
        run_probe('KitchenWaterProbe', 'tlm_water_shelf', before=rooms, actions=shelf, lithium=options.lithium)
    else:
        run(options.lithium, options.standalone)
