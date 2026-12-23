"""Check attack interception before two ordered bauble slots with real arrows and two clients."""
from menu_smoke import actions, place, setup
from nimble_break_smoke import ARROW, CLOTH, NEIGHBOR, ORIGIN, SLOTS, deflect, shoot
from nimble_owner_smoke import advancement
from smoke import (MAID, TestClients, client_session, entity_data, inventory_count, prepare_server,
                   require, server, verify)
from storage_transfer import count
from utility_smoke import step

GUARD = 'touhou_little_maid:projectile_protect_bauble'
LOADOUT = [(GUARD, 63), (GUARD, 62), (CLOTH, 63), (NEIGHBOR, 0)]


def check(game, shot):
    health = float(entity_data(game, 'Health').rstrip('f'))
    require(health == (20 if shot < 5 else 18), f'Arrow {shot}: unexpected health {health}')
    for slot, (item, damage) in enumerate(LOADOUT):
        stack = entity_data(game, f'{SLOTS}[{slot}]')
        if shot >= (2, 4, 1, 6)[slot]:
            require(stack == '{}', f'Arrow {shot}: expected empty {slot}, got {stack}')
        else:
            wear = damage + int(shot == 3 and slot == 1)
            require(item in stack and 'count: 1' in stack and (f'"minecraft:damage": {wear}' in stack if wear
                    else 'minecraft:damage' not in stack), f'Arrow {shot}: bad stack {stack}')
    advancement(game, shot >= 1)
    for player in ('TlmTest', 'TlmGuest'):
        expected = str(shot >= 2 and player == 'TlmTest').lower()
        result = game.command('execute if entity @a[name=' + player + ',advancements={'
                              'touhou_little_maid:maid_base/use_protect_bauble=' + expected + '}]',
                              r'Test passed. Count: (\d+)|Test failed|Incorrect argument')
        require(result[1] == '1', 'Wrong protection advancement: ' + player)
    print('PROTECT arrow', shot, 'HP', health, 'owner-only dodge/protect', shot >= 1, shot >= 2)
    return health


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'menus-')
    with TestClients() as clients, server(work, cp, 'arrows', port, clients=clients) as game:
        uid = setup(game)
        with client_session(work, artifact, port, game, 'MENU_OWNER') as player, \
                client_session(work, artifact, port, game, 'MENU_GUEST'):
            game.command('clear TlmTest', 'Removed|No items were found')
            for i, (item, damage) in enumerate(LOADOUT):
                place(game, f'inventory.{i}', item + (f'[minecraft:damage={damage}]' if damage else ''))
            actions(player, 'OPEN', 'SCREEN MAIN 48', 'BAUBLES', 'SCREEN BAUBLE 52')
            for i, (item, _) in enumerate(LOADOUT):
                actions(player, f'INPUT QUICK_MOVE {i}', f'SLOT {42 + i} 1 {item}')
            actions(player, 'ESC', 'CLOSED')
            game.command('tick freeze', 'The game is frozen')
            check(game, 0)
            for shot in range(1, 6):
                if shot == 1:
                    # A return hit must not spend a guard before we measure the first interception.
                    print('DEFLECT', *deflect(game))
                    game.command('kill ' + ARROW, 'Killed')
                else:
                    shoot(game, 'arrow')
                    step(game, 2)
                    require(not count(game, ARROW), f'Arrow {shot} did not land')
                hp = check(game, shot)
                game.command(f'tp {MAID} {ORIGIN}', 'Teleported')
                if shot < 5:
                    step(game, 33)
        with client_session(work, artifact, port, game, 'MENU_OWNER') as player:
            actions(player, 'OPEN', 'SCREEN MAIN 48', 'BAUBLES', 'SCREEN BAUBLE 52',
                    'SLOT 42 0', 'SLOT 43 0', 'SLOT 44 0', 'SLOT 45 1 ' + NEIGHBOR, 'ESC', 'CLOSED')
            require(uid == entity_data(game, 'UUID') and float(entity_data(game, 'Health').rstrip('f')) == hp,
                    'Maid changed on reconnect')
            for item in (CLOTH, GUARD, NEIGHBOR):
                require(inventory_count(game, item) == 0, 'Duplicate bauble')
    print('PASS: cloth first, two projectile slots, neighbor, fifth arrow damages, owner-only advancements, reconnect')


if __name__ == '__main__':
    run()
