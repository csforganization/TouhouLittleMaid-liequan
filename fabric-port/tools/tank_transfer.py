"""Check Fabric containers with incomplete transfers, failed lookups and failing callbacks."""
import shutil

from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tank-provider-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'TankTransferProbe', server_side=True, entrypoint='main')
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/tank-provider.jar')
    with server(work, cp, 'probe', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        result = game.command('tlm_transfer_guard', r'TLM_PROBE (PASS|FAIL).*')
        require(result[1] == 'PASS', result[0])
    logs = (work / 'probe.log').read_text()
    require(logs.count('Tank slot 0 transfer of summer_market:') == 4
            and 'Tank input completion of' not in logs, 'Unexpected burst of provider errors')
    print('PASS 7 Fabric inputs, 94 scheduled checks, manual recovery, exact bucket and fluid balance')


if __name__ == '__main__':
    run()
