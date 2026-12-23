"""Prepare a real GUI rebind check; requires a private Xvfb client and is intentionally not a packet/NBT test."""

import re
import struct
from uuid import UUID

from smoke import (TestClients, build_probe, client_runtime, client_session, entity_data_for, fabric,
                   inventory_count, prepare_server, require, server, verify)
from switcher_smoke import BLOCK, POS, UID, matches, put
from switcher_view_smoke import HAND, OWNER, press

MAID2 = '[I; 0, 0, 0, 6502]'
MAID1_TEXT = str(UUID(int=6501))
MAID2_TEXT = str(UUID(int=6502))


def uuid_text(raw):
    return str(UUID(bytes=struct.pack('>4i', *map(int, raw[3:-1].split(',')))))


def item_uuid(game, label='item'):
    raw = game.command('data get entity TlmTest SelectedItem', r'has the following entity data: (.*)')[1]
    require(raw.count('"touhou_little_maid:storage_data"') == 1 and f'EntityUuid: {MAID2}' in raw,
            f'{label}: stale or malformed component: {raw}')
    print(label, raw, flush=True)


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'switcher-')
    api, = (work / 'server/mods').glob('fabric-api-*.jar')
    build_probe(work, [*fabric('client'), *client_runtime()[1]], api, artifact)
    with TestClients() as clients, server(work, cp, 'rebind', port, clients=clients) as game:
        game.command('forceload add 0 0 31 15', 'to be force loaded')
        game.command('fill 0 79 0 31 79 15 stone', 'Successfully filled')
        with client_session(work, artifact, port, game, 'SWITCHER') as client:
            owner = entity_data_for(game, 'TlmTest', 'UUID')
            game.command('summon touhou_little_maid:maid 13.5 80 6.5 '
                         f'{{Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b,Owner:{owner},UUID:[I;0,0,0,6501]}}', 'Summoned new')
            game.command('summon touhou_little_maid:maid 13.5 80 10.5 '
                         f'{{Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b,Owner:{owner},UUID:[I;0,0,0,6502]}}', 'Summoned new')
            game.command('item replace entity TlmTest weapon.mainhand with ' + BLOCK, 'Replaced a slot')
            game.command('tp TlmTest 15.5 80 6.5 0 20', 'Teleported')
            press(client, 'BIND')
            game.command('tick sprint 10', 'Sprint completed')
            press(client, 'ITEM')
            client.expect(r'TLM_SWITCH item ' + re.escape(MAID1_TEXT), 15)
            press(client, 'PLACE')
            game.command('tick sprint 10', 'Sprint completed')
            require(matches(game, f'block {POS} {BLOCK}'), 'Initial bound switcher was not placed')
            put(game, POS, 'air destroy')
            game.command('tp TlmTest 15.5 80 8.5', 'Teleported')
            game.command('tick sprint 40', 'Sprint completed')
            require(inventory_count(game, BLOCK) == 1, 'Bound switcher was not picked up')
            game.command('tp TlmTest 13.5 80 10.5', 'Teleported')
            press(client, 'BIND2', 'ITEM')
            client.expect(r'TLM_SWITCH item ' + re.escape(MAID2_TEXT), 15)
            item_uuid(game, 'server after rebind')
            guest_uuid = uuid_text(game.command('data get entity TlmTest UUID', r'has the following entity data: (.*)')[1])
            with client_session(work, artifact, port, game, 'SWITCHER_GUEST') as guest:
                press(guest, 'WATCH_ITEM ' + guest_uuid)
                guest.expect(r'TLM_SWITCH watch-item ' + re.escape(MAID2_TEXT), 15)
            game.command('tp TlmTest 15.5 80 6.5 0 20', 'Teleported')
            game.command('tick sprint 10', 'Sprint completed')
            press(client, 'PLACE')
            game.command('tick sprint 10', 'Sprint completed')
            raw = game.command(f'data get block {POS}', r'has the following block data: (.*)')[1]
            require(f'EntityUuid: {MAID2}' in raw and 'storage_data' not in raw, 'Placed block kept old UUID: ' + raw)
            print('placed rebind', raw, flush=True)
            print('PASS: real bind, pickup, rebind, placement and late observer pairing', flush=True)


if __name__ == '__main__':
    run()
