"""Check the packaged mod's shrine removal and multiplayer custody, on disposable loopback worlds."""

import argparse
import re
import time

from menu_smoke import OWNER, place, setup
from sound_profile_smoke import VOICE
from smoke import (EXPERIENCE, MAID, MAID_COUNT, TOMB, TestClients, await_insert, client_session,
                   entity_data, entity_data_for, prepare_server, require, server, verify)
from storage_smoke import FILM, INFO, SHRINE, shrine_film
from wireless_smoke import advance

MOD = 'touhou_little_maid:'
SHRINE_ITEM = MOD + 'shrine'
FILM_ITEM = MOD + 'film'
SLAB = MOD + 'smart_slab_has_maid'
PHOTO = MOD + 'photo'
TOOL = MOD + 'owner_conversion_tool'
HOST = 'TlmTest'
GUEST = 'TlmGuest'
MAIDS = '@e[type=touhou_little_maid:maid]'
DROPS = '@e[type=minecraft:item,y=78,dy=8,x=0,dx=15,z=0,dz=15]'
LOOSE_FILM = '@e[type=minecraft:item,nbt={Item:{id:"' + FILM_ITEM + '"}}]'
TOMBS = '@e[type=touhou_little_maid:tombstone]'
LOCK = 'tooltips.touhou_little_maid.smart_slab.not_your_maid'
CONFLICT = 'message.touhou_little_maid.maid.restore_failed'
# Cover the other built-in voice, independently of the single-owner shrine fixture.
TRANSFER_VOICE = 'littlemaid_peco'


def count(game, selector):
    return int(game.command('execute if entity ' + selector, r'Test passed. Count: (\d+)|Test failed')[1] or 0)


def put_film(game, pos, uid):
    game.command(f'setblock {pos} {SHRINE_ITEM}', 'Changed the block')
    item = ('{id:"' + FILM_ITEM + '",count:1,components:{"' + MOD + 'maid_info":{id:"' + MOD +
            'maid",UUID:' + uid + ',Owner:' + OWNER + '}}}')
    game.command(f'data merge block {pos} ' + '{StorageItem:{stacks:[' + item + ']}}', 'Modified block data')
    require(game.command(f'data get block {pos} {FILM}.{INFO}.UUID',
                         r'has the following block data: (.*)')[1] == uid, 'Wrong initial film')


def shrine_cases(game):
    # Each piece of film has its own UUID. Compare live storage AND loose items: a loot
    # calculation is not a removal, and destroying a shrine must not duplicate its contents.
    game.command('forceload add 0 0', 'to be force loaded')
    game.command('tick sprint 100', 'Sprint completed')
    game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
    results = []
    for index, (x, z, action) in enumerate(((3, 3, 'mine'), (12, 3, 'replace'), (3, 12, 'destroy'), (12, 12, 'empty')), 1):
        pos = f'{x} 80 {z}'
        uid = f'[I; 7, 8, 9, {index}]'
        path = f'{FILM}.{INFO}.UUID'
        if action != 'empty':
            put_film(game, pos, uid)
        else:
            game.command(f'setblock {pos} {SHRINE_ITEM}', 'Changed the block')
        if action == 'mine':
            game.command(f'loot spawn {x}.5 81 {z}.5 mine {pos} minecraft:iron_axe', 'Dropped|Spawned')
        else:
            mode = 'replace' if action == 'replace' else 'destroy'
            game.command(f'setblock {pos} minecraft:air {mode}', 'Changed the block')
        stored = None
        if action == 'mine':
            stored = game.command(f'data get block {pos} {path}',
                                  r'has the following block data: (.*)|Found no elements matching .*')[1]
        target = ('@e[type=minecraft:item,x=' + str(x) + '.5,y=81,z=' + str(z) + '.5,distance=..3,'
                  'nbt={Item:{id:"' + FILM_ITEM + '"}}')
        drops = count(game, target + ']')
        if drops:
            loose = target + ',limit=1]'
            require(entity_data_for(game, loose, 'Item.' + INFO + '.UUID') == uid and
                    entity_data_for(game, loose, 'Item.' + INFO + '.Owner') == OWNER and
                    entity_data_for(game, loose, 'Item.count') == '1', 'Wrong dropped film')
        print(f'SHRINE {action}: stored={stored}, loose={drops}')
        results.append((stored, drops))
    game.command('gamerule minecraft:block_drops false', 'block_drops.*false')
    put_film(game, '8 80 8', '[I; 7, 8, 9, 6]')
    game.command('setblock 8 80 8 minecraft:air destroy', 'Changed the block')
    require(count(game, '@e[type=minecraft:item,x=8,y=81,z=8,distance=..3]') == 0, 'Ignored block_drops rule')
    game.command('gamerule minecraft:block_drops true', 'block_drops.*true')
    print('PASS: destruction respected block_drops false')
    return results


