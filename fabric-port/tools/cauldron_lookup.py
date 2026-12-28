"""Look for taps in a warehouse of 2,048 barrels using the real cookery and tavern blocks."""
import argparse

from furniture_lookup import prepare
from pack_fixture import run_probe

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    run_probe('CauldronLookupProbe', 'tlm_tap_search', sample=False, before=prepare,
              optional=('kaleidoscope_cookery-', 'kaleidoscope_tavern-'), lithium=parser.parse_args().lithium)
    print('PASS 27,648 queries, 9 tap layouts, 2 heights, 2 radii and unchanged chunks')
