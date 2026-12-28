"""Exercise the short-lived pickup terrain record in an isolated world, including late path hooks."""
import argparse

from pack_fixture import run_probe
from smoke import prepare_entity_chunk


def prepare(game):
    game.command('forceload add -32 -32 63 15', 'to be force loaded')
    prepare_entity_chunk(game, '-30 80 -31')
    prepare_entity_chunk(game, '62 80 14')
    game.command('fill -32 78 -32 63 79 15 stone', 'Successfully filled')
    for x in (-6, 42):
        game.command(f'fill {x} 78 -32 {x + 1} 79 15 air', 'Successfully filled')
    game.command('tick sprint 300', 'Sprint completed')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    run_probe('PickupRetryProbe', 'tlm_retry', sample=False, before=prepare, lithium=parser.parse_args().lithium)
