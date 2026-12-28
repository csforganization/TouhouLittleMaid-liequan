"""Real server ticks after empty searches, priority changes and brain replacement, with or without Lithium."""
import argparse

from maid_search import prepare
from pack_fixture import run_probe, require


def exercise(game):
    game.command('tick sprint 280', 'Sprint completed')
    result = game.command('tlm_frequency_check', r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    run_probe('MaidFrequencyProbe', 'tlm_frequency_start', sample=False, before=prepare,
              actions=exercise, lithium=parser.parse_args().lithium)
