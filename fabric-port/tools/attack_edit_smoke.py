"""Check retained attack editor controls against real menus, two trackers and actual target selection."""

import argparse
import json
import re
import shutil

from menu_smoke import OWNER, RETIRED, TARGETS, TASK
from schedule_warning_smoke import CLOSED, SECOND, SECOND_ID, binding, server_view
from shared_block_smoke import screens
from smoke import (MAID, TestClients, build_probe, client_session, entity_data, entity_data_for, prepare_entity_chunk,
                   prepare_server, require, server, verify)
from switcher_smoke import UID
from switcher_view_smoke import press
from task_selection_smoke import ATTACK, MAIN
from utility_smoke import step

INITIAL = 'neutral/friendly'
FINAL = 'hostile/friendly'
FRIENDLY = 'friendly/friendly'


def setup(game):
    game.command('forceload add 0 0', 'to be force loaded')
    prepare_entity_chunk(game)
    game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')
    game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
    for x, tag, uid, cow in [(8.5, 'tlm_test', UID, 'neutral'), (6.5, 'tlm_second', SECOND_ID, 'friendly')]:
        targets = json.dumps({'minecraft:cow': cow, RETIRED: 'hostile'})
        game.command(f'summon touhou_little_maid:maid {x} 80 8.5 {{Tags:["{tag}"],NoAI:1b,PersistenceRequired:1b,'
                     f'Owner:{OWNER},UUID:{uid},"fabric:attachments":' + '{"touhou_little_maid:attack_list":'
                     + '{attack_groups:' + targets + '}}}', 'Summoned new')
    for target in (MAID, SECOND):
        game.command(f'data modify entity {target} {TASK} set value "touhou_little_maid:attack"', 'Modified entity data')
    game.command(f'item replace entity {MAID} weapon.mainhand with iron_sword', 'Replaced a slot')


def snapshot(game):
    values = []
    for target, uid in [(MAID, UID), (SECOND, SECOND_ID)]:
        require(entity_data_for(game, target, 'UUID') == uid and entity_data_for(game, target, 'Owner') == OWNER,
                'Maid identity changed')
        require(entity_data_for(game, target, TASK) == '"touhou_little_maid:attack"', 'Task changed')
        groups = json.loads(entity_data_for(game, target, TARGETS))
        require(set(groups) == {'minecraft:cow', RETIRED} and groups[RETIRED] == 'hostile', 'Lost retired ID')
        values.append(groups['minecraft:cow'])
    return '/'.join(values)


def tracked(player):
    player.send('TARGET_VIEW')
    row = player.expect(r'TLM_TARGET_VIEW (\d+/\d+) (\w+/\w+) (\w+/\w+) (\S+)$', 15)
    player.expect('TLM_SWITCH input TARGET_VIEW$', 15)
    return tuple(value.lower() for value in row.groups())


