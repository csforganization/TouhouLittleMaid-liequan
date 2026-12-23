"""Exercise recorded positions, dismissal and compass recovery on an isolated dedicated server."""

import argparse
import math
import shutil

from appearance_smoke import NEAR, change, hold, spawn
from menu_config_smoke import ADV, MAIN, MORE, client_state
from menu_smoke import CONFIG, OWNER
from shared_block_smoke import screens
from smoke import (MAID, TestClients, build_probe, client_session, entity_data, entity_data_for, prepare_entity_chunk,
                   prepare_server, require, server, verify)
from switcher_smoke import UID, matches
from switcher_view_smoke import press
from task_load import TASK

WARN = 'CheckSchedulePosGui'
SECOND = '@e[type=touhou_little_maid:maid,tag=tlm_second,limit=1]'
SECOND_ID = '[I; 0, 0, 0, 6502]'
# Absolute x coordinates at y=80, z=8. The first maid stands in block (8,80,8).
CASES = {
    'dimension': ('the_nether', (8, 8, 8)),
    'far': ('overworld', (41, 41, 41)),
    'edge': ('overworld', (40, 40, 40)),
    'mixed': ('overworld', (42, 10, 41)),
    'clear': ('overworld', (8, 8, 8)),
}
CLOSED = ('none', '0', '-1', '-1')
COMPASS = 'touhou_little_maid:kappa_compass'
POINTS = f'SelectedItem.components."{COMPASS}_activity_pos"'
DIMENSION = f'SelectedItem.components."{COMPASS}_dimension"'


def record(case):
    dim, points = CASES[case]
    positions = ','.join(f'{k}:[I;{x},80,8]' for k, x in zip(('Work', 'Idle', 'Sleep'), points))
    return '{' + positions + f',Dimension:"minecraft:{dim}",Configured:{int(case != "clear")}b' + '}'


def server_view(game, second=False):
    tag = 'tlm_second' if second else 'tlm_test'
    row = game.command('tlm_appearance ' + ('second' if second else 'home'), 'TLM_HOME ' + tag + ' (.*)')
    return dict(field.split('=', 1) for field in row[1].split())


def verify_record(game, case, home=False):
    view = server_view(game)
    dim, points = CASES[case]
    x, y, z = (math.floor(float(s.removesuffix('d'))) for s in entity_data(game, 'Pos')[1:-1].split(', '))
    if home and case in ('edge', 'mixed'):
        require(abs(x - points[0]) <= 3 and y == 80 and abs(z - 8) <= 3, f'Wrong landing: {x}, {y}, {z}')
        print('LANDING', case, x, y, z)
    else:
        require((x, y, z) == (8, 80, 8), 'Fixture moved')
    distance = -1 if case == 'clear' else min((px - x) ** 2 + (8 - z) ** 2 for px in points)
    require(view['dimension'] == 'minecraft:' + dim and int(view['distance2']) == distance, str(view))
    require(matches(game, f'data entity {MAID} MaidSchedulePos{record(case)}'), 'Changed record: ' + case)
    require(entity_data(game, 'UUID') == UID and entity_data(game, 'Owner') == OWNER, 'Changed identity')
    require(entity_data(game, CONFIG) == ('511L' if home else '509L') and view['home'] == str(home).lower(), case)
    require(entity_data(game, TASK + '.schedule') == '"all"', 'Changed shift')
    zone = (f'{points[0]},80,8', '12') if home else ('0,0,0', '8')
    require((view['center'], view['radius']) == zone, 'Wrong work zone: ' + str(view))
    return view


def configure(game, case):
    game.command(f'data merge entity {MAID} {{MaidSchedulePos:{record(case)}}}', 'Modified entity data')
    view = verify_record(game, case)
    require(view['open'] == '0' and view['paused'] == 'false', str(view))
    print('FIXTURE', case, view['dimension'], view['distance2'], 'center', view['center'], view['radius'])


def prepare(game):
    game.command('forceload add 0 0 47 15', 'to be force loaded')
    prepare_entity_chunk(game)
    prepare_entity_chunk(game, '40 80 8')
    game.command('fill 0 79 0 47 79 15 stone', 'Successfully filled')
    game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')
    spawn(game, OWNER)
    game.command('summon touhou_little_maid:maid 6.5 80 8.5 {Tags:["tlm_second"],NoAI:1b,PersistenceRequired:1b,'
                 f'Owner:{OWNER},UUID:{SECOND_ID}' + '}', 'Summoned new')
    require(entity_data_for(game, SECOND, 'UUID') == SECOND_ID, 'Missing second maid')
    for case in ('edge', 'far', 'mixed', 'dimension'):
        configure(game, case)


def binding(player):
    player.send('HOME_STATE')
    row = player.expect(r'TLM_HOME_CLIENT screen=(\w+) menu=(-?\d+) target=(-?\d+) shown=(-?\d+)$', 15)
    player.expect('TLM_SWITCH input HOME_STATE$', 15)
    return row.groups()


