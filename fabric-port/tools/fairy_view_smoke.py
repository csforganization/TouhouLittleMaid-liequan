"""Two connected clients use named eggs in different hands and compare synchronized offspring."""
import struct
import uuid

from fairy_egg_smoke import normal_difficulty
from smoke import (TestClients, client_session, entity_data_for, prepare_entity_chunk, prepare_server,
                   require, server, verify)

EGG = 'touhou_little_maid:fairy_spawn_egg'
FAIRY = 'touhou_little_maid:fairy'


def read_child(game, clients, name):
    target = f'@e[type={FAIRY},name={name},limit=1]'
    data = lambda key: entity_data_for(game, target, key)
    identity = uuid.UUID(bytes=struct.pack('>4i', *map(int, data('UUID')[3:-1].split(','))))
    variant = int(data('FairyType'))
    require(0 <= variant < 18 and data('IsBaby') == '1b' and 'minecraft:random_spawn_bonus' in data('attributes'),
            'Server child lacks spawn data')
    for client in clients:
        row = client.command(f'read {name} {variant}', rf'TLM_EGG_VIEW {name} ([\da-f-]+) (\d+) (\S+)')
        require(row.groups() == (str(identity), str(variant), '1.125'), 'Different client child data')
    return identity, variant


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'menus-')
    normal_difficulty(work / 'server')
    saved = {}
    with TestClients() as clients:
        for stage in ('eggs', 'reload'):
            with server(work, cp, stage, port, clients=clients) as game:
                if stage == 'eggs':
                    game.command('forceload add 0 0', 'to be force loaded')
                prepare_entity_chunk(game)
                if stage == 'eggs':
                    game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
                    game.command(f'summon {FAIRY} 8.5 80 8.5 ' + '{CustomName:"Parent",NoAI:1b,PersistenceRequired:1b,FairyType:5}',
                                 'Summoned new')
                with client_session(work, artifact, port, game, 'FAIRY_FIRST') as first, \
                        client_session(work, artifact, port, game, 'FAIRY_GUEST') as second:
                    if stage == 'eggs':
                        game.command('gamemode creative TlmGuest', 'Creative Mode')
                    for player, client, name, slot, hand, count in [
                            ('TlmTest', first, 'Rose', 'mainhand', 'MAIN_HAND', 1),
                            ('TlmGuest', second, 'Mint', 'offhand', 'OFF_HAND', 2)]:
                        if stage == 'eggs':
                            game.command(f'item replace entity {player} weapon.{slot} with {EGG}[minecraft:custom_name="{name}"] 2',
                                         'Replaced a slot')
                            client.command('use Parent ' + hand, 'TLM_EGG_USE ' + hand)
                            target = f'@e[type={FAIRY},name={name},limit=1]'
                            for _ in range(40):
                                if game.command('execute if entity ' + target, 'Test passed|Test failed')[0] == 'Test passed':
                                    break
                            else:
                                raise AssertionError('Child not created: ' + name)
                            game.command(f'data merge entity {target} ' + '{NoAI:1b,PersistenceRequired:1b}', 'Modified entity data')
                            game.command(f'tp {target} {4 if count == 1 else 12} 80 6', 'Teleported')
                        row = read_child(game, [first, second], name)
                        if stage == 'eggs':
                            saved[name] = row
                        require(saved[name] == row, 'Child changed after restart')
                        found = game.command(f'clear {player} {EGG} 0', r'Found (\d+) matching item|No items were found')
                        require(found[1] == str(count), 'Wrong egg consumption')
                    require(game.command(f'execute if entity @e[type={FAIRY}]', r'Test passed. Count: (\d+)')[1] == '3',
                            'Unexpected offspring count')
    print('PASS: two players, survival and creative, named offspring synchronized before and after restart')


if __name__ == '__main__':
    run()
