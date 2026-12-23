"""Equip from an owner's real menu; break near a second player and reconnect."""
from menu_smoke import actions, place, setup
from nimble_break_smoke import CLOTH, ORIGIN, SLOTS, shoot
from smoke import (MAID, TestClients, client_session, entity_data, inventory_count, prepare_server,
                   require, server, verify)


def advancement(game, owner):
    for player in ('TlmTest', 'TlmGuest'):
        expected = str(owner and player == 'TlmTest').lower()
        result = game.command('execute if entity @a[name=' + player + ',advancements={'
                              'touhou_little_maid:maid_base/use_nimble_fabric=' + expected + '}]',
                              r'Test passed. Count: (\d+)|Test failed|Incorrect argument')
        require(result[1] == '1', 'Unexpected advancement: ' + player)
        print('NIMBLE advancement', player, expected)


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'menus-')
    with TestClients() as clients, server(work, cp, 'owners', port, clients=clients) as game:
        uid = setup(game)
        with client_session(work, artifact, port, game, 'MENU_OWNER') as player, \
                client_session(work, artifact, port, game, 'MENU_GUEST'):
            game.command('clear TlmTest', 'Removed|No items were found')
            place(game, 'inventory.0', CLOTH + '[minecraft:damage=63]')
            actions(player, 'OPEN', 'SCREEN MAIN 48', 'BAUBLES', 'SCREEN BAUBLE 52', 'INPUT QUICK_MOVE 0',
                    'SLOT 42 1 ' + CLOTH, 'ESC', 'CLOSED')
            require('"minecraft:damage": 63' in entity_data(game, SLOTS + '[0]'), 'Wrong durability')
            advancement(game, False)
            shoot(game, 'wind_charge')
            game.command('tick sprint 35', 'Sprint completed')
            require(CLOTH not in entity_data(game, SLOTS) and entity_data(game, 'Health') == '20.0f',
                    'Last use failed')
            advancement(game, True)
            game.command(f'tp {MAID} {ORIGIN}', 'Teleported')
        with client_session(work, artifact, port, game, 'MENU_OWNER') as player:
            actions(player, 'OPEN', 'SCREEN MAIN 48', 'BAUBLES', 'SCREEN BAUBLE 52', 'SLOT 42 0', 'ESC', 'CLOSED')
            require(entity_data(game, 'UUID') == uid and inventory_count(game, CLOTH) == 0, 'Wrong maid or duplicate')
    print('PASS: owner equipped final use, wind charge, nearby guest, owner-only advancement, reconnect empty')


if __name__ == '__main__':
    run()
