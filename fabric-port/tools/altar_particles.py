"""Aim and hold attack; inspect the actual material queued for each debris quad on two clients."""
from collections import Counter
from contextlib import ExitStack
from itertools import product
import re

from altar_sound import ALTAR, CASES
from smoke import (HAND, build_probe, client_runtime, entity_data_for, fabric, inventory_count,
                   launch_client, prepare_entity_chunk, prepare_server, require, server, verify)

FACES = {'north': ('8.5 80 1.5', 2, -.1), 'south': ('8.5 80 7.5', 2, 1.1),
         'down': ('8.5 80 4.5', 1, -.1), 'up': ('5.3 84 6.5', 1, 1.1),
         'west': ('1.5 80 6.5', 0, -.1), 'east': ('7.5 80 6.5', 0, 1.1)}
GRID = set(product((.125, .375, .625, .875), repeat=3))
PLATFORM = '@e[type=minecraft:item,x=8,y=80,z=8,distance=..16]'


def action(client, line):
    client.command(line, 'TLM_DUST done ' + re.escape(line) + '$')


def use(game, client, pos, block, item):
    game.command(HAND + item, 'Replaced a slot')
    action(client, f'USE {pos} {block} {item}')
    game.command('tick sprint 10', 'Sprint completed')


def trial(game, miner, guest, name, block):
    altar = name.startswith('altar_')
    pos = ('8 83 4' if block == 'red_wool' else '4 82 6') if altar else '8 81 6'
    material = 'minecraft:' + block
    game.send('clear TlmTest')
    game.command('tp TlmTest 8.5 80 6.5 180 0' if altar else 'tp TlmTest 8.5 80 8.5 180 0', 'Teleported')
    if altar:
        game.command('place template touhou_little_maid:altar_south 4 80 4', 'Loaded template')
        use(game, miner, '8 83 4', 'minecraft:red_wool', 'touhou_little_maid:hakurei_gohei')
        game.command('tp TlmTest 6.5 80 8.5 180 0', 'Teleported')
        use(game, miner, '4 82 6', ALTAR, 'minecraft:diamond')
        game.command('data get block 4 82 6 StorageItem', 'minecraft:diamond')
        game.send('clear TlmTest')
    else:
        game.command(f'setblock {pos} {material}', 'Changed the block')
    hand = 'minecraft:iron_pickaxe' if block == 'stone' else 'minecraft:air'
    if block == 'stone':
        game.command(HAND + hand, 'Replaced a slot')
    faces = {'altar_wool': ['north', 'down', 'south'], 'altar_wood': ['west', 'up', 'east']}.get(name, ['south'])
    for face in faces:
        if face == 'up':
            game.command('setblock 5 83 6 minecraft:stone', 'Changed the block')
        if altar:
            game.command('tp TlmTest ' + FACES[face][0], 'Teleported')
        for client in (miner, guest):
            action(client, f'WATCH {pos} {ALTAR if altar else material} {material}')
        result = 'broken' if face == faces[-1] else 'interrupt'
        action(miner, f'HOLD {hand} {face.upper()} {result}')
        for client in (miner, guest):
            action(client, f'END {name}:{face} {result}')
        if face == 'up':
            game.command('tp TlmTest 7.5 80 6.5', 'Teleported')
            game.command('setblock 5 83 6 minecraft:air', 'Changed the block')
        if result == 'interrupt':
            game.command(f'data get block {pos} StorageBlockStateId', material)
            game.command('data get block 4 82 6 StorageItem', 'minecraft:diamond')
            game.command('execute if entity ' + PLATFORM, 'Test failed')
            require(inventory_count(game, 'minecraft:diamond') == 0, 'Early offering return')
    game.command(f'execute if block {pos} minecraft:air', 'Test passed')
    game.send(f'tp {PLATFORM} TlmTest')
    game.command('tick sprint 50', 'Sprint completed')
    dropped = 'minecraft:cobblestone' if block == 'stone' else material
    require(inventory_count(game, dropped) == 1 and inventory_count(game, 'minecraft:diamond') == int(altar),
            'Wrong drops: ' + name)
    game.command('execute if entity ' + PLATFORM, 'Test failed')
    print('INVENTORY', name, entity_data_for(game, 'TlmTest', 'Inventory'))


