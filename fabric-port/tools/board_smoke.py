"""Normal board task, puzzle placement, previews, delayed replies and restart on a loopback server."""

import base64
from collections import Counter
import json
import re
import struct
import uuid
import zlib
from contextlib import contextmanager

from board_loot import puzzles_in
from menu_smoke import OWNER
from smoke import MAID, TestClients, client_session, entity_data_for, prepare_server, require, server, verify
from task_smoke import TASK, exercise, match, tick

MOD = 'touhou_little_maid:'
BOARD = {'gomoku': 8, 'cchess': 4, 'wchess': 12}
RESET = {'gomoku': (1.2, -0.7), 'cchess': (1.3, 0.7), 'wchess': (1.25, 0)}
OPEN = {'gomoku': '0' * 225, 'cchess': 'rnbakabnr/9/1c5c1/p1p1p1p1p/9/9/P1P1P1P1P/1C5C1/9/RNBAKABNR w',
        'wchess': 'rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq -'}


def stones(black, white):
    planes = bytearray(450)
    for offset, side in [(0, black), (225, white)]:
        for x, y in side:
            planes[offset + 15 * x + y] = 1
    packed = base64.urlsafe_b64encode(zlib.compress(planes)).decode().rstrip('=')
    x, y = (white if len(black) == len(white) else black)[-1]
    return f'{packed}, {len(black) + len(white)}, {x}_{y}'


MAID_FIRST = {'gomoku': stones([(7, 7)], []), 'cchess': OPEN['cchess'][:-1] + 'b',
              'wchess': OPEN['wchess'].replace(' w ', ' b ')}
WIN = {'gomoku': (stones([(x, 7) for x in range(3, 7)], [(2, y) for y in (2, 4, 6, 8)]), [(7, 7)]),
       'cchess': ('4k4/3P1P3/2R6/9/9/9/9/9/9/5K3 w', [(2, 2), (4, 2)]),
       'wchess': ('k7/8/2K5/1Q6/8/8/8/8 w - -', [(1, 3), (1, 1)])}
BLACK_QUEEN = '8/8/8/8/1q6/2k5/8/K7 b - -'
WIN_PROGRESS = 'entity @a[name=TlmTest,advancements={touhou_little_maid:favorability/win_wchess=true}]'
INVALID = {'gomoku': [stones([(x, 7) for x in range(3, 8)], [(2, y) for y in range(2, 12, 2)])],
           'cchess': ['4k4/3A5/9/9/9/9/9/9/9/5K3 w', '4k4/9/2B6/9/9/9/9/9/9/5K3 w']}


def action(client, command):
    client.send(command)
    client.expect('TLM_BOARD done ' + re.escape(command) + '$', 20)


def look(client, kind, turn=None, count=None):
    command = f'VIEW {BOARD[kind]}' + ('' if turn is None else f' {str(turn).lower()} {count}')
    value = client.command(command, r'TLM_VIEW (\{.*\})$')[1]
    client.expect('TLM_BOARD done ' + re.escape(command) + '$')
    return json.loads(value)


def synced(game, users, kind, turn=None, count=None):
    value = look(users[0], kind, turn, count)
    require(value == look(users[1], kind), f'Guest and owner disagree on {kind}: {value}')
    data = value['data']
    if kind == 'gomoku':
        data = '[B;' + ','.join(n + 'b' for n in data) + ']'
        flags = 'PlayerTurn:' + ('1b' if value['player'] else '0b')
    else:
        data = json.dumps(data)
        flags = 'SelectChessPoint:' + str(value['selection'])
    tag = f'{{ChessCounter:{value["moves"]},ChessData:{data},{flags}}}'
    require(match(game, f'block {BOARD[kind]} 80 8 {MOD}{kind}[part=center,facing=south]{tag}'),
            f'Server or orientation differs for {kind}: {value}')
    return value


def hand(game, client, item='minecraft:air', row=None):
    name = 'TlmTest' if client.cwd.name == 'tlmtest' else 'TlmGuest'
    component, data = '', '-'
    if row is not None:
        if isinstance(row, str):
            row = {'data': row, 'display': {}}
        state = {key: row[key] for key in ('data', 'display')}
        component = f'[{MOD}board_state=' + json.dumps(state, ensure_ascii=False) + ']'
        data = state['data'].replace(' ', '_')
    result = game.command(f'item replace entity {name} weapon.mainhand with {item}{component}',
                          'Replaced a slot|No targets accepted item|Incorrect argument|Invalid item|Malformed')
    require(result[0] == 'Replaced a slot', f'Cannot equip {item} {row}')
    action(client, f'HAND {item} {data}')