def action(client, name, reply=None):
    client.command(name, rf'TLM_TRANSFER done {name} .*')
    if reply:
        client.expect('TLM_TRANSFER reply ' + re.escape(reply) + ' .*')


def select(game, client, slot):
    player = HOST if client.cwd.name == 'tlmtest' else GUEST
    action(client, 'SELECT ' + str(slot))
    deadline = time.monotonic() + 5
    while entity_data_for(game, player, 'SelectedItemSlot') != str(slot):
        require(time.monotonic() < deadline, 'Hotbar change did not reach server')
        time.sleep(0.05)


def fence(game, client, name):
    action(client, name)
    # A chat command can be answered before an interaction. Wait for the server to observe
    # the next in-game input instead, then restore the original selection.
    select(game, client, 8)
    select(game, client, 0)


def items(game, player, item, expected):
    result = game.command(f'clear {player} {item} 0', r'Found (\d+) matching item|No items were found')
    require(int(result[1] or 0) == expected, f'{player}: expected {expected} {item}, got {result[0]}')


def maid(game, uid, xp):
    require(count(game, MAIDS) == 1 and entity_data(game, 'UUID') == uid and entity_data(game, 'Owner') == OWNER,
            'Incorrect maid identity')
    require(entity_data(game, EXPERIENCE) == str(xp), 'Incorrect maid experience')
    require(entity_data(game, VOICE) == f'"{TRANSFER_VOICE}"', 'Voice changed after release')
    contents = entity_data(game, 'MaidInventory.stacks')
    if xp:
        require(contents.count('minecraft:diamond') == 1 and 'count: 3' in contents, 'Lost maid inventory')
    else:
        require('minecraft:diamond' not in contents, 'Restored grave contents twice')


def carried(game, player, item, uid):
    items(game, player, item, 1)
    base = 'Inventory[{id:"' + item + '"}].' + INFO
    require(entity_data_for(game, player, base + '.UUID') == uid and entity_data_for(game, player, base + '.Owner') == OWNER,
            'Stored identity changed')
    require(entity_data_for(game, player, base + '.' + VOICE) == f'"{TRANSFER_VOICE}"', 'Stored voice changed')
    require(count(game, MAIDS) == count(game, DROPS) == 0, 'Unexpected maid or drop while carrying storage')


def pick_up(game, source, dest, item, uid):
    # Move the actual dropped entity to the recipient, never copy an inventory slot.
    target = '@e[type=minecraft:item,nbt={Item:{id:"' + item + '"}}'
    require(count(game, target + ']') == 1, 'Expected one loose ' + item)
    drop = target + ',limit=1]'
    require(entity_data_for(game, drop, 'Item.' + INFO + '.UUID') == uid, 'Wrong item on ground')
    items(game, source, item, 0)
    game.command(f'tp {source} {3.5 if source == HOST else 13.5} 80 3.5', 'Teleported')
    game.command(f'data merge entity {drop} {{Motion:[0.0d,0.0d,0.0d]}}', 'Modified entity data|Nothing changed')
    game.command(f'tp {drop} {dest}', 'Teleported')
    await_insert(game, item, dest)
    carried(game, dest, item, uid)


