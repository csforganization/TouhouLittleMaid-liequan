"""Change walls, terrain, filters, crops and inventory size while the same brains run."""
import argparse

from pack_fixture import run_probe, require
from smoke import prepare_entity_chunk


def prepare(game):
    game.command('difficulty normal', 'difficulty has been set to Normal')
    game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')
    game.command('forceload add -48 -16 63 47', 'to be force loaded')
    prepare_entity_chunk(game, '-47 80 -15')
    prepare_entity_chunk(game, '62 80 46')
    game.command('fill -48 78 -16 63 79 47 stone', 'Successfully filled')
    game.command('tick sprint 300', 'Sprint completed')


def verify(game):
    game.command('tick sprint 600', 'Sprint completed')
    result = game.command('tlm_search_check', r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    run_probe('MaidSearchProbe', 'tlm_search_start', sample=False, before=prepare, actions=verify,
              lithium=parser.parse_args().lithium)
