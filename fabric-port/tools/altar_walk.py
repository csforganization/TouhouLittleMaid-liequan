"""Compare real player footsteps, carpet layers and damaging falls before and after formation."""
from contextlib import ExitStack
import re

from smoke import HAND, launch_client, prepare_entity_chunk, prepare_server, require, server, verify

GOHEI = 'touhou_little_maid:hakurei_gohei'
CASES = ('walk', 'carpet', 'fall_wool', 'fall_oak')


def action(client, line):
    client.command(line, 'TLM_WALK done ' + re.escape(line) + ' at ')


def trial(game, clients, phase, case):
    name = phase + '_' + case
    wood = case == 'fall_oak'
    fall = case.startswith('fall')
    covered = case == 'carpet'
    x, y, z = (4, 82, 6) if wood else (8 if fall else 5, 85, 4)
    material = 'oak_log' if wood else 'red_wool'
    cover = 'moss_carpet' if covered else 'air'
    if covered:
        game.command('fill 5 86 4 10 86 4 minecraft:moss_carpet', 'Successfully filled')
    if not fall:
        game.command(f'tp TlmTest 5.5 {86.0625 if covered else 86} 4.5 -90 0', 'Teleported')
    for client in clients:
        action(client, f'WATCH {name} {x} {y} {z} {x if fall else 10} minecraft:{material} minecraft:{cover}')
    if fall:
        game.command(f'tp TlmTest {x+.5} {y+6} {z+.5}', 'Teleported')
        action(clients[0], f'LAND {y+1}')
    else:
        action(clients[0], 'GO')
    for client in clients:
        action(client, f'END {name}')
    game.command('data get entity TlmTest Health', 'has the following entity data:')
    if covered:
        game.command('fill 5 86 4 10 86 4 minecraft:air', 'Successfully filled')


def parse(work, who):
    raw = (work / (who + '.log')).read_text()
    rows = {}
    for phase in ('plain', 'altar'):
        for case in CASES:
            name = phase + '_' + case
            require(raw.count('TLM_WALK done WATCH ' + name + ' ') == raw.count('TLM_WALK done END ' + name + ' ') == 1, name)
            events = re.findall('TLM_WALK sound ' + name + r' minecraft:block\.(\S+) (\S+) (\S+) (\S+) (\S+) (\S+) (\S+)', raw)
            rows[name] = [(sound, source, vol, pitch) for sound, source, x, y, z, vol, pitch in events]
            print(who, name, rows[name])
    return rows


def validate(work):
    both = [parse(work, who) for who in ('tlmtest', 'tlmguest')]
    require(both[0] == both[1], 'Local and broadcast events differ')
    for name, events in both[0].items():
        if name.endswith('_walk'):
            expected = [('wool.step', 'PLAYERS', '0.15', '1.0')]
        elif name.endswith('_carpet'):
            expected = [('moss_carpet.step', 'PLAYERS', '0.135', '1.1'), ('wool.step', 'PLAYERS', '0.05', '0.8')]
        else:
            expected = [('wood.fall' if name.endswith('_oak') else 'wool.fall', 'PLAYERS', '0.5', '0.75')]
        repeats = 1 if '_fall_' in name else len(events) // len(expected)
        require(1 <= repeats <= 3 and events == expected * repeats, (name, events))
    print('PASS: both clients match plain beam, moss carpet and both landings')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'altar-')
    with server(work, cp, 'steps', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
        game.command('place template touhou_little_maid:altar_south 4 80 4', 'Loaded template')
        with ExitStack() as stack:
            clients = []
            for name, pos in [('TlmTest', '8 80 8'), ('TlmGuest', '8 80 9')]:
                client = stack.enter_context(launch_client(work, artifact, port, name, name, (), 'AltarWalkProbe'))
                client.expect(rf'Connecting to 127\.0\.0\.1, {port}\b', 100)
                game.expect(name + ' joined the game')
                game.command(f'tp {name} {pos}', 'Teleported')
                clients.append(client)
            for case in CASES:
                trial(game, clients, 'plain', case)
            game.command('tp TlmTest 8.5 80 6.5 180 0', 'Teleported')
            game.command(HAND + GOHEI, 'Replaced a slot')
            action(clients[0], 'USE ' + GOHEI)
            game.command('tick sprint 10', 'Sprint completed')
            game.command('data get block 8 85 4 StorageBlockStateId', 'minecraft:red_wool')
            game.command('data get block 4 82 6 StorageBlockStateId', 'minecraft:oak_log')
            game.send('clear TlmTest')
            for case in CASES:
                trial(game, clients, 'altar', case)
        game.command('list', 'There are 0 of a max')
    validate(work)


if __name__ == '__main__':
    run()
