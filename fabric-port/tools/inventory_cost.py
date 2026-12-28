"""Measure real maid save and inventory operations. Compare exact NBT and nested transactions."""
import argparse
from unittest.mock import patch

import pack_fixture
import smoke
from load_fixture import select_build


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    options, artifact, version = select_build(parser)
    with patch.object(smoke, 'VERSION', version), patch.object(pack_fixture, 'verify', return_value=artifact):
        pack_fixture.run_probe('InventoryCostProbe', 'tlm_inventory_cost', sample=False, lithium=options.lithium)
    print('PASS', version, 'equivalent slot NBT, empty, named, full, nested and resize/rollback cases')
