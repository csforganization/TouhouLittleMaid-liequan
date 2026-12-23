"""Exercise the packaged maid's single-hit melee callbacks on an isolated dedicated server."""

import shutil

from smoke import build_probe, prepare_server, require, server, verify


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'melee-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'MeleeProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/melee-probe.jar')
    with server(work, cp, 'melee', port) as game:
        game.command('difficulty normal', 'difficulty has been set to Normal')
        result = game.command('tlm_test_melee', r'TLM_MELEE result=(true|false)|Unexpected error|Command failed')
    require(result[1] == 'true', f'Melee hit or durability mismatch; see {game.log}')
    print('PASS: single-hit wear, custom weapon, breakage, swap, immunity and cancellation')


if __name__ == '__main__':
    run()
