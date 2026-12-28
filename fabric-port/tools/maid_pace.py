"""Compare actual straight-line follow and pickup on the same original and Liequan course."""
import argparse
import json
import shutil
from pathlib import Path
from unittest.mock import patch
from zipfile import ZipFile

import smoke
from legacy_migration import ORIGINAL, OLD_VERSION, check_original_warnings, sha
from load_fixture import CONTROLS


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    control = parser.add_mutually_exclusive_group()
    control.add_argument('--original', type=Path, help='Original 1.0.24 server JAR')
    control.add_argument('--reference', type=Path, help='Previous Liequan 1.7.6 server JAR')
    args = parser.parse_args()
    artifact = args.original or args.reference or smoke.verify()
    if args.reference:
        smoke.require(CONTROLS.get(sha(artifact)) == '1.7.6+mc26.2', 'Wrong Liequan reference')
    with ZipFile(artifact) as jar:
        meta = json.loads(jar.read('fabric.mod.json'))
    if args.original:
        smoke.require((meta['id'], meta['version']) == (ORIGINAL, OLD_VERSION), 'Wrong reference')
    print('Tested', meta['id'], meta['version'], sha(artifact), flush=True)
    with patch.object(smoke, 'VERSION', meta['version']), patch.object(smoke, 'FABRIC_ID', meta['id']):
        work, port, cp = smoke.prepare_server(artifact, 'liequan-')
        root = work / 'server'
        mods = root / 'mods'
        jar = (mods / artifact.name).rename(mods / 'tested.jar')
        api, = mods.glob('fabric-api-*.jar')
        smoke.build_probe(root, cp, api, jar, 'MaidPaceProbe', server_side=True)
        shutil.copyfile(root / 'probe.jar', mods / 'pace.jar')
        with smoke.server(work, cp, 'pace', port) as game:
            if args.original:
                check_original_warnings(game)
            game.command('forceload add 0 0 63 15', 'to be force loaded')
            smoke.prepare_entity_chunk(game)
            game.command('fill 0 79 0 63 79 15 stone', 'Successfully filled')
            game.command('time set noon', 'Set minecraft:overworld')
            game.command('tlm_pace_start', 'TLM_PROBE PASS pace start')
            game.command('tick sprint 110', 'Sprint completed')
            stats = game.command('tlm_pace_result', r'TLM_PROBE pace (.*)')[1]
            state = game.expect('TLM_PROBE (PASS|FAIL) daily movement')[1]
            game.command('tick sprint 100', 'Sprint completed')
            smoke.require(state == 'PASS', 'Movement sampling failed')
            data = dict(part.split('=', 1) for part in stats.split())
            smoke.require(data['base'] == data['value'] == '0.70000', stats)
            smoke.require(data['follow'] == ('0.50' if args.reference else '0.60'), stats)
            smoke.require(data['pickup'] == '0.60' and abs(float(data['pickupPeak']) - 0.3885) < 0.005, stats)
            expected = 0.269 if args.reference else 0.388
            smoke.require(abs(float(data['mean']) - expected) < 0.005, stats)
        log = (work / 'pace.log').read_text()
        smoke.require('Exception stopping' not in log and 'All dimensions are saved' in log, 'Unclean shutdown')


if __name__ == '__main__':
    run()
