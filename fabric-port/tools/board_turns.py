"""Two clients on the same live server: reconnect, change passenger and owner mid-search."""
from board_smoke import (BOARD, MOD, MAID_FIRST, OPEN, OWNER, action, apply, click, hand, move_close,
                         play, seat_id, seated, synced)
from path_multi_smoke import GUEST
from smoke import TestClients, client_session, entity_data_for, prepare_server, require, server, verify
from task_smoke import tick


def clock(game):
    return int(game.command('time query gametime', r'The game time is (\d+) tick')[1])


def turn(client, kind, index):
    row = client.command(f'TURN {index}', rf'TLM_TURN (\d+) {kind} {BOARD[kind]} ([0-9a-f-]{{36}})$')
    client.expect(f'TLM_BOARD done TURN {index}$')
    return int(row[1]), row[2]


def reply(client, kind, token):
    action(client, f'PLAY {kind} {BOARD[kind]} {token}')
    client.expect('TLM_BOARD fence$')


def spawn(game, kind, spare=False):
    x = BOARD[kind]
    tag = kind + ('_spare' if spare else '')
    maid = f'@e[type={MOD}maid,tag={tag},limit=1]'
    data = ('{Tags:["' + tag + '"],NoAI:1b,Owner:' + OWNER + ',Brain:{memories:{}},'
            '"fabric:attachments":{"touhou_little_maid:task":{task_id:"touhou_little_maid:board_games",'
            'schedule:"all",restrict_center:[I;' + str(x) + ',80,8],restrict_radius:3}}}')
    if spare:
        game.command(f'summon {MOD}maid {x+2}.1 80 5.5 ' + data, 'Summoned new')
    else:
        # Fix the initial ride so AI travel time cannot mask a timeout or a rejected packet.
        seat = f'[I;0,0,0,{14000+x}]'
        where = '7.0 80.1 8.5' if kind == 'gomoku' else f'{x}.5 80.1 6.5'
        rider = '{id:"touhou_little_maid:maid",' + data[1:]
        game.command(f'summon {MOD}sit {where} ' + '{UUID:' + seat + ',SitJoyType:"Gomoku",AssociatedBlockPos:[I;'
                     + str(x) + ',80,8],Passengers:[' + rider + ']}', 'Summoned new')
        game.command(f'data merge block {x} 80 8 ' + '{SitId:' + seat + '}', 'Modified block data')
        require(seated(game, kind, maid), 'Missing ride for ' + kind)
    require(entity_data_for(game, maid, 'Owner') == OWNER, 'Wrong owner')
    return maid


def setup(game, users):
    maids = {}
    for kind in BOARD:
        move_close(game, kind)
        hand(game, users[0], MOD + kind)
        click(users[0], kind, place=True)
        require(synced(game, users, kind)['data'] == OPEN[kind], 'Opening mismatch')
        maids[kind] = spawn(game, kind), spawn(game, kind, True), seat_id(game, kind)
    return maids


def resume(client, kind, index):
    play(client, kind, [(7, 7) if kind == 'gomoku' else (4, 4)])
    return turn(client, kind, index)


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'boards-live-')
    with TestClients() as clients:
        with server(work, cp, 'turns', port, clients=clients) as game:
            game.command('forceload add 8 8', 'to be force loaded')
            tick(game, 100)
            game.command('fill -2 79 -2 18 79 18 stone', 'Successfully filled')
            game.command('difficulty normal', 'difficulty has been set to Normal')
            game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')
            with client_session(work, artifact, port, game, 'BOARD_GUEST') as guest:
                require(entity_data_for(game, 'TlmGuest', 'UUID') == GUEST, 'Wrong guest')
                action(guest, 'HOLD')
                with client_session(work, artifact, port, game, 'BOARD_OWNER') as first:
                    require(entity_data_for(game, 'TlmTest', 'UUID') == OWNER, 'Wrong player')
                    action(first, 'HOLD')
                    maids = setup(game, (first, guest))
                    pending = {}
                    for i, kind in enumerate(BOARD):
                        move_close(game, kind)
                        start = clock(game)
                        apply(game, first, kind, MAID_FIRST[kind])
                        eid, old = turn(first, kind, i)
                        waiting = synced(game, (first, guest), kind)
                        require(not waiting['player'] and not waiting['ended'], 'Not a maid turn')
                        pending[kind] = eid, old, waiting, start
                    game.command('tick freeze', 'The game is frozen')
                with client_session(work, artifact, port, game, 'BOARD_OWNER') as owner:
                    require(entity_data_for(game, 'TlmTest', 'UUID') == OWNER, 'Player changed')
                    game.command('tick unfreeze', 'The game is running normally')
                    users = owner, guest
                    action(owner, 'HOLD')
                    hand(game, owner)
                    hand(game, guest)
                    for kind, (_, old, waiting, start) in pending.items():
                        move_close(game, kind)
                        reply(owner, kind, old)
                        age = clock(game) - start
                        require(0 < age < 400 and synced(game, users, kind) == waiting, 'Invalid reconnect test')
                        print('REJOIN', kind, age)
                    for i, kind in enumerate(BOARD):
                        move_close(game, kind)
                        maid, spare, seat = maids[kind]
                        prior, old, waiting, _ = pending[kind]
                        require(seated(game, kind, maid) and seat_id(game, kind) == seat, 'Original passenger changed')
                        start = clock(game)
                        eid, fresh = resume(owner, kind, 2*i)
                        require(eid != prior, 'Same player entity')
                        reply(guest, kind, fresh)
                        require(synced(game, users, kind) == waiting, 'Wrong participant')
                        game.command('tick freeze', 'The game is frozen')
                        game.command(f'ride {maid} dismount', 'stopped riding|dismounted')
                        game.command(f'ride {spare} mount @e[type={MOD}sit,tag={kind}_seat,limit=1]', 'started riding|now riding')
                        game.command('tick unfreeze', 'The game is running normally')
                        require(seated(game, kind, spare) and seat_id(game, kind) == seat, 'Seat changed')
                        reply(owner, kind, fresh)
                        require(synced(game, users, kind) == waiting, 'Changed passenger accepted old reply')
                        _, second = resume(owner, kind, 2*i+1)
                        game.command(f'data merge entity {spare} {{Owner:{GUEST}}}', 'Modified entity data')
                        require(entity_data_for(game, spare, 'Owner') == GUEST and seated(game, kind, spare), 'Owner handoff failed')
                        reply(owner, kind, second)
                        require(synced(game, users, kind) == waiting, 'Previous owner moved')
                        click(owner, kind)
                        action(owner, f'DENIALS {i+1} 0')
                        _, current = resume(guest, kind, i)
                        require(len({old, fresh, second, current}) == 4, 'Request reused')
                        reply(guest, kind, second)
                        require(synced(game, users, kind) == waiting, 'Old token accepted on current connection')
                        reply(guest, kind, current)
                        result = synced(game, users, kind)
                        require(result['player'] and not result['ended'] and result['data'] != waiting['data'], 'No legal reply')
                        reply(guest, kind, current)
                        require(synced(game, users, kind) == result, 'Duplicate reply changed position')
                        elapsed = clock(game) - start
                        require(elapsed < 400, 'Test exceeded expiration')
                        print('HANDOFF', kind, elapsed, seat)
                    action(owner, 'RECEIVED 6')
                    action(guest, 'RECEIVED 3')
        require(clients.sessions == 3 and len(clients.players) == 2, 'Unexpected sessions')
    print('PASS: rejoin, foreign sender, same-seat passenger replacement, ownership change, retry and duplicate in all games')


if __name__ == '__main__':
    run()
