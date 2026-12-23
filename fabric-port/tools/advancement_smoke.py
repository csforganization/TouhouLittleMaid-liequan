"""Check every non-optional installed advancement and the four built-in generators across /reload."""

import json
import shutil
from zipfile import ZipFile

from compare_advancements import NS, PREFIX, forge_nodes
from smoke import build_probe, prepare_server, require, server, verify


def snapshot(game):
    row = game.command('tlm_test_progression', r'TLM_ADVANCEMENTS (\[.*\]) generated=(\d+) mismatch=(\[.*\])$'
                       r'|Unexpected error|Command failed')
    require(row[1] and not json.loads(row[3]), f'Data generation mismatch or command error: {row[0]}')
    return set(json.loads(row[1])), int(row[2])


def run():
    artifact = verify()
    expected = {NS + key for key in forge_nodes()}
    with ZipFile(artifact) as jar:
        unlocks = {NS + key[len(PREFIX):-5] for key in jar.namelist()
                   if key.startswith(PREFIX + 'recipes/') and key.endswith('.json')}
    work, port, cp = prepare_server(artifact, 'registries-')
    api, = (work / 'server/mods').glob('fabric-api-*.jar')
    build_probe(work, cp, api, artifact, 'AdvancementProbe', server_side=True)
    shutil.copyfile(work / 'probe.jar', work / 'server/mods/advancement-probe.jar')
    with server(work, cp, 'advancements', port) as game:
        actual, generated = snapshot(game)
        game.command('reload', r'Loaded \d+ advancements')
        require(snapshot(game) == (actual, generated), 'Progression changed on reload')
    print('Missing:', sorted(expected - actual), 'extra:', sorted(actual - expected - unlocks))
    require(actual == expected | unlocks and generated == len(expected) - 1, 'Incomplete progression')
    print(f'PASS: {generated} generated progression nodes, starter reward and {len(unlocks)} recipe unlocks before/after reload')


if __name__ == '__main__':
    run()
