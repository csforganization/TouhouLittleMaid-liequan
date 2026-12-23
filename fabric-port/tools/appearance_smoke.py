"""Real owner menus, synchronized profiles and delayed clicks on isolated multiplayer servers."""

import shutil

from advancement_checks import MODEL, SOUND
from progression_player_smoke import ALTERNATE, ORIGINAL, check_pair
from shared_block_smoke import screens
from smoke import (MAID, TestClients, build_probe, client_session, entity_data, entity_data_for, prepare_entity_chunk,
                   prepare_server, require, server, verify)
from sound_profile_smoke import VOICE
from switcher_smoke import PROFILE, UID, matches
from switcher_view_smoke import press

NEAR = '8.5 80 10.5 180 20'
DEFAULT = 'touhou_little_maid'
PECO = 'littlemaid_peco'
BASE = ORIGINAL + '/' + DEFAULT
PICKERS = {'model': 'MaidModelGui', 'back': 'MaidModelGui', 'voice': 'MaidSoundPackGui',
           'details': 'MaidModelDetailsGui', 'browser': 'ModelDownloadGui'}


def state(player):
    player.send('MAID_STATE')
    m = player.expect(r'TLM_MAID state (\w+) (.*)$', 15)
    player.expect('TLM_SWITCH input MAID_STATE$', 15)
    return dict(screen=m[1], **dict(part.split('=', 1) for part in m[2].split()))


def observe(game, sleep=False):
    m = game.command('tlm_appearance' + (' sleep' if sleep else ''), r'TLM_APPEARANCE (.*)')
    return dict(part.split('=', 1) for part in m[1].split())


def spawn(game, owner):
    game.command('summon touhou_little_maid:maid 8.5 80 8.5 {Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b,'
                 f'Owner:{owner},UUID:{UID},"fabric:attachments":{{"touhou_little_maid:profile":'
                 '{model_id:"' + ORIGINAL + '",sound_pack_id:"' + DEFAULT + '"}}}', 'Summoned new')
    require(entity_data(game, 'Owner') == owner and entity_data(game, 'UUID') == UID, 'Wrong fixture')


def remove(game):
    # Keep drops and the next fixture separate. Reusing the UUID must not reuse the old network id.
    game.command(f'tp {MAID} 27.5 80 8.5', 'Teleported')
    game.command('kill ' + MAID, 'Killed')
    game.command('tick sprint 40', 'Sprint completed')


def open_page(game, player, page):
    press(player, 'MAID_OPEN', {'voice': 'MAID_SOUND', 'browser': 'MAID_DOWNLOAD'}.get(page, 'MAID_SKIN'))
    if page == 'voice':
        player.send('SELECT_SOUND ' + PECO)
        chosen = player.expect('TLM_MAID selecting ' + PECO + r' index=(\d+)$', 15)[1]
        player.expect('TLM_SWITCH input SELECT_SOUND ' + PECO + '$', 15)
    elif page == 'details':
        press(player, 'DETAILS')
    before = state(player)
    server_view = observe(game)
    require(before['screen'] == PICKERS[page]
            and before['id'] == server_view['id'] and before['owned'] == 'true'
            and before['profile'] == server_view['profile'] == BASE and server_view['open'] == '1'
            and server_view['paused'] == 'true', 'Invalid initial page or preview wrote data')
    if page == 'voice':
        require(before['used'] not in ('[]', '[' + chosen + ']'), 'Preview must not switch the active marker')
        before['chosen'] = chosen
    return before


def closed(game, player):
    end = state(player)
    view = observe(game)
    return (end['screen'] == 'none' and end['menu'] == 'InventoryMenu'
            and view['open'] == '0' and view['paused'] == 'false')


def hold(player):
    player.send('MAID_WAIT')
    player.expect('TLM_MAID waiting$', 15)


def change(game, cause, other):
    if cause == 'away':
        game.command('tp TlmTest 29.5 80 8.5', 'Teleported')
    elif cause == 'moving':
        game.command(f'tp {MAID} 26.5 80 8.5', 'Teleported')
    elif cause == 'spectator':
        game.command('gamemode spectator TlmTest', 'game mode to Spectator')
    elif cause == 'owner':
        game.command(f'data merge entity {MAID} {{Owner:{other}}}', 'Modified entity data')
        require(entity_data(game, 'Owner') == other, 'Ownership unchanged')
    elif cause == 'closed':
        game.command('tlm_appearance close', 'TLM_APPEARANCE open=0 paused=false sleeping=false')
    elif cause == 'border':
        game.command('worldborder set 4', 'Set the world border to 4')
    elif cause == 'sleep':
        for z, part in [(7, 'foot'), (8, 'head')]:
            game.command(f'setblock 8 80 {z} red_bed[part={part},facing=south] strict', 'Changed the block')
        require(observe(game, True)['sleeping'] == 'true', 'Did not start sleeping')
    elif cause == 'death':
        game.command('kill TlmTest', 'Killed TlmTest')
    else:
        raise ValueError(cause)


