"""Separate legitimate main-hand item use from operations on another player's board."""
from board_loot import puzzles_in
from board_smoke import (BOARD, MOD, OPEN, OWNER, RESET, action, apply, click, hand, layout, move_close,
                         pair, seat_id, seated, synced)
from board_turns import GUEST, spawn
from smoke import MAID_COUNT, TestClients, entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import match, tick


def exercise(game, users, puzzles):
    owner, guest = users
    wrong = []
    seats = {}
    actors = [('TlmGuest', guest, GUEST), ('TlmTest', owner, OWNER)]
    for name, _, uid in actors:
        require(entity_data_for(game, name, 'UUID') == uid and entity_data_for(game, name, MAID_COUNT) == '0', name)

    def check(client, kind, case, expected, *, denied=False):
        # VIEW returns after the click on the same client. The tellraw marker drains server feedback.
        require(synced(game, users, kind) == expected, f'Unexpected board after {kind} {case}')
        name = 'TlmTest' if client is owner else 'TlmGuest'
        marker = f'checked_{name}_{kind}_{case}'
        game.send(f'tellraw {name} "{marker}"')
        client.expect(r'\[CHAT\] ' + marker + '$')
        segment = client.log.read_text().rsplit('TLM_BOARD done CLICK ', 1)[1]
        feedback = segment.count('参与游戏的女仆不是你的')
        print('USE', name, kind, case, feedback)
        if feedback != int(denied):
            wrong.append((name, kind, case, feedback))

    def slab(kind, name, client, who, n, initial):
        if n == 1 and client is guest:
            action(guest, 'HAND ' + MOD + 'smart_slab_init -')
        else:
            hand(game, client, MOD + 'smart_slab_init')
        require(entity_data_for(game, name, MAID_COUNT) == str(n-1), 'Count before slab')
        click(client, kind)
        action(client, 'HAND ' + MOD + 'smart_slab_empty -')
        require(entity_data_for(game, name, MAID_COUNT) == str(n), 'Count after slab')
        require('smart_slab_empty' in entity_data_for(game, name, 'SelectedItem'), 'Not emptied')
        target = f'@e[type={MOD}maid,tag=!gomoku,tag=!cchess,tag=!wchess,tag=!released,limit=1]'
        require(entity_data_for(game, target, 'Owner') == who, 'Wrong slab owner')
        print('SLAB', name, kind, n, entity_data_for(game, target, 'UUID'))
        # Park only the newly released maid, after checking ownership, outside later placements.
        game.command(f'data merge entity {target} {{NoAI:1b}}', 'Modified entity data')
        game.command(f'tp {target} {n*3}.5 80 {2 if client is guest else 14}.5', 'Teleported')
        game.command(f'tag {target} add released', 'Added tag')
        require(not match(game, 'entity ' + target), 'More than one spawn')
        check(client, kind, 'slab', initial)

    for n, (kind, x) in enumerate(BOARD.items(), 1):
        move_close(game, kind)
        hand(game, owner, MOD + kind)
        click(owner, kind, place=True)
        initial = synced(game, users, kind)
        require(initial['data'] == OPEN[kind], kind)
        maid = spawn(game, kind)
        seats[kind] = maid, seat_id(game, kind), initial
        # Reproduce the initial guest click with the original bound gift, not an injected item.
        slab(kind, *actors[0], n, initial)
        for name, client, _ in actors:
            hand(game, client, 'minecraft:stick')
            click(client, kind)
            check(client, kind, 'stick', initial)
            hand(game, client, 'minecraft:stone')
            require(not match(game, f'entity @e[x={x},y=81,z=9,dx=0,dy=0,dz=0]'), 'Placement cell is occupied')
            click(client, kind, (0, 1))
            tick(game, 4)
            require(match(game, f'block {x} 81 9 minecraft:stone'), 'Normal block placement failed')
            require(not match(game, f'data entity {name} Inventory[{{Slot:0b}}]'), 'Block not consumed')
            check(client, kind, 'stone', initial)
            game.command(f'setblock {x} 81 9 air', 'Changed the block')
        slab(kind, *actors[1], n, initial)
        puzzle = puzzles[kind][0]
        apply(game, guest, kind, puzzle)
        check(guest, kind, 'puzzle', initial, denied=True)
        apply(game, owner, kind, puzzle)
        current = layout(kind, puzzle)
        require(current != initial, 'Wrong test puzzle')
        check(owner, kind, 'puzzle', current)
        hand(game, guest)
        click(guest, kind)
        check(guest, kind, 'play', current, denied=True)
        click(guest, kind, RESET[kind])
        check(guest, kind, 'reset', current, denied=True)
        hand(game, owner)
        click(owner, kind, RESET[kind])
        check(owner, kind, 'reset', initial)

    move_close(game, 'gomoku')
    initial = seats['gomoku'][2]
    for name, client, _ in actors:
        game.command('gamemode creative ' + name, 'game mode to Creative')
        for case, item in [('stick', 'minecraft:stick'), ('gohei', MOD + 'hakurei_gohei')]:
            hand(game, client, item)
            click(client, 'gomoku')
            if client is guest:
                check(client, 'gomoku', 'creative_' + case, initial, denied=True)
            else:
                changed = synced(game, users, 'gomoku')
                require(changed['data'] != initial['data'], 'Creative edit failed')
                check(client, 'gomoku', 'creative_' + case, changed)
                hand(game, owner)
                click(owner, 'gomoku', RESET['gomoku'])
                require(synced(game, users, 'gomoku') == initial, 'Creative reset failed')
        game.command('gamemode survival ' + name, 'game mode to Survival')
    for kind, (maid, seat, _) in seats.items():
        require(seated(game, kind, maid) and seat_id(game, kind) == seat, 'Lost original seat')
    return wrong


def run():
    jar = verify()
    puzzles = puzzles_in(jar)
    work, port, cp = prepare_server(jar, 'boards-live-')
    with TestClients() as clients, server(work, cp, 'interact', port, clients=clients) as game:
        game.command('forceload add 8 8', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill -2 79 -2 18 79 18 stone', 'Successfully filled')
        with pair(work, jar, port, game) as users:
            wrong = exercise(game, users, puzzles)
    require(not wrong, f'Wrong board feedback: {wrong}')
    print('PASS: 37 item and board interactions, both roles, three boards, creative edit permissions')


if __name__ == '__main__':
    run()
