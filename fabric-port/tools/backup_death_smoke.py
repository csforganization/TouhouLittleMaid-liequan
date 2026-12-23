"""Distinguish an administrator's historical copy from an ordinary tomb and shrine recovery."""
from hashlib import sha256

import backup_smoke as backup
from admin_smoke import passed, result
from smoke import (MAID, TOMB, TestClients, client_session, entity_data, entity_data_for, inventory_count,
                   prepare_entity_chunk, prepare_server, require, server, verify)
from storage_smoke import SHRINE, shrine_film

FILM = 'touhou_little_maid:film'
PLAYER = 'TlmTest'
MAIDS = '@e[type=touhou_little_maid:maid]'
GRAVES = '@e[type=touhou_little_maid:tombstone]'
MARKERS = {**dict(backup.INVENTORY.values()), **dict(backup.EQUIPMENT.values()), 'minecraft:diamond': 2}


def count(game, selector, expected):
    data = game.command('execute if entity ' + selector, r'Test passed\. Count: (\d+)|Test failed')
    require(int(data[1] or 0) == expected, f'{selector}: {data[0]}')


def historical(game):
    count(game, MAIDS, 1)
    for field, value in backup.maid_fields(14):
        require(entity_data(game, field) == value, 'Historical maid changed: ' + field)


def tomb(game):
    count(game, GRAVES, 1)
    require(entity_data_for(game, TOMB, 'OwnerId') == backup.OWNER, 'Tomb owner changed')
    data = entity_data_for(game, TOMB, 'TombstoneItems.stacks')
    backup.check_markers(data)
    for item, number in {**MARKERS, FILM: 1}.items():
        field = 'TombstoneItems.stacks[{id:"' + item + '"}].count'
        require(entity_data_for(game, TOMB, field) == str(number), 'Tomb contents changed: ' + item)
    return entity_data_for(game, TOMB, 'UUID'), data


def stored(game):
    historical(game)
    count(game, GRAVES, 0)
    count(game, '@e[type=minecraft:item]', 0)
    require(shrine_film(game, 'littlemaid_peco') == backup.MAID_ID, 'Shrine identity changed')


def owner(game):
    require(entity_data_for(game, PLAYER, 'Health') == '20.0f', 'Refused shrine charged health')
    for item, number in {**MARKERS, FILM: 0, backup.PHOTO: 0}.items():
        require(inventory_count(game, item) == number, 'Wrong player count: ' + item)


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'backup-')
    folder = backup.backups(work, backup.OWNER, backup.MAID_ID)
    with server(work, cp, 'snapshot', port) as game:
        backup.setup(game)
        game.command('scoreboard objectives add admin dummy', 'Created new objective')
        game.command('gamerule minecraft:natural_health_regeneration false', 'natural_health_regeneration is now set to: false')
        backup.set_inventory(game)
        game.send(f'tlm maid {MAID} xp 14')
        historical(game)
        game.command('tick sprint 3600', 'Sprint completed')
    snapshot = backup.single_snapshot(folder, xp=14)
    suffix = f' {backup.identifier(backup.MAID_ID)} "{snapshot.name}"'
    command = 'tlm backup get ' + PLAYER + suffix
    print('OFFLINE SNAPSHOT', snapshot.name, sha256(snapshot.payload).hexdigest(), flush=True)
    with TestClients() as clients:
        with server(work, cp, 'grant', port, clients=clients) as game:
            prepare_entity_chunk(game)
            historical(game)
            result(game, command, 0)
            with client_session(work, artifact, port, game, 'BACKUP') as client:
                require(entity_data_for(game, PLAYER, 'UUID') == backup.OWNER, 'Unexpected player')
                client.command(backup.GET + suffix, r'TLM_BACKUP key=command\.unknown\.(command|argument)')
                require(inventory_count(game, backup.PHOTO) == 0, 'Unprivileged or deferred delivery')
                # BackupProbe uses the main hand. The initial slab occupies the selected slot on first login.
                game.command('clear TlmTest touhou_little_maid:smart_slab_init 1', 'Removed 1 item')
                result(game, command, 1)
                client.expect(backup.MESSAGE + 'file.success')
                backup.check_photo(game, 14)
                require(passed(game, 'items entity TlmTest weapon.mainhand ' + backup.PHOTO), 'Photo not selected')
                require(backup.try_photo(client) == 'REFUSED', 'Restored over live maid')
                historical(game)
                backup.check_photo(game, 14)
                print('PASS: offline and unprivileged refusal, one console grant, live conflict preserved the photo')
            # Make inventory provenance distinguishable. No commands edit the grave or the photo.
            game.command(f'data modify entity {MAID} MaidInventory.stacks[0].count set value 2', 'Modified entity data')
            game.command(f'kill {MAID}', 'Killed')
            game.command('tick sprint 60', 'Sprint completed')
            count(game, MAIDS, 0)
            previous = tomb(game)
        with server(work, cp, 'release', port, clients=clients) as game:
            prepare_entity_chunk(game)
            count(game, MAIDS, 0)
            require(tomb(game) == previous, 'Grave changed on restart')
            with client_session(work, artifact, port, game, 'TOMB_GUEST') as guest:
                initial = entity_data_for(game, 'TlmGuest', 'Inventory')
                require('touhou_little_maid:smart_slab_init' in initial, 'Missing guest starter item')
                game.command('tp TlmGuest 10.5 80 8.5 90 20', 'Teleported')
                guest.expect('TLM_TEST tomb guest denied')
                require(entity_data_for(game, 'TlmGuest', 'Inventory') == initial, 'Guest took items')
                require(tomb(game) == previous, 'Visitor changed the grave')
                with client_session(work, artifact, port, game, 'BACKUP') as client:
                    backup.check_photo(game, 14)
                    require(passed(game, 'items entity TlmTest weapon.mainhand ' + backup.PHOTO), 'Photo moved on restart')
                    require(backup.try_photo(client) == 'RESTORED', 'Historical photo not usable after death')
                    require(inventory_count(game, backup.PHOTO) == 0, 'Unconsumed photo')
                    historical(game)
                    require(tomb(game) == previous, 'Photo release changed the grave')
                    game.command(f'tp {MAID} 2.5 80 2.5', 'Teleported')
                print('PASS: visitor refused, historical 3 diamonds restored, original 2 still in untouched grave')
            game.command(f'setblock {SHRINE} touhou_little_maid:shrine', 'Changed the block')
            with client_session(work, artifact, port, game, 'TOMB') as client:
                client.command('TOMB', 'TLM_TEST film stored')
                stored(game)
                owner(game)
        with server(work, cp, 'conflict', port, clients=clients) as game:
            prepare_entity_chunk(game)
            stored(game)
            with client_session(work, artifact, port, game, 'REVIVE') as client:
                owner(game)
                client.command('REVIVE', 'TLM_TEST film retained')
                stored(game)
                owner(game)
        require(clients.sessions == 5 and set(clients.players) == {PLAYER, 'TlmGuest'}, 'Unexpected sessions')
    with server(work, cp, 'persisted', port) as game:
        prepare_entity_chunk(game)
        stored(game)
        require(not passed(game, 'entity @a'), 'Expected offline owner at final read')
    require((folder / snapshot.name).read_bytes() == snapshot.payload, 'Original snapshot changed')
    print('PASS: one live maid, shrine kept same UUID film at no health cost, tomb loot and admin snapshot distinct')


if __name__ == '__main__':
    run()