def combat(game, owner, check):
    # Set up once, before the first hit. No entity reload, teleport or AI toggle between edits.
    game.command('difficulty normal', 'difficulty has been set to Normal')
    game.command('tick freeze', 'The game is frozen')
    game.command('fill 7 79 7 11 82 11 glass hollow', 'Successfully filled')
    game.command('summon cow 10 80 8.5 {Tags:["subject"],UUID:[I;0,0,0,1024],NoAI:1b,PersistenceRequired:1b}', 'Summoned new')
    cow = '@e[tag=subject,limit=1]'
    game.command(f'attribute {cow} minecraft:max_health base set 200', 'The base value for attribute')
    game.command(f'data merge entity {cow} {{Health:200f}}', 'Modified entity data')
    game.command(f'data merge entity {MAID} {{NoAI:0b}}', 'Modified entity data')

    def read(label):
        hp = float(entity_data_for(game, cow, 'Health').rstrip('f'))
        sword = entity_data(game, 'equipment.mainhand')
        require('id: "minecraft:iron_sword"' in sword, 'Wrong weapon')
        match = re.search(r'"minecraft:damage": (\d+)', sword)
        wear = int(match[1]) if match else 0
        target = server_view(game)['target']
        print('COMBAT', label, hp, wear, target, flush=True)
        return hp, wear, target

    for path in ('escape', 'tab'):
        before = read(path + '-start')
        step(game, 60)
        active = read(path + '-hit')
        require(active[0] < before[0] and active[1] > before[1]
                and active[2] == '00000000-0000-0000-0000-000000000400', 'No active cow attack')
        press(owner, 'MAID_OPEN', 'TASK_TAB', 'TARGET_EDIT next')
        editing = server_view(game)
        require(editing['target'] == active[2], 'Fixture lost target before leaving screen')
        if path == 'tab':
            press(owner, 'TARGET_EDIT main')
            require(binding(owner)[0] == MAIN, 'Did not switch to main page')
        press(owner, 'MAID_CLOSE', 'CLOSED')
        step(game, 60)
        end = read(path + '-friendly')
        require(end == (*active[:2], '-'), 'Did not release friendly cow: ' + path)
        require(int(server_view(game)['refresh']) - int(editing['refresh']) == int(path == 'escape'),
                'Wrong refresh count while leaving the editor: ' + path)
        # On the second pass this includes the preceding restore via Esc, not the move to the main tab.
        check(path + '-stopped', FRIENDLY, 'none', refresh=(1, 0))
        press(owner, 'MAID_OPEN', 'TASK_TAB', 'TARGET_EDIT previous', 'MAID_CLOSE', 'CLOSED')
        require(snapshot(game) == FINAL, 'Hostile not restored')
    game.command('tick unfreeze', 'The game is running normally')


