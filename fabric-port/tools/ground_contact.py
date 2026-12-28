"""Compare exact movement and support traces for maids on dynamic terrain in a private world."""
import argparse
from unittest.mock import patch

import pack_fixture
import smoke
from load_fixture import select_build


def observe(game):
    game.command('tick sprint 600', 'Sprint completed')
    game.command('tlm_motion_check', r'TLM_PROBE PASS motion .*')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    options, artifact, version = select_build(parser)
    with patch.object(smoke, 'VERSION', version), patch.object(pack_fixture, 'verify', return_value=artifact):
        pack_fixture.run_probe('GroundContactProbe', 'tlm_ground', sample=False, lithium=options.lithium, actions=observe)
    print('PASS', version, 'ground checks, edges, jumps, removed supports, pistons and liquid')


if __name__ == '__main__':
    run()
