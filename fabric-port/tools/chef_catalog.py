"""Compare inventory-specific hat previews across releases and after a data pack reload."""
import argparse
import re
import shutil
from pathlib import Path
from unittest.mock import patch

import pack_fixture
import smoke
from load_fixture import select_build


def repeat(game):
    game.command('reload', r'Loaded \d+ advancements')
    game.command('tick sprint 20', 'Sprint completed')
    smoke.require(game.command('tlm_catalog', r'TLM_PROBE (PASS|FAIL).*')[1] == 'PASS', 'Reloaded recipe catalog')
    rows = re.findall(r'TLM_METRIC catalog reload=\w+ dishes=(\d+) size=(\d+) ready=(\d+) .*?sha256=([a-f0-9]{64})',
                      game.log.read_text(errors='replace'))
    smoke.require(len(rows) == 8 and rows[:4] == rows[4:], 'Menu changes after reloading the same recipes')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    parser.add_argument('--snapshot', type=Path, help='Save a per-recipe digest for different-sized recipe sets')
    options, artifact, version = select_build(parser)

    def before(game):
        if options.snapshot:
            (game.cwd / 'catalog-snapshot').mkdir()

    def verify(game):
        repeat(game)
        if options.snapshot:
            shutil.copytree(game.cwd / 'catalog-snapshot', options.snapshot)

    with patch.object(smoke, 'VERSION', version), patch.object(pack_fixture, 'verify', return_value=artifact):
        pack_fixture.run_probe('ChefCatalogProbe', 'tlm_catalog', before=before, actions=verify, lithium=options.lithium)
    print('PASS', version, 'all catalog needs, counts, examples, four inventories, reload and no mutations')


if __name__ == '__main__':
    run()