def capture(game, owner, guest, uid):
    for player in (GUEST, HOST):
        game.command(f'clear {player} {MOD}smart_slab_init', 'Removed|No items were found')
        require(entity_data_for(game, player, 'Inventory') == '[]', 'Dirty initial inventory')
    require(entity_data_for(game, HOST, 'UUID') == OWNER and entity_data_for(game, GUEST, 'UUID') != OWNER,
            'Player mismatch')
    game.send('tlm maid_num set TlmTest 1')
    game.send('tlm maid_num set TlmGuest 0')
    game.send(f'tlm maid {MAID} xp 17')
    game.command(f'data modify entity {MAID} MaidInventory.stacks[0] set value '
                 '{id:"minecraft:diamond",count:3}', 'Modified entity data')
    game.command(f'item replace entity {GUEST} weapon.mainhand with {MOD}smart_slab_empty', 'Replaced')
    fence(game, guest, 'VISIT')
    items(game, GUEST, MOD + 'smart_slab_empty', 1)
    game.command(f'item replace entity {GUEST} weapon.mainhand with {MOD}camera', 'Replaced')
    before = entity_data_for(game, GUEST, 'Inventory')
    fence(game, guest, 'CAMERA_GUEST')
    require(before == entity_data_for(game, GUEST, 'Inventory'), 'Guest camera changed')
    maid(game, uid, 17)
    game.command(f'clear {GUEST} {MOD}camera', 'Removed')
    place(game, 'weapon.mainhand', MOD + 'smart_slab_empty')
    action(owner, 'CAPTURE')
    await_insert(game, SLAB)
    advance(game, 25)
    fence(game, owner, 'DROP')
    pick_up(game, HOST, GUEST, SLAB, uid)
    action(guest, 'SLAB', LOCK)
    carried(game, GUEST, SLAB, uid)
    fence(game, guest, 'DROP')
    pick_up(game, GUEST, HOST, SLAB, uid)
    game.command('tp TlmTest 8.5 80 10.5 180 20', 'Teleported')
    action(owner, 'SLAB')
    action(owner, 'MAID')
    maid(game, uid, 17)
    items(game, HOST, MOD + 'smart_slab_empty', 1)
    print('PASS: guest could not capture or use filled slab; returned original restored by owner')
    place(game, 'weapon.mainhand', MOD + 'camera')
    game.command('give TlmTest minecraft:cobblestone 2240', 'Gave')
    items(game, HOST, 'minecraft:cobblestone', 2240)
    game.command('tp TlmTest 8.5 80 20.5 180 3', 'Teleported')
    fence(game, owner, 'CAMERA_FAR')
    maid(game, uid, 17)
    require('minecraft:damage' not in entity_data_for(game, HOST, 'SelectedItem'), 'Wore camera at 12 blocks')
    print('PASS: no camera capture or wear at 12 blocks')
    game.command('tp TlmTest 8.5 80 10.5 180 20', 'Teleported')
    fence(game, owner, 'CAMERA_NEAR')
    require(entity_data_for(game, HOST, 'SelectedItem.components."minecraft:damage"') == '1', 'Camera cost')
    pick_up(game, HOST, GUEST, PHOTO, uid)
    game.command('tp TlmGuest 10.5 80 8.5 90 20', 'Teleported')
    items(game, HOST, 'minecraft:cobblestone', 2240)
    print('PASS: full inventory delivered exactly one photo to the ground, guest collected original')


