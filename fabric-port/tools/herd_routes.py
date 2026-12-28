"""One reachable animal beyond a herd separated from the worker by a drop."""
import argparse
from kitchen_routes import rooms
from pack_fixture import run_probe


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    args = parser.parse_args()
    run_probe('HerdRouteProbe', 'tlm_herd', sample=False, before=rooms, lithium=args.lithium)
    print('PASS reachable animal chosen beyond 36 blocked, no premature consumption, no extra chunks and bounded paths')
