"""Save an actual meal after the last dodge. Compare its grave with an explicit admin copy."""

import argparse
import gzip
import hashlib
import json
import math

import backup_smoke as backup
from admin_smoke import result
from backup_arrow_smoke import approach, now
from backup_death_smoke import FILM, GRAVES, MAIDS, PLAYER, count
from meal_resume_smoke import KEEP, PROGRESS, SOUP, SWORD
from nimble_break_smoke import ARROW, CLOTH, NEIGHBOR, SLOTS, check, shoot, step, wear
from smoke import (MAID, TOMB, TestClients, client_session, entity_data, entity_data_for, inventory_count,
                   prepare_entity_chunk, prepare_server, require, server, verify)
from task_smoke import match


def progress(game):
    check(game, None)
    require(entity_data(game, 'UUID') == backup.MAID_ID and entity_data(game, 'Owner') == backup.OWNER, 'Wrong maid')
    require(entity_data(game, PROGRESS + '.Hand') == '"OFF_HAND"', 'Not eating from offhand')
    require(entity_data(game, PROGRESS + '.Expected') == entity_data(game, 'equipment.offhand'), 'Wrong stack')
    require(entity_data(game, 'MaidHideInventory.stacks[0].count') == '3', 'Missing reserved emeralds')
    return int(entity_data(game, PROGRESS + '.Remaining'))


def grave(game):
    count(game, GRAVES, 1)
    require(entity_data_for(game, TOMB, 'OwnerId') == backup.OWNER, 'Wrong grave owner')
    items = entity_data_for(game, TOMB, 'TombstoneItems.stacks')
    for item in (FILM, NEIGHBOR, KEEP['id'], SOUP['id'], SWORD['id']):
        require(items.count(f'id: "{item}"') == 1, f'Grave changed: {item}')
    require(items.count('id: "minecraft:stone"') == 6 and items.count('count: 64') == 6, 'Missing full stacks')
    require(not any(key in items for key in (CLOTH, PROGRESS, 'minecraft:bowl', 'MaidTombstoneHandled')), 'Stale data')
    return entity_data_for(game, TOMB, 'UUID'), items


def interrupt(game):
    backup.setup(game)
    game.command('scoreboard objectives add admin dummy', 'Created new objective')
    game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')
    game.command('time pause', 'Paused clock minecraft:overworld')
    game.command('tick freeze', 'The game is frozen')
    game.command(f'data modify entity {MAID} {SLOTS}[0] set value {{id:"{NEIGHBOR}",count:1}}', 'Modified entity data')
    wear(game, 63)
    shoot(game, 'arrow')
    approach(game)
    step(game, 1)
    check(game, None)
    require(entity_data(game, 'Health') == '20.0f' and entity_data(game, 'Pos') != '[8.5d, 80.0d, 8.5d]', 'Dodge failed')
    game.command('kill ' + ARROW, 'Killed')
    game.command(f'tick sprint {1740-now(game)}', 'Sprint completed')
    game.command('tick freeze', 'The game is frozen')
    require(1739 <= now(game) < 1750, 'Late start')
    game.command(f'tp {MAID} 8.5 80 8.5', 'Teleported')
    hands = json.dumps({'mainhand': SWORD, 'offhand': KEEP})
    stone = {'id': 'minecraft:stone', 'count': 64}
    stocks = json.dumps([SOUP] + [stone] * 5 + [{}] * 30)
    game.command(f'data merge entity {MAID} {{NoAI:0b,Health:8f,equipment:{hands},MaidInventory:{{stacks:{stocks}}}}}',
                 'Modified entity data')
    step(game, 8)
    require(390 <= progress(game) < 400, 'AI failed to borrow the hand')
    # Fill the vacated slot. Keep the real vanilla countdown; do not write a progress tag.
    game.command(f'data modify entity {MAID} MaidInventory.stacks[0] set value {json.dumps(stone)}', 'Modified entity data')
    game.command(f'data merge entity {MAID} {{NoAI:1b}}', 'Modified entity data')
    game.command(f'tp {MAID} 4.5 80 8.5', 'Teleported')
    step(game, 1800-now(game))
    ticks = progress(game)
    require(now(game) == 1800 and 330 <= ticks < 365, 'Missed scheduled snapshot')
    print('SCHEDULED', ticks, entity_data(game, 'Health'))
    game.command(f'data merge entity {MAID} {{Health:1f}}', 'Modified entity data')
    game.command('summon minecraft:arrow 4.5 80.7 6.5 {Motion:[0.0d,0.0d,1.0d],NoGravity:1b}', 'Summoned new')
    step(game, 1)
    require(progress(game) == ticks-1, 'Meal did not continue to impact')
    step(game, 1)
    count(game, MAIDS, 0)
    return grave(game), ticks


