"""Autonomous multi-step work. The workers start eight blocks away from the target row."""
import argparse
from kitchen_routes import rooms
from pack_fixture import run_probe, require


def check(game):
    game.command('tick sprint 2000', 'Sprint completed')
    result = game.command('tlm_chores_finish', r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    parser.add_argument('--handoff', action='store_true', help='Interrupt each maid with an actual item in hand and resume after 40 ticks')
    args = parser.parse_args()
    run_probe('ChoreSequenceProbe', 'tlm_chores_switch' if args.handoff else 'tlm_chores_start', sample=False, before=rooms, actions=check, lithium=args.lithium)
    print('PASS repeated milking, feeding, shearing and bottling, real tools, variable intervals, no equipment loss')
