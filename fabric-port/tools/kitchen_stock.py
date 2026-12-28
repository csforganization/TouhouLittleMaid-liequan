"""Check grouping of real cooking inputs, including partial components and nested boxes."""
import argparse
from unittest.mock import patch

import pack_fixture
import smoke
from load_fixture import select_build

if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    options, artifact, version = select_build(parser)
    with patch.object(smoke, 'VERSION', version), patch.object(pack_fixture, 'verify', lambda: artifact):
        pack_fixture.run_probe('KitchenStockProbe', 'tlm_kitchen_stock', sample=False)
    print('PASS', version, 'planning copies keep first occurrence, components and quantities')
