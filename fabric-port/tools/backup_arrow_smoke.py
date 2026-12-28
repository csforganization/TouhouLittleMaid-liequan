"""Hit three maids on the ticks around one actual scheduled backup. No forced backup or manual death."""

import gzip
import hashlib
import re
import struct

from backup_smoke import (EXPERIENCE, MAID, MAID_ID, OTHER_OWNER, OWNER, backups, identifier,
                          prepare_probed_server, set_inventory, setup, single_snapshot)
from nimble_break_smoke import CLOTH, NEIGHBOR, ORIGIN, check, shoot, step, wear
from nimble_rebound_smoke import ARROW
from smoke import entity_data, entity_data_for, prepare_entity_chunk, require, server, verify
from storage_transfer import MAIDS, TOMBS, count

# The three UUIDs all hash to 1800. Different owners let us compare each index independently.
LANES = ((MAID, MAID_ID, OWNER, 8),
         ('@e[type=touhou_little_maid:maid,tag=at_due,limit=1]', '[I; 0, 0, 1, 1801]', OTHER_OWNER, 4),
         ('@e[type=touhou_little_maid:maid,tag=after_due,limit=1]', '[I; 0, 0, 2, 1802]', '[I; 0, 0, 0, 43]', 12))


def now(game):
    return int(game.command('time query gametime', r'The game time is (\d+) tick')[1])


def snapshots(work, stage):
    result = []
    for i, (_, uid, owner, _) in enumerate(LANES):
        directory = backups(work, owner, uid)
        record = single_snapshot(directory)
        raw = gzip.decompress(record.payload)
        health = re.findall(b'\x05\x00\x06Health(.{4})', raw, re.S)
        xp = re.findall(b'\x03\x00\x0aexperience(.{4})', raw, re.S)
        require(len(health) == len(xp) == 1, 'Ambiguous health or XP: ' + str(directory))
        hp, value = struct.unpack('>f', health[0])[0], int.from_bytes(xp[0], 'big')
        require((hp, value) in ((20, 14+i), (1, 24+i)), f'Invalid snapshot {stage} {i}: {hp}, {value}')
        require(CLOTH.encode() not in raw and NEIGHBOR.encode() in raw and b'MaidTombstoneHandled' not in raw,
                'Captured a broken cloth, a cleared inventory or a death marker')
        print('SNAP', stage, i, hp, value, record.name, hashlib.sha256(record.payload).hexdigest(),
              hashlib.sha256(record.index).hexdigest(), flush=True)
        result.append(record)
    return result


def approach(game):
    # A newly summoned arrow may start ticking one world step late. Wait for the first actual move.
    for _ in range(4):
        step(game, 1)
        check(game, 63)
        z = entity_data_for(game, ARROW[:-1] + ',limit=1]', 'Pos[2]')
        if z == '7.5d':
            return
        require(z == '6.5d', 'Unexpected arrow position ' + z)
    raise AssertionError('Arrow did not start moving')


def seed(game):
    setup(game)
    game.command('tick freeze', 'The game is frozen')
    set_inventory(game)
    wear(game, 63)
    shoot(game, 'arrow')
    approach(game)
    step(game, 1)
    check(game, None)
    require(entity_data(game, 'Health') == '20.0f' and count(game, ARROW) == 1 and
            entity_data(game, 'Pos') != '[8.5d, 80.0d, 8.5d]', 'Final dodge did not move')
    game.command('kill ' + ARROW, 'Killed')  # Only remove the reflected projectile.
    step(game, 23)
    game.command(f'tp {MAID} {ORIGIN}', 'Teleported')
    for i, (target, uid, owner, x) in enumerate(LANES):
        if i:
            tag = 'at_due' if i == 1 else 'after_due'
            game.command(f'summon touhou_little_maid:maid {x}.5 80 8.5 '
                         f'{{Tags:["{tag}"],NoAI:1b,PersistenceRequired:1b,UUID:{uid},Owner:{owner}}}', 'Summoned new')
            game.command(f'data modify entity {target} MaidBaubleInventory set from entity {MAID} MaidBaubleInventory',
                         'Modified entity data')
        game.send(f'tlm maid {target} xp {14+i}')
        require(entity_data_for(game, target, EXPERIENCE) == str(14+i), 'Cannot seed live XP')
    require(now(game) < 600 and count(game, TOMBS) == 0, 'Late fixture setup')
    print('EXHAUSTED before first backup, 20 HP, fire protection retained')


