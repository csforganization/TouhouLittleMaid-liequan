"""Real shared screens: nearby controls, departure, removal, replacement and reconnect. No custom payloads."""

import shutil
from contextlib import contextmanager

from beacon_smoke import place, state
from beacon_view_smoke import PLAYERS, observe, press as lamp
from smoke import TestClients, build_probe, client_session, prepare_entity_chunk, prepare_server, require, server, verify
from switcher_smoke import BLOCK, POS, UID, mode_list, put
from switcher_view_smoke import OWNER, close, press, single, view


def server_view(game, owner, guest):
    row = game.command('tlm_editor_view', r'TLM_EDITOR (\w+) (\w+)$')
    require(row.groups() == (owner, guest), f'Expected {owner}/{guest}, got {row[0]}')


def screens(players, label, phase, *, capture=False):
    for client in players:
        client.send(f'SCREEN {label} {phase}' + (' capture' if capture else ''))
    observed = []
    for client in players:
        line = client.expect(rf'TLM_SCREEN {label} {phase} (\w+) present=(true|false) x=(\S+)$', 20)
        require((line[2] == 'true') == (phase != 'gone') and (float(line[3]) > 25) == (phase == 'far'), line[0])
        if capture:
            require((client.cwd / 'screenshots' / (label + '.png')).is_file(), 'Missing screenshot: ' + label)
        observed.append(line[1])
    print('SCREENS', label, phase, observed, flush=True)
    return observed


@contextmanager
def pair(game, work, artifact, port, scenario):
    with client_session(work, artifact, port, game, scenario) as a, \
            client_session(work, artifact, port, game, scenario + '_GUEST') as b:
        server_view(game, 'none', 'none')
        if scenario == 'SWITCHER':
            game.command('tp TlmTest ' + OWNER, 'Teleported')
            game.command('tp TlmGuest 17.5 80 8.5 90 20', 'Teleported')
            for player in (a, b):
                press(player, 'EMPTY_SLOT', 'OPEN', 'ROW 0')
        else:
            for player in (a, b):
                lamp(player, 'OPEN')
        yield a, b


def switcher(game, name):
    row = mode_list([('hakurei_reimu', name, 'north', 180)])
    put(game, POS, f'{BLOCK}[facing=north]{{EntityUuid:{UID},ListIndex:0,InfoList:{row}}}')
    require(single(game) == name, 'Wrong switcher setup')


def read_switch(players, label, text):
    for player in players:
        require(view(player, label) == (text + ':north', '[0]', f'[{text}:north]'), 'Wrong switcher row')


def walk_away(game, players, label, other):
    game.command('tp TlmTest 29.5 80 8.5', 'Teleported')
    out = screens(players[:1], label, 'far', capture=True)
    require(screens(players[1:], label + '-near', 'here') == [other], 'Nearby viewer lost their own window')
    return out


