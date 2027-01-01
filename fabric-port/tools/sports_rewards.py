"""Test optional Rhythm of the Racket integration using an explicitly supplied Fabric build."""
import argparse
import hashlib
import json
from pathlib import Path
from zipfile import ZipFile

from pack_fixture import require, run_probe


def check_chess(game):
    game.command('tick sprint 600', 'Sprint completed')
    result = game.command('tlm_sports_chess', r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('jar', type=Path)
    parser.add_argument('--xiangqi', action='store_true', help='Test seating, timeout and real moves on the sports chess table')
    args = parser.parse_args()
    sports = args.jar
    with ZipFile(sports) as jar:
        meta = json.loads(jar.read('fabric.mod.json'))
        require(meta['id'] == 'ballsports-liequan' and any(name.endswith('/MaidPlayRewards.class')
                                                         for name in jar.namelist()), 'Missing sports reward bridge')
    print(meta['id'], meta['version'], hashlib.sha256(sports.read_bytes()).hexdigest())
    if args.xiangqi:
        run_probe('SportsChessProbe', 'tlm_sports_chess', sample=False, dependencies=(sports,), actions=check_chess)
        print('PASS sports: seating, waiting and timeout ignored, one reward for two real moves within cooldown')
    else:
        run_probe('SportsRewardProbe', 'tlm_sports_reward', sample=False, dependencies=(sports,))
        print('PASS sports: shared work/play cooldown, consecutive pitches, billiards, UUID callbacks, rejected actions and toggle')
