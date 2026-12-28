"""Right-click into a maid slot via the real container protocol, with or without Quick Shulker."""
import argparse
import json

from menu_smoke import actions, setup
from pack_fixture import stage_pack
from smoke import (MAID, TestClients, client_session, entity_data, entity_data_for, launch_client,
                   prepare_entity_chunk, prepare_server, require, server, verify)


class BoxClients(TestClients):
    def __init__(self, extras):
        super().__init__()
        self.extras = extras

    def connect(self, work, artifact, port, name, scenario):
        if name not in self.players:
            self.players[name] = self.enter_context(launch_client(work, artifact, port, name, scenario, self.extras, 'SessionProbe'))
        else:
            self.players[name].send(scenario)
        self.sessions += 1
        return self.players[name]


def fill(game, stacks):
    game.command('data merge entity ' + MAID + ' {MaidInventory:{stacks:' + json.dumps(stacks) +
                 '},MaidBaubleInventory:{stacks:[{id:"touhou_little_maid:inventory_astrolabe",count:1}]}}', 'Modified entity data')


def check(game, item, count):
    bag = entity_data(game, 'MaidInventory.stacks')
    require(bag.count('minecraft:' + item) == 1 and f'count: {count}' in bag, 'Missing or duplicate item: ' + bag)
    players = entity_data_for(game, 'TlmTest', 'Inventory')
    require(item not in players and 'shulker_box' not in players, 'Unexpected player copy')
    require(game.command('execute if entity @e[type=item]', 'Test passed|Test failed')[0] == 'Test failed', 'Dropped item')
    return bag


def more_clicks(client, game, vanilla):
    # A bundle in the display slot must support in-place mutations even without Quick Shulker.
    fill(game, [{}, {'id': 'minecraft:emerald', 'count': 29}, {}, {}, {}, {'id': 'minecraft:bundle', 'count': 1}])
    actions(client, 'OPEN', 'SCREEN MAIN 48', 'CONTENTS 43=minecraft:emerald*29 47=minecraft:bundle*1',
            'INPUT PICKUP 43', 'INPUT PICKUP 47', 'CONTENTS 47=minecraft:bundle*1 47.in=minecraft:emerald*29',
            'ESC', 'CLOSED')
    check(game, 'emerald', 29)
    if vanilla:
        return
    # Exactly four spaces in the box. The remainder must stay on the cursor.
    items = [{'slot': i, 'item': {'id': 'minecraft:stone', 'count': 64}} for i in range(26)]
    items.append({'slot': 26, 'item': {'id': 'minecraft:diamond', 'count': 60}})
    box = {'id': 'minecraft:blue_shulker_box', 'count': 1, 'components': {'minecraft:container': items}}
    fill(game, [box, {'id': 'minecraft:diamond', 'count': 11}])
    full = ' 42=minecraft:blue_shulker_box*1' + ' 42.in=minecraft:stone*64' * 26 + ' 42.in=minecraft:diamond*64'
    actions(client, 'OPEN', 'SCREEN MAIN 48', 'SLOT 43 11 minecraft:diamond', 'INPUT PICKUP 43',
            'INPUT PICKUP 42 1', 'CONTENTS cursor=minecraft:diamond*7' + full,
            'INPUT PICKUP 43', 'CONTENTS' + full + ' 43=minecraft:diamond*7', 'ESC', 'CLOSED')
    require(entity_data(game, 'MaidInventory.stacks[0].components."minecraft:container"[26].item.count') == '64'
            and entity_data(game, 'MaidInventory.stacks[1].count') == '7', 'Partial transfer mismatch')
    # Move in the other direction, then take from the box into an empty slot.
    fill(game, [{'id': 'minecraft:shulker_box', 'count': 1}, {'id': 'minecraft:iron_ingot', 'count': 19}])
    actions(client, 'OPEN', 'SCREEN MAIN 48', 'SLOT 43 19 minecraft:iron_ingot', 'INPUT PICKUP 42',
            'INPUT PICKUP 43 1', 'INPUT PICKUP 42', 'CONTENTS 42=minecraft:shulker_box*1 42.in=minecraft:iron_ingot*19',
            'INPUT PICKUP 42', 'INPUT PICKUP 44 1', 'INPUT PICKUP 42',
            'CONTENTS 42=minecraft:shulker_box*1 44=minecraft:iron_ingot*19', 'ESC', 'CLOSED')
    check(game, 'iron_ingot', 19)


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--vanilla', action='store_true')
    vanilla = parser.parse_args().vanilla
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'maid-box-')
    extras = [] if vanilla else stage_pack(work / 'server/mods', ('quickshulker-',))
    print('Mode', 'vanilla' if vanilla else 'Quick Shulker')
    with BoxClients(extras) as clients:
        with server(work, cp, 'boxes', port, clients=clients) as game:
            setup(game)
            box = {'id': 'minecraft:blue_shulker_box', 'count': 1}
            with client_session(work, artifact, port, game, 'MENU_BOXES') as client:
                game.command('clear TlmTest', 'Removed|No items were found')
                # Keep periodic storage from pre-stacking the four open spaces before the menu opens.
                game.command('tick freeze', 'frozen')
                more_clicks(client, game, vanilla)
                fill(game, [box, {'id': 'minecraft:diamond', 'count': 37}])
                actions(client, 'OPEN', 'SCREEN MAIN 48', 'CONTENTS 42=minecraft:blue_shulker_box*1 43=minecraft:diamond*37',
                        'INPUT PICKUP 43', 'CONTENTS cursor=minecraft:diamond*37 42=minecraft:blue_shulker_box*1',
                        'INPUT PICKUP 42 1')
                if vanilla:
                    actions(client, 'INPUT PICKUP 43', 'CONTENTS 42=minecraft:diamond*37 43=minecraft:blue_shulker_box*1')
                else:
                    actions(client, 'CONTENTS 42=minecraft:blue_shulker_box*1 42.in=minecraft:diamond*37')
                actions(client, 'ESC', 'CLOSED')
                saved = check(game, 'diamond', 37)
                game.command('tick unfreeze', 'running')
            with client_session(work, artifact, port, game, 'MENU_BOXES') as client:
                actions(client, 'OPEN', 'SCREEN MAIN 48', 'ESC', 'CLOSED')
                require(check(game, 'diamond', 37) == saved, 'Rejoin mismatch')
        with server(work, cp, 'reload', port, clients=clients) as game:
            prepare_entity_chunk(game)
            with client_session(work, artifact, port, game, 'MENU_BOXES') as client:
                actions(client, 'OPEN', 'SCREEN MAIN 48', 'ESC', 'CLOSED')
                require(check(game, 'diamond', 37) == saved, 'Restart mismatch')
    print('PASS cursor, maid and player inventories, no drops, reconnect and restart')


if __name__ == '__main__':
    run()
