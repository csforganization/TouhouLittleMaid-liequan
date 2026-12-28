"""Check the routes and sight lines to beds, seats and picnic mats on a dedicated server."""
import argparse

from kitchen_routes import rooms
from pack_fixture import run_probe


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    run_probe('FurnitureReachProbe', 'tlm_furniture_reach', sample=False, before=rooms,
              lithium=parser.parse_args().lithium)
    print('PASS furniture, visible detours, open and blocked seats, alternate picnic corner, no new chunks')
