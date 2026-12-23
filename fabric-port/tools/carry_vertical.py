"""Measure the rendered height of a carried maid during creative flight on two clients."""
import argparse
import hashlib
import re

from carry_smoke import check, view
from menu_smoke import actions, setup
from smoke import MAID, TestClients, client_session, prepare_server, require, server, verify


def measure(role, log):
    rows = re.findall(r'TLM_LIFT (\d+) (\S+) (\S+) (\S+) (\S+) (\S+)', log)
    require([int(r[0]) for r in rows] == list(range(121 if role == 'owner' else 146)), 'Incomplete ' + role)
    errors = []
    previous = None
    for tick, y0, y1, m0, m1, mid in rows:
        y0, y1, m0, m1, mid = map(float, (y0, y1, m0, m1, mid))
        offset = m1 - y1
        require(abs(abs(offset) - .15) < .00001, 'Incorrect carry position at ' + tick)
        if previous is not None:
            # Sneaking changes the intended offset. The previous tick must remain the start of the blend.
            expected = (previous + offset) / 2
            errors.append((y1 - y0, abs(mid - expected), abs(m0 - y0 - previous)))
        previous = offset
    for direction, sign in [('up', 1), ('down', -1)]:
        fast = [e for e in errors if sign * e[0] > .85]
        print(role, direction, 'fast ticks', len(fast), 'peak speed', max(sign * e[0] for e in errors),
              'max mid error', max((e[1] for e in fast), default=0))
        require(len(fast) >= 8, 'Insufficient fast samples')
    print(role, 'jumps', sum(e[1] > .00001 for e in errors), 'max previous error', max(e[2] for e in errors))
    return max(max(e[1:]) for e in errors)


def run(gecko=True):
    jar = verify()
    print('ARTIFACT', hashlib.sha256(jar.read_bytes()).hexdigest())
    work, port, cp = prepare_server(jar, 'menus-')
    with TestClients() as pool:
        with server(work, cp, 'vertical', port, clients=pool) as game:
            uid = setup(game)
            game.command('scoreboard objectives add carry dummy', 'Created new objective')
            if gecko:
                game.command('data merge entity ' + MAID + ' {"fabric:attachments":{"touhou_little_maid:profile":'
                             '{model_id:"geckolib:winefox",sound_pack_id:"touhou_little_maid"}}}', 'Modified entity data')
            with client_session(work, jar, port, game, 'MENU_GUEST') as guest, \
                    client_session(work, jar, port, game, 'MENU_OWNER') as owner:
                game.command('gamemode creative TlmTest', 'game mode to Creative')
                for name in ('TlmGuest', 'TlmTest'):
                    game.command(f'item replace entity {name} weapon.mainhand with minecraft:saddle', 'Replaced a slot')
                game.command(f'tp {MAID} 8.5 80 9.1 0 0', 'Teleported')
                actions(owner, 'CARRY click true', 'DENIED')
                for client in (owner, guest):
                    start = client.log.stat().st_size
                    view(client, 'flight', True, True, 509)
                    pose = client.log.read_bytes()[start:].decode()
                    expected = ('TLM_GECKO flight geckolib:winefox available=true selected=vehicle$minecraft:player'
                                if gecko else 'TLM_RIDER flight minecraft:overworld SIMPLE_BEDROCK')
                    require(expected in pose, 'Unexpected carry model or pose')
                offsets = [c.log.stat().st_size for c in (owner, guest)]
                guest.send('CARRY_VERTICAL')
                guest.expect('TLM_LIFT 0 ')
                actions(owner, 'CARRY_VERTICAL')
                guest.expect('TLM_MENU done CARRY_VERTICAL$')
                check(game, uid, 'hover', 509, True, True)
                logs = [c.log.read_bytes()[start:].decode() for c, start in zip((owner, guest), offsets)]
    peaks = [measure(role, log) for role, log in zip(('owner', 'guest'), logs)]
    require(max(peaks) < .00001, f'Height discontinuity {peaks}')
    print('PASS: vertical carry', work)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--default-model', action='store_true')
    run(gecko=not parser.parse_args().default_model)