def release(game, guest, uid):
    require(count(game, '@a[name=TlmTest]') == 0, 'Owner must be offline')
    game.command('summon minecraft:armor_stand 12 80 12 {Tags:["occupied"],UUID:' + uid + '}', 'Summoned new')
    require(entity_data_for(game, '@e[tag=occupied,limit=1]', 'UUID') == uid, 'Missing UUID collision')
    action(guest, 'PHOTO', CONFLICT)
    carried(game, GUEST, PHOTO, uid)
    game.command('kill @e[tag=occupied]', 'Killed')
    advance(game, 30)
    fence(game, guest, 'PHOTO')
    maid(game, uid, 17)
    action(guest, 'MAID')
    items(game, GUEST, PHOTO, 0)
    require(entity_data_for(game, GUEST, MAID_COUNT) == '0', 'Photo assigned guest a maid')
    print('PASS: offline owner, guest photo retained on conflict then released once; owner, XP, diamonds unchanged')


def tomb(game, uid):
    require(count(game, TOMBS) == 1 and count(game, MAIDS) == 0, 'Expected one tomb without a live maid')
    require(entity_data_for(game, TOMB, 'OwnerId') == OWNER, 'Wrong grave owner')
    prefix = 'TombstoneItems.stacks'
    data = entity_data_for(game, TOMB, prefix)
    film = prefix + '[{id:"' + FILM_ITEM + '"}].'
    require(data.count(FILM_ITEM) == data.count('minecraft:diamond') == 1 and
            entity_data_for(game, TOMB, prefix + '[{id:"minecraft:diamond"}].count') == '3' and
            entity_data_for(game, TOMB, film + 'count') == '1' and
            entity_data_for(game, TOMB, film + INFO + '.UUID') == uid and
            entity_data_for(game, TOMB, film + INFO + '.Owner') == OWNER,
            'Incomplete grave contents')
    return entity_data_for(game, TOMB, 'UUID')


def collect(game, guest, uid, expected):
    require(count(game, '@a[name=TlmTest]') == 0 and tomb(game, uid) == expected, 'Grave changed across restart')
    select(game, guest, 0)
    # A recognizable entity id and UUID without an owner are not a transferable photograph.
    game.command('item replace entity TlmGuest weapon.mainhand with ' + PHOTO + '[' + MOD +
                 'maid_info={id:"' + MOD + 'maid",UUID:[I;10,11,12,13]}]', 'Replaced')
    action(guest, 'PHOTO', CONFLICT)
    items(game, GUEST, PHOTO, 1)
    require(count(game, MAIDS) == 0, 'Ownerless photo created an entity')
    game.command('clear TlmGuest ' + PHOTO, 'Removed')
    action(guest, 'TOMB', 'message.touhou_little_maid.tombstone.not_yours.1')
    require(entity_data_for(game, GUEST, 'Inventory') == '[]' and tomb(game, uid) == expected, 'Guest drained tomb')
    game.command('item replace entity TlmGuest weapon.mainhand with ' + TOOL, 'Replaced')
    game.command('give TlmGuest minecraft:cobblestone 2176', 'Gave')
    before = entity_data_for(game, GUEST, 'Inventory')
    action(guest, 'TOOL', 'message.touhou_little_maid.tombstone.player_inventory_full.1')
    require(tomb(game, uid) == expected and before == entity_data_for(game, GUEST, 'Inventory') and
            count(game, DROPS) == 0, 'One spare slot caused a partial transfer')
    game.command('clear TlmGuest minecraft:cobblestone', 'Removed')
    action(guest, 'TOOL')
    await_insert(game, FILM_ITEM, GUEST)
    carried(game, GUEST, FILM_ITEM, uid)
    items(game, GUEST, TOOL, 1)
    items(game, GUEST, 'minecraft:diamond', 3)
    require(count(game, TOMBS) == 0, 'Drained tomb not removed')
    print('PASS: ownerless photo refused; offline grave persisted, guest denied, tool rolled back then retrieved one batch')
    game.command(f'setblock {SHRINE} {SHRINE_ITEM}', 'Changed the block')
    action(guest, 'FILM')
    action(guest, 'INSERT')
    action(guest, 'STORED')
    require(shrine_film(game, TRANSFER_VOICE) == uid, 'Wrong grave film')
    items(game, GUEST, FILM_ITEM, 0)


