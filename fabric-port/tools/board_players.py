"""Play each game through on both real clients and check terminal states and XP on the server."""
from board_smoke import BOARD, MOD, OPEN, RESET, WIN, action, apply, click, hand, move_close, pair, play, synced
from board_turns import spawn
from smoke import EXPERIENCE, TestClients, entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import match, tick

USERS = ('TlmTest', 'TlmGuest')
FOOLS_MATE = [((5, 6), (5, 5)), ((4, 1), (4, 3)), ((6, 6), (6, 4)), ((3, 0), (7, 4))]
DOUBLE_CANNON = [((7, 7), (4, 7)), ((0, 3), (0, 4)), ((4, 7), (4, 3)), ((2, 3), (2, 4)),
                 ((1, 7), (1, 5)), ((6, 3), (6, 4)), ((1, 5), (4, 5))]
FIVE = [(5, 7), (5, 5), (6, 7), (6, 6), (7, 7), (7, 5), (8, 7), (8, 6), (9, 7)]


def xp(game):
    return tuple(int(entity_data_for(game, name, 'XpTotal')) for name in USERS)


def join(client, kind):
    action(client, f'SEAT {BOARD[kind]}.5 80.125 8.5')


def together(users, kind):
    for client in users:
        join(client, kind)


def move(client, kind, cells):
    if kind == 'gomoku':
        x, y = cells
        click(client, kind, ((x - 7) * .1316, (y - 7) * .1316))
    else:
        play(client, kind, cells)


def finish(game, users, kind, moves, reward):
    owner, guest = users
    move_close(game, kind)
    hand(game, owner, MOD + kind)
    click(owner, kind, place=True)
    initial = synced(game, users, kind, True, 0)
    require(initial['data'] == OPEN[kind], 'Wrong opening ' + kind)
    hand(game, owner)
    before = xp(game)
    join(owner, kind)
    move(owner, kind, moves[0])
    require(synced(game, users, kind) == initial, 'Played while waiting')
    join(guest, kind)
    move(guest, kind, moves[0])
    require(synced(game, users, kind) == initial, 'Played out of turn')
    if kind == 'cchess':
        move(owner, kind, moves[0])
        synced(game, users, kind, False, 1)
        click(guest, kind, RESET[kind])
        action(guest, 'RESIGN')
        require(synced(game, users, kind, True, 0) == initial and before == xp(game), 'Resign paid out or stale state')
        together(users, kind)
        game.command('tp TlmGuest 16.5 80 8.5', 'Teleported')
        tick(game, 14)
        move_close(game, kind)
        move(owner, kind, moves[0])
        require(synced(game, users, kind) == initial, 'Distant seat kept alive')
        apply(game, owner, kind, WIN[kind][0])
        hand(game, owner)
        together(users, kind)
        play(owner, kind, WIN[kind][1])
        require(synced(game, users, kind)['ended'] and before == xp(game), 'Puzzle paid out')
        click(owner, kind, RESET[kind])
        require(synced(game, users, kind, True, 0) == initial, 'Reset failed')
        together(users, kind)
    for index, cells in enumerate(moves):
        move(users[index % 2], kind, cells)
        final = index == len(moves) - 1
        first = bool(index % 2) if not final or kind != 'gomoku' else True
        view = synced(game, users, kind, first, index + 1 if kind == 'gomoku' else index // 2 + 1)
        require(view['ended'] == final, f'{kind} ended on wrong move {index}: {view}')
    winner = (len(moves) - 1) % 2
    target = tuple(old + (reward if i == winner else 0) for i, old in enumerate(before))
    require(match(game, f'block {BOARD[kind]} 80 8 {MOD}{kind}' + '{MatchWinner:"' + USERS[winner] + '"}'),
            'Winner missing')
    for client in users:
        click(client, kind)
    require(xp(game) == target and synced(game, users, kind) == view, f'Wrong payout {xp(game)} != {target}')
    print('PASS:', kind, 'normal start, turn checks, winner', USERS[winner], xp(game), 'no repeat', flush=True)


def maid_wins(game, users):
    kind = 'wchess'
    owner = users[0]
    move_close(game, kind)
    click(owner, kind, RESET[kind])
    require(synced(game, users, kind, True, 0)['data'] == OPEN[kind], 'Maid game opening')
    maid = spawn(game, kind)
    before = int(entity_data_for(game, maid, EXPERIENCE)) if match(game, f'data entity {maid} {EXPERIENCE}') else 0
    old = xp(game)
    action(owner, 'HOLD')
    for i in range(2):
        play(owner, kind, FOOLS_MATE[i * 2])
        action(owner, f'RECEIVED {i+1}')
        (x, y), (u, v) = FOOLS_MATE[i * 2 + 1]
        code = x + 4 + 16 * y + ((u + 4 + 16 * v) << 7)
        action(owner, f'REPLY {i} {code}')
        state = synced(game, users, kind, True, i+1)
        require(state['ended'] == bool(i), 'Unexpected AI outcome')
    action(owner, f'REPLY 1 {code}')
    tick(game, 3)
    require(int(entity_data_for(game, maid, EXPERIENCE)) == before + 5 and xp(game) == old, 'Wrong AI payout')
    print('PASS: maid won five experience, old reply ignored')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'boards-live-')
    with TestClients() as clients, server(work, cp, 'players', port, clients=clients) as game:
        game.command('forceload add 8 8', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill -2 79 -2 18 79 18 stone', 'Successfully filled')
        with pair(work, artifact, port, game) as users:
            hand(game, users[1])
            finish(game, users, 'gomoku', FIVE, 3)
            finish(game, users, 'wchess', FOOLS_MATE, 5)
            finish(game, users, 'cchess', DOUBLE_CANNON, 5)
            maid_wins(game, users)


if __name__ == '__main__':
    run()
