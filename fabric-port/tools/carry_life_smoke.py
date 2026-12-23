"""Measure (not assume) body-relative placement; kill the carrier, respawn and remount."""
import ast
import hashlib
import math
import re
import shutil

from carry_smoke import check, view
from menu_smoke import OWNER, actions, setup
from smoke import (MAID, TestClients, build_probe, client_session, entity_data, entity_data_for,
                   prepare_server, require, server, verify)


def parse(row):
    source, tick, player, maid, yaw, head, body, pos, rider, riding, carrying = re.fullmatch(
        r'(\w+) (\d+) (\d+) (\d+) (\S+) (\S+) (\S+) (\(.*?\)) (\(.*?\)) (\w+) (\w+)', row).groups()
    x, y, z = ast.literal_eval(pos)
    a, b, c = ast.literal_eval(rider)
    offset = (a - x, b - y, c - z)
    angle = math.radians(float(body))
    target = (-.75 * math.sin(angle), .15, .75 * math.cos(angle))
    return source, int(tick), player, maid, float(yaw), float(head), float(body), offset, math.dist(offset, target), riding, carrying


def sample(game, owner, guest, name, held=True):
    rows = []
    for side, client in [('server', game), ('owner', owner), ('guest', guest), ('server', game)]:
        line = client.command('tlm_carry_view' if client is game else 'CARRY anchor', r'TLM_ANCHOR (.+)$')[1]
        if client is not game:
            client.expect('TLM_MENU done CARRY anchor$')
        print('ANCHOR', name, line, flush=True)
        row = parse(line)
        require(row[0] == side and row[9:] == (str(held).lower(),) * 2, f'{name}: stale passenger {row}')
        rows.append(row)
    require(len({row[2:4] for row in rows}) == 1, 'Different tracked entities')
    if held:
        require(all(abs(math.hypot(r[7][0], r[7][2]) - .75) < .002 and abs(r[7][1] - .15) < .002
                    for r in rows), 'Wrong attachment radius or height')
        print('ANGLES', name, [(r[0], r[4:7], round(r[8], 5)) for r in rows], flush=True)


def run():
    jar = verify()
    work, port, cp = prepare_server(jar, 'menus-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, jar, 'CarryServerProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/carry-probe.jar')
    with TestClients() as pool:
        with server(work, cp, 'life', port, clients=pool) as game:
            uid = setup(game)
            for key in ['keep_inventory', 'immediate_respawn']:
                game.command(f'gamerule minecraft:{key} true', key + '.*true')
            game.command('scoreboard objectives add carry dummy', 'Created new objective')
            game.command('scoreboard objectives add losses deathCount', 'Created new objective')
            with client_session(work, jar, port, game, 'MENU_GUEST') as guest, \
                    client_session(work, jar, port, game, 'MENU_OWNER') as owner:
                for who in ['TlmGuest', 'TlmTest']:
                    game.command(f'item replace entity {who} weapon.mainhand with minecraft:saddle', 'Replaced a slot')
                game.command('tp TlmGuest 10.5 80 9 90 15', 'Teleported')
                game.send('spawnpoint TlmTest 8 80 9')
                game.command(f'tp {MAID} 8.5 80 8.5 0 0', 'Teleported')
                game.command(f'data merge entity {MAID} {{NoAI:0b}}', 'Modified entity data')
                actions(owner, 'CARRY click true', 'DENIED')
                check(game, uid, 'lift', 509, True, True)
                sample(game, owner, guest, 'start')
                actions(owner, 'CARRY walk', 'DENIED', 'DENIED')
                sample(game, owner, guest, 'walk')
                for yaw in (90, 0, -90, 180):
                    actions(owner, f'CARRY yaw {yaw}', 'DENIED', 'DENIED')
                    sample(game, owner, guest, f'look{yaw}')
                check(game, uid, 'beforeDeath', 509, True, True)
                game.command('kill TlmTest', 'Killed TlmTest')
                game.command('scoreboard players get TlmTest losses', r'TlmTest has 1 \[losses\]')
                game.command('tick sprint 30', 'Sprint completed')
                actions(owner, 'DENIED')
                require(entity_data_for(game, 'TlmTest', 'Health') == '20.0f', 'Owner did not respawn')
                for client in (owner, guest):
                    view(client, 'respawn', False, False, 509)
                check(game, uid, 'respawn', 509, False, True)
                sample(game, owner, guest, 'respawn', False)
                require(entity_data(game, 'Health') == '20.0f', 'Passenger damaged by carrier death')
                game.command('tick sprint 100', 'Sprint completed')
                game.command('tp TlmTest 8.5 80 10.5 180 10', 'Teleported')
                game.command(f'tp {MAID} 8.5 80 8.5 0 0', 'Teleported')
                actions(owner, 'CARRY click true', 'DENIED')
                for client in (owner, guest):
                    view(client, 'rebound', True, True, 509)
                check(game, uid, 'rebound', 509, True, True)
                actions(owner, 'CARRY air', 'DENIED')
                check(game, uid, 'released', 509, False, True)
        with server(work, cp, 'restarted', port, clients=pool) as game:
            game.command('tick sprint 100', 'Sprint completed')
            require(entity_data(game, 'UUID') == uid and entity_data(game, 'Owner') == OWNER, 'Lost maid after restart')
            game.command('scoreboard players get TlmTest losses', r'TlmTest has 1 \[losses\]')
            with client_session(work, jar, port, game, 'MENU_OWNER') as owner:
                check(game, uid, 'restart', 509, False, True)
    print('PASS: carrier death, respawn, remount and restart', hashlib.sha256(jar.read_bytes()).hexdigest())


if __name__ == '__main__':
    run()