def click(client, kind, offset=(0, 0), *, place=False):
    x, z = offset
    action(client, f'CLICK {BOARD[kind] + 0.5 + x:.4f} {80 if place else 80.125} {8.5 + z:.4f}')


def play(client, kind, cells):
    for x, y in cells:
        if kind == 'gomoku':
            require((x, y) == (7, 7), 'Fixture uses the center stone')
            click(client, kind)
        elif kind == 'cchess':
            click(client, kind, (-1.365 + x * 0.304, -1.370 + y * 0.304))
        else:
            click(client, kind, (-0.875 + x * 0.25, -0.875 + y * 0.25))


def move_close(game, kind):
    x = BOARD[kind]
    game.command(f'tp TlmTest {x}.5 80 10.5 180 20', 'Teleported')
    game.command(f'tp TlmGuest {x+2}.5 80 8.5 90 20', 'Teleported')


def apply(game, client, kind, row, item=None):
    item = MOD + (item or kind) + '_board_state'
    hand(game, client, item, row)
    player = 'TlmTest' if client.cwd.name == 'tlmtest' else 'TlmGuest'
    before = entity_data_for(game, player, 'Inventory[{Slot:0b}]')
    click(client, kind, (0.65, 0))
    tick(game, 4)
    require(entity_data_for(game, player, 'Inventory[{Slot:0b}]') == before, 'Puzzle consumed or changed')


def layout(kind, row):
    data = row['data']
    if kind == 'gomoku':
        encoded, count, last = data.split(', ')
        planes = zlib.decompress(base64.urlsafe_b64decode(encoded + '==='))
        cells = ''.join(str(planes[i] + 2 * planes[i + 225]) for i in range(225))
        x, y = map(int, last.split('_'))
        return dict(data=cells, moves=int(count), player=True, selection=15 * x + y, ended=False)
    return dict(data=' '.join(data.split()[:2 if kind == 'cchess' else 4]), moves=0, player=True, selection=0, ended=False)


def previews(game, client, puzzles):
    action(client, 'INVENTORY')
    for kind, row, shot in [('gomoku', None, 'empty'), ('gomoku', 'invalid', 'invalid'),
                            *((key, puzzles[key][0], key) for key in BOARD)]:
        hand(game, client, MOD + kind + '_board_state', row)
        for shift in (False, True) if shot == 'gomoku' else (True,):
            action(client, 'SHIFT ' + str(shift).lower())
            name = shot if shift else 'hint'
            action(client, f'TIP {str(shift).lower()} {str(shift and shot in BOARD).lower()} {name}')
            require((client.cwd / 'screenshots' / (name + '.png')).is_file(), f'No screenshot: {name}')
    hand(game, client, MOD + 'monster_list')
    action(client, 'SHIFT false')
    action(client, 'TIP false false removed')
    require((client.cwd / 'screenshots/removed.png').is_file(), 'No removed-item screenshot')
    action(client, 'CLOSE')
    print('PASS: real Shift in private Xvfb, three inventory pictures, hint, invalid, empty and removed-item tooltips')


def seat_id(game, kind):
    return game.command(f'data get block {BOARD[kind]} 80 8 SitId', r'has the following block data: (.*)')[1]


def seated(game, kind, maid):
    # A seat can outlive its passenger. Tag only the current vehicle, never rely on tags from a previous check.
    mount = f'@e[type={MOD}sit,tag={kind}_seat,limit=1]'
    game.send(f'tag {mount} remove {kind}_seat')
    game.send(f'execute as {maid} on vehicle run tag @s add {kind}_seat')
    if not match(game, f'entity {mount}'):
        return False
    require(entity_data_for(game, mount, 'UUID') == seat_id(game, kind), 'Maid sat on another board')
    return True