def deliver(game, client, record, ticks):
    suffix = ' ' + backup.identifier(backup.MAID_ID) + f' "{record.name}"'
    client.command(backup.GET + suffix, r'TLM_BACKUP key=command\.unknown\.(command|argument)')
    require(inventory_count(game, backup.PHOTO) == 0, 'Non-operator received a snapshot')
    game.command('clear TlmTest touhou_little_maid:smart_slab_init 1', 'Removed 1 item')
    result(game, 'tlm backup get ' + PLAYER + suffix, 1)
    client.expect(backup.MESSAGE + 'file.success')
    require(inventory_count(game, backup.PHOTO) == 1, 'Expected one photo')
    info = 'Inventory[{id:"touhou_little_maid:photo"}].components."touhou_little_maid:maid_info"'
    require(entity_data_for(game, PLAYER, info + '.' + PROGRESS + '.Remaining') == str(ticks), 'Lost photo progress')


def finished(game, original):
    count(game, MAIDS, 1)
    check(game, None)
    require(grave(game) == original, 'Admin recovery modified original grave')
    require(not match(game, f'data entity {MAID} {PROGRESS}'), 'Progress survived completion')
    require(entity_data(game, 'MaidHideInventory.stacks') == '[{}]', 'Reserved hand still stored')
    require(entity_data(game, 'equipment.offhand.count') == '3' and 'keep' in entity_data(game, 'equipment.offhand'),
            'Reserved hand not restored')
    hp = float(entity_data(game, 'Health').removesuffix('f'))
    require(hp >= 10.639 and math.isclose(hp-10.64, round(hp-10.64), abs_tol=.0001), 'Replayed meal effects')
    count(game, '@e[type=minecraft:item]', 1)
    count(game, '@e[type=minecraft:item,nbt={Item:{id:"minecraft:bowl",count:1}}]', 1)


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server-only', action='store_true')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'backup-')
    folder = backup.backups(work, backup.OWNER, backup.MAID_ID)
    with server(work, cp, 'impact', port) as game:
        original, ticks = interrupt(game)
    record = backup.single_snapshot(folder)
    raw = gzip.decompress(record.payload)
    require(PROGRESS.encode() in raw and CLOTH.encode() not in raw, 'Wrong backup')
    print('OFFLINE SNAPSHOT', record.name, hashlib.sha256(record.payload).hexdigest())
    with TestClients() as clients:
        with server(work, cp, 'grant', port, clients=clients) as game:
            prepare_entity_chunk(game)
            count(game, MAIDS, 0)
            require(grave(game) == original and backup.single_snapshot(folder) == record, 'Restart changed handoff')
            if not args.server_only:
                with client_session(work, artifact, port, game, 'BACKUP') as client:
                    deliver(game, client, record, ticks)
        if args.server_only:
            print('PASS: meal at scheduled backup, last dodge, lethal arrow, unchanged grave and live backup')
            return
        with server(work, cp, 'release', port, clients=clients) as game:
            prepare_entity_chunk(game)
            with client_session(work, artifact, port, game, 'BACKUP') as client:
                require(backup.try_photo(client) == 'RESTORED', 'Photo refused after death')
                require(inventory_count(game, backup.PHOTO) == 0, 'Photo not consumed')
                require(200 < progress(game) < ticks, 'Missing countdown after release')
            require(grave(game) == original, 'Photo release touched the grave')
    with server(work, cp, 'settled', port) as game:
        prepare_entity_chunk(game)
        game.command('tick sprint 360', 'Sprint completed')
        finished(game, original)
    with server(work, cp, 'final', port) as game:
        prepare_entity_chunk(game)
        finished(game, original)
    require(backup.single_snapshot(folder) == record, 'Snapshot changed')
    print('PASS: admin photo completed once, full slots, one loose bowl, original soup and film still in grave')


if __name__ == '__main__':
    run()
