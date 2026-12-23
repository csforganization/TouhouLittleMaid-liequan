"""Exercise both real bauble buttons with a live, distant-but-valid and dismissed owner menu."""

import shutil

from appearance_smoke import BASE, NEAR, change, closed, hold, observe, spawn, state
from menu_smoke import BAUBLE, OWNER, actions
from smoke import (TestClients, build_probe, client_session, entity_data, entity_data_for, inventory_count,
                   prepare_entity_chunk, prepare_server, require, server, verify)
from switcher_view_smoke import press

MAIN = 'EmptyBackpackContainerScreen'
BAUBLES = 'BaubleContainerScreen'
MENUS = {MAIN: 'EmptyBackpackContainer', BAUBLES: 'BaubleContainer', 'none': 'InventoryMenu'}


def check(game, player, entity_id, shift):
    local, remote = state(player), observe(game)
    page = local['screen']
    require(local['menu'] == MENUS[page] and local['owned'] == 'true' and local['mode'] == 'SURVIVAL'
            and local['id'] == remote['id'] == entity_id and local['profile'] == remote['profile'] == BASE
            and float(local['x']) - float(local['target']) == shift, 'Menu, maid or distance mismatch')
    require((remote['open'], remote['paused']) == (('0', 'false') if page == 'none' else ('1', 'true')),
            'Server state disagrees with screen')
    return page


def navigation(game, player, guest):
    failures = []
    press(player, 'EMPTY_SLOT')
    entity_id = observe(game)['id']
    saved = entity_data(game, 'MaidBaubleInventory')
    require(saved.count(BAUBLE) == 1 and inventory_count(game, BAUBLE) == 0, 'Expected one equipped totem')
    for mode in ('near', 'six', 'closed'):
        shift = 6 if mode == 'six' else 0
        for start, end in ((MAIN, BAUBLES), (BAUBLES, MAIN)):
            game.command('tp TlmTest ' + NEAR, 'Teleported')
            press(player, 'MAID_OPEN')
            if start == BAUBLES:
                press(player, 'MAID_BAUBLE')
            require(check(game, player, entity_id, 0) == start, 'Wrong starting screen')
            if mode == 'six':
                game.command('tp TlmTest 14.5 80 8.5', 'Teleported')
                require(check(game, player, entity_id, shift) == start, 'Valid menu lost at six blocks')
            if mode == 'closed':
                hold(player)
                change(game, 'closed', None)
            press(player, 'MAID_BAUBLE')
            result = check(game, player, entity_id, shift)
            expected = 'none' if mode == 'closed' else end
            print('BAUBLE', mode, start, '->', result, 'expected', expected, 'id', entity_id)
            if result != expected:
                failures.append((mode, start, result))
            if result != 'none':
                press(player, 'MAID_CLOSE', 'CLOSED')
            require(closed(game, player), 'Menu remained open')
            other = state(guest)
            require(other['id'] == entity_id and other['owned'] == 'false' and other['screen'] == 'none'
                    and other['menu'] == 'InventoryMenu', 'Unexpected guest state')
            require(entity_data(game, 'MaidBaubleInventory') == saved and inventory_count(game, BAUBLE) == 0,
                    'Bauble inventory changed during navigation')
    return failures


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'switcher-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'AppearanceProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/appearance-probe.jar')
    with TestClients() as clients, server(work, cp, 'navigation', port, clients=clients) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
        spawn(game, OWNER)
        with client_session(work, artifact, port, game, 'MENU_OWNER') as player:
            require(entity_data_for(game, 'TlmTest', 'UUID') == OWNER, 'Wrong owner')
            game.command('clear TlmTest', 'Removed|No items were found')
            game.command('item replace entity TlmTest inventory.0 with ' + BAUBLE, 'Replaced a slot')
            actions(player, 'OPEN', 'SCREEN MAIN 48', 'BAUBLES', 'SCREEN BAUBLE 52', 'INPUT QUICK_MOVE 0',
                    'SLOT 42 1', 'ESC', 'CLOSED')
        with client_session(work, artifact, port, game, 'SWITCHER') as player, \
                client_session(work, artifact, port, game, 'SWITCHER_GUEST') as guest:
            failures = navigation(game, player, guest)
        with client_session(work, artifact, port, game, 'MENU_OWNER') as player:
            actions(player, 'OPEN', 'SCREEN MAIN 48', 'BAUBLES', 'SCREEN BAUBLE 52', 'SLOT 42 1',
                    'INPUT QUICK_MOVE 42', 'SLOT 42 0', 'ESC', 'CLOSED')
            require(inventory_count(game, BAUBLE) == 1 and BAUBLE not in entity_data(game, 'MaidBaubleInventory'),
                    'Equipped totem was not returned exactly once')
        require(clients.sessions == 4 and len(clients.players) == 2, 'Client reuse failed')
    print('BAUBLE one totem equipped, unchanged through six cases and returned once')
    require(not failures, f'Bauble navigation differences: {failures}')
    print('PASS: both bauble buttons, near, six blocks and delayed after server close')


if __name__ == '__main__':
    run()
