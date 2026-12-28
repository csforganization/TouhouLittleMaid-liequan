"""Compare loaded furniture to the previous POI query in a dedicated game with live placements and removals."""
import argparse

from pack_fixture import run_probe, require
from smoke import prepare_entity_chunk


def prepare(game):
    game.command('forceload add -48 -48 63 63', 'to be force loaded')
    prepare_entity_chunk(game, '-47 80 -47')
    prepare_entity_chunk(game, '62 80 62')
    game.command('fill -48 78 -48 63 79 63 stone', 'Successfully filled')
    game.command('tick sprint 300', 'Sprint completed')


def compare(game):
    for label, change in [('dense', 'fill 0 78 0 63 78 31 barrel'),
                          ('far', 'setblock 32 80 8 touhou_little_maid:computer'),
                          ('near', 'setblock 11 80 8 touhou_little_maid:keyboard'),
                          ('remove', 'setblock 11 80 8 air')]:
        game.command(change, 'Successfully filled|Changed the block')
        game.command('tick sprint 60', 'Sprint completed')
        report = game.command('tlm_seat_' + label, r'TLM_PROBE (PASS|FAIL).*')
        require(report[1] == 'PASS' and 'furniture=' + label in report[0], report[0])
    print('PASS two radii, five stages, 61,440 queries, dense storage, changed nearest seat and no new chunks')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    run_probe('FurnitureLookupProbe', 'tlm_seat_clear', sample=False, before=prepare, actions=compare,
              lithium=parser.parse_args().lithium)