def score(game, users, kind, wins, expression, expected_points=None):
    maid = MAID if kind == 'gomoku' else f'@e[type={MOD}maid,tag={kind},limit=1]'
    require(seated(game, kind, maid), 'Missing ' + kind + ' player')
    raw = entity_data_for(game, maid, 'UUID')
    uid = str(uuid.UUID(bytes=struct.pack('>4i', *map(int, raw[3:-1].split(',')))))
    points = int(entity_data_for(game, maid, '"fabric:attachments"."touhou_little_maid:stats".favorability'))
    record = '"fabric:attachments"."touhou_little_maid:game".'
    count = record + 'win_counts.Gomoku'
    actual = int(entity_data_for(game, maid, count)) if match(game, f'data entity {maid} {count}') else 0
    require(actual == wins and entity_data_for(game, maid, record + 'game_statue') == '0b', 'Incorrect saved game record')
    if expected_points is not None:
        require(points == expected_points, f'{kind}: expected {expected_points} points, got {points}')
    for user in users:
        action(user, f'RECORD {uid} {wins}:{1 if wins <= 2 else 2}:{points}:{expression}:seat')
    field = 'FavorabilityManagerCounter.' + ('GomokuWin' if kind == 'gomoku' else 'CChessWin')
    cooldown = int(entity_data_for(game, maid, field)) if match(game, f'data entity {maid} {field}') else 0
    print('SCORE:', kind, uid, wins, points, expression, cooldown)
    return uid, points, cooldown


def verify_voices(work, records):
    expected = Counter({(entry[0], 'lost'): 3 if kind == 'gomoku' else 1 for kind, entry in records.items()})
    expected[(records['wchess'][0], 'win')] = 1
    for name in ('tlmtest', 'tlmguest'):
        text = (work / (name + '.log')).read_text()
        actual = Counter(re.findall(r'TLM_BOARD_VOICE ([a-f0-9-]+) maid\.ai\.game_(lost|win)', text))
        require(actual == expected, f'{name}: expected {expected}, got {actual}')
        print('PASS: six game sources for', name, actual)


def seat(game, kind):
    x = BOARD[kind]
    maid = f'@e[type={MOD}maid,tag={kind},limit=1]'
    # Use the complete, server-encoded task from the real owner selection, including schedule and home range.
    # Include the packed Brain field as in a normal saved entity.
    task = entity_data_for(game, MAID, TASK.removesuffix('.task_id'))
    game.command(f'summon {MOD}maid {x+2}.1 80 8.5 ' + '{Owner:' + OWNER + ',Brain:{memories:{}},Tags:["' + kind +
                 '"],"fabric:attachments":{"touhou_little_maid:task":' + task + '}}', 'Summoned new')
    require(entity_data_for(game, maid, 'Owner') == OWNER, 'Wrong fixture owner')
    require(entity_data_for(game, maid, TASK) == '"touhou_little_maid:board_games"', 'Missing task attachment')
    for _ in range(15):
        tick(game, 20)
        if seated(game, kind, maid):
            return
    raise AssertionError('Maid did not sit: ' + entity_data_for(game, maid, 'Pos'))


def queen_outcome(game, users, *, player_moved, result):
    owner, guest = users
    final = synced(game, users, 'wchess', not player_moved, int(player_moved))
    require(final['ended'], f'Expected {result}: {final}')
    for client in users:
        action(client, f'OUTCOME {BOARD["wchess"]} {result}')
    require(match(game, 'block 12 80 8 ' + MOD + 'wchess{Checkmate:1b,Repeat:0b,MoveNumberLimit:0b}'),
            'Unexpected server terminal flags')
    if player_moved:
        require(match(game, WIN_PROGRESS) == (result == 'mate'), 'Unexpected player victory advancement')
        action(owner, 'SHOT ' + result)
        require((owner.cwd / 'screenshots' / (result + '.png')).is_file(), 'Missing outcome screenshot')
    else:
        hand(game, owner)
    # Clicking a white king would select it if the board were still live.
    play(owner, 'wchess', [(2, 2)] if player_moved else [(0, 7)])
    require(synced(game, (owner, guest), 'wchess') == final, 'Move after queen ending')
    print(f'PASS: wchess player_moved={player_moved} {result}, both clients, server flags and lock: {final["data"]}')


