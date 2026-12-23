"""Three simultaneous debug routes with separate owners, using the packaged stream and an extension marker."""

import argparse
import shutil
from uuid import UUID

from admin_smoke import STICK, request
from menu_smoke import OWNER
from path_smoke import enable
from smoke import (TestClients, build_probe, client_session, entity_data_for, prepare_entity_chunk,
                   prepare_server, require, server, verify)

GUEST = '[I; 1704096472, 1467759816, -1751369326, -963869454]'


def subscriptions(game, ids='', *, debug=True, seed=False):
    game.command('tick sprint 12', 'Sprint completed')
    row = game.command('tlm_test_routes' if seed else 'tlm_test_subscriptions',
                       r'TLM_SUBS (.+)|There was an error|An unexpected error|Unknown or incomplete command')
    owners = int('1' in ids or '2' in ids) + int('3' in ids)
    expected = f'debug={str(debug).lower()} ids={ids or "-"} forward={owners} reverse={len(ids)}'
    require(row[1] == expected, f'Expected {expected}, got {row[0]}; inspect {game.log}')


def platform(game, new):
    if new:
        game.command('forceload add 0 0', 'to be force loaded')
    prepare_entity_chunk(game)
    if new:
        game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
        game.send('time set noon')
    for i, owner in enumerate((OWNER, OWNER, GUEST), 1):
        if new:
            game.command(f'summon touhou_little_maid:maid {4 + 2 * i}.5 80 8.5 '
                         f'{{UUID:[I;0,0,0,{6300 + i}],Owner:{owner},OnGround:1b,NoAI:1b}}', 'Summoned new')
        uid = UUID(int=6300 + i)
        require(entity_data_for(game, uid, 'Owner') == owner, f'Maid {i} owner changed')
    subscriptions(game, debug=False, seed=True)


class Viewer:
    def __init__(self, game, client, name, rejoin=False):
        self.client = client
        self.ids = ''
        self.packets = self.clears = (0, 0, 0)
        guest = name == 'TlmGuest'
        require(entity_data_for(game, name, 'UUID') == (GUEST if guest else OWNER), 'Wrong player UUID')
        game.command(f'tp {name} {9 if guest else 7}.5 80 10.5 180 12', 'Teleported')
        if not rejoin:
            game.command(f'op {name}', f'Made {name} a server operator')
            game.command(f'item replace entity {name} weapon.mainhand with minecraft:debug_stick', 'Replaced a slot')
        request(client, 'TREE op')
        self.view('')

    def click(self, i, action='enable'):
        self.client.command(f'MULTI stick {i}', f'TLM_MULTI stick {i}$')
        if action == 'foreign':
            self.client.expect(r'TLM_ADMIN key=commands\.list\.players$')
        else:
            key = 'denied' if action == 'denied' else 'show_path_finder.' + action
            self.client.expect('TLM_ADMIN key=' + STICK + key + '$')

    def view(self, ids, shot=None):
        command = 'MULTI view ' + (ids or '-') + (' ' + shot if shot else '')
        row = self.client.command(command, r'TLM_MULTI view (\S+) packets=([\d,]+) clear=([\d,]+) .+')
        require(row[1] == (ids or '-'), row[0])
        packets, clears = (tuple(map(int, field.split(','))) for field in row.group(2, 3))
        for i, key in enumerate('123'):
            removed = key in self.ids and key not in ids
            require(clears[i] == self.clears[i] + int(removed), f'Wrong clear count for {key}: {row[0]}')
            if key in ids:
                require(packets[i] > self.packets[i], f'Stalled stream for {key}: {row[0]}')
            elif not removed:
                require(packets[i] == self.packets[i], f'Unsubscribed frame for {key}: {row[0]}')
        self.packets, self.clears, self.ids = packets, clears, ids
        if shot:
            require((self.client.cwd / 'screenshots' / (shot + '.png')).is_file(), 'Missing screenshot ' + shot)


def observe(game, work, artifact, port):
    def check(phase, ids, *, debug=True, shots=False):
        print('CHECK', phase)
        subscriptions(game, ids, debug=debug)
        owner.view(ids.replace('3', ''), phase if shots else None)
        guest.view('3' if '3' in ids else '', phase if shots else None)

    with client_session(work, artifact, port, game, 'PATH_GUEST') as other:
        guest = Viewer(game, other, 'TlmGuest')
        with client_session(work, artifact, port, game, 'PATH_OWNER') as first:
            owner = Viewer(game, first, 'TlmTest')
            enable(first)
            guest.click(2, 'foreign')
            check('foreign', '')
            owner.click(1)
            owner.click(2)
            guest.click(3)
            check('three', '123', shots=True)
            owner.click(1, 'disable')
            check('cancel-one', '23', shots=True)
            owner.click(1)
            check('restore-one', '123')
            game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
            request(first, 'TREE user')
            check('deop', '3', shots=True)
            owner.click(2, 'denied')
            check('denied', '3')
            game.command('op TlmTest', 'Made TlmTest a server operator')
            request(first, 'TREE op')
            check('reop', '3')
            owner.click(1)
            owner.click(2)
            check('before-leave', '123')
        subscriptions(game, '3')
        guest.view('3')
        with client_session(work, artifact, port, game, 'PATH_OWNER') as second:
            owner = Viewer(game, second, 'TlmTest', rejoin=True)
            check('rejoin', '3')
            owner.click(1)
            owner.click(2)
            check('resubscribed', '123')
            enable(other, 'false')
            check('global-off', '', debug=False, shots=True)
            enable(other)
            check('global-on', '')
    subscriptions(game)


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--client', action='store_true', help='exercise concurrent subscriptions on two private displays')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'paths-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'MultiPathStateProbe', server_side=True, entrypoint='little_maid_extension')
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/path-probe.jar')
    with TestClients() as clients:
        with server(work, cp, 'console', port, clients=clients) as game:
            platform(game, True)
            if args.client:
                observe(game, work, artifact, port)
                require(clients.sessions == 3 and len(clients.players) == 2, 'Unexpected sessions')
        with server(work, cp, 'restart', port) as game:
            platform(game, False)
    print(f'PASS: three routes, custom markers, owners and restart; {clients.sessions} connections, {len(clients.players)} JVMs')


if __name__ == '__main__':
    run()
