"""Click actual controls, comparing their display with both tracked entities and the saved settings."""

import shutil

from appearance_smoke import NEAR, change, hold, observe, spawn
from menu_smoke import CONFIG, OWNER
from shared_block_smoke import screens
from smoke import (TestClients, build_probe, client_session, entity_data, entity_data_for, prepare_entity_chunk,
                   prepare_server, require, server, verify)
from switcher_smoke import UID, matches
from switcher_view_smoke import press
from task_load import TASK

MAIN = 'EmptyBackpackContainerScreen'
MORE = 'MaidConfigContainerGui'
NAMES = {'DAY': '白班', 'NIGHT': '夜班', 'ALL': '全天'}
ADV = 'touhou_little_maid:maid_base/switch_schedule'


def client_state(player):
    player.send('CFG_STATE')
    row = player.expect(r'TLM_CFG (\w+) id=(\d+) owned=(\w+) flags=(\S+) ui=(\S+)$', 15)
    player.expect('TLM_SWITCH input CFG_STATE$', 15)
    return row.groups()


def check(game, pair, case, screen, expected, earned, failures=None):
    owner, guest = map(client_state, pair)
    view = observe(game)
    require(owner[:3] == (screen, view['id'], 'true') and guest[:3] == ('none', view['id'], 'false')
            and view['open'] == str(int(screen != 'none')) and view['paused'] == str(screen != 'none').lower(),
            f'{case}: incorrect menu or identity {owner} {guest} {view}')
    require(entity_data(game, 'UUID') == UID and entity_data(game, 'Owner') == OWNER, 'Maid replaced')
    value = int(entity_data(game, CONFIG).removesuffix('L'))
    mode = entity_data(game, TASK + '.schedule').strip('"').upper()
    flags = ''.join(str(value >> bit & 1) for bit in (1, 0, 2, 3)) + '/' + mode
    require(value >> 4 == 31 and owner[3] == guest[3] == flags, f'{case}: incorrect sync {owner} {guest} {value}')
    progress = [matches(game, f'entity @a[name={name},advancements={{{ADV}=true}}]') for name in ('TlmTest', 'TlmGuest')]
    want_ui = '-' if screen == 'none' else expected[:3] + '/' + NAMES[expected.split('/')[1]]
    print('CONFIG', case, screen, 'server+both', flags, 'bits', value, 'ui', owner[4], 'progress', progress,
          'expected', expected, want_ui, earned, flush=True)
    if (flags, owner[4], progress) != (expected, want_ui, [earned, False]):
        require(failures is not None, 'Control case failed: ' + case)
        failures.append(case)
    return flags, progress[0]


def play(game, owner, guest, failures):
    pair = owner, guest
    press(owner, 'EMPTY_SLOT', 'MAID_OPEN')
    check(game, pair, 'start', MAIN, '0111/ALL', False)
    hold(owner)
    change(game, 'closed', None)
    press(owner, 'CFG S', 'CLOSED')
    stale, earned = check(game, pair, 'late', 'none', '0111/ALL', False, failures)
    press(owner, 'MAID_OPEN')
    if stale != '0111/ALL':
        require(stale == '0111/DAY' and earned, 'Unexpected stale result')
        press(owner, 'CFG SS')
        check(game, pair, 'control-reset', MAIN, '0111/ALL', True)
        game.send('advancement revoke TlmTest only ' + ADV)
    for keys, expected in [('H', '1111/ALL'), ('P', '1011/ALL'), ('R', '1001/ALL'), ('S', '1001/DAY')]:
        press(owner, 'CFG ' + keys)
        check(game, pair, 'single-' + keys, MAIN, expected, keys == 'S')
    press(owner, 'CFG PR')
    first, _ = check(game, pair, 'pickup-ride', MAIN, '1111/DAY', True, failures)
    require(screens([owner], 'config-pair', 'gone', capture=True) == [MAIN], 'Missing pair view')
    press(owner, 'MAID_CLOSE', 'CLOSED', 'MAID_OPEN')
    check(game, pair, 'reopened', MAIN, first, True)
    if first == '1011/DAY':
        press(owner, 'CFG P')
        check(game, pair, 'restore-pickup', MAIN, '1111/DAY', True)
    press(owner, 'CFG C')
    check(game, pair, 'settings', MORE, '1111/DAY', True)
    press(owner, 'CFG H')
    check(game, pair, 'before-hide', MORE, '0111/DAY', True)
    press(owner, 'CFG B')
    extra, _ = check(game, pair, 'hide-backpack', MORE, '0110/DAY', True, failures)
    press(owner, 'MAID_CLOSE', 'CLOSED', 'MAID_OPEN')
    if extra == '1110/DAY':
        press(owner, 'CFG H')
    check(game, pair, 'before-burst', MAIN, '0110/DAY', True)
    press(owner, 'CFG SHPR')
    result, _ = check(game, pair, 'four', MAIN, '1000/NIGHT', True, failures)
    require(screens([owner], 'config-burst', 'gone', capture=True) == [MAIN], 'Missing burst view')
    press(owner, 'MAID_CLOSE', 'CLOSED')
    check(game, pair, 'after-close', 'none', result, True)
    if not failures:
        press(owner, 'MAID_OPEN', 'CFG C', 'CFG_REMEMBER', 'MAID_CLOSE', 'CLOSED', 'MAID_OPEN', 'CFG C', 'CFG_PREVIOUS SB')
        check(game, pair, 'old-page', MORE, result, True)
        game.command('tp TlmTest 14.5 80 8.5', 'Teleported')
        press(owner, 'CFG PRS')
        check(game, pair, 'six-blocks', MORE, '1110/ALL', True)
        press(owner, 'CFG BPSRSB')
        check(game, pair, 'interleaved', MORE, result, True)
        press(owner, 'MAID_CLOSE', 'CLOSED')
        game.command('tp TlmTest ' + NEAR, 'Teleported')
    return result


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'switcher-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'AppearanceProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/appearance-probe.jar')
    failures = []
    with TestClients() as clients:
        for stage in ('settings', 'settings-restart'):
            with server(work, cp, stage, port, clients=clients) as game:
                if stage == 'settings':
                    game.command('forceload add 0 0', 'to be force loaded')
                    prepare_entity_chunk(game)
                    game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
                    spawn(game, OWNER)
                else:
                    prepare_entity_chunk(game)
                with client_session(work, artifact, port, game, 'SWITCHER') as owner, \
                        client_session(work, artifact, port, game, 'SWITCHER_GUEST') as guest:
                    require(entity_data_for(game, 'TlmTest', 'UUID') == OWNER, 'Wrong player')
                    if stage == 'settings':
                        result = play(game, owner, guest, failures)
                    else:
                        press(owner, 'EMPTY_SLOT', 'MAID_OPEN')
                        restored, _ = check(game, (owner, guest), 'restored', MAIN, '1000/NIGHT', True, failures)
                        require(restored == result, 'Settings changed at restart')
                        press(owner, 'MAID_CLOSE', 'CLOSED')
        require(clients.sessions == 4 and len(clients.players) == 2, 'Unexpected client restarts')
    print('CONFIG completed 4 sessions, 2 clients; differences:', failures)
    require(not failures, 'Inconsistent menu configuration: ' + str(failures))
    print('PASS: single and burst settings, closed menu, subpage, observer and restart')


if __name__ == '__main__':
    run()
