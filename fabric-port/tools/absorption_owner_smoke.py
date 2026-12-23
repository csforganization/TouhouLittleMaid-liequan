"""Compare a real owner and guest as damage sources, including persisted player statistics."""
import json

from menu_smoke import OWNER, setup
from smoke import (MAID, TestClients, client_session, entity_data_for, prepare_server, require, server, verify)

OTHER = '@e[type=touhou_little_maid:maid,tag=visitor_hit,limit=1]'
USERS = [('TlmTest', 'c6de4cbd-59ca-3417-af5a-6760e70d8788', 20),
         ('TlmGuest', '659272d8-577c-3cc8-979c-3992c68c84f2', 40)]


def inspect(world):
    for name, uid, expected in USERS:
        path = world / 'players/stats' / (uid + '.json')
        stats = json.loads(path.read_text())['stats']['minecraft:custom']
        actual = stats.get('minecraft:damage_dealt_absorbed', 0)
        require(actual == expected, f'{name}: {actual} instead of {expected}')
        print('ABSORBED', name, actual)


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'menus-')
    with TestClients() as clients, server(work, cp, 'absorb', port, clients=clients) as game:
        setup(game)
        game.command('summon touhou_little_maid:maid 12.5 80 8.5 {Tags:["visitor_hit"],NoAI:1b,'
                     'PersistenceRequired:1b,Owner:' + OWNER + '}', 'Summoned new')
        with client_session(work, artifact, port, game, 'MENU_OWNER'), \
                client_session(work, artifact, port, game, 'MENU_GUEST'):
            game.command('tick freeze', 'The game is frozen')
            for target, actor, health, shield in [(MAID, 'TlmTest', '20.0f', '2.0f'),
                                                   (OTHER, 'TlmGuest', '12.0f', '0.0f')]:
                require(entity_data_for(game, target, 'Owner') == OWNER, 'Owner changed')
                game.command(f'effect give {target} minecraft:absorption 60 0 true', 'Applied effect')
                require(entity_data_for(game, target, 'AbsorptionAmount') == '4.0f', 'Missing absorption')
                game.command(f'damage {target} 12 minecraft:player_attack by {actor}', r'Applied .* damage')
                require(entity_data_for(game, target, 'Health') == health, 'Incorrect health for ' + actor)
                require(entity_data_for(game, target, 'AbsorptionAmount') == shield, 'Incorrect shield for ' + actor)
                print('SOURCE', actor, '12 HP', health, 'shield', shield)
    inspect(work / 'server/world')
    print('PASS: owner cap, guest full attack, saved statistics separated')


if __name__ == '__main__':
    run()
