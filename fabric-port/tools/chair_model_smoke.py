"""Two real players, normal chair interactions and gallery clicks. No injected network messages."""

from smoke import TestClients, client_session, entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from switcher_smoke import matches
from switcher_view_smoke import press

CHAIR = '@e[type=touhou_little_maid:chair,limit=1]'
UID = '[I; 0, 0, 0, 6503]'
ADV = 'touhou_little_maid:base/change_chair_model'
NEAR = '8.5 80 10.5 180 20'
SEATS = ('touhou_little_maid:cushion', 'touhou_little_maid:class_desk', 'touhou_little_maid:class_chair')
HEIGHTS = (0.0, 0.75, 0.1875)


def earned(game, player='TlmTest'):
    return matches(game, f'entity @a[name={player},advancements={{{ADV}=true}}]')


def place(game, owner):
    game.command('summon touhou_little_maid:chair 8.5 80 8.5 ' + f'{{UUID:{UID},Owner:{owner},NoGravity:1b}}',
                 'Summoned new')


def inspect(game, owner, players):
    require(entity_data_for(game, CHAIR, 'UUID') == UID and entity_data_for(game, CHAIR, 'Owner') == owner,
            'Wrong chair or owner')
    index = SEATS.index(entity_data_for(game, CHAIR, 'model_id').strip('"'))
    height = float(entity_data_for(game, CHAIR, 'mounted_height').removesuffix('f'))
    riding = entity_data_for(game, CHAIR, 'tameable_can_ride')
    floating = matches(game, 'entity @e[type=touhou_little_maid:chair,nbt={NoGravity:1b}]')
    require((height, riding, floating) == (HEIGHTS[index], '0b' if index == 1 else '1b', index == 0),
            f'Inconsistent chair properties: {index}, {height}, {riding}, {floating}')
    game.send(f'tag {CHAIR} remove seated')
    game.send('execute as @a on vehicle run tag @s add seated')
    passenger = matches(game, 'entity @e[type=touhou_little_maid:chair,tag=seated]')
    state = f'{SEATS[index]} {height} {str(index != 1).lower()} {str(floating).lower()} {int(passenger)}'
    for player in players:
        press(player, 'CHAIR_SEE ' + state)
    return index, passenger


def view(player):
    player.send('CHAIR_STATE')
    m = player.expect(r'TLM_CHAIR state (\w+) (\w+) x=(\S+) id=(-?\d+)$', 15)
    player.expect('TLM_SWITCH input CHAIR_STATE$', 15)
    return m[1], m[2].lower(), float(m[3]), int(m[4])


def open_picker(player):
    press(player, 'CHAIR_OPEN', 'CHAIR_READY')
    screen, mode, x, entity_id = view(player)
    require(screen == 'ChairModelGui' and mode in ('survival', 'creative') and x < 12 and entity_id > 0,
            'Missing near-field picker')
    return entity_id


def hold_frame(player):
    player.send('CHAIR_WAIT')
    player.expect('TLM_CHAIR waiting$', 15)


def click_desk(player):
    player.send('CLICK_DESK')
    player.expect('TLM_SWITCH model touhou_little_maid:class_desk$', 15)


def controls(game, owner, player, guest):
    require(not earned(game) and not earned(game, 'TlmGuest'), 'Progress before first click')
    press(player, 'CHAIR_SIT')
    open_picker(guest)
    require(inspect(game, owner, (player, guest)) == (0, True), 'Opening changed the cushion or passenger')
    for index, mounted in ((2, True), (1, False)):
        if index == 1:
            # Within the vanilla eye-to-box range even though the centres are over six blocks apart.
            hold_frame(guest)
            game.command('tp TlmGuest 14.625 80 8.5', 'Teleported')
            click_desk(guest)
            require(view(guest)[:3] == ('ChairModelGui', 'survival', 14.625), 'Valid delayed click closed')
        else:
            press(guest, f'CHAIR_PICK {index}')
        game.command('tick sprint 10', 'Sprint completed')
        require(inspect(game, owner, (player, guest)) == (index, mounted), 'Wrong passenger handling')
        require(earned(game, 'TlmGuest') and not earned(game), 'Progress belongs only to the editor')
    press(guest, 'CHAIR_CLOSE', 'CLOSED')
    print('PASS: non-owner edited; seat kept rider, desk ejected; only editor earned progress')


def invalid(game, owner, player, guest, action, delayed=False):
    game.command('kill ' + CHAIR, 'Killed')
    place(game, owner)
    game.command('tp TlmTest ' + NEAR, 'Teleported')
    game.command('tp TlmGuest 10.5 80 8.5 90 20', 'Teleported')
    press(guest, 'CHAIR_SIT')
    old = open_picker(player)
    require(inspect(game, owner, (player, guest)) == (0, True) and not earned(game), 'Bad starting state')
    if delayed:
        hold_frame(player)
    elif action == 'details':
        press(player, 'DETAILS')
        require(view(player)[0] == 'ChairModelDetailsGui', 'Missing chair preview')
    if action in ('far', 'details'):
        game.command('tp TlmTest 29.5 80 8.5', 'Teleported')
    elif action == 'edge':
        game.command('tp TlmTest 15.125 80 8.5', 'Teleported')
    elif action == 'border':
        game.command('worldborder set 4', 'Set the world border to 4')
    elif action == 'spectator':
        game.command('gamemode spectator TlmTest', 'game mode to Spectator')
    elif action == 'replace':
        game.command('kill ' + CHAIR, 'Killed')
        place(game, owner)
    else:
        raise ValueError(action)
    if delayed:
        click_desk(player)
    screen, mode, x, current = view(player)
    require((mode == 'spectator') == (action == 'spectator') and (x > 25) == (action in ('far', 'details'))
            and (action != 'edge' or x == 15.125) and current > 0 and (current != old) == (action == 'replace'),
            'State change not observed')
    if screen == 'ChairModelGui':
        if not delayed:
            press(player, 'CHAIR_PICK 1')
        press(player, 'CHAIR_CLOSE', 'CLOSED')
    elif screen == 'ChairModelDetailsGui':
        press(player, 'RETURN', 'CHAIR_CLOSE', 'CLOSED')
    else:
        require(screen == 'none', 'Unexpected screen: ' + screen)
    state = inspect(game, owner, (player, guest))
    awarded = earned(game)
    print('CHAIR result', action, 'delayed' if delayed else 'normal', screen, SEATS[state[0]],
          'passenger', state[1], 'award', awarded, flush=True)
    if action == 'spectator':
        game.command('gamemode survival TlmTest', 'game mode to Survival')
    elif action == 'border':
        game.command('worldborder set 1000', 'Set the world border to 1000')
    if awarded:
        # Keep the other counterexamples independent when comparing an older JAR.
        game.send('advancement revoke TlmTest only ' + ADV)
        require(not earned(game), 'Could not isolate the next case')
    return screen == 'none' and state == (0, action != 'replace') and not awarded


