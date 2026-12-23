"""Full vanilla right-click route, two clients, both gohei, real templates and food-placement control."""
import re
from contextlib import ExitStack

from board_turns import spawn
from smoke import entity_data_for, launch_client, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import match, place, tick

MOD = 'touhou_little_maid:'
NAMES = ['TlmTest', 'TlmGuest']
TOOLS = ['hakurei', 'sanae']
FACES = {'south': ('NORTH', 4, 0, -1, 0), 'north': ('SOUTH', 3, 7, 1, 0),
         'east': ('WEST', 0, 3, 0, 1), 'west': ('EAST', 7, 4, 0, -1)}


def site(i):
    direction = list(FACES)[i // 2]
    face, x, z, dx, dz = FACES[direction]
    x, z, y = x + 4, z + 4, 84 + 7*i
    return direction, y, face, (x, y+3, z), (x+dx*(i%2), y+3, z+dz*(i%2))


def request(client, cmd):
    client.send(cmd)
    client.expect('TLM_USE done ' + re.escape(cmd) + '$', 25)
    client.expect('TLM_USE fence$', 15)


def score(game, player, key):
    if not match(game, f'score {player} {key} matches 1..'):
        return 0
    return int(game.command(f'scoreboard players get {player} {key}', rf'{player} has (\d+) \[{key}\]')[1])


def exercise(game, users):
    def right(i, pos, block, item, off='minecraft:air', face='UP', height=.5, creative=False, components=''):
        who = NAMES[i]
        for slot, stack in [('mainhand', item+components), ('offhand', off)]:
            game.command(f'item replace entity {who} weapon.{slot} with {stack}', 'Replaced a slot')
        cmd = f'USE {pos} {block} {item} {off} {str(creative).lower()} {face} {height}'
        request(users[i], cmd)

    wrong = []
    def gohei(i, key, label, pos, block, face='UP', height=.5, *, creative=False, success=False, off='minecraft:dirt'):
        who = NAMES[i]
        before = score(game, who, key)
        item = MOD + key + '_gohei'
        right(i, pos, block, item, off, face, height, creative)
        after = score(game, who, key)
        require(item in entity_data_for(game, who, 'SelectedItem'), 'Gohei vanished')
        print('COUNT', who, key, label, before, after)
        if after-before != int(success):
            wrong.append((who, key, label, before, after))

    # The same hit allows a vanilla stick to defer to the other hand.
    game.command('tp TlmTest 8.5 80 10.5 180 20', 'Teleported')
    game.command('tp TlmGuest 10.5 80 8.5 90 20', 'Teleported')
    right(0, '8 79 8', 'minecraft:stone', 'minecraft:stick', 'minecraft:dirt')
    require(match(game, 'block 8 80 8 dirt'), 'Offhand control did not place')
    place(game, '8 80 8', 'air')
    for i, key in enumerate(TOOLS):
        gohei(i, key, 'stone', '8 79 8', 'minecraft:stone')
        placed = match(game, 'block 8 80 8 dirt')
        print('OTHER_HAND', key, placed)
        if not placed:
            wrong.append((key, 'offhand'))
        if placed:
            place(game, '8 80 8', 'air')
        place(game, '8 80 8', 'red_wool')
        gohei(i, key, 'partial', '8 80 8', 'minecraft:red_wool', off='minecraft:air')
        require(match(game, 'block 8 80 8 red_wool'), 'Incomplete altar was accepted')
        place(game, '8 80 8', 'air')

    right(0, '8 79 8', 'minecraft:stone', MOD+'gomoku')
    spawn(game, 'gomoku')
    for name in NAMES:
        game.command('gamemode creative '+name, 'game mode to Creative')
    for key in TOOLS:
        gohei(1, key, 'denied', '8 80 8', MOD+'gomoku', height=-.375, creative=True)
        require(match(game, 'block 8 80 8 '+MOD+'gomoku{ChessCounter:0}'), 'Unauthorized edit')
        require(match(game, 'block 8 81 8 air'), 'Guest also placed dirt')
    require(users[1].log.read_text().count('参与游戏的女仆不是你的') == 2, 'Missing ownership feedback')
    gohei(0, 'sanae', 'edit', '8 80 8', MOD+'gomoku', height=-.375, creative=True)
    require(match(game, 'block 8 81 8 air') and match(game, 'block 8 80 8 '+MOD+'gomoku{ChessCounter:222}'),
            'Expected just one creative edit')
    for name in NAMES:
        game.command('gamemode survival '+name, 'game mode to Survival')

    # A side hit, unlike clicking the top, has valid farmland next to the mat.
    game.command('tp TlmGuest 12.5 80 13.5 90 20', 'Teleported')
    game.command('tp TlmTest 8.5 80 10.5 0 20', 'Teleported')
    contents = ','.join('{slot:%d,item:{id:"minecraft:bread",count:64}}' % i for i in range(9))
    right(0, '8 79 13', 'minecraft:stone', MOD+'picnic_basket', components='[minecraft:container=['+contents+']]')
    place(game, '11 79 13', 'farmland[moisture=7]')
    right(1, '10 80 13', MOD+'picnic_mat', 'minecraft:carrot', face='EAST', height=-.469)
    planted = match(game, 'block 11 80 13 minecraft:carrots')
    inv = entity_data_for(game, NAMES[1], 'Inventory')
    require(planted != ('minecraft:carrot' in inv), 'Carrot count mismatch')
    stacks = game.command('data get block 8 80 13 StorageItem.stacks', r'has the following block data: (.*)')[1]
    require(stacks.count('minecraft:bread') == stacks.count('64') == 9, 'Full mat contents changed')
    print('MAT edge planting', planted, '9x64 bread')

    for j in range(8):
        d, y, face, center, target = site(j)
        x, h, z = target
        dx, dz = {'NORTH': (0,-1), 'SOUTH': (0,1), 'EAST': (1,0), 'WEST': (-1,0)}[face]
        game.command(f'fill 0 {y-1} 0 15 {y-1} 15 stone', 'Successfully filled')
        game.command(f'place template {MOD}altar_{d} 4 {y} 4', 'Loaded template')
        i = j%2
        key = TOOLS[(j//2+i)%2]
        for index, name in enumerate(NAMES):
            game.command(f'tp {name} {x+dx*(2+index)}.5 {y} {z+dz*(2+index)}.5', 'Teleported')
        gohei(i, key, d+str(i), f'{x} {h} {z}', 'minecraft:red_wool', face, 0, success=True)
        require(match(game, f'block {x+dx} {h} {z+dz} air'), 'Unexpected offhand action on altar')
        point = ' '.join(map(str, center))
        require(match(game, 'block '+point+' '+MOD+'altar{IsRender:1b}'), 'Missing altar core')
        for client in users:
            request(client, 'VIEW '+point+' '+MOD+'altar')
    return wrong


def run():
    jar = verify()
    work, port, cp = prepare_server(jar, 'altar-')
    with server(work, cp, 'hands', port) as game:
        game.command('forceload add 8 8', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')
        game.command('fill -2 79 -2 18 79 18 stone', 'Successfully filled')
        for key in TOOLS:
            game.command(f'scoreboard objectives add {key} minecraft.used:touhou_little_maid.{key}_gohei', 'Created new objective')
        with ExitStack() as pool:
            users = []
            for who in NAMES:
                client = pool.enter_context(launch_client(work, jar, port, who, who, (), 'ItemUseProbe'))
                client.expect(rf'Connecting to 127\.0\.0\.1, {port}\b', 100)
                game.expect(who + ' joined the game')
                game.command(f'tp {who} 8.5 80 10.5', 'Teleported')
                users.append(client)
            wrong = exercise(game, users)
    with server(work, cp, 'resume', port) as game:
        tick(game, 40)
        for j in range(8):
            point = ' '.join(map(str, site(j)[3]))
            require(match(game, 'block '+point+' '+MOD+'altar{IsRender:1b}'), 'Lost altar on restart')
    require(not wrong, f'Gohei mismatch: {wrong}')
    print('PASS: both gohei, 8 formations, board owner and guest, stone, offhand and restart')


if __name__ == '__main__':
    run()
