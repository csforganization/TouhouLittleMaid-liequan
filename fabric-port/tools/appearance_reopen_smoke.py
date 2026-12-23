"""Observe real, retained child screens and separate network requests after reopening the same maid."""

import argparse
import shutil

from advancement_checks import MODEL, SOUND
from appearance_smoke import BASE, DEFAULT, PECO, PICKERS, spawn
from menu_config_smoke import MAIN
from menu_smoke import OWNER
from model_voice_smoke import BOUND, MODEL_ID, PLAIN, pack
from progression_player_smoke import ORIGINAL, check_pair, hear_pair
from schedule_warning_smoke import CLOSED, SECOND, SECOND_ID, binding, server_view
from shared_block_smoke import screens
from smoke import (MAID, TestClients, build_probe, client_session, entity_data_for, prepare_entity_chunk,
                   prepare_server, require, server, verify)
from sound_profile_smoke import VOICE
from switcher_smoke import PROFILE, UID, matches
from switcher_view_smoke import press

INITIAL = BASE, BASE
FINAL = BOUND, PLAIN
BOTH = MODEL, SOUND


def setup(game):
    game.command('forceload add 0 0', 'to be force loaded')
    prepare_entity_chunk(game)
    game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
    spawn(game, OWNER)
    game.command('summon touhou_little_maid:maid 6.5 80 8.5 {Tags:["tlm_second"],NoAI:1b,PersistenceRequired:1b,'
                 f'Owner:{OWNER},UUID:{SECOND_ID},"fabric:attachments":{{"touhou_little_maid:profile":'
                 '{model_id:"' + ORIGINAL + '",sound_pack_id:"' + DEFAULT + '"}}}', 'Summoned new')


def profiles(game):
    result = []
    for selector, uid in ((MAID, UID), (SECOND, SECOND_ID)):
        require(entity_data_for(game, selector, 'UUID') == uid and entity_data_for(game, selector, 'Owner') == OWNER,
                'Wrong identity')
        result.append('/'.join(entity_data_for(game, selector, key).strip('"') for key in (PROFILE, VOICE)))
    return tuple(result)


def tracked(client):
    client.send('LOOK_VIEW')
    row = client.expect(r'TLM_LOOK view (\d+/\d+) (\w+/\w+) (\S+) (\S+)$', 15)
    client.expect('TLM_SWITCH input LOOK_VIEW$', 15)
    return row.groups()