def play(game, owner, guest, stage, errors):
    previous = [int(server_view(game, second)['refresh']) for second in (False, True)]

    def check(case, expected, screen=ATTACK, *, menu=None, refresh=(0, 0), second=False):
        active = binding(owner)
        require(binding(guest) == CLOSED, 'Guest opened menu')
        a, b = map(tracked, (owner, guest))
        views = [server_view(game, other) for other in (False, True)]
        ids = '/'.join(v['id'] for v in views)
        require(a[:2] == (ids, 'true/true') and b[:2] == (ids, 'false/false'), f'Wrong watchers {a} {b}')
        for v in views:
            opened = active[2] == v['id']
            require((v['open'], v['paused'], v['menu']) ==
                    (str(int(opened)), str(opened).lower(), active[1] if opened else '-1'), f'{active} {v}')
        current = [int(view['refresh']) for view in views]
        delta = tuple(now - old for now, old in zip(current, previous))
        previous[:] = current
        actual = snapshot(game)
        want = views[second]
        page = CLOSED if screen == 'none' else (screen, menu or want['menu'], want['id'], want['id'])
        shown = expected.split('/')[second] if screen == ATTACK else '-'
        print('EDITOR', case, 'server', actual, 'owner', a[2:], 'guest', b[2:], 'menu', active,
              'refresh', delta, 'expected', expected, page, refresh, flush=True)
        require(actual == a[2] == b[2] and b[3] == '-', 'Trackers diverged')
        if actual != expected or a[3] != shown or active != page or delta != refresh:
            errors.append(case)
        return active[1]

    if stage == 'targets-restart':
        check('restart', FINAL, 'none')
        press(owner, 'MAID_OPEN2', 'TASK_TAB')
        check('second', FINAL, second=True)
        press(owner, 'MAID_CLOSE', 'CLOSED')
        check('close-second', FINAL, 'none', refresh=(0, 1))
        combat(game, owner, check)
        return

    check('start', INITIAL, 'none')
    press(owner, 'MAID_OPEN')
    main = check('inventory', INITIAL, MAIN)
    press(owner, 'TARGET_REQUEST 1 refresh ' + main, 'TARGET_REQUEST 1 clear ' + main)
    check('wrong-page', INITIAL, MAIN, menu=main)
    press(owner, 'TASK_TAB')
    old = check('first', INITIAL)
    press(guest, 'TARGET_REQUEST 1 clear ' + old, 'TARGET_REQUEST 1 refresh ' + old, 'TARGET_REQUEST 1 main ' + old)
    check('guest', INITIAL, menu=old)
    press(owner, 'TARGET_REQUEST 2 clear ' + old, 'TARGET_REQUEST 2 refresh ' + old, 'TARGET_REQUEST 2 main ' + old)
    check('wrong-maid', INITIAL, menu=old)
    press(owner, 'CFG_REMEMBER', 'MAID_CLOSE', 'CLOSED')
    check('close-first', INITIAL, 'none', refresh=(1, 0))
    press(owner, 'TARGET_REQUEST 1 refresh ' + old, 'TARGET_REQUEST 1 clear ' + old)
    check('closed', INITIAL, 'none')
    press(owner, 'MAID_OPEN', 'TASK_TAB', 'TARGET_EDIT next')
    current = check('edit', FINAL)
    require(old != current, 'Missing reopen')
    press(owner, 'TARGET_REQUEST 1 refresh ' + old)
    check('old-refresh', FINAL, menu=current)
    press(owner, 'TARGET_OLD previous')
    check('old-edit', FINAL, menu=current)
    require(screens([owner], 'attack-edit', 'gone', capture=True) == [ATTACK], 'No editor')
    press(owner, 'TARGET_EDIT next')
    check('newer', FRIENDLY, menu=current)
    press(owner, 'CFG_REMEMBER', 'TARGET_EDIT main')
    check('main', FRIENDLY, MAIN)
    press(owner, 'TASK_TAB', 'TARGET_EDIT previous')
    latest = check('back', FINAL)
    press(owner, 'TARGET_OLD main')
    check('old-tab', FINAL, menu=latest)
    press(owner, 'CFG_REMEMBER', 'TARGET_EDIT main')
    require(binding(owner)[0] == MAIN, 'Expected backpack before reopening')
    press(owner, 'TASK_TAB')
    last = check('reopen-before-escape', FINAL)
    press(owner, 'TARGET_OLD close')
    check('old-escape', FINAL, menu=last)
    press(owner, 'MAID_CLOSE', 'CLOSED')
    check('close-final', FINAL, 'none', refresh=(1, 0))


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server-only', action='store_true')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'switcher-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'AppearanceProbe', server_side=True,
                extra_mixins=['BrainRefreshProbeMixin'])
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/appearance-probe.jar')
    errors = []
    expected = INITIAL
    with TestClients() as clients:
        for stage in ('targets', 'targets-restart'):
            with server(work, cp, stage, port, clients=clients) as game:
                if stage == 'targets':
                    setup(game)
                else:
                    prepare_entity_chunk(game)
                require(snapshot(game) == expected, 'Unexpected starting list')
                if not args.server_only:
                    with client_session(work, artifact, port, game, 'SWITCHER') as owner, \
                            client_session(work, artifact, port, game, 'SWITCHER_GUEST') as guest:
                        require(entity_data_for(game, 'TlmTest', 'UUID') == OWNER, 'Wrong owner')
                        press(owner, 'EMPTY_SLOT')
                        play(game, owner, guest, stage, errors)
                        expected = FINAL
                require(snapshot(game) == expected, 'Wrong saved list')
                for second in (False, True):
                    view = server_view(game, second)
                    require(view['menu'] == '-1' and view['paused'] == 'false', str(view))
                print('TARGET END', stage, expected, 'sessions', clients.sessions, flush=True)
        require(clients.sessions == (0 if args.server_only else 4), 'Wrong session count')
    require(not errors, f'Target editor mismatch: {errors}')
    print('PASS: targets, identities and restart; sessions', clients.sessions)


if __name__ == '__main__':
    run()
