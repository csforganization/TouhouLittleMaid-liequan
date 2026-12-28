"""A closed gate, a cached sighting, and six close-range interactions."""
import argparse
from pack_fixture import run_probe


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    args = parser.parse_args()
    run_probe('LivestockReachProbe', 'tlm_pen', sample=False, lithium=args.lithium)
    print('PASS gate after sensing, targets moving or no longer in need, then milking, shearing, feeding, serving and extinguishing without extra paths')
