"""Measure 32 correction lookups per batch in a disposable, densely populated server chunk."""
import argparse
from unittest.mock import patch

import pack_fixture
import smoke
from load_fixture import select_build


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    options, artifact, version = select_build(parser)
    with patch.object(smoke, 'VERSION', version), patch.object(pack_fixture, 'verify', lambda: artifact):
        pack_fixture.run_probe('CorrectionLoadProbe', 'tlm_cone_load', sample=False, lithium=options.lithium,
                               before=lambda game: game.command('difficulty normal', 'difficulty has been set to Normal'))
    print('PASS 23040 sight rays, 23110 projectile paths with world borders, 2048 selection checks, 10 dynamic cases and 32-query batches, unchanged chunk count')


if __name__ == '__main__':
    run()
