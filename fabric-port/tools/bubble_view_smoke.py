"""Check extension bubble payloads independently from per-maid and local visibility on the same client."""

import argparse
from contextlib import nullcontext
import re
import shutil

from smoke import (build_probe, client_runtime, client_session, fabric, prepare_entity_chunk, prepare_server,
                   require, server, verify)

NEAR = 'tp TlmTest 8.5 80 14.5 180 0'
ROW = r'TLM_VIEW (\S+) (\d):([^ ]+) (\d):([^ ]+) now=(\d+)'
CLIENT = ROW + r' global=(true|false) draws=(\d+),(\d+)$'


def check(row, stage, flags, expected, *, client=False, after=0):
    require(row[1] == stage and row[2] + row[4] == flags, 'Wrong stage or visibility: ' + row[0])
    entries = row.group(3, 5)
    if expected is None:
        for name, entry in zip(('amber-1', 'jade-2'), entries):
            require(re.fullmatch(name + r'@\d+', entry), 'Wrong extension: ' + row[0])
    else:
        require(entries == expected, 'Missing or changed payload: ' + row[0])
    require(int(row[6]) > after, 'Cleared before the deadline: ' + row[0])
    if entries != ('-', '-'):
        require(all(int(x.split('@')[1]) > int(row[6]) for x in entries), 'Expired before measurement: ' + row[0])
    if client:
        enabled = stage != 'local-off'
        require(row[7] == str(enabled).lower(), 'Wrong local setting: ' + row[0])
        for entry, flag, count in zip(entries, flags, row.group(8, 9)):
            require((int(count) > 0) == (enabled and entry != '-' and flag == '1'), 'Unexpected draws: ' + row[0])
    return entries


def exercise(game, player):
    empty = ('-', '-')

    def server_state(stage, flags, entries, after=0):
        row = game.command('tlm_test_view_' + stage, ROW + '|There was an error|An unexpected error|Unknown or incomplete')
        return check(row, stage, flags, entries, after=after)

    def view(stage, flags, entries, after=0):
        if player:
            check(player.expect(CLIENT), stage, flags, entries, client=True, after=after)
            require((player.cwd / 'screenshots' / (stage + '.png')).is_file(), 'Missing screenshot ' + stage)

    server_state('read', '11', empty)
    if player:
        game.command(NEAR, 'Teleported')
    view('before', '11', empty)
    active = server_state('seed', '10', None)
    view('seed', '10', active)
    for stage, flags in (('swap', '01'), ('both', '11')):
        server_state(stage, flags, active)
        view(stage, flags, active)
    view('local-off', '11', active)
    view('restored', '11', active)
    game.command('tick sprint 12', 'Sprint completed')
    server_state('read', '11', active)
    if player:
        game.command('tp TlmTest 264.5 4 8.5', 'Teleported')
        player.expect('TLM_VIEW away absent=2')
        game.command(NEAR, 'Teleported')
        view('returned', '11', active)
        server_state('read', '11', active)
        deadline = max(int(x.split('@')[1]) for x in active)
        view('expired', '11', empty, deadline)
        server_state('read', '11', empty, deadline)


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--client', action='store_true', help='check actual rendering on a private display')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'emoji-')
    directory = work / 'server'
    mods = directory / 'mods'
    api, = mods.glob('fabric-api-*.jar')
    config, = mods.glob('forgeconfigapiport-fabric-*.jar')
    # Compile both entrypoints together. The dedicated server runtime still uses only its own classpath.
    _, libs = client_runtime()
    build_probe(work, [*fabric('client'), *libs, config], api, artifact, 'BubbleViewProbe',
                entrypoint='little_maid_extension', shared_client='BubbleViewProbe$Client')
    shutil.copyfile(work / 'probe.jar', mods / 'probe.jar')
    (directory / 'config').mkdir()
    (directory / 'config/touhoulittlemaid-liequan-common.toml').write_text('[maid]\nEnableEmoji = false\n')
    with server(work, cp, 'view', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
        game.send('time set noon')
        for i in (1, 2):
            game.command(f'summon touhou_little_maid:maid {2 + i * 4}.5 80 8.5 '
                         f'{{UUID:[I;0,0,0,{6400 + i}],NoAI:1b}}', 'Summoned new')
        session = client_session(work, artifact, port, game, 'BUBBLE_VIEW', probe='BubbleViewProbe')
        with (session if args.client else nullcontext()) as player:
            exercise(game, player)
    print('PASS: shared extension, two payloads, display flag swaps;',
          'local suppression, re-tracking and expiry' if args.client else 'dedicated server only')


if __name__ == '__main__':
    run()
