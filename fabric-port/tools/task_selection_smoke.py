"""Compare real task clicks and stale requests on two owned maids with a second tracking client."""

import argparse
import shutil

from appearance_smoke import change, hold, spawn
from menu_config_smoke import MAIN
from menu_smoke import OWNER, TASK
from schedule_warning_smoke import CLOSED, SECOND, SECOND_ID, binding, server_view
from shared_block_smoke import screens
from smoke import (MAID, TestClients, build_probe, client_session, entity_data_for, prepare_entity_chunk,
                   prepare_server, require, server, verify)
from switcher_smoke import UID, matches
from switcher_view_smoke import press

ADV = 'touhou_little_maid:maid_base/switch_task'
DEFAULT = 'DefaultMaidTaskConfigGui'
ATTACK = 'AttackTaskConfigGui'


def prepare(game):
    game.command('forceload add 0 0', 'to be force loaded')
    prepare_entity_chunk(game)
    game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
    spawn(game, OWNER)
    game.command(f'tag {MAID} add tlm_cancel_bow', 'Added tag')
    game.command('summon touhou_little_maid:maid 6.5 80 8.5 {Tags:["tlm_second"],NoAI:1b,PersistenceRequired:1b,'
                 f'Owner:{OWNER},UUID:{SECOND_ID}' + '}', 'Summoned new')
    game.command(f'data modify entity {SECOND} {TASK} set value "touhou_little_maid:honey"', 'Modified entity data')


def snapshot(game):
    tasks = []
    for target, uid in ((MAID, UID), (SECOND, SECOND_ID)):
        require(entity_data_for(game, target, 'UUID') == uid and entity_data_for(game, target, 'Owner') == OWNER,
                'Maid replaced or owner changed')
        value = entity_data_for(game, target, TASK)
        require(value.startswith('"touhou_little_maid:') and value.endswith('"'), value)
        tasks.append(value.split(':')[1][:-1])
    return '/'.join(tasks)


def client_state(player):
    player.send('TASK_STATE')
    row = player.expect(r'TLM_TASK_VIEW (\d+/\d+) (\w+/\w+) (\w+/\w+)$', 15)
    player.expect('TLM_SWITCH input TASK_STATE$', 15)
    return row.groups()


