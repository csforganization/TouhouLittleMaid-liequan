"""Automatic fishing seats, side pools, sight changes and external rod type in one real server."""
import argparse

from maid_search import prepare
from pack_fixture import run_probe, require


def exercise(game):
    game.command('tick sprint 340', 'Sprint completed')
    result = game.command('tlm_angling_check', r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    run_probe('FishingSeatProbe', 'tlm_angling_start', sample=False, before=prepare, actions=exercise,
              lithium=parser.parse_args().lithium)
