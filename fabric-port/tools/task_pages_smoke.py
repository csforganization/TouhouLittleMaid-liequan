"""Use the visible task list, not direct task requests. Check every button against Forge and both trackers."""
import json
from zipfile import ZipFile

from schedule_warning_smoke import CLOSED, binding
from shared_block_smoke import screens
from smoke import TestClients, client_session, prepare_entity_chunk, prepare_server, require, server, verify
from switcher_view_smoke import press
from task_catalog_smoke import reference
from task_selection_smoke import MAIN, client_state, prepare, snapshot


def page(player, action, rows, language, menu):
    player.send('TASK_PAGE ' + action)
    for entry in rows:
        item = player.expect(r'TLM_ROW (\S+) (\d+) (.+)$', 15)
        require(item[1] == entry['id'] and 0 < int(item[2]) <= 60 and item[3] == language[entry['name']], item[0])
    count = player.expect(r'TLM_ROWS (\d+) menu=(\d+)$', 15)
    require(count.groups() == (str(len(rows)), menu), count[0])
    player.expect('TLM_SWITCH input TASK_PAGE ' + action + '$', 15)
    print('PAGE', action, rows[0]['id'], rows[-1]['id'], len(rows), 'menu', menu, flush=True)


def observe(game, owner, guest, task):
    expected = task + '/honey'
    a, b = client_state(owner), client_state(guest)
    require(a[0] == b[0] and a[1] == 'true/true' and b[1] == 'false/false' and
            a[2] == b[2] == expected == snapshot(game), f'{expected}: {a} {b}')
    print('TRACKED', expected, a[0], flush=True)


def play(game, owner, guest, rows, language):
    observe(game, owner, guest, 'idle')
    press(owner, 'EMPTY_SLOT', 'MAID_OPEN', 'TASK_LIST')
    screen = binding(owner)
    require(screen[0] == MAIN and screen[2] == screen[3] and binding(guest) == CLOSED, screen)
    first, second = rows[:12], rows[12:]
    for action, expected in [('READ', first), ('PREV', first), ('NEXT', second), ('NEXT', second),
                             ('UP', first), ('DOWN', second), ('PREV', first)]:
        page(owner, action, expected, language, screen[1])
    for i, entries in enumerate((first[1:], second)):
        if i:
            page(owner, 'NEXT', second, language, screen[1])
        require(screens([owner], f'task-page-{i+1}', 'gone', capture=True) == [MAIN], 'Lost task list')
        for row in entries:
            task = row['id'].split(':')[1]
            press(owner, 'TASK_CLICK ' + task)
            observe(game, owner, guest, task)
        require(binding(owner) == screen and binding(guest) == CLOSED, 'Unexpected menu change')
    page(owner, 'UP', first, language, screen[1])
    press(owner, 'TASK_CLICK idle')
    observe(game, owner, guest, 'idle')
    page(owner, 'DOWN', second, language, screen[1])
    press(owner, 'TASK_CLICK board_games')
    observe(game, owner, guest, 'board_games')
    press(owner, 'MAID_CLOSE', 'CLOSED')


def run():
    artifact = verify()
    rows = reference(artifact)
    with ZipFile(artifact) as jar:
        language = json.loads(jar.read('assets/touhou_little_maid/lang/zh_cn.json'))
    work, port, cp = prepare_server(artifact, 'tasks-')
    with TestClients() as clients:
        for stage in ('pages', 'pages-restart'):
            with server(work, cp, stage, port, clients=clients) as game:
                # No AppearanceProbe here: this exercises default selection without the bow veto fixture.
                if stage == 'pages':
                    prepare(game)
                else:
                    prepare_entity_chunk(game)
                    require(snapshot(game) == 'board_games/honey', 'Lost selection on disk')
                with client_session(work, artifact, port, game, 'SWITCHER') as owner, \
                        client_session(work, artifact, port, game, 'SWITCHER_GUEST') as guest:
                    if stage == 'pages':
                        play(game, owner, guest, rows, language)
                    else:
                        observe(game, owner, guest, 'board_games')
                        require(binding(owner) == binding(guest) == CLOSED, 'Stale menu at login')
        require(len(clients.players) == 2 and clients.sessions == 4, 'Unexpected client restarts')
    print('PASS: 21 visible tasks, next/previous, wheel, page boundaries, two trackers and restart')


if __name__ == '__main__':
    run()
