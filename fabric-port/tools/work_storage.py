"""Real first-level container transfers. Verify slot contents, rollback and the lifetime of a drained slot."""
import argparse
from unittest.mock import patch

import pack_fixture
import smoke
from load_fixture import select_build

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    options, artifact, version = select_build(parser)
    command = 'tlm_storage_control' if options.reference else 'tlm_storage_check'
    with patch.object(smoke, 'VERSION', version), patch.object(pack_fixture, 'verify', return_value=artifact):
        pack_fixture.run_probe('WorkStorageProbe', command, sample=False, lithium=options.lithium)
    print('PASS', version, 'component-aware container edits, nested rollback, unchanged chunks', command)
