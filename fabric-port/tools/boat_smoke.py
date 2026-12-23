"""Real two-seat boat. The clients steer seats; only the active maid brain may request the spare seat."""
import hashlib
import re
import shutil

from carry_smoke import ADV, configure
from menu_smoke import OWNER, setup, actions
from smoke import (HAND, MAID, TestClients, build_probe, client_session, entity_data, entity_data_for,
                   inventory_count, prepare_server, require, server, verify)
from switcher_smoke import matches

BOAT = '@e[type=minecraft:oak_boat,tag=tlm_boat,limit=1]'


def check_events(log):
    events = re.findall(r'^TLM_BOAT_EVENT (\d+) (\d+) (\S+) (\S+) (on|off) ai=(\w+) canceled=(\w+)$', log, re.M)
    rides = [(actor, target, action, ai) for _, _, actor, target, action, ai, _ in events if actor == 'M']
    require(rides == [('M', 'B', 'on', 'true'), ('M', 'B', 'off', 'true'), ('M', 'TlmTest', 'on', 'false'),
                      ('M', 'TlmTest', 'on', 'false'), ('M', 'TlmTest', 'off', 'false')], str(rides))
    leave = next(e for e in events if e[2:5] == ('TlmTest', 'B', 'off'))
    dismount, early, late, _ = [e for e in events if e[2] == 'M'][1:]
    require(leave[0] == dismount[0] and events.index(leave) < events.index(dismount),
            'Same-tick passenger broadcast not exercised')
    require(0 < int(early[0]) - int(dismount[0]) < 60 <= int(late[0]) - int(dismount[0]), 'Wrong cooldown samples')
    require(all(e[-1] == 'false' for e in events), 'Canceled mount event')


def read(game, name):
    row = game.command('tlm_boat_view', r'TLM_BOAT_READ (.*)$')[1]
    print('BOAT', name, row, flush=True)
    return row.split()


def compare(game, owner, guest, name, expected):
    row = read(game, name)
    shown = []
    for client in (owner, guest):
        command = 'BOAT read ' + name
        shown.append(client.command(command, 'TLM_BOAT_CLIENT ' + name + r' (.*)$')[1])
        client.expect('TLM_MENU done ' + re.escape(command) + '$')
    require(shown == [' '.join(row[2:7])] * 2, f'{name}: clients {shown} vs server {row}')
    require(row[2:7] == expected.split() and row[7] == 'false' and row[11] == 'false', f'{name}: {row}')
    require((row[9] == 'true') == (row[3] == '-') and (row[10] == 'true') == (row[2] == 'TlmTest'), name)
    return row


def play(game, owner, guest, uid):
    def sample(name, expected):
        return compare(game, owner, guest, name, expected)

    def place_maid(z):
        game.command(f'tp {MAID} 8.5 80 {z} 0 0', 'Teleported')

    def ai(on):
        game.command(f'data merge entity {MAID} {{NoAI:{int(not on)}b}}', 'Modified entity data')

    def earned():
        return matches(game, f'entity @a[name=TlmTest,advancements={{{ADV}=true}}]')

    game.command('tp TlmTest 8.5 80 11.5 180 20', 'Teleported')
    game.command('tp TlmGuest 10.5 80 9.5 90 20', 'Teleported')
    actions(owner, 'BOAT enter', 'BOAT wait 6')
    actions(guest, 'BOAT enter', 'BOAT wait 6')
    ai(True)
    actions(owner, 'BOAT wait 25')
    sample('full', 'TlmTest TlmGuest - - true')
    configure(game, 505)
    actions(guest, 'BOAT exit', 'BOAT wait 20')
    sample('disabled', 'TlmTest - - - false')
    game.command('tp TlmGuest 11.5 80 9.5 90 20', 'Teleported')
    place_maid(5.0)
    configure(game, 509)
    read(game, 'approach')
    actions(owner, 'BOAT wait 50')
    sample('paired', 'TlmTest M B - true')
    require(not earned(), 'Following a boat awarded saddle progress')
    game.command(HAND + 'minecraft:saddle', 'Replaced a slot')
    actions(owner, 'BOAT exit', 'BOAT wait 7')
    ashore = read(game, 'ashore')
    require(ashore[2:5] == ['-', '-', '-'] and ashore[8] == 'true', 'No prompt dismount')
    game.command('tp TlmTest 8.5 80 11.5 180 20', 'Teleported')
    place_maid(12.7)
    actions(owner, 'BOAT saddle', 'BOAT wait 6')
    row = sample('early', '- - - - true')
    require(int(row[0]) - int(ashore[0]) < 45 and not earned(), 'Early saddle not rejected')
    actions(owner, 'BOAT wait 65')
    place_maid(12.7)
    actions(owner, 'BOAT saddle', 'BOAT wait 6')
    row = sample('late', '- - TlmTest - true')
    require(row[8] == 'false' and earned() and inventory_count(game, 'minecraft:saddle') == 1, 'Saddle state')
    actions(owner, 'CARRY air', 'BOAT wait 8')
    sample('released', '- - - - true')
    ai(False)
    game.command('tick sprint 100', 'Sprint completed')
    game.command('tp TlmTest 10.5 80 8.5 90 20', 'Teleported')
    place_maid(7.0)
    game.command(HAND + 'minecraft:lead', 'Replaced a slot')
    actions(owner, 'BOAT lead', 'BOAT wait 8', 'BOAT enter', 'BOAT wait 6')
    ai(True)
    actions(owner, 'BOAT wait 27')
    attached = sample('tethered', 'TlmTest - - TlmTest true')
    require(float(attached[12]) < 3, 'Leash control too far from boat')
    actions(owner, 'BOAT exit', 'BOAT wait 8')
    sample('off', '- - - TlmTest true')
    require(entity_data(game, 'UUID') == uid and entity_data(game, 'Owner') == OWNER, 'Wrong identity')
    require(entity_data(game, 'Health') == '20.0f', 'Damaged passenger')


def run():
    jar = verify()
    work, port, cp = prepare_server(jar, 'menus-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, jar, 'BoatServerProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/boat-probe.jar')
    with TestClients() as pool:
        with server(work, cp, 'boat', port, clients=pool) as game:
            uid = setup(game)
            game.command(f'tp {MAID} 8.5 80 7 0 0', 'Teleported')
            game.command('fill 7 79 8 9 79 10 water', 'Successfully filled')
            game.command('summon minecraft:oak_boat 8.5 80 9.5 {Tags:["tlm_boat"],UUID:[I;0,0,0,6802]}', 'Summoned new')
            with client_session(work, jar, port, game, 'MENU_GUEST') as guest, \
                    client_session(work, jar, port, game, 'MENU_OWNER') as owner:
                play(game, owner, guest, uid)
        check_events((work / 'boat.log').read_text())
        with server(work, cp, 'reloaded', port, clients=pool) as game:
            game.command('tick sprint 50', 'Sprint completed')
            require(entity_data(game, 'UUID') == uid and entity_data(game, 'Owner') == OWNER, 'Maid lost')
            require(entity_data_for(game, BOAT, 'UUID') == '[I; 0, 0, 0, 6802]', 'Boat lost')
    print('PASS: AI boarding, seat limits, exit, saddle cooldown, lead and reload', hashlib.sha256(jar.read_bytes()).hexdigest())


if __name__ == '__main__':
    run()
