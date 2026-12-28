"""Real mushroom beds, dry ground, height changes, sight barriers and repeated reachability searches."""
import argparse

from farm_work import before, check
from pack_fixture import run_probe


def visit(game):
    check(game, 'barrier')
    check(game, 'open')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    args = parser.parse_args()
    run_probe('FarmWorkProbe', 'tlm_field_routes', before=before, actions=visit, lithium=args.lithium)
    print('PASS 9 beds, repeated searches, straight, diagonal, stairs, detours, low shelves, sealed target, reopening, Home bounds')