def invalid(game, player, guest, other, page, cause, delayed):
    before = open_page(game, player, page)
    click = {'back': 'BACK_TO_MAID', 'browser': 'BACK_TO_MAID', 'model': 'APPLY_MODEL', 'voice': 'APPLY_SOUND'}.get(page)
    if delayed:
        hold(player)
    change(game, cause, other)
    if delayed:
        press(player, click)
    after = state(player)
    require((cause == 'away') == (float(after['x']) > 25) and (cause == 'moving') == (float(after['target']) > 25)
            and (cause == 'owner') == (after['owned'] == 'false') and (cause == 'sleep') == (after['sleeping'] == 'true')
            and (cause == 'spectator') == (after['mode'].lower() == 'spectator') and before['id'] == after['id'],
            'Client did not observe the change: ' + str(after))
    if not delayed and click and after['screen'] == before['screen']:
        press(player, click)
        after = state(player)
    view = observe(game)
    observed = state(guest)
    require(view['profile'] == observed['profile'] and view['id'] == observed['id'], 'Guest or entity mismatch')
    earned = [key for key in (MODEL, SOUND) if matches(game, f'entity @a[name=TlmTest,advancements={{touhou_little_maid:{key}=true}}]')]
    print('APPEARANCE', page, cause, 'delayed' if delayed else 'normal', after['screen'], 'menu', view['open'],
          'paused', view['paused'], 'client', after['profile'], 'server+guest', view['profile'], 'earned', earned)
    if after['screen'] in PICKERS.values():
        press(player, 'MAID_ESCAPE')
    elif after['screen'].endswith('BackpackContainerScreen'):
        press(player, 'MAID_CLOSE')
    if cause == 'spectator':
        game.command('gamemode survival TlmTest', 'game mode to Survival')
    if cause == 'border':
        game.command('worldborder set 1000', 'Set the world border to 1000')
    if cause == 'sleep':
        # Suppress neighbour drops: breaking one half normally can put the other half in the owner's selected slot.
        for z in (8, 7):
            game.command(f'setblock 8 80 {z} air strict', 'Changed the block')
        game.command('tick sprint 25', 'Sprint completed')
        require(observe(game)['sleeping'] == 'false' and not matches(game, 'items entity TlmTest weapon.mainhand *'),
                'Expected awake fixture and empty hand after removing the bed')
    for key in earned:
        game.send('advancement revoke TlmTest only touhou_little_maid:' + key)
    check_pair(game)
    return (after['screen'] == ('DeathScreen' if cause == 'death' else 'none') and after['menu'] == 'InventoryMenu' and not earned
            and after['profile'] == view['profile'] == BASE and view['open'] == '0' and view['paused'] == 'false')