def collide(game):
    # Spawn after the maids. Observe each tick: the same-tick backup can legitimately precede the hit.
    for i, (target, uid, owner, x) in enumerate(LANES):
        require(entity_data_for(game, target, 'UUID') == uid and entity_data_for(game, target, 'Owner') == owner,
                'Wrong target')
        game.send(f'tlm maid {target} xp {24+i}')
        require(entity_data_for(game, target, EXPERIENCE) == str(24+i), 'Cannot change XP')
        game.command(f'data merge entity {target} {{Health:1.0f}}', 'Modified entity data')
        game.command(f'tp {target} {x}.5 80 8.5', 'Teleported')
        game.command(f'summon minecraft:arrow {x}.5 80.7 {6-i}.5 '
                     '{Motion:[0.0d,0.0d,1.0d],NoGravity:1b,Tags:["test_shot"]}', 'Summoned new')
    for tick in range(1797, 1802):
        if tick != 1797:
            step(game, 1)
        require(now(game) == tick, 'Unexpected tick')
        # @e excludes dead entities even during the death animation. Never infer zero HP from absence.
        live = [count(game, row[0]) for row in LANES]
        graves = [count(game, f'@e[type=touhou_little_maid:tombstone,nbt={{OwnerId:{row[2]}}}]') for row in LANES]
        print('IMPACT', tick, live, graves, flush=True)
        require(live == [int(tick < 1799+i) for i in range(3)] and graves == [1-n for n in live]
                and count(game, TOMBS) == sum(graves), 'Wrong contact tick')
        for row, alive in zip(LANES, live):
            if alive:
                require(entity_data_for(game, row[0], 'Health') == '1.0f', 'Unexpected pre-hit health')
    for time, dying in ((1799, 'false'), (1800, 'true')):
        require(f'TLM_BACKUP_TICK time={time} dying={dying} owner={identifier(OWNER)}' in game.log.read_text(),
                'Missing actual maid tick at the backup boundary')
    return [entity_data_for(game, f'@e[type=touhou_little_maid:tombstone,x={x},y=80,z=8,distance=..2,limit=1]', 'UUID')
            for _, _, _, x in LANES]


def run():
    work, port, cp = prepare_probed_server(verify(), 'backup-death-')
    config = work / 'server/config'
    config.mkdir()
    with (config / 'touhoulittlemaid-liequan-server.toml').open('x') as f:
        f.write('MaidBackupIntervalSeconds = 60\nMaidBackupMaxCount = 1\n')
    with server(work, cp, 'arrows', port) as game:
        seed(game)
        game.command(f'tick sprint {1700-now(game)}', 'Sprint completed')
        game.command('tick freeze', 'The game is frozen')
        frozen = now(game)
        require(600 <= frozen < 1797, 'Missed pre-impact boundary')
        step(game, 1797-frozen)
        before = snapshots(work, 'live')
        graves = collide(game)
    after = snapshots(work, 'stopped')
    require(before[0] == after[0] and before[2] != after[2], 'Dead target rotated or live control did not')
    print('SAME TICK:', 'previous retained' if before[1] == after[1] else 'live rotation before hit')
    with server(work, cp, 'settled', port) as game:
        prepare_entity_chunk(game)
        require(count(game, MAIDS) == count(game, '@e[type=minecraft:item]') == 0 and count(game, TOMBS) == 3,
                'Duplicate or missing handoff')
        for key in graves:
            require(count(game, f'@e[type=touhou_little_maid:tombstone,nbt={{UUID:{key}}}]') == 1, 'Missing grave')
    require(snapshots(work, 'reloaded') == after, 'Restart changed snapshot or index')
    print('PASS: cloth exhausted, three lethal arrows around tick 1800, three graves, live snapshots only')


if __name__ == '__main__':
    run()