def empty_shrine(game):
    require(game.command(f'data get block {SHRINE} {FILM}', r'has the following block data: (.*)')[1] == '{}',
            'Shrine did not empty')


def revive(game, guest, uid):
    require(count(game, '@a[name=TlmTest]') == 0 and shrine_film(game, TRANSFER_VOICE) == uid, 'Wrong shrine or owner status')
    select(game, guest, 8)
    action(guest, 'EXTRACT')
    action(guest, 'FILM')
    action(guest, 'TAKEN')
    empty_shrine(game)
    carried(game, GUEST, FILM_ITEM, uid)
    action(guest, 'INSERT')
    action(guest, 'STORED')
    game.command('damage TlmGuest 10 minecraft:generic', 'Applied .*damage|Damaged')
    action(guest, 'REVIVE', 'message.touhou_little_maid.shrine.health_low')
    require(entity_data_for(game, GUEST, 'Health') == '10.0f' and shrine_film(game, TRANSFER_VOICE) == uid and
            count(game, MAIDS) == 0, 'Low-health attempt consumed film, health or created a maid')
    game.command('effect give TlmGuest minecraft:instant_health 1 2', 'Applied|Gave')
    advance(game, 30)
    game.command('damage TlmGuest 9 minecraft:generic', 'Applied .*damage|Damaged')
    require(entity_data_for(game, GUEST, 'Health') == '11.0f', 'Unexpected starting revival health')
    action(guest, 'REVIVE')
    action(guest, 'REVIVED')
    empty_shrine(game)
    maid(game, uid, 0)
    require(entity_data_for(game, GUEST, 'Health') == '0.25f', 'Wrong actual revival cost')
    print('PASS: guest retrieved and reinserted film; health 10 refused, 11 revived original for 0.25 remaining')


def creative_break(game, guest):
    # Out of pickup range until the server has counted the new drop.
    put_film(game, '10 80 4', '[I; 7, 8, 9, 5]')
    game.command('gamemode creative TlmGuest', 'Creative Mode')
    fence(game, guest, 'BREAK')
    game.command('gamemode survival TlmGuest', 'Survival Mode')
    require(game.command('execute if block 10 80 4 minecraft:air', 'Test passed|Test failed')[0] == 'Test passed',
            'Creative break did not remove shrine')
    for player in (GUEST, HOST):
        items(game, player, FILM_ITEM, 0)
    require(count(game, LOOSE_FILM) == count(game, DROPS) == 1, 'Expected one loose film after creative break')
    # The random launch can carry the film beyond pickup range of the broken shrine.
    # Let it land and move the player to that same drop, not to the old block center.
    advance(game, 40)
    film = LOOSE_FILM[:-1] + ',limit=1]'
    require(count(game, LOOSE_FILM) == count(game, DROPS) == 1 and
            entity_data_for(game, film, 'OnGround') == '1b', 'Expected one landed film')
    require(entity_data_for(game, film, 'Item.count') == '1' and
            entity_data_for(game, film, 'Item.' + INFO + '.UUID') == '[I; 7, 8, 9, 5]' and
            entity_data_for(game, film, 'Item.' + INFO + '.Owner') == OWNER, 'Wrong loose film after creative break')
    print('Creative shrine film landed at', entity_data_for(game, film, 'Pos'))
    game.command(f'tp {GUEST} {film}', 'Teleported')
    await_insert(game, FILM_ITEM, GUEST)
    items(game, GUEST, FILM_ITEM, 1)
    items(game, HOST, FILM_ITEM, 0)
    require(entity_data_for(game, GUEST, 'Inventory[{id:"' + FILM_ITEM + '"}].' + INFO + '.UUID') == '[I; 7, 8, 9, 5]' and
            count(game, LOOSE_FILM) == count(game, DROPS) == 0, 'Duplicate or missing film after pickup')
    print('PASS: creative removal dropped only the test film with original owner and UUID, then picked up once')