def control(game, player, guest, failures):
    for page in ('model', 'details', 'voice', 'browser'):
        open_page(game, player, page)
        press(player, 'MAID_ESCAPE')
        released = closed(game, player)
        print('ESC', page, 'released', released)
        if not released:
            failures.append(('escape', page))
    open_page(game, player, 'details')
    press(player, 'DETAIL_EXIT')
    require(closed(game, player), 'Detail X retained the menu')
    check_pair(game)
    for page in ('back', 'browser'):
        before = open_page(game, player, page)
        # Use decimal coordinates: /tp centres integer X and Z in their block.
        game.command('tp TlmTest 14.5 80 8.5', 'Teleported')
        moved = state(player)
        require(moved['screen'] == before['screen'] and moved['id'] == before['id']
                and float(moved['x']) - float(moved['target']) == 6.0, 'Expected picker at six blocks: ' + str(moved))
        press(player, 'BACK_TO_MAID')
        back = state(player)
        view = observe(game)
        require(back['screen'] == 'EmptyBackpackContainerScreen' and back['menu'] == 'EmptyBackpackContainer'
                and back['id'] == view['id'] == before['id'] and float(back['x']) - float(back['target']) == 6.0
                and view['open'] == '1' and view['paused'] == 'true', f'Failed to return from {page}: {back}, {view}')
        press(player, 'MAID_CLOSE', 'CLOSED')
        require(closed(game, player), 'Return to main menu failed')
        game.command('tp TlmTest ' + NEAR, 'Teleported')
    print('PASS: detail X released; both returns switched to main at 6 blocks with a valid menu')
    for page, click in [('voice', 'APPLY_SOUND'), ('model', 'APPLY_MODEL')]:
        before = open_page(game, player, page)
        if page == 'voice':
            press(player, 'WATCH_HURT')
            player.send('VOICE_PREVIEW')
            player.expect('TLM_MAID preview source ' + PECO + ' ', 15)
            require(screens([player], 'selected-voice', 'gone', capture=True) == ['MaidSoundPackGui'], 'Preview closed')
            require(state(player)['profile'] == observe(game)['profile'] == state(guest)['profile'] == BASE,
                    'Preview changed voice')
            check_pair(game)
        hold(player)
        game.command('tp TlmTest 12.875 80 8.5', 'Teleported')
        press(player, click)
        now = state(player)
        expected = ORIGINAL + '/' + PECO if page == 'voice' else ALTERNATE + '/' + DEFAULT
        require(now['profile'] == observe(game)['profile'] == state(guest)['profile'] == expected
                and (page != 'voice' or now['used'] == '[' + before['chosen'] + ']'), 'Valid application or marker failed')
        check_pair(game, SOUND if page == 'voice' else MODEL)
        if page == 'voice':
            require(screens([player], 'active-voice', 'gone', capture=True) == ['MaidSoundPackGui'], 'Missing applied view')
        press(player, 'MAID_ESCAPE', 'CLOSED')
        game.command('tp TlmTest ' + NEAR, 'Teleported')
        if page == 'voice':
            game.send('advancement revoke TlmTest only touhou_little_maid:' + SOUND)
            owner = entity_data(game, 'Owner')
            remove(game)
            spawn(game, owner)
    print('PASS: legal delayed model and voice clicks, server, both clients, use marker and owner-only progression')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'switcher-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'AppearanceProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/appearance-probe.jar')
    failures = []
    with TestClients() as clients:
        with server(work, cp, 'appearance', port, clients=clients) as game:
            game.command('forceload add 0 0 31 15', 'to be force loaded')
            prepare_entity_chunk(game)
            game.command('fill 0 79 0 31 79 15 stone', 'Successfully filled')
            game.command('worldborder center 8.5 11.5', 'Set the center of the world border')
            with client_session(work, artifact, port, game, 'SWITCHER') as player, \
                    client_session(work, artifact, port, game, 'SWITCHER_GUEST') as guest:
                owner = entity_data_for(game, 'TlmTest', 'UUID')
                other = entity_data_for(game, 'TlmGuest', 'UUID')
                press(player, 'EMPTY_SLOT')
                for delayed, cases in ((False, [('model', 'away'), ('voice', 'spectator'), ('details', 'moving')]),
                                       (True, [('voice', 'away'), ('model', 'moving'), ('model', 'spectator'),
                                               ('back', 'spectator'), ('voice', 'owner'), ('model', 'sleep'),
                                               ('model', 'closed'), ('voice', 'closed'), ('back', 'closed'),
                                               ('browser', 'closed'), ('model', 'border')])):
                    for page, cause in cases:
                        game.command('tp TlmTest ' + NEAR, 'Teleported')
                        spawn(game, owner)
                        if not invalid(game, player, guest, other, page, cause, delayed):
                            failures.append((page, cause, delayed))
                        remove(game)
                spawn(game, owner)
                control(game, player, guest, failures)
        config = directory / 'config/touhoulittlemaid-liequan-common.toml'
        text = config.read_text()
        require(text.count('MaidChangeModel = true') == 1, 'Unexpected common config')
        config.write_text(text.replace('MaidChangeModel = true', 'MaidChangeModel = false'))
        with server(work, cp, 'appearance-restart', port, clients=clients) as game:
            prepare_entity_chunk(game)
            with client_session(work, artifact, port, game, 'SWITCHER') as player, \
                    client_session(work, artifact, port, game, 'SWITCHER_GUEST') as guest:
                check_pair(game, MODEL)
                require(entity_data(game, PROFILE) == '"' + ALTERNATE + '"' and entity_data(game, VOICE) == '"' + DEFAULT + '"'
                        and entity_data(game, 'Owner') == owner, 'Profile lost after restart')
                game.send('advancement revoke TlmTest only touhou_little_maid:' + MODEL)
                remove(game)
                spawn(game, owner)
                press(player, 'EMPTY_SLOT')
                open_page(game, player, 'model')
                press(player, 'APPLY_MODEL')
                player.expect('模型切换功能已禁用', 15)
                check_pair(game)
                require(observe(game)['profile'] == state(guest)['profile'] == BASE, 'Disabled model was applied')
                press(player, 'BACK_TO_MAID', 'MAID_SOUND', 'SELECT_SOUND ' + PECO, 'APPLY_SOUND')
                press(guest, f'SEE_PROFILE {ORIGINAL} {PECO}')
                check_pair(game, SOUND)
                press(player, 'MAID_ESCAPE', 'CLOSED')
                game.command('gamemode creative TlmTest', 'game mode to Creative')
                press(player, 'MAID_OPEN', 'MAID_SKIN', 'APPLY_MODEL')
                press(guest, f'SEE_PROFILE {ALTERNATE} {PECO}')
                check_pair(game, MODEL, SOUND)
                print('PASS: restart, survival model blocked, independent voice and creative model allowed')
                press(player, 'BACK_TO_MAID', 'MAID_CLOSE', 'CLOSED')
                remove(game)
                spawn(game, owner)
                for key in (MODEL, SOUND):
                    game.send('advancement revoke TlmTest only touhou_little_maid:' + key)
                if not invalid(game, player, guest, other, 'voice', 'death', True):
                    failures.append(('voice', 'death'))
        require(clients.sessions == 4 and len(clients.players) == 2, 'Client reuse failed')
    require(not failures, f'Invalid appearance actions or retained menus: {failures}')
    print('PASS: stale and delayed writes rejected, invalid pages and escaped menus released')


if __name__ == '__main__':
    run()
