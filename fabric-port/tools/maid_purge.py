"""Purge a disposable maid from the OP panel, reboot and restore a real scheduled backup."""
import gzip

from admin_smoke import request
from backup_smoke import (GET, MAID_ID, MESSAGE, OWNER, PHOTO, backups, check_markers, check_photo, identifier,
                          maid_fields, set_inventory, setup, single_snapshot, try_photo)
from smoke import (EXPERIENCE, MAID, TestClients, client_session, entity_data, inventory_count, prepare_entity_chunk,
                   prepare_server, require, server, verify)


def gone(game):
    for selector in ('touhou_little_maid:maid', 'touhou_little_maid:tombstone', 'minecraft:item', 'minecraft:experience_orb'):
        require(game.command(f'execute if entity @e[type={selector}]', 'Test failed|Test passed')[0] == 'Test failed',
                'Purge left an entity ' + selector)


def restored(game):
    data = game.command(f'data get entity {MAID}', r'has the following entity data: (.*)')[1]
    check_markers(data)
    for path, expected in maid_fields(12):
        require(entity_data(game, path) == expected, 'Wrong restored ' + path)
    require(entity_data(game, 'LiequanGeneration') == '1L', 'Old generation restored')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'purge-')
    folder = backups(work, OWNER, MAID_ID)
    with TestClients() as clients:
        with server(work, cp, 'seed', port) as game:
            setup(game)
            set_inventory(game)
            game.send(f'tlm maid {MAID} xp 12')
            require(entity_data(game, EXPERIENCE) == '12', 'Fixture XP')
            game.command('tick sprint 1900', 'Sprint completed')
        snapshot = single_snapshot(folder, xp=12)
        command = f'{GET} {identifier(MAID_ID)} "{snapshot.name}"'
        with server(work, cp, 'purge', port, clients=clients) as game:
            prepare_entity_chunk(game)
            with client_session(work, artifact, port, game, 'BACKUP') as client:
                game.command('clear TlmTest', 'Removed|No items')
                game.command('op TlmTest', 'Made TlmTest a server operator')
                client.command(command, MESSAGE + r'file\.success')
                check_photo(game, 12)
            with client_session(work, artifact, port, game, 'ADMIN') as client:
                request(client, 'TREE op')
                request(client, 'tlm admin')
                request(client, 'PANEL 女仆管理')
                request(client, 'PANEL 完全删除')
                request(client, 'PANEL 确认删除女仆', 'panel.touhou_little_maid.result.success')
                gone(game)
        require(single_snapshot(folder, xp=12) == snapshot, 'Purge edited a backup or its index')
        archive, = (work / 'server/world').rglob('maid_archive.dat')
        raw = gzip.decompress(archive.read_bytes())
        require(b'RetiredThrough' in raw and b'MaidInventory' not in raw and b'Owner' not in raw
                and b'minecraft:diamond' not in raw, 'Purge retained personal data')
        print('PASS purge removed live maid and archive contents, no loot, XP or tomb, backup byte-identical')
        with server(work, cp, 'restore', port, clients=clients) as game:
            prepare_entity_chunk(game)
            gone(game)
            with client_session(work, artifact, port, game, 'BACKUP') as client:
                require(try_photo(client) == 'REFUSED', 'Old carrier resurrected the deleted maid')
                gone(game)
                game.command(f'clear TlmTest {PHOTO}', 'Removed 1 item')
                client.command(command, MESSAGE + r'file\.success')
                check_photo(game, 12)
                require(try_photo(client) == 'RESTORED', 'Explicit restore was blocked')
                require(inventory_count(game, PHOTO) == 0, 'Restored photo still present')
                restored(game)
        with server(work, cp, 'check', port) as game:
            prepare_entity_chunk(game)
            restored(game)
        require((folder / snapshot.name).read_bytes() == snapshot.payload, 'Restore rewrote original backup')
        require(len(clients.players) == 1 and clients.sessions == 3, 'Should reuse a single private client')
    print('PASS stale photo refused, /tlm backup get restored owner, UUID, XP, model, equipment and all inventories after restart')


if __name__ == '__main__':
    run()
