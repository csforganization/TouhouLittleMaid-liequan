"""Measure only an active maid furnace. Use a disposable dedicated world without adding a player."""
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
        pack_fixture.run_probe('FurnaceCyclesProbe', 'tlm_cycles', sample=False, lithium=options.lithium)
    print('PASS', version, '32 furnaces x 12 batches of 12800 ticks, fuel and output totals')


if __name__ == '__main__':
    run()
