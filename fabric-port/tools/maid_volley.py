"""Verify the maid's shot tiers and sustained fire against both original and Liequan JARs."""
import argparse
import json
from pathlib import Path
import re
import shutil
from unittest.mock import patch
from zipfile import ZipFile

import smoke
from legacy_migration import ORIGINAL, OLD_VERSION, check_original_warnings, sha
from load_fixture import CONTROLS


def ready(game, mode):
    result = game.command('tlm_volley_' + mode, f'TLM_PROBE (ready {mode}|FAIL .*)')
    smoke.require(result[1] == 'ready ' + mode, result[0])


def shoot(game, mode, count, interval):
    ready(game, mode)
    game.command('tick sprint 220', 'Sprint completed')
    result = game.command('tlm_volley_report', r'TLM_METRIC volley shots=\{(.*)\} livePeak=(\d+)|TLM_PROBE FAIL .*')
    smoke.require(result[1], result[0])
    shots = [tuple(map(int, s.split('='))) for s in result[1].split(', ')]
    stats = game.expect(r'TLM_PROBE report (.*)')[1]
    report = dict(p.split('=') for p in stats.split())
    smoke.require(report['active'] == 'true' and int(report['ticks']) >= 220, stats)
    smoke.require(len(shots) >= 7 and int(report['wear']) == len(shots) == int(report['entries']), stats)
    smoke.require(all(n == count for tick, n in shots) and int(report['total']) == count * len(shots), result[0])
    gaps = [s[0] - p[0] for p, s in zip(shots, shots[1:])]
    print('Measured', mode, len(shots), 'rounds', count, 'per round', gaps, 'ticks between rounds', flush=True)
    smoke.require(set(gaps) == {interval}, f'{mode} unexpected intervals: {gaps}')
    if count == 32:
        smoke.require(int(report['peak']) > count, 'No overlapping volleys')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    control = parser.add_mutually_exclusive_group()
    control.add_argument('--original', type=Path, help='Original 1.0.24 server JAR')
    control.add_argument('--reference', type=Path, help='Liequan 1.7.6 control JAR')
    args = parser.parse_args()
    artifact = args.original or args.reference or smoke.verify()
    if args.reference:
        smoke.require(CONTROLS.get(sha(artifact)) == '1.7.6+mc26.2', 'Wrong Liequan reference')
    with ZipFile(artifact) as jar:
        meta = json.loads(jar.read('fabric.mod.json'))
    if args.original:
        smoke.require((meta['id'], meta['version']) == (ORIGINAL, OLD_VERSION), 'Wrong original mod')
    print('Tested', meta['id'], meta['version'], sha(artifact), flush=True)
    with patch.object(smoke, 'VERSION', meta['version']), patch.object(smoke, 'FABRIC_ID', meta['id']):
        work, port, cp = smoke.prepare_server(artifact, 'liequan-')
        root = work / 'server'
        mods = root / 'mods'
        jar = (mods / artifact.name).rename(mods / 'tested.jar')
        api, = mods.glob('fabric-api-*.jar')
        smoke.build_probe(root, cp, api, jar, 'MaidVolleyProbe', server_side=True)
        shutil.copyfile(root / 'probe.jar', mods / 'volley.jar')
        with smoke.server(work, cp, 'volley', port) as game:
            if args.original:
                check_original_warnings(game)
            game.command('forceload add -16 -16 79 47', 'to be force loaded')
            smoke.prepare_entity_chunk(game, '76 80 15')
            game.command('fill 0 79 0 79 79 31 stone', 'Successfully filled')
            game.command('time set noon', 'Set minecraft:overworld')
            game.command('difficulty normal', 'difficulty has been set to Normal')
            ready(game, 'matrix')
            for mode, count in [('one', 1), ('two', 8), ('six', 32), ('quick', 1)]:
                shoot(game, mode, count, 17 if mode == 'quick' else 22)
        log = (work / 'volley.log').read_text()
        smoke.require('Exception stopping' not in log and 'All dimensions are saved' in log, 'Unclean shutdown')
        smoke.require(len(re.findall(r'TLM_METRIC volley shots=', log)) == 4, 'Missing cadence records')
    print('PASS maid volleys, target filtering and real attack AI')


if __name__ == '__main__':
    run()