def multiplayer(work, artifact, port, cp):
    with TestClients() as clients:
        with server(work, cp, 'handoff', port, clients=clients) as game:
            uid = setup(game)
            # Do not let the random initial profile decide which assertion runs after a restart.
            game.command('data merge entity ' + MAID + ' {"fabric:attachments":{"touhou_little_maid:profile":'
                         '{model_id:"touhou_little_maid:hakurei_reimu",sound_pack_id:"' + TRANSFER_VOICE + '"}}}',
                         'Modified entity data|Nothing changed')
            require(entity_data(game, VOICE) == f'"{TRANSFER_VOICE}"', 'Wrong initial voice')
            game.command('fill 6 79 16 10 79 22 minecraft:stone', 'Successfully filled')
            game.command('gamerule minecraft:natural_health_regeneration false', 'natural_health_regeneration .*false')
            with client_session(work, artifact, port, game, 'TRANSFER_GUEST') as guest:
                with client_session(work, artifact, port, game, 'TRANSFER_OWNER') as owner:
                    capture(game, owner, guest, uid)
                release(game, guest, uid)
                game.command(f'kill {MAID}', 'Killed')
                advance(game, 50)
                expected = tomb(game, uid)
        with server(work, cp, 'grave', port, clients=clients) as game:
            advance(game)
            with client_session(work, artifact, port, game, 'TRANSFER_GUEST') as guest:
                collect(game, guest, uid, expected)
        with server(work, cp, 'offering', port, clients=clients) as game:
            advance(game)
            with client_session(work, artifact, port, game, 'TRANSFER_GUEST') as guest:
                revive(game, guest, uid)
        with server(work, cp, 'rejoined', port, clients=clients) as game:
            advance(game)
            empty_shrine(game)
            require(count(game, TOMBS) == count(game, DROPS) == 0, 'Tomb or item reappeared')
            with client_session(work, artifact, port, game, 'TRANSFER_OWNER') as owner, \
                    client_session(work, artifact, port, game, 'TRANSFER_GUEST') as guest:
                for who, client, expected_count, hp in [(HOST, owner, '1', '20.0f'), (GUEST, guest, '0', '0.25f')]:
                    action(client, 'MAID')
                    require(entity_data_for(game, who, MAID_COUNT) == expected_count and entity_data_for(game, who, 'Health') == hp,
                            'Wrong count or fee after relog')
                    for item in (PHOTO, SLAB, FILM_ITEM):
                        items(game, who, item, 0)
                maid(game, uid, 0)
                items(game, GUEST, 'minecraft:diamond', 3)
                items(game, GUEST, TOOL, 1)
                items(game, HOST, 'minecraft:cobblestone', 2240)
                print('PASS: both players see original maid; saved counts 1/0, health 20/0.25, three diamonds, no duplicate')
                creative_break(game, guest)
        require(clients.sessions == 6 and len(clients.players) == 2, 'Expected two reusable clients')
    print('PASS: 6 sessions in 2 client JVMs, 4 server boots')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server-only', action='store_true', help='only check loot calculation and shrine removal')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'storage-')
    if args.server_only:
        with server(work, cp, 'removal', port) as game:
            results = shrine_cases(game)
        # Vanilla /setblock replace deliberately suppresses container side effects (flag 256).
        require(results == [('[I; 7, 8, 9, 1]', 0), (None, 0), (None, 1), (None, 0)], f'Shrine side effects: {results}')
        with server(work, cp, 'reload', port) as game:
            game.command('tick sprint 100', 'Sprint completed')
            require(game.command(f'data get block 3 80 3 {FILM}.{INFO}.UUID',
                                 r'has the following block data: (.*)')[1] == results[0][0], 'Lost film after reload')
            require(count(game, '@e[type=minecraft:item,nbt={Item:{id:"' + FILM_ITEM + '"}}]') == 1,
                    'Unexpected loose film count after reload')
        print('PASS: loot calculation left film in place; destroy dropped one, replace and empty zero; reload stable')
    else:
        multiplayer(work, artifact, port, cp)


if __name__ == '__main__':
    run()
