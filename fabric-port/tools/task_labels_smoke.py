"""Measure the live font and capture the selected task and list in one session across resource reloads."""
import json
from zipfile import ZipFile

from schedule_warning_smoke import binding
from shared_block_smoke import screens
from smoke import TestClients, client_session, prepare_server, require, server, verify
from switcher_view_smoke import press
from task_catalog_smoke import reference
from task_selection_smoke import MAIN, client_state, prepare, snapshot


def rows(player, action, entries, labels, menu):
    player.send('TASK_PAGE ' + action)
    widths = {}
    for entry in entries:
        row = player.expect(r'TLM_ROW (\S+) (\d+) (.+)$', 15)
        require(row[1] == entry['id'] and row[3] == labels[entry['name']] and int(row[2]) > 0, row[0])
        widths[row[1].split(':')[1]] = int(row[2]), row[3]
    player.expect(f'TLM_ROWS {len(entries)} menu={menu}$', 15)
    player.expect('TLM_SWITCH input TASK_PAGE ' + action + '$', 15)
    return widths


def capture(player, label):
    require(screens([player], label, 'gone', capture=True) == [MAIN], label)


def check(game, player, spec, languages):
    require(client_state(player)[2] == 'idle/honey', 'Initial selection')
    press(player, 'EMPTY_SLOT', 'MAID_OPEN', 'TASK_LIST')
    screen = binding(player)
    require(screen[0] == MAIN and screen[2] == screen[3], screen)
    for key, labels in languages.items():
        player.send('TASK_LANGUAGE ' + key)
        player.expect('TLM_SWITCH input TASK_LANGUAGE ' + key + '$', 90)
        press(player, 'TASK_LIST')
        for action, entries in [('UP', spec[:12]), ('NEXT', spec[12:])]:
            widths = rows(player, action, entries, labels, screen[1])
            print('LANG', key, action, widths, flush=True)
            for task, (width, text) in widths.items():
                if width <= 42 and task not in ('idle', 'extinguishing'):
                    continue
                press(player, 'TASK_CLICK ' + task)
                player.send('TASK_LABEL ' + task)
                row = player.expect(r'TLM_LABEL (\w+) (\w+) (\d+) (\d+ \d+ \d+ \d+) (.+)$', 15)
                player.expect('TLM_SWITCH input TASK_LABEL ' + task + '$', 15)
                require((row[1], row[2], int(row[3]), row[5]) == (key, task, width, text), row[0])
                require(snapshot(game) == task + '/honey', 'Selection changed')
                capture(player, key + '-' + task)
        require(binding(player) == screen, 'Bound menu changed across reload')
    press(player, 'TASK_CLICK board_games', 'TASK_LOCK_VIEW')
    capture(player, 'en_us-disabled')
    require(client_state(player)[2] == snapshot(game) == 'board_games/honey', 'Unexpected selection')
    press(player, 'MAID_CLOSE', 'CLOSED')


def run():
    artifact = verify()
    spec = reference(artifact)
    with ZipFile(artifact) as jar:
        languages = {key: json.loads(jar.read(f'assets/touhou_little_maid/lang/{key}.json'))
                     for key in ('zh_cn', 'zh_tw', 'ja_jp', 'en_us')}
    work, port, cp = prepare_server(artifact, 'tasks-')
    with TestClients() as clients, server(work, cp, 'labels', port, clients=clients) as game:
        prepare(game)
        with client_session(work, artifact, port, game, 'SWITCHER') as player:
            check(game, player, spec, languages)
        require(len(clients.players) == clients.sessions == 1, 'Expected one client session')
    print('PASS: four locales, 84 labels, long and short selections, one bound menu and one client')


if __name__ == '__main__':
    run()
