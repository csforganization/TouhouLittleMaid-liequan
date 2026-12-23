"""Survival mining with an open draft, pickup, replacement and legacy nested item import."""

import json
import re

from smoke import (HAND, TestClients, build_probe, client_runtime, client_session, entity_data_for, fabric,
                   inventory_count, prepare_entity_chunk, prepare_server, require, server, verify)
from switcher_rebind_smoke import MAID1_TEXT, MAID2, uuid_text
from switcher_smoke import BLOCK, LEFT, MODES, POS, POWER, UID, block_data, index, matches, mode_list, put
from switcher_view_smoke import OWNER, STORAGE, close, place, press, single, view

GUEST = '18.5 80 8.5 90 20'
COMPONENT = 'touhou_little_maid:storage_data'
SEED = [('hakurei_reimu', 'Seed', 'north', 180)]
# Same nesting as the old Fabric drops, but conflicting values make stale reads observable.
STALE = ('{EntityUuid:' + MAID2 + ',ListIndex:0,InfoList:' + mode_list(MODES[2:]) + '}')
LEGACY = ('{components:{"' + COMPONENT + '":' + STALE + '},EntityUuid:' + UID
          + ',ListIndex:1,InfoList:' + mode_list(MODES[:2]) + '}')
LEGACY_ITEM = f'{BLOCK}[{COMPONENT}={LEGACY}]'


def check_stack(raw):
    require(f'id: "{BLOCK}"' in raw and re.search(r'\bcount: 1\b', raw) and raw.count(COMPONENT) == 1
            and 'Powered:' not in raw and index(raw, SEED) == 0, 'Unexpected mined stack: ' + raw)


def check_counts(game, held, ground):
    count = game.command('execute if entity @e[type=item]', r'Test passed. Count: (\d+)|Test failed')
    require(int(count[1] or 0) == ground and inventory_count(game, BLOCK) == held
            and not matches(game, f'data entity TlmGuest Inventory[{{id:"{BLOCK}"}}]'),
            f'Expected owner={held}, guest=0, ground={ground}')


def mine_and_replace(game, owner, guest):
    press(owner, 'OPEN', 'ADD', 'ROW 0', 'NAME Seed', 'SAVE')
    close(owner)
    require(single(game) == 'Seed', 'Initial save missing')
    # Keep both players out of pickup range. The guest faces the exposed east side.
    game.command('tp TlmTest 15.5 80 5.5 0 20', 'Teleported')
    put(game, LEFT, POWER)
    press(owner, 'OPEN', 'ROW 0', 'NAME Draft')
    require(view(owner, 'before-break') == ('Draft:north', '[0]', '[Seed:north]'), 'Draft leaked before mining')
    require(matches(game, f'block {POS} {BLOCK}{{Powered:1b}}') and index(block_data(game), SEED) == 0,
            'Expected a powered, saved switcher')
    check_counts(game, 0, 0)
    guest.send('BREAK')
    guest.expect(r'TLM_SWITCH mining start survival empty hand face=east step=\S+', 15)
    # Hardness 50 takes ~1,500 client ticks by hand. Server sprint does not advance client input.
    for stage in range(10):
        guest.expect(rf'TLM_SWITCH mining stage={stage} ticks=\d+$', 25)
    guest.expect(r'TLM_SWITCH mining air ticks=\d+$', 25)
    guest.expect('TLM_SWITCH input BREAK$', 5)
    press(owner, 'CLOSED')  # No Esc: the block entity disappeared under the open draft.
    require(matches(game, f'block {POS} air'), 'Server did not remove the switcher')
    check_counts(game, 0, 1)
    dropped = entity_data_for(game, '@e[type=item,x=15.5,y=80,z=8.5,distance=..2,limit=1]', 'Item')
    check_stack(dropped)
    print('survival drop', dropped, flush=True)
    put(game, LEFT, 'air')
    game.command('tp TlmTest 15.5 80 8.5', 'Teleported')
    game.command('tick sprint 40', 'Sprint completed')
    check_counts(game, 1, 0)
    check_stack(entity_data_for(game, 'TlmTest', 'SelectedItem'))
    game.command('tp TlmTest ' + OWNER, 'Teleported')
    place(game, owner)
    check_counts(game, 0, 0)
    raw = block_data(game)
    require(single(game) == 'Seed' and COMPONENT not in raw and index(raw, SEED) == 0, 'Wrong replacement: ' + raw)
    for client in (owner, guest):
        press(client, 'OPEN', 'ROW 0')
        require(view(client, 'replaced') == ('Seed:north', '[0]', '[Seed:north]'), 'Stale draft after placement')
        close(client)


