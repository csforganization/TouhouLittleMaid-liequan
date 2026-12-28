"""Check how many online balances a global limit change replaces. No network clients."""
import argparse
import re
import shutil
import tomllib

from smoke import build_probe, prepare_server, require, server, verify


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--directory', action='store_true', help='Also measure the 10k directory in this same server')
    args = parser.parse_args()
    artifact = verify()
    root, port, cp = prepare_server(artifact, 'liequan-')
    directory = root / 'server'
    mods = directory / 'mods'
    api, = mods.glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'PowerRosterProbe', server_side=True,
                extra_mixins=('PowerRosterProbeMixin',), extra_probes=('MaidDirectoryProbe',) if args.directory else ())
    shutil.copyfile(directory / 'probe.jar', mods / 'roster-probe.jar')
    config = directory / 'config/touhoulittlemaid-liequan-server.toml'
    with server(root, cp, 'roster', port) as game:
        initial = tomllib.loads(config.read_text())
        for stage in range(8):
            marker = game.command(f'tlm_roster_{stage}', r'TLM_PROBE (PASS|FAIL).*')
            require(marker[0] == f'TLM_PROBE PASS power roster {stage}', marker[0])
            if stage != 7:
                game.command('tick sprint 200', 'Sprint completed')
        rows = re.findall(r'TLM_METRIC roster stage=(\d+) cap=([\d.]+) scans=(\d+) replacements=(\d+)', game.log.read_text())
        require(len(rows) == 8, 'Missing stage')
        require([int(n) for _, _, n, _ in rows] == [0, 1, 1, 1, 2, 2, 2, 2], str(rows))
        require([int(n) for _, _, _, n in rows] == [0, 64, 0, 0, 128, 0, 0, 0], str(rows))
        require(game.log.read_text().count('TLM_METRIC power_reduction_') == 2, 'Missing reduction timings')
        if args.directory:
            result = game.command('tlm_directory', 'TLM_PROBE (PASS|FAIL).*')
            require(result[1] == 'PASS' and 'PASS tlm_directory ' in result[0], result[0])
            print('PASS 10k directory after restoring defaults, reused the same server')
        for line in game.log.read_text().splitlines():
            if 'TLM_METRIC ' in line:
                print(line.split('TLM_METRIC ', 1)[1])
    require(tomllib.loads(config.read_text()) == initial, 'Unrelated settings changed')
    print('PASS 256 simulated server players, two reductions, 64 + 128 changed balances, '
          'no extra roster lookup on raises, unrelated saves or 1400 intervening ticks')


if __name__ == '__main__':
    run()
