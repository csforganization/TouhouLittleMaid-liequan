"""Share an open shrine lamp between two survival clients on private displays, then restart the server."""

import re

from beacon_smoke import place, state
from smoke import (POWER, TestClients, client_session, entity_data_for, prepare_entity_chunk, prepare_server,
                   require, server, verify)
from utility_smoke import step

PLAYERS = ('TlmTest', 'TlmGuest')


def press(player, command):
    player.command(command, 'TLM_LAMP input ' + re.escape(command) + '$')


def observe(game, players, stage, stored, a, b, effect=-1, delete=False, *, shot=False):
    controls = f'{effect}:{str(delete).lower()}'
    world = f'{stored}:{controls}'
    stale = []
    for client, amount in zip(players, (a, b), strict=True):
        client.send(f'VIEW {stage} {world} {amount}' + (' capture' if shot else ''))
    for name, client, amount in zip(PLAYERS, players, (a, b), strict=True):
        prefix = f'TLM_LAMP view {stage} {world} player={amount} buttons='
        row = client.expect(re.escape(prefix) + r'(-?\d+:(?:true|false))$', 20)
        if row[1] != controls:
            stale.append((stage, name, row[1], controls))
        if shot:
            require((client.cwd / 'screenshots' / (stage + '.png')).is_file(), 'Missing ' + stage)
        require(entity_data_for(game, name, POWER) == f'{amount}f', f'{stage}: wrong balance for {name}')
    require(state(game, 8) == (stored, effect, int(delete)), f'{stage}: wrong server lamp')
    return stale


def exercise(game, players):
    a, b = players
    for name, client, amount in zip(PLAYERS, players, (1.0, 4.5), strict=True):
        game.command(f'tlm power set {name} {amount}', 'power point has changed')
        press(client, 'OPEN')
    stale = observe(game, players, 'open', 99.75, 1.0, 4.5, shot=True)
    for client in players:
        press(client, 'RULES 112.5 100.0')
    for who, action, label, lamp, left, right in (
            (a, 'STORE', 'lamp-cap', 100.0, 0.75, 4.5), (b, 'TAKE', 'player-cap', 99.5, 0.75, 5.0),
            (a, 'STORE', 'too-little', 99.5, 0.75, 5.0), (b, 'TAKE', 'full', 99.5, 0.75, 5.0),
            (b, 'STORE', 'return', 100.0, 0.75, 4.5), (a, 'TAKE', 'take', 99.0, 1.75, 4.5)):
        press(who, action)
        stale += observe(game, players, label, lamp, left, right, shot=label == 'player-cap')

    game.command('tick freeze', 'The game is frozen')
    now = int(game.command('time query gametime', r'The game time is (\d+) tick')[1])
    # Align the disabled lamp so that the first paid pulse will fall on step 80, not 79.
    delay = -(now + (81 + 8 * 31) * 31 + 8) % 80
    if delay:
        step(game, delay)
    press(a, 'EFFECT 0')
    stale += observe(game, players, 'speed', 99.0, 1.75, 4.5, 0)
    press(a, 'OVERFLOW')
    stale += observe(game, players, 'enabled', 99.0, 1.75, 4.5, 0, True, shot=True)
    for ticks, label, lamp in ((79, 'before', 99.0), (1, 'first', 98.875), (80, 'second', 98.75)):
        step(game, ticks)
        stale += observe(game, players, label, lamp, 1.75, 4.5, 0, True, shot=label == 'second')
    press(b, 'CLOSE')
    press(b, 'OPEN')
    stale += observe(game, players, 'reopen', 98.75, 1.75, 4.5, 0, True, shot=True)
    press(b, 'EFFECT 0')
    stale += observe(game, players, 'disabled', 98.75, 1.75, 4.5, -1, True, shot=True)
    step(game, 80)
    stale += observe(game, players, 'free', 98.75, 1.75, 4.5, -1, True)
    # Alternate writers without another reopen. No ticks elapse while choosing effects.
    press(b, 'OVERFLOW')
    stale += observe(game, players, 'keep', 98.75, 1.75, 4.5)
    for effect in range(1, 5):
        press(a if effect % 2 else b, f'EFFECT {effect}')
        stale += observe(game, players, f'select-{effect}', 98.75, 1.75, 4.5, effect, shot=effect == 4)
    press(a, 'EFFECT 4')
    stale += observe(game, players, 'clear', 98.75, 1.75, 4.5)
    press(a, 'OVERFLOW')
    stale += observe(game, players, 'delete', 98.75, 1.75, 4.5, -1, True)
    return stale


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'beacon-')
    config = work / 'server/config/touhoulittlemaid-liequan-common.toml'
    config.parent.mkdir()
    stale = []
    with TestClients() as clients:
        for stage, rate, capacity in (('share', 112.5, 100.0), ('restart', 112.5, 100.0),
                                      ('smaller', 225.0, 10.0), ('zero', 0.0, 0.0)):
            # Only update this test server, while stopped. Reconnect both default clients without restarting them.
            if stage != 'restart':
                config.write_text(f'[misc]\nShrineLampEffectCost = {rate}\nShrineLampMaxStorage = {capacity}\n')
            with server(work, cp, stage, port, clients=clients) as game:
                if stage == 'share':
                    game.command('forceload add 0 0', 'to be force loaded')
                prepare_entity_chunk(game)
                if stage == 'share':
                    game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
                    place(game, 8, 99.75, -1)
                else:
                    stored = 98.25 if stage == 'zero' else 98.75
                    guest = 5.0 if stage == 'zero' else 4.5
                    require(state(game, 8) == (stored, -1, 1), 'Lamp changed across restart')
                with client_session(work, artifact, port, game, 'BEACON') as a, \
                        client_session(work, artifact, port, game, 'BEACON_GUEST') as b:
                    if stage == 'share':
                        stale += exercise(game, (a, b))
                    else:
                        for client in (a, b):
                            press(client, 'OPEN')
                            press(client, f'RULES {rate} {capacity}')
                        stale += observe(game, (a, b), stage, stored, 1.75, guest, -1, True, shot=True)
                        if stage != 'restart':
                            press(a, 'STORE')
                            stale += observe(game, (a, b), stage + '-refused', stored, 1.75, guest, -1, True)
                            if stage == 'smaller':
                                press(b, 'TAKE')
                                stale += observe(game, (a, b), 'partial', 98.25, 1.75, 5.0, -1, True)
                            else:
                                press(a, 'TAKE')
                                stale += observe(game, (a, b), 'withdraw', 97.25, 2.75, 5.0, -1, True, shot=True)
        require((clients.sessions, len(clients.players)) == (8, 2), 'Unexpected client sessions')
    print('Checked two player balances, reduced and zero capacity; 8 connections / 2 client JVMs')
    require(not stale, f'Stale open GUI (stage, player, shown, expected): {stale}')
    print('PASS: shared shrine lamp controls, two-way transfer caps, automatic debit, disable and restart')


if __name__ == '__main__':
    run()
