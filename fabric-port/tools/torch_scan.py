"""Follow a real torch worker to a far shelter, with home changes and loss of supplies between slices."""
import argparse

from pack_fixture import run_probe, require
from smoke import prepare_entity_chunk


def prepare(game):
    game.command('forceload add -16 -16 95 95', 'to be force loaded')
    prepare_entity_chunk(game, '-15 80 -15')
    prepare_entity_chunk(game, '94 80 94')
    game.command('fill -16 78 -16 95 79 95 stone', 'Successfully filled')
    game.command('fill 51 84 24 67 84 40 stone', 'Successfully filled')
    game.command('time set noon', 'Set minecraft:overworld')
    game.command('tick sprint 300', 'Sprint completed')
    # Light updates complete on a separate worker, even when a tick sprint has already finished.
    for _ in range(100):
        report = game.command('tlm_lamp_light', r'TLM_LIGHT home=(\d+) far=(\d+)')
        if int(report[1]) >= 9 and int(report[2]) < 9:
            return
    raise ValueError('Shelter light did not settle: ' + report[0])


def exercise(game):
    game.command('tick sprint 320', 'Sprint completed')
    result = game.command('tlm_lamp_check', r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    run_probe('TorchScanProbe', 'tlm_lamp_start', sample=False, before=prepare, actions=exercise,
              lithium=parser.parse_args().lithium)