def death(game, owner, player, guest):
    # The editor is still creative and in range. Only the live-player test should reject this click.
    game.command('tp TlmTest ' + NEAR, 'Teleported')
    open_picker(player)
    press(player, 'CHAIR_PICK 2')
    require(view(player)[0] == 'ChairModelGui' and inspect(game, owner, (player, guest)) == (2, False),
            'Creative control failed')
    hold_frame(player)
    game.command('kill TlmTest', 'Killed TlmTest')
    click_desk(player)
    require(view(player)[0] == 'DeathScreen', 'Expected vanilla death screen')
    require(inspect(game, owner, (guest,)) == (2, False), 'Dead editor changed chair')
    print('PASS: delayed click after editor death did not change the seat')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'switcher-')
    config = work / 'server/config/touhoulittlemaid-liequan-common.toml'
    config.parent.mkdir()
    with config.open('x') as settings:
        settings.write('[chair]\nChairChangeModel = true\nChairCanDestroyedByAnyone = false\n')
    failed = []
    with TestClients() as clients:
        with server(work, cp, 'chair', port, clients=clients) as game:
            game.command('forceload add 0 0 31 15', 'to be force loaded')
            prepare_entity_chunk(game)
            game.command('fill 0 79 0 31 79 15 stone', 'Successfully filled')
            game.command('worldborder center 8.5 11.5', 'Set the center of the world border')
            with client_session(work, artifact, port, game, 'SWITCHER') as player, \
                    client_session(work, artifact, port, game, 'SWITCHER_GUEST') as guest:
                owner = entity_data_for(game, 'TlmTest', 'UUID')
                place(game, owner)
                for client in (player, guest):
                    press(client, 'EMPTY_SLOT')
                controls(game, owner, player, guest)
                for delayed, cases in ((False, ('far', 'spectator', 'details', 'replace')),
                                       (True, ('far', 'spectator', 'edge', 'border', 'replace'))):
                    for case in cases:
                        if not invalid(game, owner, player, guest, case, delayed):
                            failed.append((case, delayed))
                game.command('tp TlmTest ' + NEAR, 'Teleported')
                game.command('tp TlmGuest 10.5 80 8.5 90 20', 'Teleported')
                open_picker(guest)
                press(guest, 'CHAIR_PICK 2', 'CHAIR_CLOSE', 'CLOSED')
                require(inspect(game, owner, (player, guest)) == (2, False), 'Reopening failed')
        previous = config.read_text()
        require(previous.count('ChairChangeModel = true') == 1 and 'ChairCanDestroyedByAnyone = false' in previous,
                'Wrong common config')
        config.write_text(previous.replace('ChairChangeModel = true', 'ChairChangeModel = false'))
        with server(work, cp, 'chair-restricted', port, clients=clients) as game:
            prepare_entity_chunk(game)
            with client_session(work, artifact, port, game, 'SWITCHER') as player, \
                    client_session(work, artifact, port, game, 'SWITCHER_GUEST') as guest:
                require(not earned(game) and earned(game, 'TlmGuest'), 'Progress changed after restart')
                require(inspect(game, owner, (player, guest)) == (2, False), 'Chair not persisted')
                press(player, 'EMPTY_SLOT')
                open_picker(player)
                press(player, 'CHAIR_PICK 1')
                player.expect('模型切换功能已禁用', 15)
                press(player, 'CHAIR_CLOSE', 'CLOSED')
                require(inspect(game, owner, (player, guest)) == (2, False) and not earned(game),
                        'Disabled switch changed the model or progression')
                game.command('gamemode creative TlmTest', 'game mode to Creative')
                open_picker(player)
                hold_frame(player)
                game.command('tp TlmTest 15.125 80 8.5', 'Teleported')
                click_desk(player)
                require(view(player)[:3] == ('ChairModelGui', 'creative', 15.125), 'Lost creative reach')
                press(player, 'CHAIR_CLOSE', 'CLOSED')
                require(inspect(game, owner, (player, guest)) == (1, False) and earned(game), 'Creative denied')
                print('PASS: restart, survival refused, creative allowed and both clients synchronized')
                death(game, owner, player, guest)
        require(clients.sessions == 4 and len(clients.players) == 2, 'Clients were not reused')
    require(not failed, f'Stale chair edits or windows: {failed}')
    print('PASS: real chair windows closed, stale clicks ignored, replacement untouched')


if __name__ == '__main__':
    run()