def verify_lamp(game, players, label, balance):
    require(not observe(game, players, label, balance, 1.0, 4.0), 'Wrong shared lamp view')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'switcher-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'EditorProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/editor-probe.jar')
    stale = []

    def expect_closed(label, observed):
        stale.extend((label, name) for name in observed if name != 'none')

    with TestClients() as clients:
        with server(work, cp, 'shared', port, clients=clients) as game:
            game.command('forceload add 0 0 31 15', 'to be force loaded')
            prepare_entity_chunk(game, POS)
            game.command('fill 0 79 0 31 79 15 stone', 'Successfully filled')
            switcher(game, 'Seed')
            place(game, 8, 17.0, -1)
            # No invalidated window is clicked, even on an older build. Reconnect via the same JVM.
            with pair(game, work, artifact, port, 'SWITCHER') as players:
                a, b = players
                read_switch(players, 'initial', 'Seed')
                server_view(game, 'switcher', 'switcher')
                press(b, 'NAME Shared', 'SAVE')
                read_switch(players, 'shared', 'Shared')
                require(single(game) == 'Shared', 'Nearby guest save lost')
                press(a, 'NAME Draft')
                require(view(a, 'draft') == ('Draft:north', '[0]', '[Shared:north]'), 'Unsubmitted text leaked')
                expect_closed('switch-away', walk_away(game, players, 'switch-away', 'ModelSwitcherGui'))
                server_view(game, 'none', 'switcher')
                require(single(game) == 'Shared', 'Moving away committed a draft')
                close(b)
            require(single(game) == 'Shared', 'Disconnect committed a draft')
            with pair(game, work, artifact, port, 'SWITCHER') as players:
                read_switch(players, 'after-away', 'Shared')
                server_view(game, 'switcher', 'switcher')
                press(players[0], 'NAME Unsent', 'SKIN')
                require(screens(players, 'switch-before', 'here') == ['ModelSwitcherModelGui', 'ModelSwitcherGui'],
                        'Expected picker and editor before removal')
                put(game, POS, 'air replace')
                expect_closed('switch-gone', screens(players, 'switch-gone', 'gone', capture=True))
                server_view(game, 'none', 'none')
                switcher(game, 'Replaced')
                expect_closed('switch-replaced', screens(players, 'switch-replaced', 'here'))
                server_view(game, 'none', 'none')
            require(single(game) == 'Replaced', 'Old screen changed replacement')
            with pair(game, work, artifact, port, 'BEACON') as players:
                a, b = players
                for name, value in zip(PLAYERS, (2, 3)):
                    game.command(f'tlm power set {name} {value}', 'power point has changed')
                require(not observe(game, players, 'open', 17.0, 2.0, 3.0), 'Wrong starting lamp')
                server_view(game, 'lamp', 'lamp')
                lamp(a, 'STORE')
                require(not observe(game, players, 'store', 18.0, 1.0, 3.0), 'Store lost')
                lamp(b, 'TAKE')
                verify_lamp(game, players, 'take', 17.0)
                expect_closed('lamp-away', walk_away(game, players, 'lamp-away', 'MaidBeaconGui'))
                server_view(game, 'none', 'lamp')
                lamp(b, 'CLOSE')
            with pair(game, work, artifact, port, 'BEACON') as players:
                verify_lamp(game, players, 'returned', 17.0)
                server_view(game, 'lamp', 'lamp')
                put(game, '8 81 8', 'air replace')
                expect_closed('lamp-gone', screens(players, 'lamp-gone', 'gone', capture=True))
                server_view(game, 'none', 'none')
                place(game, 8, 9.0, -1)
                expect_closed('lamp-replaced', screens(players, 'lamp-replaced', 'here', capture=True))
                server_view(game, 'none', 'none')
            require(state(game, 8) == (9.0, -1, 0), 'Old lamp settings moved to new lamp')
        with server(work, cp, 'reload', port, clients=clients) as game:
            prepare_entity_chunk(game, POS)
            require(single(game) == 'Replaced' and state(game, 8) == (9.0, -1, 0), 'Wrong saved block data')
            with pair(game, work, artifact, port, 'SWITCHER') as players:
                read_switch(players, 'reopen', 'Replaced')
                server_view(game, 'switcher', 'switcher')
                press(players[0], 'NAME Final')
                close(players[0])
                read_switch(players[1:], 'committed', 'Final')
                close(players[1])
            require(single(game) == 'Final', 'Normal Esc did not commit after restart')
            with pair(game, work, artifact, port, 'BEACON') as players:
                verify_lamp(game, players, 'after-restart', 9.0)
                server_view(game, 'lamp', 'lamp')
                for player in players:
                    lamp(player, 'CLOSE')
            require(clients.sessions == 12 and set(clients.players) == set(PLAYERS), 'Unexpected client reuse')
    print('SCREENS stale', stale, flush=True)
    require(not stale, 'Invalidated block screen remained open')
    print('PASS: nearby sharing, moving away, removal, replacement and restart on two client JVMs')


if __name__ == '__main__':
    run()
