"""Verify real third-party accessory callbacks, replacements, disable switches and reloaded slots."""
import argparse
import shutil
from unittest.mock import patch

import smoke
from load_fixture import select_build
from pack_fixture import stage_work_mods
from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    options, artifact, version = select_build(parser)
    with patch.object(smoke, 'VERSION', version):
        work, port, cp = prepare_server(artifact, 'gear-ticks-')
        directory = work / 'server'
        mods = directory / 'mods'
        api, = mods.glob('fabric-api-*.jar')
        stage_work_mods(mods, sample=False, lithium=options.lithium)
        build_probe(directory, cp, api, artifact, 'BaubleTickProbe', server_side=True, entrypoint='little_maid_extension')
        shutil.copyfile(directory / 'probe.jar', mods / 'test-probe.jar')
        with server(work, cp, 'probe', port) as game:
            game.command('forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game)
            result = game.command('tlm_bauble_ticks', r'TLM_PROBE (PASS|FAIL).*')
            require(result[1] == 'PASS', result[0])
    print('PASS', version, 'active, inherited, passive, consumed, replaced, disabled, reloaded and large-slot baubles')
