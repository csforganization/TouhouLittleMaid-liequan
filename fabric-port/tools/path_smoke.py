"""Observe real maid paths, target markers and removal on a disposable Fabric server."""

import argparse
import shutil

from admin_smoke import ENABLE, STICK, request
from menu_smoke import setup
from smoke import (HAND, MAID, TestClients, build_probe, client_session, entity_data, prepare_server,
                   require, server, verify)


def fixture(game, mode, subscribers):
    line = game.command('tlm_test_path ' + mode, 'TLM_PATH ' + mode + ' (.+)|There was an error|An unexpected error')[1]
    require(line is not None, 'Path fixture failed; see console.log')
    fields = dict(field.split('=', 1) for field in line.split(' pos=')[0].split())
    require(int(fields['subscribers']) == subscribers, line)
    if mode == 'route':
        require(int(fields['nodes']) >= 5 and fields['markers'] == '1', line)
        require(fields['captured'] == str(bool(subscribers)).lower(), line)
    elif mode != 'state':
        require(fields['nodes'] == '0' and int(fields['markers']) == int(mode == 'marker'), line)
    return fields['maid']


def view(client, mode, shot=None):
    command = 'PATH ' + mode + (' ' + shot if shot else '')
    row = client.command(command, r'TLM_PATH ' + mode + r' packets=(\d+) clear=(\d+) .* maid=([\da-f-]+) pos=.+')
    if shot:
        require((client.cwd / 'screenshots' / (shot + '.png')).is_file(), 'No screenshot: ' + shot)
    return int(row[1]), int(row[2]), row[3]


def toggle(client, enable=True):
    request(client, 'STICK', STICK + 'show_path_finder.' + ('enable' if enable else 'disable'))


def enable(client, value='true'):
    request(client, ENABLE + value, 'debug.touhou_little_maid.enable.' + value)


def permissions(game, owner):
    # Require an explicit empty packet rather than waiting for the client's stale-data timeout.
    for action in ('cancel', 'deop', 'disable'):
        before = view(owner, 'route')
        if action == 'cancel':
            toggle(owner, False)
        elif action == 'deop':
            game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
            request(owner, 'TREE user')
        else:
            enable(owner, 'false')
        fixture(game, 'state', 0)
        after = view(owner, 'empty', action)
        require(after[1] == before[1] + 1, 'Expected one clear on ' + action)
        game.command('tick sprint 15', 'Sprint completed')
        require(view(owner, 'empty') == after, 'Still receiving after ' + action)
        if action == 'deop':
            game.command('op TlmTest', 'Made TlmTest a server operator')
            request(owner, 'TREE op')
        if action == 'disable':
            enable(owner)
        toggle(owner)


def farm(game, owner):
    fixture(game, 'empty', 1)
    view(owner, 'empty')
    owner.command('PATH farm', 'TLM_PATH farm selected')
    game.command('setblock 12 79 3 farmland[moisture=7]', 'Changed the block')
    game.send(f'tlm maid {MAID} no_ai false')
    view(owner, 'moving', 'planting')
    fixture(game, 'state', 1)
    game.command('tick sprint 400', 'Sprint completed')
    require(game.command('execute if block 12 80 3 wheat[age=0]', 'Test passed|Test failed')[0] == 'Test passed',
            'Working maid did not plant the observed target')
    require('count: 2' in entity_data(game, 'MaidInventory.stacks[0]'), 'Wrong seed cost')
    print('PASS: task chose the observed destination, moved the maid and consumed one seed')


def observe(game, clients, work, port, artifact, uuid):
    with client_session(work, artifact, port, game, 'PATH_GUEST') as guest:
        game.command('tp TlmGuest 10.5 80 11.5 172 17', 'Teleported')
        require(view(guest, 'quiet')[2] == uuid, 'Guest not tracking the maid')
        with client_session(work, artifact, port, game, 'PATH_OWNER') as owner:
            game.command('tp TlmTest 8.5 80 10.5 204 17', 'Teleported')
            game.command('op TlmTest', 'Made TlmTest a server operator')
            request(owner, 'TREE op')
            game.command(HAND + 'minecraft:debug_stick', 'Replaced a slot')
            enable(owner)
            view(owner, 'quiet')
            toggle(owner)
            require(view(owner, 'route', 'existing')[2] == uuid, 'Owner got another maid')
            fixture(game, 'marker', 1)
            view(owner, 'marker', 'target')
            fixture(game, 'empty', 1)
            view(owner, 'empty')
            fixture(game, 'route', 1)
            active = view(owner, 'route', 'captured')
            view(guest, 'quiet', 'guest')
            gap = view(owner, 'gap')
            require(gap[0] > active[0] and gap[1] == active[1], 'Expiry confused with server clear')
            permissions(game, owner)
            farm(game, owner)
            view(guest, 'quiet')
        fixture(game, 'state', 0)
        view(guest, 'quiet')
    require(clients.sessions == 2, 'Unexpected connections')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server-only', action='store_true')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'paths-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'PathStateProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/path-probe.jar')
    with TestClients() as clients:
        with server(work, cp, 'console', port, clients=clients) as game:
            uid = setup(game)
            game.command('gamerule minecraft:random_tick_speed 0', 'Gamerule random_tick_speed is now set to: 0')
            game.send('time set noon')
            game.command(f'data modify entity {MAID} MaidInventory.stacks[0] set value '
                         '{id:"minecraft:wheat_seeds",count:3}', 'Modified entity data')
            # A summoned NoAI mob does not run gravity to establish its contact with the platform.
            game.send(f'data merge entity {MAID} {{OnGround:1b}}')
            game.command('tick sprint 40', 'Sprint completed')
            require(entity_data(game, 'OnGround') == '1b', 'Fixture not grounded on the stone platform')
            fixture(game, 'marker', 0)
            fixture(game, 'empty', 0)
            uuid = fixture(game, 'route', 0)
            if not args.server_only:
                observe(game, clients, work, port, artifact, uuid)
        with server(work, cp, 'restart', port, clients=clients) as game:
            game.command('tick sprint 50', 'Sprint completed')
            require(entity_data(game, 'UUID') == uid and fixture(game, 'state', 0) == uuid, 'Lost maid after restart')
            if not args.server_only:
                with client_session(work, artifact, port, game, 'PATH_OWNER') as owner:
                    view(owner, 'quiet')
                require(clients.sessions == 3 and len(clients.players) == 2, 'Unexpected JVM count')
    print(f'PASS: path codec and dedicated restart; {clients.sessions} connections, {len(clients.players)} JVMs')


if __name__ == '__main__':
    run()
