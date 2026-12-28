"""Exercise fairy spawn rules, repeated queries and live extension callbacks on a disposable server."""
import argparse
from unittest.mock import patch

import pack_fixture
import smoke
from load_fixture import select_build

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    options, artifact, version = select_build(parser)
    command = 'tlm_spawns_control' if options.reference else 'tlm_spawns_check'
    with patch.object(smoke, 'VERSION', version), patch.object(pack_fixture, 'verify', lambda: artifact):
        pack_fixture.run_probe('SpawnRuleProbe', command, sample=False, lithium=options.lithium)
    print('PASS', version, 'weighted selection, dimensions, hot config, base changes, early/late listeners and cancellation')
