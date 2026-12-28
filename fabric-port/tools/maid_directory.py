"""Measure a synthetic maid directory in an isolated server and load existing integer gohei settings."""
import re
import shutil
import tomllib

from smoke import build_probe, prepare_server, require, server, verify

KEY = 'PlayerGoheiQuickChargeTicksPerLevel'
OFFHAND = 'AllowPlayerGoheiOffhand'
SPREAD = 'PlayerGoheiSpreadDegrees'
FAIR = 'HANETSUKI_FairMode'


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'directory-')
    directory = work / 'server'
    mods = directory / 'mods'
    api, = mods.glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'MaidDirectoryProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', mods / 'directory.jar')
    settings = directory / 'config/touhoulittlemaid-liequan-server.toml'
    for command, value in (('directory', 0.5), ('integer1', 1), ('integer2', 2)):
        if command != 'directory':
            changed, n = re.subn(rf'(?m)^{KEY} = [0-9.]+$', f'{KEY} = {value}', settings.read_text())
            require(n == 1, 'Missing server config field')
            # A pre-upgrade config has no offhand flag. An explicit opt-out must also survive a restart.
            replacement = '' if command == 'integer1' else f'{OFFHAND} = false\n'
            changed, n = re.subn(rf'(?m)^{OFFHAND} = true\n', replacement, changed)
            require(n == 1, 'Expected the new flag to default to true')
            for name, custom in (('PlayerPowerLimit', '20'), (SPREAD, '0.0'), (FAIR, 'false')):
                value_line = '' if command == 'integer1' else f'{name} = {custom}\n'
                changed, n = re.subn(rf'(?m)^[ \t]*{name} = [^\n]+\n', value_line, changed)
                require(n == 1, 'Missing ' + name)
            settings.write_text(changed)
        with server(work, cp, command, port) as game:
            result = game.command('tlm_' + command, 'TLM_PROBE (PASS|FAIL).*')
            require(result[1] == 'PASS', result[0])
        saved = tomllib.loads(settings.read_text())
        require(saved[KEY] == value and saved[OFFHAND] == (command != 'integer2'), 'Config was overwritten')
        require(saved['PlayerPowerLimit'] == (20 if command == 'integer2' else 5), 'Global limit overwritten')
        require(saved[SPREAD] == (0 if command == 'integer2' else 1) and saved['Games'][FAIR] == (command != 'integer2'),
                'Spread or fair mode was overwritten')
        if command == 'directory':
            for line in (work / 'directory.log').read_text().splitlines():
                if 'TLM_PROBE ' in line or 'TLM_METRIC ' in line:
                    print(re.split(r'TLM_(?:PROBE|METRIC) ', line, maxsplit=1)[1])
    print('PASS 10k directory, bounded wire, no chunk loads, unchanged indexes, integer upgrade and offhand persistence')


if __name__ == '__main__':
    run()
