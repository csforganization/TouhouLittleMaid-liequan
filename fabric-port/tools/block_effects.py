"""Compare swept collision side effects for a maid and a projectile, including negative chunk boundaries."""
import argparse
from unittest.mock import patch

import pack_fixture
import smoke
from load_fixture import select_build


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    options, artifact, version = select_build(parser)
    with patch.object(smoke, 'VERSION', version), patch.object(pack_fixture, 'verify', return_value=artifact):
        pack_fixture.run_probe('BlockEffectsProbe', 'tlm_block_effects', sample=False, lithium=options.lithium)
    print('PASS', version, 'effect traces, diagonal and vertical travel, section and chunk edges')


if __name__ == '__main__':
    run()