def draw_case(game, users, kind):
    owner = users[0]
    if kind == 'gomoku':
        # Leave just the center intersection open; the last black stone must draw, not win.
        black, white = [], []
        for x in range(15):
            for y in range(15):
                if (x, y) != (7, 7):
                    (black if x // 2 % 2 == y % 2 else white).append((x, y))
        apply(game, owner, kind, stones(black, white))
        require(not synced(game, users, kind, True, 224)['ended'], 'Early full-board draw')
        hand(game, owner)
        play(owner, kind, [(7, 7)])
        require(synced(game, users, kind, True, 225)['ended'], 'Full board still live')
        for client in users:
            action(client, f'OUTCOME {BOARD[kind]} draw')
        print('PASS: gomoku 224 playable, 225 draw')
    elif kind == 'wchess':
        require(not match(game, WIN_PROGRESS), 'Victory was already awarded')
        apply(game, owner, kind, WIN[kind][0])
        hand(game, owner)
        play(owner, kind, [(1, 3), (1, 2)])
        queen_outcome(game, users, player_moved=True, result='stalemate')


def maid_endings(game, users, records):
    owner = users[0]
    move_close(game, 'wchess')
    action(owner, 'HOLD')
    for index, result in enumerate(('stalemate', 'mate')):
        apply(game, owner, 'wchess', BLACK_QUEEN)
        action(owner, f'RECEIVED {index + 1}')
        require(synced(game, users, 'wchess')['data'] == BLACK_QUEEN, 'Wrong queen start')
        move = (5 + 16 * 4) + ((5 + 16 * (5 + index)) << 7)
        action(owner, f'REPLY {index} {move}')
        queen_outcome(game, users, player_moved=False, result=result)
        score(game, users, 'wchess', 0, 'none' if result == 'stalemate' else 'win', records['wchess'][1])
        action(owner, f'RECEIVED {index + 1}')


def board_cases(game, users, puzzles):
    owner, guest = users
    records = {}
    no_maid = 0
    denials = 0
    for kind in BOARD:
        move_close(game, kind)
        if kind != 'gomoku':
            hand(game, owner, MOD + kind)
            click(owner, kind, place=True)
            initial = synced(game, users, kind)
            require(initial['data'] == OPEN[kind], 'Wrong starting board')
            apply(game, owner, kind, MAID_FIRST[kind])
            no_maid += 1
            action(owner, f'DENIALS 0 {no_maid}')
            require(synced(game, users, kind) == initial, 'AI started without a maid')
        for row in puzzles[kind]:
            apply(game, owner, kind, row)
            current = synced(game, users, kind)
            require(current == layout(kind, row), f'Puzzle layout or flags differ: {current} {row}')
        if kind != 'gomoku':
            seat(game, kind)
        other = 'wchess' if kind != 'wchess' else 'cchess'
        invalid = [(kind, None), (kind, 'invalid'), (other, puzzles[other][0]), (kind, puzzles[other][0])]
        for item, data in invalid + [(kind, value) for value in INVALID.get(kind, [])]:
            apply(game, owner, kind, data, item)
            require(synced(game, users, kind) == current, f'Incorrect {item} changed {kind}')
        hand(game, owner, 'minecraft:stone')
        click(owner, kind)
        tick(game, 4)
        require(match(game, f'block {BOARD[kind]} 81 8 minecraft:stone'), 'Ordinary item was blocked')
        game.command(f'setblock {BOARD[kind]} 81 8 air', 'Changed the block')
        require(synced(game, users, kind) == current, 'Ordinary item changed board')
        apply(game, guest, kind, puzzles[kind][0])
        hand(game, guest)
        click(guest, kind, RESET[kind])
        click(guest, kind)
        denials += 3
        action(guest, f'DENIALS {denials} 0')
        require(synced(game, users, kind) == current, f'Guest changed {kind}')
        hand(game, owner)
        click(owner, kind, RESET[kind])
        require(synced(game, users, kind, True, 0)['data'] == OPEN[kind], 'Reset did not restore opening')
        print(f'PASS: {kind} all 5 placements, item unchanged, invalid/empty/other game, stone, guest denials, reset')

        # Ordinary search path from custom positions, without a test receiver.
        apply(game, owner, kind, MAID_FIRST[kind])
        after = synced(game, users, kind, True, 2 if kind == 'gomoku' else 0)
        require(after['selection'] > 0 and not after['ended'], 'Expected a legal maid opening')
        if kind != 'gomoku':
            sample, cells = (1, [(4, 2), (4, 1)]) if kind == 'cchess' else (0, [(5, 5), (3, 4)])
            apply(game, owner, kind, puzzles[kind][sample])
            hand(game, owner)
            play(owner, kind, cells)
            require(not synced(game, users, kind, True, 1)['ended'], 'Unexpected early mate')
        tick(game, 24)
        uid, initial, timer = score(game, users, kind, 0, 'none')
        require(timer == 0, 'Win credit before victory')
        draw_case(game, users, kind)
        require(score(game, users, kind, 0, 'none', initial) == (uid, initial, 0), 'Draw granted credit')
        data, cells = WIN[kind]
        apply(game, owner, kind, data)
        require(not synced(game, users, kind)['ended'], 'Placement incorrectly marked a win')
        hand(game, owner)
        play(owner, kind, cells)
        win = synced(game, users, kind)
        require(win['ended'] and win['moves'] == (9 if kind == 'gomoku' else 1), f'No win: {win}')
        if kind == 'wchess':
            queen_outcome(game, users, player_moved=True, result='mate')
        click(owner, kind)
        require(synced(game, users, kind) == win, 'Further move after game over')
        points = initial + (8 if kind == 'gomoku' else 4)
        wins = int(kind == 'gomoku')
        result = score(game, users, kind, wins, 'lost', points)
        require(result[0] == uid and 0 < result[2] <= (12000 if wins else 18000), 'Missing player win credit')
        if kind == 'gomoku':
            for wins in (2, 3):
                apply(game, owner, kind, data)
                score(game, users, kind, wins - 1, 'none', points)
                hand(game, owner)
                play(owner, kind, cells)
                require(synced(game, users, kind)['ended'], 'Repeat win not recorded')
                previous = result
                result = score(game, users, kind, wins, 'lost', points)
                require(0 < result[2] < previous[2], 'Repeated credit during cooldown')
        apply(game, owner, kind, puzzles[kind][0])
        require(synced(game, users, kind) == layout(kind, puzzles[kind][0]), 'New puzzle retained old win or selection')
        records[kind] = score(game, users, kind, wins, 'none', points)
        print(f'PASS: {kind} maid-first search, player win, terminal lock, fresh flags on replacement')
    return records


def restored_scores(game, users, records):
    for kind, (uid, points, timer) in records.items():
        restored = score(game, users, kind, 3 if kind == 'gomoku' else 0, 'none', points)
        require(restored[0] == uid and 0 < restored[2] < timer, 'Score identity or cooldown changed')
        records[kind] = restored


def delayed(game, users, puzzles):
    owner = users[0]
    action(owner, 'HOLD')
    index = 0
    saved = {}
    for kind in BOARD:
        maid = MAID if kind == 'gomoku' else f'@e[type={MOD}maid,tag={kind},limit=1]'
        before = seat_id(game, kind)
        move_close(game, kind)
        # The owner was on foot: a teleport must not trigger the nearby follow-dismount behavior.
        tick(game, 3)
        require(seated(game, kind, maid) and seat_id(game, kind) == before, f'Lost {kind} seat on teleport')
        apply(game, owner, kind, MAID_FIRST[kind])
        action(owner, f'RECEIVED {index + 1}')
        waiting = synced(game, users, kind)
        require(not waiting['player'] and not waiting['ended'], 'Not waiting for maid')
        if kind == 'gomoku':
            hand(game, owner)
            click(owner, kind, RESET[kind])
            require(synced(game, users, kind)['moves'] == 0, 'Reset did not cancel old search')
            apply(game, owner, kind, MAID_FIRST[kind])
        else:
            apply(game, owner, kind, puzzles[kind][0])
            hand(game, owner)
            click(owner, kind, RESET[kind])
            require(synced(game, users, kind) == waiting, 'Replaced board during search')
            tick(game, 401)
            play(owner, kind, [(4, 4)])
        action(owner, f'RECEIVED {index + 2}')
        if kind == 'gomoku':
            replies = ['OK', 'COLOR', 'OCCUPIED', 'BOUNDS']
        else:
            # Same position, previous request. The pawn move would be legal for the new request.
            pawn = (99 + (115 << 8)) if kind == 'cchess' else (20 + (36 << 7))
            replies = [str(pawn), '-1', '2147483647', '0']
        for n, reply in enumerate(replies):
            action(owner, f'REPLY {index if not n else index + 1} {reply}')
        require(synced(game, users, kind) == waiting, 'Stale or invalid reply changed board')
        action(owner, f'REPLY {index + 1} OK')
        result = synced(game, users, kind, True, 2 if kind == 'gomoku' else 0)
        require(not result['ended'] and result['data'] != waiting['data'], 'Valid reply lost')
        apply(game, owner, kind, MAID_FIRST[kind])
        action(owner, f'RECEIVED {index + 3}')
        saved[kind] = synced(game, users, kind)
        require(saved[kind] == waiting, 'Wrong board for interrupted search')
        index += 3
        print(f'PASS: {kind} reset/timeout, stale and invalid responses rejected, valid reply accepted, new search pending')
    return saved


@contextmanager
def pair(work, artifact, port, game):
    with client_session(work, artifact, port, game, 'BOARD_OWNER') as owner, \
            client_session(work, artifact, port, game, 'BOARD_GUEST') as guest:
        require(entity_data_for(game, 'TlmTest', 'UUID') == OWNER, 'Wrong owner')
        yield owner, guest


def run():
    artifact = verify()
    puzzles = puzzles_in(artifact)
    work, port, cp = prepare_server(artifact, 'boards-live-')
    # This suite compares exact win bonuses. board_ai_live.py tests the independent play bonus.
    config = work / 'server/config'
    config.mkdir()
    (config / 'touhoulittlemaid-liequan-server.toml').write_text('[ActivityRewards]\nMaidActivityPlayEnabled = false\n')
    with TestClients() as clients:
        with server(work, cp, 'board-server', port, clients=clients) as game:
            game.command('forceload add 0 0', 'to be force loaded')
            tick(game, 100)
            game.command('fill -2 79 -2 18 79 18 stone', 'Successfully filled')
            game.command('difficulty normal', 'difficulty has been set to Normal')
            game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')
            game.command('summon touhou_little_maid:maid 8.5 80 8.5 {Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b}',
                         'Summoned new')
            with client_session(work, artifact, port, game, 'WORK_HONEY') as client:
                exercise(game, client, ['board_games'], play_rewards=False)
            game.command('tick unfreeze', 'The game is running normally')
            with pair(work, artifact, port, game) as users:
                previews(game, users[0], puzzles)
                records = board_cases(game, users, puzzles)
                saved = delayed(game, users, puzzles)
        with server(work, cp, 'board-restart', port, clients=clients) as game:
            tick(game, 100)
            with pair(work, artifact, port, game) as users:
                hand(game, users[0])
                restored_scores(game, users, records)
                for kind, expected in saved.items():
                    move_close(game, kind)
                    require(synced(game, users, kind) == expected, 'Pending position changed after restart')
                    play(users[0], kind, [(7, 7) if kind == 'gomoku' else (4, 4)])
                    restored = synced(game, users, kind, True, 2 if kind == 'gomoku' else 0)
                    require(expected['data'] != restored['data'] and not restored['ended'], 'Did not resume play')
                    print(f'PASS: {kind} pending position restored and resumed once with empty hand')
                maid_endings(game, users, records)
                game.command('gamemode creative TlmTest', 'game mode to Creative')
                action(users[0], 'CREATIVE')
                action(users[0], 'CLOSE')
                game.command('gamemode survival TlmTest', 'game mode to Survival')
                print('PASS: creative main tab contains three puzzles, removed list absent from all tabs and search')
        with server(work, cp, 'result-restart', port, clients=clients) as game:
            tick(game, 100)
            with pair(work, artifact, port, game) as users:
                restored_scores(game, users, records)
                require(synced(game, users, 'wchess')['ended'], 'Lost terminal board on reload')
                for user in users:
                    action(user, f'OUTCOME {BOARD["wchess"]} mate')
                print('PASS: terminal chess position preserved without restoring live maid expression')
    require(clients.sessions == 7 and len(clients.players) == 2, 'Unexpected client lifecycle')
    verify_voices(work, records)
    print('PASS: 7 connections, two private Xvfb clients, two server restarts')


if __name__ == '__main__':
    run()