def play(game, owner, guest, restart, failures):
    def check(label, page='none', expected=INITIAL, earned=(), *, container=None, second=False, control=False):
        a, b = tracked(owner), tracked(guest)
        view = binding(owner)
        servers = [server_view(game, i) for i in (False, True)]
        data = profiles(game)
        require(a[0] == b[0] == '/'.join(s['id'] for s in servers) and a[1] == 'true/true' and b[1] == 'false/false'
                and a[2:] == b[2:] == data and binding(guest) == CLOSED, f'{label}: inconsistent {a} {b} {data}')
        actual = tuple(key for key in BOTH if matches(game, f'entity @a[name=TlmTest,advancements={{touhou_little_maid:{key}=true}}]'))
        check_pair(game, *actual)
        target = servers[second]['id']
        desired = CLOSED if page == 'none' else (page, container or view[1], target, target if page == MAIN else '-1')
        for server in servers:
            active = server['id'] == view[2]
            require((server['menu'], server['open'], server['paused']) ==
                    ((view[1], '1', 'true') if active else ('-1', '0', 'false')), f'{label}: {view} vs {server}')
        print('LOOK', label, 'owner+guest+server', data, 'earned', actual, 'binding', view, flush=True)
        if (view, data, actual) != (desired, expected, earned):
            require(control, f'{label}: expected {desired} {expected} {earned}')
            failures.append(label)
        return view, data, actual

    press(owner, 'EMPTY_SLOT')
    if restart:
        check('restart', expected=FINAL, earned=BOTH)
        hear_pair(game, owner, guest, PECO)
        press(owner, 'MAID_OPEN2', 'MAID_SKIN')
        check('second-reopened', PICKERS['model'], FINAL, BOTH, second=True)
        press(owner, 'MAID_ESCAPE', 'CLOSED')
        check('end', expected=FINAL, earned=BOTH)
        return

    def close(view):
        if view[0] != 'none':
            press(owner, 'MAID_CLOSE' if view[0] == MAIN else 'MAID_ESCAPE', 'CLOSED')
        require(binding(owner) == CLOSED, 'Nonempty client menu')

    def restore(label, result):
        # Only needed for the failing package. Recover via current real controls, not by reloading either maid.
        view, data, earned = result
        close(view)
        if data[0].split('/')[0] != ORIGINAL:
            press(owner, 'MAID_OPEN', 'MAID_SKIN', 'MODEL_PACK ' + ORIGINAL, 'APPLY_BOUND', 'MAID_ESCAPE', 'CLOSED')
        if data[0].split('/')[1] != DEFAULT:
            press(owner, 'MAID_OPEN', 'MAID_SOUND', 'SELECT_SOUND ' + DEFAULT, 'APPLY_SOUND', 'MAID_ESCAPE', 'CLOSED')
        for key in earned:
            game.send('advancement revoke TlmTest only touhou_little_maid:' + key)
        if earned or data != INITIAL:
            check('restored-' + label)

    check('initial')
    press(owner, 'MAID_OPEN')
    current = check('open', MAIN)[0][1]
    for label, sender, target in [('guest', guest, 1), ('other', owner, 2)]:
        for kind in ('bound', 'voice'):
            press(sender, f'LOOK_REQUEST {target} {current} {kind}')
            check(label + '-' + kind, MAIN, container=current)
    press(owner, 'MAID_CLOSE', 'CLOSED')

    for label, entry, old_action in [
            ('model', ['MAID_SKIN', 'MODEL_PACK ' + ORIGINAL], 'APPLY_MODEL'),
            ('sound', ['MAID_SOUND', 'SELECT_SOUND ' + PECO], 'APPLY_SOUND'),
            ('bound', ['MAID_SKIN', 'MODEL_PACK ' + MODEL_ID], 'APPLY_BOUND'),
            ('skin-esc', ['MAID_SKIN', 'MODEL_PACK ' + ORIGINAL], 'MAID_ESCAPE'),
            ('sound-esc', ['MAID_SOUND'], 'MAID_ESCAPE'), ('download-esc', ['MAID_DOWNLOAD'], 'MAID_ESCAPE'),
            ('details-esc', ['MAID_SKIN', 'DETAILS'], 'MAID_ESCAPE'),
            ('details-back', ['MAID_SKIN', 'DETAILS'], 'RETURN'),
            ('skin-back', ['MAID_SKIN'], 'BACK_TO_MAID'), ('download-back', ['MAID_DOWNLOAD'], 'BACK_TO_MAID'),
            ('main-skin', [], 'MAID_SKIN'), ('main-sound', [], 'MAID_SOUND'), ('main-download', [], 'MAID_DOWNLOAD')]:
        press(owner, 'MAID_OPEN', *entry, 'LOOK_KEEP')
        before = binding(owner)
        close(before)
        press(owner, 'MAID_OPEN')
        now = binding(owner)
        require(now[0] == MAIN and now[1] != before[1] and now[2] == before[2], str((before, now)))
        print('REOPEN', label, before, now, flush=True)
        press(owner, 'LOOK_OLD ' + old_action)
        result = check('old-' + label, MAIN, container=now[1], control=True)
        if label == 'details-back':
            require(screens([owner], 'look-return', 'gone', capture=True) == [result[0][0]], 'Missing return view')
        restore(label, result)

    for kind in ('bound', 'voice'):
        press(owner, 'MAID_OPEN')
        source = binding(owner)[1]
        press(owner, 'MAID_CLOSE', 'CLOSED', 'MAID_OPEN')
        current = binding(owner)[1]
        require(source != current, 'Menu did not change')
        press(owner, f'LOOK_REQUEST 1 {source} {kind}')
        restore(kind, check('wire-' + kind, MAIN, container=current, control=True))

    press(owner, 'MAID_OPEN', 'MAID_SOUND', 'SELECT_SOUND ' + PECO, 'APPLY_SOUND')
    check('valid-sound', PICKERS['voice'], (ORIGINAL + '/' + PECO, BASE), (SOUND,))
    press(owner, 'SELECT_SOUND ' + DEFAULT, 'APPLY_SOUND', 'MAID_ESCAPE', 'CLOSED')
    game.send('advancement revoke TlmTest only touhou_little_maid:' + SOUND)
    check('after-sound')
    press(owner, 'MAID_OPEN', 'MAID_SKIN', 'DETAILS', 'RETURN', 'MODEL_PACK ' + MODEL_ID, 'APPLY_BOUND')
    check('valid-bound', PICKERS['model'], (BOUND, BASE), BOTH)
    require(screens([owner], 'look-bound', 'gone', capture=True) == [PICKERS['model']], 'Missing bound view')
    press(owner, 'MODEL_PACK ' + ORIGINAL, 'BACK_TO_MAID')
    check('valid-back', MAIN, (BOUND, BASE), BOTH)
    press(owner, 'MAID_CLOSE', 'CLOSED', 'MAID_OPEN2', 'MAID_SKIN', 'APPLY_MODEL')
    check('valid-second', PICKERS['model'], FINAL, BOTH, second=True)
    press(owner, 'MAID_ESCAPE', 'CLOSED')
    check('save', expected=FINAL, earned=BOTH)


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server-only', action='store_true')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'switcher-')
    if not args.server_only:
        pack(work, artifact)
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'AppearanceProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/appearance-probe.jar')
    failures = []
    expected = INITIAL
    with TestClients() as clients:
        for name in ('look', 'look-restart'):
            with server(work, cp, name, port, clients=clients) as game:
                if name == 'look':
                    setup(game)
                else:
                    prepare_entity_chunk(game)
                require(profiles(game) == expected, 'Unexpected starting profiles')
                if not args.server_only:
                    with client_session(work, artifact, port, game, 'SWITCHER') as owner, \
                            client_session(work, artifact, port, game, 'SWITCHER_GUEST') as guest:
                        play(game, owner, guest, name == 'look-restart', failures)
                        expected = FINAL
                require(profiles(game) == expected, 'Lost selections')
                for second in (False, True):
                    view = server_view(game, second)
                    require(view['menu'] == '-1' and view['paused'] == 'false', str(view))
                print('LOOK END', name, expected, 'sessions', clients.sessions, flush=True)
        require(clients.sessions == (0 if args.server_only else 4), 'Unexpected sessions')
    print('LOOK differences:', failures, flush=True)
    require(not failures, 'Stale appearance action affected current menu, profile or progression')
    print('PASS: appearance reopen, identities, pause and persistence; sessions', clients.sessions)


if __name__ == '__main__':
    run()
