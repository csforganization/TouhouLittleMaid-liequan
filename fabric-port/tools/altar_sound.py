"""Mine two altar materials and their controls; compare local hits and remote break events."""
from contextlib import ExitStack
import re

from smoke import (HAND, entity_data_for, inventory_count, launch_client, prepare_entity_chunk,
                   prepare_server, require, server, verify)

ALTAR = 'touhou_little_maid:altar'
CASES = [('stone', 'stone', 'stone'), ('wool', 'red_wool', 'wool'), ('wood', 'oak_log', 'wood'),
         ('altar_wool', 'red_wool', 'wool'), ('altar_wood', 'oak_log', 'wood')]


def action(client, command):
    client.command(command, 'TLM_AUDIO done ' + re.escape(command) + '$')


def use(game, client, pos, block, item):
    game.command(HAND + item, 'Replaced a slot')
    action(client, f'USE {pos} {block} {item}')
    game.command('tick sprint 10', 'Sprint completed')


def mine(game, player, observer, name, material):
    altar = name.startswith('altar_')
    pos = ('8 83 4' if material == 'red_wool' else '4 82 6') if altar else '8 81 6'
    original = 'minecraft:' + material
    game.send('clear TlmTest')
    start = '8.5 80 6.5' if altar else '8.5 80 8.5'
    game.command(f'tp TlmTest {start} 180 0', 'Teleported')
    if altar:
        game.command('place template touhou_little_maid:altar_south 4 80 4', 'Loaded template')
        use(game, player, '8 83 4', 'minecraft:red_wool', 'touhou_little_maid:hakurei_gohei')
        game.command('tp TlmTest 6.5 80 8.5 180 0', 'Teleported')
        use(game, player, '4 82 6', ALTAR, 'minecraft:diamond')
        game.command('data get block 4 82 6 StorageItem', 'minecraft:diamond')
        game.command('data get block ' + pos + ' StorageBlockStateId', original)
        if material == 'red_wool':
            game.command(f'tp TlmTest {start} 180 0', 'Teleported')
        game.send('clear TlmTest')
    else:
        game.command(f'setblock {pos} {original}', 'Changed the block')
    hand = 'minecraft:iron_pickaxe' if material == 'stone' else 'minecraft:air'
    if material == 'stone':
        game.command(HAND + hand, 'Replaced a slot')
    for client in (player, observer):
        action(client, f'WATCH {pos} {ALTAR if altar else original} {original}')
    action(player, 'MINE ' + hand)
    game.command(f'execute if block {pos} minecraft:air', 'Test passed')
    result = []
    for client in (player, observer):
        raw = client.command('REPORT ' + name, rf'TLM_AUDIO events {name} \[(.*)\]$')[1]
        result.append(raw.split(',') if raw else [])
    game.send('tp @e[type=minecraft:item,x=8,y=80,z=8,distance=..16] TlmTest')
    game.command('tick sprint 50', 'Sprint completed')
    dropped = 'minecraft:cobblestone' if material == 'stone' else original
    require(inventory_count(game, dropped) == 1 and inventory_count(game, 'minecraft:diamond') == int(altar),
            'Unexpected original block or offering count: ' + name)
    game.command('execute if entity @e[type=minecraft:item,x=8,y=80,z=8,distance=..16]', 'Test failed')
    print('INVENTORY', name, entity_data_for(game, 'TlmTest', 'Inventory'))
    return result


def validate(rows):
    for name, _, material in CASES:
        local, remote = rows[name]
        hit = f'minecraft:block.{material}.hit'
        broken = f'minecraft:block.{material}.break'
        require(len(local) > 1 and local == [hit] * (len(local) - 1) + [broken] and remote == [broken],
                f'Material sound mismatch: {name}: {local}, {remote}')
    print('PASS: stone, wool, wood, both altar materials; local hits, one break per client and exact drops')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'altar-')
    with server(work, cp, 'materials', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
        with ExitStack() as stack:
            clients = []
            for name, pos in [('TlmTest', '8 80 8'), ('TlmGuest', '10 80 8')]:
                client = stack.enter_context(launch_client(work, artifact, port, name, name, (), 'AltarSoundProbe'))
                client.expect(rf'Connecting to 127\.0\.0\.1, {port}\b', 100)
                game.expect(name + ' joined the game')
                game.command(f'tp {name} {pos}', 'Teleported')
                clients.append(client)
            rows = {key: mine(game, *clients, key, block) for key, block, _ in CASES}
        game.command('list', 'There are 0 of a max')
    validate(rows)


if __name__ == '__main__':
    run()
