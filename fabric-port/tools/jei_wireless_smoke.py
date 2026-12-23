"""Drag real JEI list entries into wireless IO filters; only the loopback client has JEI."""

import argparse
from contextlib import contextmanager

from jei_transfer_smoke import COMMON, actions, change_server, check_return, exercise, no_drops, round_trip
from menu_smoke import OWNER, WIRELESS, item_stack, place, setup
from smoke import (client_session, entity_data, inventory_count, prepare_server, require, server, verify)
from wireless_smoke import ACCESS, CHEST, GAP, HOME, POS, advance, check_samples, coords, endpoints, put


def drag(client, name, query, slot, expected=None, capture=False):
    actions(client, 'SEARCH ' + query, 'DRAG ' + name, f'MOVE {slot}')
    if capture:
        actions(client, 'SHOT dragging')
    actions(client, 'DROP', f'SLOT {slot} {expected or name} {3 if slot == 0 else 1}')


def configure(game, client):
    game.command(f'setblock {coords(CHEST)} minecraft:chest', 'Changed the block')
    place(game, 'hotbar.0', f'{WIRELESS}[{POS}=[I;9,80,9],'
          + ACCESS + '={dimension:"' + HOME + '",owner:' + OWNER + '}]')
    place(game, 'inventory.0', 'minecraft:diamond 3')
    place(game, 'hotbar.2', 'minecraft:gold_ingot 5')
    actions(client, 'WIRELESS', 'SLOT 0 diamond 3', 'SLOT 29 gold_ingot 5', 'SLOT 36 air 0')
    entries = [('diamond', '钻石'), ('emerald', '绿宝石'), ('iron_ingot', '铁锭'),
               ('coal', '煤炭'), ('redstone', '红石粉'), ('lapis_lazuli', '青金石'),
               ('amethyst_shard', '紫水晶碎片'), ('quartz', '下界石英'), ('gold_ingot', '金锭')]
    for i, (item, query) in enumerate(entries):
        drag(client, item, query, 36 + i, capture=i == 4)
    actions(client, 'SEARCH', 'SHOT nine', 'CLOSE')
    check_samples(game, 'Nine virtual markers')
    initial = item_stack(game, WIRELESS)
    require(all(initial.count(f'"minecraft:{item}"') == 1 for item, _ in entries), initial)
    expected = [f'SLOT {i + 36} {item} 1' for i, (item, _) in enumerate(entries)]
    actions(client, 'WIRELESS', *expected)
    drag(client, 'shulker_box', '潜影盒', 36, expected='diamond')
    drag(client, 'emerald', '绿宝石', 0, expected='diamond')
    actions(client, *expected)
    require(item_stack(game, WIRELESS) == initial, 'Invalid destination or prohibited stack changed markers')
    drag(client, 'copper_ingot', '铜锭', 44)
    actions(client, 'CLICK 40', 'SLOT 40 air 0', 'SEARCH', 'SHOT filtered', 'CLOSE', 'WIRELESS',
            *expected[:4], 'SLOT 40 air 0', *expected[5:8], 'SLOT 44 copper_ingot 1', 'CLOSE')
    check_samples(game, 'Replaced and cleared markers')
    require(inventory_count(game, WIRELESS) == 1 and inventory_count(game, 'minecraft:redstone') == 0,
            'Clearing filter gave a real item')
    actions(client, 'WEAR', 'BAUBLES', 'ACCESSORY 27', 'TAKE 27', 'ACCESSORY 42', 'SLOT 27 air 0')
    require(inventory_count(game, WIRELESS) == 0, 'Duplicate after equipping')
    for i, (item, count) in enumerate([('diamond', 7), ('gold_ingot', 4), ('copper_ingot', 6), ('redstone', 9)]):
        put(game, CHEST, i, item, count)
    advance(game, 210)
    endpoints(game, CHEST, {'diamond': 7, 'gold_ingot': 4, 'copper_ingot': 6, 'redstone': 9}, {}, print, 'Viewing')
    actions(client, 'CLOSE')
    check_samples(game, 'Equipped')
    return entity_data(game, GAP)


@contextmanager
def visit(work, artifact, port, game, home, maid):
    if home is None:
        with client_session(work, artifact, port, game, 'TRANSFER', extras=(COMMON[-1],), probe='JeiTransferProbe') as client:
            yield client
        return
    original, original_port, client = home
    identity = entity_data(original, 'UUID')
    require(maid != identity, 'Wireless world must be independent')
    change_server(client, original, game, port)
    actions(client, 'CATALOG')
    yield client
    change_server(client, game, original, original_port)
    check_return(original, client, identity)


def wireless(artifact, home=None):
    work, port, cp = prepare_server(artifact, 'jei-transfer-')
    with server(work, cp, 'initial', port) as game:
        maid = setup(game)
        with visit(work, artifact, port, game, home, maid) as client:
            worn = configure(game, client)
            advance(game, 210)
            endpoints(game, CHEST, {'gold_ingot': 4, 'redstone': 9}, {'diamond': 7, 'copper_ingot': 6}, print, 'Filtered')
            check_samples(game, 'After delivery')
    with server(work, cp, 'reloaded', port) as game:
        advance(game, 210)
        require(entity_data(game, 'UUID') == maid and entity_data(game, 'Owner') == OWNER
                and entity_data(game, GAP) == worn, 'Lost binding or markers')
        put(game, CHEST, 4, 'lapis_lazuli', 2)
        advance(game, 210)
        endpoints(game, CHEST, {'gold_ingot': 4, 'redstone': 9},
                  {'diamond': 7, 'copper_ingot': 6, 'lapis_lazuli': 2}, print, 'After restart')
        no_drops(game)
    print('PASS: JEI drag, invalid targets, replace, clear, equip, delivery and restart without server JEI')


def both_trips(artifact, game, port, owner):
    round_trip(artifact, game, port, owner)
    wireless(artifact, (game, port, owner))


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--round-trip', action='store_true', help='Reuse the transfer test clients across three worlds')
    if parser.parse_args().round_trip:
        exercise(trip=both_trips)
    else:
        wireless(verify())


if __name__ == '__main__':
    run()