def play(game, owner, guest, stage):
    def check(case, expected, earned, screen=MAIN, target=0, same=None):
        active = binding(owner)
        require(binding(guest) == CLOSED, 'Guest menu changed')
        a, b = map(client_state, (owner, guest))
        views = [server_view(game, second) for second in (False, True)]
        ids = '/'.join(v['id'] for v in views)
        require(a[:2] == (ids, 'true/true') and b[:2] == (ids, 'false/false'), f'Wrong trackers {a} {b}')
        for v in views:
            opened = active[2] == v['id']
            require((v['open'], v['paused'], v['menu']) ==
                    (str(int(opened)), str(opened).lower(), active[1] if opened else '-1'), f'{active} {v}')
        actual = snapshot(game)
        progress = [matches(game, f'entity @a[name={p},advancements={{{ADV}=true}}]') for p in ('TlmTest', 'TlmGuest')]
        want = views[target]
        page = CLOSED if screen == 'none' else (screen, want['menu'], want['id'], want['id'])
        print('SELECTION', case, 'server', actual, 'owner', a[2], 'guest', b[2], 'progress', progress,
              'binding', active, 'expected', expected, earned, page, flush=True)
        require(actual == a[2] == b[2] == expected and progress == [earned, False] and active == page
                and (same is None or same == active[1]), 'Task selection mismatch: ' + case)
        return active[1]

    if stage == 'selection-restart':
        check('restart', 'attack/honey', True, 'none')
        press(owner, 'MAID_OPEN2', 'TASK_TAB')
        check('second-menu', 'attack/honey', True, DEFAULT, 1)
        press(owner, 'MAID_CLOSE', 'CLOSED', 'MAID_OPEN', 'TASK_TAB')
        check('restored-menu', 'attack/honey', True, ATTACK)
        press(owner, 'MAID_CLOSE', 'CLOSED')
        return

    press(owner, 'MAID_OPEN', 'TASK_LIST')
    initial = check('start', 'idle/honey', False)
    press(guest, 'TASK_REQUEST 1 attack')
    check('guest', 'idle/honey', False, same=initial)
    hold(owner)
    change(game, 'closed', None)
    press(owner, 'TASK_CLICK attack', 'CLOSED')
    check('closed', 'idle/honey', False, 'none')
    press(owner, 'MAID_OPEN', 'TASK_LIST')
    press(owner, 'CFG_REMEMBER', 'MAID_CLOSE', 'CLOSED', 'MAID_OPEN', 'TASK_LIST')
    current = binding(owner)
    press(owner, 'TASK_PREVIOUS attack')
    check('old-page', 'idle/honey', False, same=current[1])
    hold(owner)
    change(game, 'spectator', None)
    press(owner, 'TASK_CLICK attack', 'CLOSED')
    check('spectator', 'idle/honey', False, 'none')
    game.command('gamemode survival TlmTest', 'game mode to Survival')
    press(owner, 'MAID_OPEN', 'TASK_LIST')
    current = binding(owner)
    press(owner, 'TASK_CLICK idle')
    check('idle', 'idle/honey', False, same=current[1])
    press(owner, 'TASK_CLICK ranged_attack')
    game.expect(r'TLM_TASK_EVENT id=' + current[2] + ' task=touhou_little_maid:ranged_attack denied=true')
    check('server-veto', 'idle/honey', False, same=current[1])
    require(screens([owner], 'task-veto', 'gone', capture=True) == [MAIN], 'Missing veto view')
    press(owner, 'TASK_CLICK attack')
    check('accepted', 'attack/honey', True, same=current[1])
    press(owner, 'TASK_REQUEST 1 missing_task')
    check('unknown', 'attack/honey', True, same=current[1])
    press(owner, 'TASK_TAB')
    config = check('attack-tab', 'attack/honey', True, ATTACK)
    press(owner, 'TASK_REQUEST 2 attack')
    check('wrong-maid', 'attack/honey', True, ATTACK, same=config)
    press(owner, 'TASK_CLICK ranged_attack')
    game.expect(r'TLM_TASK_EVENT id=' + current[2] + ' task=touhou_little_maid:ranged_attack denied=true')
    check('config-veto', 'attack/honey', True, ATTACK, same=config)
    press(owner, 'TASK_CLICK idle')
    default = check('idle-reopen', 'idle/honey', True, DEFAULT)
    press(owner, 'TASK_CLICK attack')
    reopened = check('attack-reopen', 'attack/honey', True, ATTACK)
    require(len({config, default, reopened}) == 3, 'Missing task menu reopen')
    require(screens([owner], 'task-attack', 'gone', capture=True) == [ATTACK], 'Missing attack view')
    hold(owner)
    change(game, 'closed', None)
    press(owner, 'TASK_CLICK idle', 'CLOSED')
    check('closed-final', 'attack/honey', True, 'none')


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
    expected = 'idle/honey'
    with TestClients() as clients:
        for stage in ('selection', 'selection-restart'):
            with server(work, cp, stage, port, clients=clients) as game:
                if stage == 'selection':
                    prepare(game)
                else:
                    prepare_entity_chunk(game)
                require(snapshot(game) == expected, 'Unexpected starting tasks')
                if not args.server_only:
                    with client_session(work, artifact, port, game, 'SWITCHER') as owner, \
                            client_session(work, artifact, port, game, 'SWITCHER_GUEST') as guest:
                        require(entity_data_for(game, 'TlmTest', 'UUID') == OWNER, 'Wrong owner')
                        press(owner, 'EMPTY_SLOT')
                        play(game, owner, guest, stage)
                        expected = 'attack/honey'
                require(snapshot(game) == expected, 'Unexpected final tasks')
                for second in (False, True):
                    view = server_view(game, second)
                    require(view['menu'] == '-1' and view['paused'] == 'false', str(view))
                print('TASK END', stage, expected, 'sessions', clients.sessions, flush=True)
        require(clients.sessions == (0 if args.server_only else 4), 'Wrong session count')
    print('PASS: selection, identity and restart; sessions', clients.sessions)


if __name__ == '__main__':
    run()