def check(game, owner, guest, case, screen, enabled=False):
    actual = binding(owner)
    view = verify_record(game, case, enabled)
    opened = screen != 'none'
    expected = (screen, view['menu'], view['id'], '-1' if screen == WARN else view['id']) if opened else CLOSED
    require(actual == expected and view['open'] == str(int(opened)) and view['paused'] == str(opened).lower(),
            f'{case} menu mismatch: {actual} {expected} {view}')
    flags = ('1' if enabled else '0') + '111/ALL'
    ui = flags[:3] + '/全天' if screen in (MAIN, MORE) else '-'
    require(client_state(owner) == (screen, view['id'], 'true', flags, ui)
            and client_state(guest) == ('none', view['id'], 'false', flags, '-'), 'Wrong view: ' + case)
    require(not matches(game, f'entity @a[advancements={{{ADV}=true}}]'), 'Unexpected schedule advancement')
    print('HOME', case, actual, 'owner+guest', flags, 'zone', view['center'], view['radius'], 'progress none')
    return actual


def dismiss(game, owner, guest, case, page):
    press(owner, 'MAID_OPEN', *(['CFG C'] if page == MORE else []), 'CFG H')
    warning = check(game, owner, guest, case, WARN)
    require(screens([owner], 'home-' + case, 'gone', capture=True) == [WARN], 'Missing warning')
    press(owner, 'HOME_RETURN')
    require(check(game, owner, guest, case, page)[1] == warning[1], 'Return replaced menu')
    press(owner, 'CFG H')
    require(binding(owner) == warning, 'Repeat did not warn on the same menu')
    press(owner, 'MAID_ESCAPE')
    end = binding(owner)
    view = server_view(game)
    print('ESC', case, end, view)
    require(end == CLOSED and view['open'] == '0' and view['paused'] == 'false', 'Esc left a menu open')
    check(game, owner, guest, case, 'none')


def stale(game, owner, guest):
    press(owner, 'MAID_OPEN', 'CFG H', 'HOME_REMEMBER')
    old = binding(owner)
    hold(owner)
    change(game, 'closed', None)
    press(owner, 'HOME_RETURN')
    check(game, owner, guest, 'far', 'none')
    # Replay the prior button on the client after another menu has already opened.
    press(owner, 'MAID_OPEN2')
    now = binding(owner)
    second = server_view(game, True)
    require(now == (MAIN, second['menu'], second['id'], second['id']) and second['paused'] == 'true'
            and old[1] != now[1] and old[2] != now[2], 'Did not open the other maid')
    press(owner, 'HOME_PREVIOUS')
    after = binding(owner)
    print('STALE RETURN', old, now, after)
    require(after == now, 'Old callback restored the wrong parent')
    require(server_view(game, True) == second and server_view(game)['paused'] == 'false', 'Changed server menus')
    press(owner, 'MAID_CLOSE', 'CLOSED')
    require(server_view(game, True)['paused'] == 'false', 'Second menu not released')
    check(game, owner, guest, 'far', 'none')
    press(owner, 'MAID_OPEN')
    require(binding(owner)[0] == MAIN, 'No parent for late request')
    hold(owner)
    change(game, 'closed', None)
    press(owner, 'CFG H', 'CLOSED')
    check(game, owner, guest, 'far', 'none')


def check_points(game, name):
    item = entity_data_for(game, name, POINTS)
    require(all(f'{key}: [I; {x}, 79, 9]' in item for key, x in [('work', 10), ('idle', 9), ('rest', 8)]), item)
    require(entity_data_for(game, name, DIMENSION) == '"minecraft:overworld"', 'Wrong compass dimension')


def foreign_compass(game, owner):
    full = f'{COMPASS}[{COMPASS}_dimension="minecraft:the_nether",{COMPASS}_activity_pos='
    full += '{work:[I;1,79,1],idle:[I;2,79,1],rest:[I;3,79,1]}]'
    game.command('item replace entity TlmTest weapon.mainhand with ' + full, 'Replaced a slot')
    before = entity_data_for(game, 'TlmTest', 'SelectedItem')
    press(owner, 'CLOSED', 'HOME_MARK 8', 'CLOSED', 'HOME_WRITE', 'CLOSED')
    require(entity_data_for(game, 'TlmTest', 'SelectedItem') == before, 'Fourth click relabelled foreign points')
    verify_record(game, 'dimension')
    print('PASS: full Nether compass unchanged, write refused in Overworld')


