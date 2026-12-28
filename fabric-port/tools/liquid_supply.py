"""Bucket up cauldrons and use working tavern taps with the real liquid collector brain."""
import argparse
import shutil

from farm_work import before
from pack_fixture import stage_work_mods
from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import tick
from utility_smoke import step


def check(game, key):
    result = game.command('tlm_supply_' + key, r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS' and result[0].endswith('supply ' + key), result[0])


def run(lithium, standalone, disabled, row, switch, terrain, tavern_only=False):
    artifact = verify()
    root, port, cp = prepare_server(artifact, 'liequan-')
    directory = root / 'server'
    mods = directory / 'mods'
    api, = mods.glob('fabric-api-*.jar')
    optional = ('kaleidoscope_cookery-', 'kaleidoscope_tavern-') if tavern_only else ()
    extras = stage_work_mods(mods, sample=not (standalone or tavern_only), lithium=lithium, optional=optional)
    build_probe(directory, [*cp, *mods.glob('forgeconfigapiport-*.jar'), *extras],
                api, artifact, 'LiquidSupplyProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', mods / 'test-probe.jar')
    if not standalone:
        config = directory / 'config/kaleidoscope_tavern-common.toml'
        config.parent.mkdir(exist_ok=True)
        with config.open('x') as out:
            out.write('[tavern]\nInfiniteLavaFromTap = ' + ('false' if disabled else 'true') + '\n')
    with server(root, cp, 'liquid', port) as game:
        before(game)
        if terrain:
            check(game, 'terrain')
            print('PASS indoor and outdoor walls, narrow approaches, stairs and drops agree with real navigation')
            return
        if switch:
            check(game, 'switch')
            for worker in (0, 2):
                game.command(f'data modify entity @e[tag=switch_{worker},limit=1] '
                             '"fabric:attachments"."touhou_little_maid:task".task_id set value "touhou_little_maid:collect_liquid"',
                             'Modified entity data')
            tick(game, 480)
            check(game, 'switched')
            print('PASS farm to collection by command, task manager and attachment, both hands and inventory, schedule and radius')
            return
        if row:
            check(game, 'row')
            tick(game, 560)
            check(game, 'choice')
            tick(game, 440)
            check(game, 'reopen')
            print('PASS two nearer sealed taps skipped, third used, recovery after opening a wall and two narrow entrances')
            return
        if standalone or disabled:
            check(game, 'vanilla' if standalone else 'disabled')
            tick(game, 480)
            check(game, 'ready' if standalone else 'denied')
            print('PASS vanilla full/partial cauldrons, powder snow, filters and full inventory' if standalone
                  else 'PASS disabled lava tap cannot fill buckets while water still works')
            return
        check(game, 'supply')
        tick(game, 820)
        check(game, 'verify')
        tick(game, 360)
        check(game, 'restore')
        game.command('tick freeze', 'The game is frozen')
        check(game, 'run')
        step(game, 10)
        check(game, 'flow')
    with server(root, cp, 'resume', port) as game:
        prepare_entity_chunk(game, '84 80 82')
        tick(game, 420)
        check(game, 'persist')
    print('PASS 17 collectors, water and lava, Follow, 4 directions, full backpack, tank, box, bundle, interruptions, fallback and restart')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    parser.add_argument('--tavern-only', action='store_true', help='Only the two water mods, without the other cooking addons')
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--standalone', action='store_true')
    mode.add_argument('--disable-lava', action='store_true')
    mode.add_argument('--row', action='store_true')
    mode.add_argument('--switch', action='store_true')
    mode.add_argument('--terrain', action='store_true')
    args = parser.parse_args()
    if args.tavern_only and args.standalone:
        parser.error('--standalone and --tavern-only cannot be combined')
    run(args.lithium, args.standalone, args.disable_lava, args.row, args.switch, args.terrain, args.tavern_only)
