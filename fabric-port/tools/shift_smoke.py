"""Exercise the schedule button, simultaneous owner/observer sync and a timed work result."""

from menu_smoke import CONFIG, OWNER, actions
from smoke import TestClients, client_session, entity_data, entity_data_for, prepare_server, require, server, verify
from task_load import TASK, spawn
from task_smoke import count, equip, match, stock, tick


def paired(game, owner, guest, uid, shift):
    for client in (owner, guest):
        actions(client, 'SHIFT SEE ' + shift)
    state = entity_data(game, TASK)
    require(f'schedule: "{shift.lower()}"' in state and 'task_id: "touhou_little_maid:milk"' in state, state)
    require(entity_data(game, 'UUID') == uid and entity_data(game, 'Owner') == OWNER and entity_data(game, CONFIG) == '510L',
            'Unexpected identity or config change')
    print('SYNC:', shift, uid)


def result(game, full):
    tick(game, 400)
    contents = ' '.join(stock(game))
    require(count(contents, 'milk_bucket') == int(full) and count(contents, 'bucket') == int(not full)
            and not match(game, 'entity @e[type=item]'), contents)
    print('PASS: exactly one', 'milk bucket' if full else 'empty bucket')


def view(owner, time, label=None):
    actions(owner, 'SHIFT HOVER ' + str(time % 24000))
    if label:
        actions(owner, 'SHOT SHIFT_' + label)


def set_time(game, owner, time):
    game.command(f'time set {time}', 'Set minecraft:overworld to .* tick')
    view(owner, time)


def check_times(lines):
    expected = [
        ('DAY work', '白班', '12:00', '06:00-18:00 工作'),
        ('DAY work', '白班', '17:59', '06:00-18:00 工作'),
        ('DAY idle', '白班', '18:00', '18:00-22:00 休息'),
        ('DAY rest', '白班', '22:00', '22:00-06:00 睡觉'),
        ('DAY rest', '白班', '05:59', '22:00-06:00 睡觉'),
        ('DAY work', '白班', '06:00', '06:00-18:00 工作'),
        ('NIGHT rest', '夜班', '12:00', '06:00-14:00 睡觉'),
        ('NIGHT idle', '夜班', '14:00', '14:00-18:00 休息'),
        ('NIGHT work', '夜班', '18:00', '18:00-06:00 工作'),
        ('NIGHT work', '夜班', '00:00', '18:00-06:00 工作'),
        ('ALL work', '全天', '00:00', '00:00-24:00 工作'),
        ('DAY rest', '白班', '00:00', '22:00-06:00 睡觉'),
        ('NIGHT work', '夜班', '00:00', '18:00-06:00 工作'),
    ]
    for line, (state, label, time, active) in zip(lines, expected, strict=True):
        require(f'TLM_SHIFT {state} ' in line and f'§n{label}§7 {time},' in line and line.count('§a█') == 1
                and f'§a█ {active},' in line, f'Expected {state} {time}: {line}')
    print('PASS: three client tracks, 13 highlighted schedule rows and clock values')


def run():
    jar = verify()
    work, port, cp = prepare_server(jar, 'shift-')
    with TestClients() as clients:
        for stage in ('initial', 'restored'):
            with server(work, cp, stage, port, clients=clients) as game:
                if stage == 'initial':
                    game.command('forceload add 0 0', 'to be force loaded')
                    tick(game, 100)
                    game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
                    game.command('time pause', 'Paused clock minecraft:overworld')
                    game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')
                    uid = spawn(game, 4, 'tlm_test', 'milk', 'day', bucket=False)
                    game.command('fill 7 81 8 8 81 8 air', 'Successfully filled')
                else:
                    result(game, False)
                with client_session(work, jar, port, game, 'MENU_OWNER') as owner:
                    game.command('tp TlmTest 7.5 80 9.5 180 15', 'Teleported')
                    require(entity_data_for(game, 'TlmTest', 'UUID') == OWNER, 'Unexpected owner')
                    with client_session(work, jar, port, game, 'MENU_GUEST') as guest:
                        game.command('tp TlmGuest 9.5 80 9.5 135 15', 'Teleported')
                        require(entity_data_for(game, 'TlmGuest', 'UUID') != OWNER, 'Not a guest')
                        paired(game, owner, guest, uid, 'DAY' if stage == 'initial' else 'NIGHT')
                        for client in (owner, guest):
                            actions(client, 'SHIFT TRACKS')
                        # Leave the first-join smart slab intact and interact with a free hand.
                        actions(owner, 'SELECT 1', 'OPEN', 'SCREEN MAIN 48')
                        if stage == 'initial':
                            view(owner, 6000, 'DAY')
                            for time in (11999, 12000, 16000, 23999, 24000):
                                set_time(game, owner, time)
                            game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')
                            actions(owner, 'SHIFT CLICK')
                            paired(game, owner, guest, uid, 'NIGHT')
                            actions(guest, 'SHIFT VISIT', 'DENIED')
                            paired(game, owner, guest, uid, 'NIGHT')
                            view(owner, 6000, 'OFF')
                            for time in (8000, 12000):
                                set_time(game, owner, time)
                            game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')
                            tick(game, 80)
                        else:
                            game.command('time set midnight', 'Set minecraft:overworld to time marker minecraft:midnight')
                            tick(game, 80)
                            view(owner, 18000, 'ON')
                        actions(owner, 'ESC', 'CLOSED')
                        if stage == 'initial':
                            equip(game, 'bucket')
                        result(game, stage == 'restored')
                        paired(game, owner, guest, uid, 'NIGHT')
                        if stage == 'restored':
                            # Prove the restored shift works before any new schedule packet can refresh it.
                            actions(owner, 'OPEN', 'SCREEN MAIN 48')
                            for shift in ('ALL', 'DAY', 'NIGHT'):
                                actions(owner, 'SHIFT CLICK')
                                paired(game, owner, guest, uid, shift)
                                view(owner, 18000)
                            actions(owner, 'ESC', 'CLOSED')
    require(clients.sessions == 4 and len(clients.players) == 2, 'Expected two shared clients')
    lines = [line for line in (work / 'tlmtest.log').read_text().splitlines() if 'TLM_SHIFT ' in line]
    print(*lines, sep='\n')
    check_times(lines)
    print('PASS: owner click, guest refused, two synchronized clients before and after restart, milk at midnight only')


if __name__ == '__main__':
    run()