def recover(game, owner, guest):
    configure(game, 'dimension')
    foreign_compass(game, owner)
    for name, player in [('TlmGuest', guest), ('TlmTest', owner)]:
        game.command(f'item replace entity {name} weapon.mainhand with {COMPASS}', 'Replaced a slot')
        press(player, 'HOME_CLEAR', 'CLOSED')
        print('COMPASS', name, server_view(game))
        check(game, owner, guest, 'dimension' if player is guest else 'clear', 'none')
        press(player, 'HOME_MARK 10', 'HOME_MARK 9', 'HOME_MARK 8', 'CLOSED')
        check_points(game, name)
        press(player, 'HOME_WRITE', 'CLOSED')
        current = entity_data(game, 'MaidSchedulePos')
        print('WRITE', name, current)
        if player is guest:
            verify_record(game, 'dimension')
        else:
            require(matches(game, f'data entity {MAID} MaidSchedulePos' + '{Configured:1b,Dimension:"minecraft:overworld",'
                            'Work:[I;10,79,9],Idle:[I;9,79,9],Sleep:[I;8,79,9]}'), 'Compass write failed')
            press(player, 'HOME_CLEAR', 'CLOSED')
            require(matches(game, f'data entity {MAID} MaidSchedulePos' + '{Configured:0b,Dimension:"minecraft:overworld",'
                            'Work:[I;10,79,9],Idle:[I;10,79,9],Sleep:[I;10,79,9]}'), 'Second clear failed')
        game.send(f'clear {name} {COMPASS}')
        require(not matches(game, f'items entity {name} weapon.mainhand *'), 'Compass still in hand')
    press(owner, 'MAID_OPEN', 'CFG H')
    check(game, owner, guest, 'clear', MAIN, True)
    press(owner, 'MAID_CLOSE', 'CLOSED')
    game.command(f'item replace entity TlmGuest weapon.mainhand with {COMPASS}', 'Replaced a slot')
    press(guest, 'HOME_MARK 10', 'CLOSED')
    require(entity_data_for(game, 'TlmGuest', POINTS) == '{work: [I; 10, 79, 9]}', 'No partial compass')


def play(game, owner, guest):
    owner.send('HOME_BLUR')
    owner.expect('TLM_HOME blur=5$', 15)
    owner.expect('TLM_SWITCH input HOME_BLUR$', 15)
    dismiss(game, owner, guest, 'dimension', MAIN)
    configure(game, 'far')
    dismiss(game, owner, guest, 'far', MORE)
    stale(game, owner, guest)
    land(game, owner, guest)
    recover(game, owner, guest)


def land(game, owner, guest):
    for case in ('edge', 'mixed'):
        configure(game, case)
        press(owner, 'MAID_OPEN', 'CFG H')
        # The 40-tick home check moves the maid even with NoAI. Range loss must close the original menu.
        require(binding(owner)[0] in (MAIN, 'none') and server_view(game)['home'] == 'true', 'Home not enabled')
        game.command('tick sprint 80', 'Sprint completed')
        check(game, owner, guest, case, 'none', True)
        game.command(f'execute at {MAID} run tp TlmTest ~ 80 ~2 180 0', 'Teleported')
        press(owner, 'MAID_OPEN')
        check(game, owner, guest, case, MAIN, True)
        press(owner, 'CFG H', 'MAID_CLOSE', 'CLOSED')
        game.command(f'tp {MAID} 8.5 80 8.5', 'Teleported')
        game.command('tp TlmTest ' + NEAR, 'Teleported')
        check(game, owner, guest, case, 'none')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server-only', action='store_true')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'switcher-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'AppearanceProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/appearance-probe.jar')
    with TestClients() as clients:
        for stage in ('warning', 'warning-restart'):
            with server(work, cp, stage, port, clients=clients) as game:
                if stage == 'warning':
                    prepare(game)
                else:
                    prepare_entity_chunk(game)
                report = game.command('tlm_appearance compass', r'TLM_COMPASS (.*)')[1]
                require(report == 'isolated=true resume=ok', report)
                if not args.server_only:
                    with client_session(work, artifact, port, game, 'SWITCHER') as owner, \
                            client_session(work, artifact, port, game, 'SWITCHER_GUEST') as guest:
                        require(entity_data_for(game, 'TlmTest', 'UUID') == OWNER, 'Wrong owner')
                        press(owner, 'EMPTY_SLOT')
                        if stage == 'warning':
                            press(guest, 'EMPTY_SLOT')
                            play(game, owner, guest)
                        else:
                            press(guest, 'HOME_SLOT')
                            require(entity_data_for(game, 'TlmGuest', POINTS) == '{work: [I; 10, 79, 9]}', 'Lost first point')
                            press(guest, 'HOME_MARK 9', 'HOME_MARK 8', 'CLOSED')
                            check_points(game, 'TlmGuest')
                            print('PASS: second and third points added after rejoining the restarted server')
                            press(owner, 'MAID_OPEN')
                            check(game, owner, guest, 'clear', MAIN, True)
                            press(owner, 'MAID_CLOSE', 'CLOSED')
                final = verify_record(game, 'dimension' if args.server_only else 'clear', not args.server_only)
                second = server_view(game, True)
                require(final['paused'] == second['paused'] == second['home'] == 'false'
                        and entity_data_for(game, SECOND, 'Owner') == OWNER
                        and entity_data_for(game, SECOND, 'UUID') == SECOND_ID
                        and entity_data_for(game, SECOND, CONFIG) == '509L', 'Unexpected end state')
        expected = 0 if args.server_only else 2
        require(clients.sessions == expected * 2 and len(clients.players) == expected, 'Unexpected client count')
    print('WARNING sessions', clients.sessions, 'clients', len(clients.players))
    print('PASS: recorded positions and restart' if args.server_only else 'PASS: home warnings, dismissal and recovery')


if __name__ == '__main__':
    run()