def analyze(path, local):
    rows = {}
    births, quads, sounds = {}, {}, []
    for line in re.findall(r'TLM_DUST (.*)', path.read_text()):
        a = line.split()
        if a[0] == 'birth':
            require(int(a[1]) == len(births) + 1, line)
            births[int(a[1])] = (a[2], tuple(round(float(s), 6) for s in a[3:]))
        elif a[0] == 'quad':
            require(int(a[1]) in births and int(a[1]) not in quads, line)
            quads[int(a[1])] = a[2]
        elif a[0] == 'sound':
            sounds.append(a[1])
        elif a[0] == 'end':
            key = a[1]
            name, face = key.split(':')
            block, sound = next((b, s) for n, b, s in CASES if n == name)
            broken = face in ('south', 'east')
            require(key not in rows and a[2:] == [f'count={len(births)}', f'unseen={len(births)-len(quads)}'], line)
            _, axis, offset = FACES[face]
            chips, debris = set(), []
            for i, (state, xyz) in births.items():
                require(state == 'minecraft:' + block, (key, state))
                if xyz in GRID:
                    debris.append(xyz)
                else:
                    require(local and xyz[axis] == offset and all(.1 <= v <= .9 for j, v in enumerate(xyz) if j != axis), (key, xyz))
                    chips.add(i)
            require(len(debris) == 64 * broken and set(debris) == (GRID if broken else set()), (key, len(debris)))
            require(bool(chips) == local and bool(chips & quads.keys()) == local, (key, 'chip', len(chips), len(quads)))
            require(bool(quads.keys() - chips) == broken and all(v == 'minecraft:block/' + block for v in quads.values()),
                    (key, 'wrong or missing sprite', Counter(quads.values())))
            expected = 'minecraft:block.' + sound
            hits = sounds.count(expected + '.hit')
            want = [expected + '.hit'] * hits + [expected + '.break'] * broken
            if broken and name.startswith('altar_'):
                want.append('minecraft:block.beacon.deactivate')
            require(bool(hits) == local and Counter(sounds) == Counter(want), (key, sounds))
            rows[key] = (len(chips), len(chips & quads.keys()), len(debris), len(quads.keys() - chips), hits)
            print(path.stem, key, block, 'born/extracted chips, debris, hits', rows[key])
            births, quads, sounds = {}, {}, []
    require(not births and not quads and not sounds and list(rows) == ['stone:south', 'wool:south', 'wood:south',
            'altar_wool:north', 'altar_wool:down', 'altar_wool:south', 'altar_wood:west', 'altar_wood:up', 'altar_wood:east'], rows)
    return rows


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'altar-')
    api, = (work / 'server/mods').glob('fabric-api-*.jar')
    build_probe(work, [*fabric('client'), *client_runtime()[1]], api, artifact, 'AltarDustProbe',
                extra_mixins=('DustBirthMixin', 'DustQuadMixin'))
    with server(work, cp, 'debris', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
        with ExitStack() as stack:
            clients = []
            for name, pos in [('TlmTest', '8 80 8'), ('TlmGuest', '10 80 8')]:
                client = stack.enter_context(launch_client(work, artifact, port, name, name, (), 'AltarDustProbe'))
                client.expect(rf'Connecting to 127\.0\.0\.1, {port}\b', 100)
                game.expect(name + ' joined the game')
                game.command(f'tp {name} {pos}', 'Teleported')
                clients.append(client)
            for key, block, _ in CASES:
                trial(game, *clients, key, block)
        game.command('list', 'There are 0 of a max')
    analyze(work / 'tlmtest.log', True)
    analyze(work / 'tlmguest.log', False)
    print('PASS: real attack, six altar faces, interruptions, debris grid, extracted materials, two listeners')


if __name__ == '__main__':
    run()