def import_legacy(game, owner, guest):
    # A separate fixture, not a second mining test. Replace must leave no loose items.
    put(game, POS, 'air replace')
    check_counts(game, 0, 0)
    game.command(HAND + LEGACY_ITEM, 'Replaced a slot')
    raw = entity_data_for(game, 'TlmTest', 'SelectedItem')
    print('legacy input', raw, flush=True)
    require(raw.count(COMPONENT) == 2 and f'EntityUuid: {MAID2}' in raw
            and entity_data_for(game, 'TlmTest', STORAGE + f'.components."{COMPONENT}".EntityUuid') == MAID2,
            'Missing nested legacy data')
    press(owner, 'ITEM')
    owner.expect('TLM_SWITCH item ' + re.escape(MAID1_TEXT) + '$', 15)
    place(game, owner)
    check_counts(game, 0, 0)
    for client in (owner, guest):
        press(client, 'OPEN', 'ROW 1')
        require(view(client, 'imported') == ('Beta:west', '[0, 1]', '[Alpha:south, Beta:west]'), 'Stale legacy GUI')
        close(client)
    raw = block_data(game)
    require(COMPONENT not in raw and index(raw, MODES[:2]) == 1 and 'Powered: 0b' in raw,
            'Legacy configuration was not normalized: ' + raw)
    print('legacy placed', raw, flush=True)


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'switcher-player-')
    api, = (work / 'server/mods').glob('fabric-api-*.jar')
    build_probe(work, [*fabric('client'), *client_runtime()[1]], api, artifact)
    with TestClients() as clients, server(work, cp, 'player', port, clients=clients) as game:
        game.command('forceload add 0 0 31 15', 'to be force loaded')
        prepare_entity_chunk(game, POS)
        game.command('fill 0 79 0 31 79 15 stone', 'Successfully filled')
        with client_session(work, artifact, port, game, 'SWITCHER') as owner, \
                client_session(work, artifact, port, game, 'SWITCHER_GUEST') as guest:
            owner_uuid = entity_data_for(game, 'TlmTest', 'UUID')
            guest_uuid = entity_data_for(game, 'TlmGuest', 'UUID')
            game.command('summon touhou_little_maid:maid 13.5 80 6.5 '
                         f'{{Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b,Owner:{owner_uuid},UUID:{UID}}}',
                         'Summoned new')
            game.command(HAND + BLOCK, 'Replaced a slot')
            game.command('tp TlmTest ' + OWNER, 'Teleported')
            game.command('tp TlmGuest ' + GUEST, 'Teleported')
            press(guest, 'EMPTY_SLOT')
            press(owner, 'BIND')
            game.command('tick sprint 10', 'Sprint completed')
            place(game, owner)
            mine_and_replace(game, owner, guest)
            import_legacy(game, owner, guest)
    for player, key in ((guest_uuid, 'minecraft:mined'), (owner_uuid, 'minecraft:picked_up')):
        stats = work / 'server/world/players/stats' / (uuid_text(player) + '.json')
        count = json.loads(stats.read_text())['stats'].get(key, {}).get(BLOCK, 0)
        print('saved stats', stats.stem, key, BLOCK, count)
        require(count == 1, 'Expected exactly one ' + key)
    print('PASS: survival mining, automatic draft close, one drop, pickup, replacement, legacy import and both views')


if __name__ == '__main__':
    run()
