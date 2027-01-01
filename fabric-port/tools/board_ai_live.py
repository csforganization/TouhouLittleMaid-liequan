"""Minimum configured range, real owner selection, two players, unmodified search receivers."""
from board_smoke import (BOARD, MAID_FIRST, MOD, OPEN, OWNER, action, apply, click, hand, move_close,
                         pair, seat, seat_id, seated, synced)
from smoke import (MAID, TestClients, client_session, entity_data_for, prepare_entity_chunk, prepare_server,
                   require, server, verify)
from task_smoke import TASK, enable_test_rewards, exercise, reset_pos, select, tick


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'boards-live-')
    config = work / 'server/config'
    config.mkdir()
    with (config / 'touhoulittlemaid-liequan-common.toml').open('x') as f:
        f.write('[maid]\nMaidNonHomeRange = 3\n')
    enable_test_rewards(work)
    saved = {}
    with TestClients() as clients:
        with server(work, cp, 'natural', port, clients=clients) as game:
            game.command('forceload add 8 8', 'to be force loaded')
            prepare_entity_chunk(game)
            game.command('fill -2 79 -2 18 79 18 stone', 'Successfully filled')
            game.command('difficulty normal', 'difficulty has been set to Normal')
            game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')
            game.command('summon touhou_little_maid:maid 8.5 80 8.5 {Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b}',
                         'Summoned new')
            with client_session(work, artifact, port, game, 'WORK_HONEY') as client:
                exercise(game, client, [])
                select(game, client, 'board_games')
                original = entity_data_for(game, MAID, 'UUID')
                game.command(f'tp {MAID} 8.5 80 5.5', 'Teleported')
            game.command('tick unfreeze', 'The game is running normally')
            with pair(work, artifact, port, game) as users:
                owner, guest = users
                hand(game, guest)  # Intentionally attempt a move, not use the starter slab.
                for i, kind in enumerate(BOARD, 1):
                    move_close(game, kind)
                    hand(game, owner, MOD + kind)
                    click(owner, kind, place=True)
                    initial = synced(game, users, kind)
                    require(initial['data'] == OPEN[kind], 'Wrong opening')
                    hand(game, owner)
                    game.command('tick freeze', 'The game is frozen')
                    if kind == 'gomoku':
                        maid = MAID
                        reset_pos(game, '8.75 80.125 8.5')
                        tick(game, 20)
                        require(entity_data_for(game, maid, 'UUID') == original, 'Different tamed maid')
                    else:
                        maid = f'@e[type={MOD}maid,tag={kind},limit=1]'
                        seat(game, kind)  # full task copied from real selection; starts adjacent to guest
                    require(seated(game, kind, maid), 'No natural seat: ' + kind)
                    radius = TASK.removesuffix('task_id') + 'restrict_radius'
                    require(entity_data_for(game, maid, radius) == '3', 'Wrong range')
                    uid = entity_data_for(game, maid, 'UUID')
                    mount = seat_id(game, kind)
                    favor = '"fabric:attachments"."touhou_little_maid:stats".favorability'
                    # EntitySit grants the original two-point seat bonus on its first 20-tick boundary.
                    tick(game, 22)
                    before = int(entity_data_for(game, maid, favor))
                    require(before == 2, 'Original seat reward changed: ' + kind)
                    tick(game, 440)
                    require(int(entity_data_for(game, maid, favor)) == before, 'Reward while waiting: ' + kind)
                    game.command('tick unfreeze', 'The game is running normally')
                    click(guest, kind)
                    action(guest, f'DENIALS {i} 0')
                    require(synced(game, users, kind) == initial, 'Guest changed board')
                    apply(game, owner, kind, MAID_FIRST[kind])
                    result = synced(game, users, kind, True, 2 if kind == 'gomoku' else 0)
                    require(result['selection'] > 0 and not result['ended'], 'Missing normal search reply')
                    require(int(entity_data_for(game, maid, favor)) == before + 1, 'Missing play reward: ' + kind)
                    saved[kind] = maid, uid, mount, result
                    print('LIVE', kind, uid, mount)
        with server(work, cp, 'resume', port, clients=clients) as game:
            tick(game, 100)
            with pair(work, artifact, port, game) as users:
                for kind, (maid, uid, mount, board) in saved.items():
                    move_close(game, kind)
                    require(seated(game, kind, maid) and seat_id(game, kind) == mount, 'Seat changed')
                    require(entity_data_for(game, maid, 'UUID') == uid and entity_data_for(game, maid, 'Owner') == OWNER,
                            'Different maid or owner')
                    require(synced(game, users, kind) == board, 'Changed board after reload')
                    print('RESUME', kind, uid, mount)
        require(len(clients.players) == 2 and clients.sessions == 5, 'Unexpected identities')
    print('PASS: range 3, owner selection, natural seats, guest denial, search replies, play rewards and restart')


if __name__ == '__main__':
    run()
