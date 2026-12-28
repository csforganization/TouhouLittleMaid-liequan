"""Full vanilla right-click route, two clients, both gohei, real templates and food-placement control."""
import re
from contextlib import ExitStack

from board_turns import spawn
from smoke import POWER, entity_data_for, launch_client, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import match, place, tick

MOD = 'touhou_little_maid:'
NAMES = ['TlmTest', 'TlmGuest']
TOOLS = ['hakurei', 'sanae']
FACES = {'south': ('NORTH', 4, 0, -1, 0), 'north': ('SOUTH', 3, 7, 1, 0),
         'east': ('WEST', 0, 3, 0, 1), 'west': ('EAST', 7, 4, 0, -1)}


def site(i):
    direction = list(FACES)[i % 8 // 2]
    face, x, z, dx, dz = FACES[direction]
    x, z, y = x + 4, z + 4, 84 + 7*i
    return direction, y, face, (x, y+3, z), (x+dx*(i%2), y+3, z+dz*(i%2))


def request(client, cmd):
    client.send(cmd)
    client.expect('TLM_USE done ' + re.escape(cmd) + '$', 25)
    if cmd.startswith(('USE ', 'SHOT ')):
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

    game.command('difficulty normal', 'difficulty has been set')
    for i, key in enumerate(TOOLS):
        who = NAMES[i]
        x = 4 + i * 6
        game.command(f'tp {who} {x}.5 80 2.5 0 0', 'Teleported')
        game.command(f'tlm power set {who} 0.1', 'power point has changed')
        game.command(f'summon creeper {x}.5 80 10.5 {{NoAI:1b,Tags:["shot{i}"]}}', 'Summoned new')
        item = MOD + key + '_gohei'
        game.command(f'item replace entity {who} weapon.mainhand with {item}', 'Replaced a slot')
        request(users[i], 'SHOT ' + item)
        tick(game, 15)
        power = entity_data_for(game, who, POWER)
        target = f'@e[tag=shot{i},limit=1]'
        hp = entity_data_for(game, target, 'Health')
        require(hp == '10.0f' and power == '0.0f' and score(game, who, key) == 1, f'{key} HP {hp} P {power}')
        game.command(f'kill {target}', 'Killed')
    game.command('difficulty peaceful', 'difficulty has been set')
    tick(game, 410)  # Finish the deliberately long shared cooldown before normal block interactions.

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

    def form(j, offhand, cooling):
        d, y, face, center, target = site(j)
        x, h, z = target
        dx, dz = {'NORTH': (0,-1), 'SOUTH': (0,1), 'EAST': (1,0), 'WEST': (-1,0)}[face]
        game.command(f'fill 0 {y-1} 0 15 {y-1} 15 stone', 'Successfully filled')
        game.command(f'place template {MOD}altar_{d} 4 {y} 4', 'Loaded template')
        i = j%2
        key = TOOLS[(j//2+i)%2]
        for index, name in enumerate(NAMES):
            game.command(f'tp {name} {x+dx*(2+index)}.5 {y} {z+dz*(2+index)}.5', 'Teleported')
        who = NAMES[i]
        item = MOD + key + '_gohei'
        main, off = ('minecraft:iron_sword', item) if offhand else (item, 'minecraft:dirt')
        for slot, stack in [('mainhand', main), ('offhand', off)]:
            game.command(f'item replace entity {who} weapon.{slot} with {stack}', 'Replaced a slot')
        material = 'minecraft:red_concrete' if cooling and i else 'minecraft:red_wool'
        if material.endswith('concrete'):
            place(game, f'{x} {h} {z}', material)
        mode = 'COOLDOWN ' + str(cooling).lower()
        request(users[i], mode)
        inventory = entity_data_for(game, who, 'Inventory')
        off_stack = entity_data_for(game, who, 'equipment.offhand')
        # Both players earn five power items on the first build_altar advancement.
        if j < 2:
            require('count: 2, Slot: 9b' in inventory, 'Initial power supply changed')
            inventory = inventory.replace('count: 2, Slot: 9b', 'count: 7, Slot: 9b')
        before = score(game, who, key)
        request(users[i], f'FORM {x} {h} {z} {material} {main} {off} false {face} 0')
        point = ' '.join(map(str, center))
        for client in users:
            request(client, 'VIEW ' + point + ' ' + MOD + 'altar')
        request(users[i], mode)
        require(score(game, who, key) == before + 1, 'Expected one activation')
        require(inventory == entity_data_for(game, who, 'Inventory') and MOD + 'power_point' in inventory
                and off_stack == entity_data_for(game, who, 'equipment.offhand'),
                'Unexpected activation reward, durability or offhand change')
        require(entity_data_for(game, who, POWER) == '0.0f', 'Activation used power')
        print('ALTAR', j, key, d, 'offhand' if offhand else 'mainhand', material, 'cooling', cooling, 'zero P, items intact')
        require(match(game, f'block {x+dx} {h} {z+dz} air'), 'Unexpected offhand action on altar')
        require(match(game, 'block '+point+' '+MOD+'altar{IsRender:1b}'), 'Missing altar core')

    for name in NAMES:
        game.command(f'tlm power set {name} 0', 'power point has changed')
        game.command(f'item replace entity {name} inventory.0 with {MOD}power_point 2', 'Replaced a slot')
    for j in range(16):
        form(j, offhand=j >= 8, cooling=False)

    # Enter through startUseItem so vanilla chooses the hand. A main-hand placement must win.
    for i, key in enumerate(TOOLS):
        name = NAMES[i]
        x = 4 + i * 6
        ground = f'{x} 79 2'
        goal = f'{x} 80 2'
        game.command(f'tp {name} {x}.5 80 4.5 180 30', 'Teleported')
        game.command(f'tlm power set {name} 0.1', 'power point has changed')
        item = MOD + key + '_gohei'
        before = score(game, name, key)
        right(i, ground, 'minecraft:stone', 'minecraft:dirt', item)
        require(match(game, 'block ' + goal + ' dirt') and score(game, name, key) == before, 'Main hand lost priority')
        place(game, goal, 'air')
        right(i, ground, 'minecraft:stone', 'minecraft:iron_sword', item)
        require(score(game, name, key) == before + 1 and entity_data_for(game, name, POWER) == '0.0f',
                f'{key} did not fire exactly once from the offhand')
        print('OFFHAND', key, 'main-hand priority and sword fallback OK')
        game.command(f'tlm power set {name} 0', 'power point has changed')
    for j in range(16, 24):
        form(j, offhand=j % 4 >= 2, cooling=True)
    return wrong


def run():
    jar = verify()
    work, port, cp = prepare_server(jar, 'altar-')
    config = work / 'server/config'
    config.mkdir()
    (config / 'touhoulittlemaid-liequan-server.toml').write_text('PlayerGoheiIntervalTicks = 400\n')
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
        for j in range(24):
            point = ' '.join(map(str, site(j)[3]))
            require(match(game, 'block '+point+' '+MOD+'altar{IsRender:1b}'), 'Lost altar on restart')
    require(not wrong, f'Gohei mismatch: {wrong}')
    print('PASS: both gohei, 24 formations at zero P including during cooldown, board owner and guest, stone, offhand and restart')


if __name__ == '__main__':
    run()
