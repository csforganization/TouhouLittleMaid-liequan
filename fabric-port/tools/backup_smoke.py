"""Rotate real scheduled maid backups, then recover an older snapshot from another dimension."""

import argparse
import gzip
import hashlib
import io
import os
import re
import shutil
import struct
import time
import uuid
from contextlib import contextmanager
from typing import NamedTuple
from unittest.mock import patch

from smoke import (EXPERIENCE, MAID, TOMB, TestClients, build_probe, client_session, entity_data, entity_data_for,
                   inventory_count, prepare_entity_chunk, prepare_server, require, server, verify)
from sound_profile_smoke import MODEL, PROFILE, VOICE, profile_tag
from wireless_smoke import isolate_nether

# TlmTest on the isolated offline server. Also check against the actual player on login.
OWNER = '[I; -958509891, 1506423831, -1353029792, -418543736]'
MAID_ID = '[I; 0, 0, 0, 1800]'  # Halfway through each 3600-tick backup interval.
OTHER_OWNER = '[I; 0, 0, 0, 42]'
MIN_HASH = '[I; 0, 0, 0, -2147483648]'
NETHER = 'execute in minecraft:the_nether run '
PHOTO = 'touhou_little_maid:photo'
GET = 'tlm backup get @s'
MESSAGE = r'TLM_BACKUP key=message\.touhou_little_maid\.maid_backup\.'
# Distinct markers: four serialized handlers and three vanilla equipment slots. The task
# marker is deliberately in the last slot. A totals-only check could miss a slot swap.
INVENTORY = {
    'MaidInventory.stacks[0]': ('minecraft:diamond', 3),
    'MaidBaubleInventory.stacks[0]': ('touhou_little_maid:fire_protect_bauble', 1),
    'MaidHideInventory.stacks[0]': ('minecraft:amethyst_shard', 4),
    'MaidTaskInventory.stacks[8]': ('minecraft:lapis_lazuli', 7),
}
EQUIPMENT = {
    'head': ('minecraft:iron_helmet', 1),
    'mainhand': ('minecraft:stick', 5),
    'offhand': ('minecraft:emerald', 2),
}


def identifier(tag):
    return str(uuid.UUID(bytes=struct.pack('>4i', *map(int, tag[3:-1].split(',')))))


def backups(work, owner, maid):
    return (work / 'server/world/dimensions/minecraft/overworld/data/maid_backups'
            / identifier(owner) / identifier(maid))


def setup(game):
    game.command('forceload add 0 0', 'to be force loaded')
    prepare_entity_chunk(game)
    game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
    game.command('summon touhou_little_maid:maid 8.5 80 8.5 {Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b,UUID:'
                 + MAID_ID + ',Owner:' + OWNER + ',"fabric:attachments":{' + profile_tag('littlemaid_peco') + '}}',
                 'Summoned new')
    require(entity_data(game, 'UUID') == MAID_ID and entity_data(game, 'Owner') == OWNER, 'Fixture identity changed')


def padded_nbt(length):
    # Stream the byte array so creating the fixture does not require a second large heap.
    compressed = io.BytesIO()
    with gzip.GzipFile(fileobj=compressed, mode='wb', mtime=0, compresslevel=1) as stream:
        chunk = bytes(1 << 20)
        stream.write(b'\x0a\0\0\x07\0\x06filler' + struct.pack('>i', length))
        for _ in range(length // len(chunk)):
            stream.write(chunk)
        stream.write(chunk[:length % len(chunk)])
        stream.write(b'\0')  # TAG_End
    return compressed.getvalue()


def unreadable_nbt():
    return [('over-budget', padded_nbt((100 << 20) + 1), 'NbtAccounterException'),
            ('truncated', gzip.compress(b'\x0a\0\0\x08\0\x01n\0\x05a'), 'ReportedNbtException'),
            ('bad-gzip', b'not a gzip stream', 'ZipException')]


def check_read_failure(game, path, cause):
    # Log only the affected file and error class. Exception messages can contain saved data. Do not count an
    # unrelated rejection (e.g. a missing maid identity) as a successful quota check.
    suffix = re.escape(f'{path.parent.name}/{path.name}')
    require(re.search(rf'{suffix} \({cause}\)', game.log.read_text()),
            f'Expected {cause} reading {path}; inspect {game.log}')


class Snapshot(NamedTuple):
    name: str
    payload: bytes
    index: bytes


def single_snapshot(folder, *, xp=None):
    index = (folder.parent / 'index.dat').read_bytes()
    key = folder.name.encode()
    require(gzip.decompress(index).count(b'\x0a' + struct.pack('>H', len(key)) + key) == 1,
            f'Expected one maid entry in the backup index: {folder}')
    files = list(folder.glob('*.dat'))
    require(len(files) == 1, f'Expected one snapshot in {folder}: {files}')
    payload = files[0].read_bytes()
    raw = gzip.decompress(payload)
    require(raw.startswith(b'\x0a\0\0'), f'Invalid snapshot root: {files[0]}')
    # File counts alone cannot detect a snapshot written into the wrong directory.
    for field, expected in ((b'UUID', folder.name), (b'Owner', folder.parent.name)):
        int_array = b'\x0b' + struct.pack('>H', len(field)) + field + struct.pack('>i', 4)
        require(int_array + uuid.UUID(expected).bytes in raw, f'Wrong {field!r} in {files[0]}')
    if xp is not None:
        require(b'\x03\x00\x0aexperience' + struct.pack('>i', xp) in raw, f'Expected XP {xp} in {files[0]}')
    return Snapshot(files[0].name, payload, index)


def check_index_writes(work, cp, port):
    # Four maids of one healthy owner must each keep a snapshot even with MaidBackupMaxCount = 3.
    healthy_maids = [MAID_ID]
    cases = []
    with server(work, cp, 'index-write', port) as game:
        prepare_entity_chunk(game)
        for i in range(1, 4):
            # Different UUIDs, same Java UUID.hashCode() as the original: i ^ (1800 ^ i) == 1800.
            maid = f'[I; 0, 0, {i}, {1800 ^ i}]'
            game.command(f'summon touhou_little_maid:maid {i * 2}.5 80 8.5 '
                         f'{{NoAI:1b,PersistenceRequired:1b,UUID:{maid},Owner:{OWNER}}}', 'Summoned new')
            healthy_maids.append(maid)
        # A non-regular index is not an absent index, either.
        blocked_maid = '[I; 0, 0, 0, 1799]'
        blocked = backups(work, OTHER_OWNER, blocked_maid)
        directory = blocked.parent / 'index.dat'
        directory.mkdir(parents=True)
        game.command('summon touhou_little_maid:maid 10.5 80 4.5 {NoAI:1b,PersistenceRequired:1b,UUID:'
                     + blocked_maid + ',Owner:' + OTHER_OWNER + '}', 'Summoned new')
        for i, (stage, payload, cause) in enumerate(unreadable_nbt(), start=1):
            owner, maid = f'[I; 0, 0, 0, {i}]', f'[I; 0, 0, 0, {1800 + i}]'
            folder = backups(work, owner, maid)
            folder.parent.mkdir(parents=True)
            index = folder.parent / 'index.dat'
            index.write_bytes(payload)
            cases.append((stage, index, folder, payload, cause))
            game.command(f'summon touhou_little_maid:maid {i * 2}.5 80 4.5 '
                         f'{{NoAI:1b,PersistenceRequired:1b,UUID:{maid},Owner:{owner}}}', 'Summoned new')
        now = int(game.command('time query gametime', r'The game time is (\d+)')[1])
        require(now < 1799, f'Index fixtures missed the first scheduled write: tick {now}')
        game.command('tick sprint 1800', 'Sprint completed')
        # A sprint can finish before the single backup worker reaches the last owner.
        last_cause = cases[-1][-1]
        if last_cause not in game.log.read_text():
            game.expect(last_cause, 15)
    require('Ignoring non-regular maid backup index' in game.log.read_text() and directory.is_dir()
            and not any(directory.iterdir()) and not list(blocked.glob('*.dat')), 'Non-regular index not preserved')
    for stage, index, folder, payload, cause in cases:
        check_read_failure(game, index, cause)
        require(index.read_bytes() == payload and not list(folder.glob('*.dat')),
                f'{stage}: scheduled backup replaced unreadable index or wrote an unindexed snapshot')
    for maid in healthy_maids:
        single_snapshot(backups(work, OWNER, maid))
    print('PASS: three unreadable indexes and a directory preserved; one owner retained all four first snapshots')


def check_queued_stop(work, cp, port):
    # A restarted world closes faster than a newly generated world. Give the real writer
    # several slow but valid reads, then an ordinary owner at the tail of the same queue.
    length = 48 << 20
    seed = padded_nbt(length)
    cases = []
    with server(work, cp, 'queued-stop', port) as game:
        prepare_entity_chunk(game)
        start = int(game.command('time query gametime', r'The game time is (\d+)')[1])
        for i in range(7):
            owner, maid = f'[I; 0, 0, 0, {101 + i}]', f'[I; 0, 0, 0, {start + 600 + i}]'
            folder = backups(work, owner, maid)
            if i < 6:
                folder.parent.mkdir(parents=True)
                (folder.parent / 'index.dat').write_bytes(seed)
            game.command(f'summon touhou_little_maid:maid {2*i + 1}.5 80 12.5 '
                         f'{{Tags:["queued"],NoAI:1b,PersistenceRequired:1b,UUID:{maid},Owner:{owner}}}', 'Summoned new')
            cases.append((folder, maid))
        game.command('execute if entity @e[tag=queued]', r'Test passed. Count: 7')
        game.command('tick sprint 630', 'Sprint completed')
        # Do not wait for the worker. Only the normal save-all flush and stop follow.
        pending = sum(not list(folder.glob('*.dat')) for folder, _ in cases)
        print(f'Queued stop: {pending}/7 snapshots not yet published at sprint end')
    require(pending > 0, 'Did not exercise stop with outstanding writes')
    for i, (folder, maid) in enumerate(cases):
        index = folder.parent / 'index.dat'
        raw = gzip.decompress(index.read_bytes())
        require(identifier(maid).encode() in raw and (i == 6 or len(raw) > length and b'filler' in raw),
                f'Incomplete index after stop: {index}')
        files = list(folder.glob('*.dat'))
        require(len(files) == 1 and gzip.decompress(files[0].read_bytes()).startswith(b'\x0a\0\0'),
                f'Incomplete snapshot after stop: {folder}')
        require(not list(folder.parent.rglob('*.tmp')), f'Unpublished temporary file: {folder.parent}')
    print('PASS: normal stop after restart preserved all six padded indexes and seven scheduled snapshots')


def check_long_interval(artifact):
    work, port, cp = prepare_server(artifact, 'backup-interval-')
    config = work / 'server/config'
    config.mkdir()
    with (config / 'touhoulittlemaid-liequan-server.toml').open('x') as settings:
        settings.write('MaidBackupIntervalSeconds = 2147483647\nMaidBackupMaxCount = 3\n')
    with server(work, cp, 'interval', port) as game:
        setup(game)
        game.command('tick sprint 400', 'Sprint completed')
    # The first scheduled write is at tick 1800, not every 20 ticks after a 32-bit overflow.
    require(not backups(work, OWNER, MAID_ID).exists(), 'Long backup interval overflowed')
    check_index_writes(work, cp, port)
    check_queued_stop(work, cp, port)


def check_backup_pages(game, client, index, snapshot, raw, key, names):
    """Exercise both pagers through one live connection, without creating or consuming a photo."""
    folder = snapshot.parent
    original = index.read_bytes()
    saved = snapshot.read_bytes()
    copies = []
    page = 'tlm backup page @s '
    maid = identifier(MAID_ID)
    require(key.decode() == maid and raw.count(key) == 1, 'Expected one source entry')
    uuids = [maid] + [str(uuid.UUID(int=2200 + i)) for i in range(49)]
    body = raw[3:-1]
    expanded = raw[:3] + b''.join(body.replace(key, uid.encode()) for uid in reversed(uuids)) + raw[-1:]
    try:
        index.write_bytes(gzip.compress(expanded))
        for i in range(47):
            name = f'2001-02-03-04-05-{i:02d}.dat' if i else '2001-02-03 \\ "archive".dat'
            path = folder / name
            with path.open('xb') as stream:
                copies.append(path)
                stream.write(saved)
        files = sorted([*names, *(f.name for f in copies)], reverse=True)
        requests = []
        def escaped(name):
            return name.replace('\\', '\\\\').replace('"', '\\"')

        for suffix, links, header in [
                ('', [f'/{GET} {uid}' for uid in uuids], 'player'),
                (' ' + maid, [f'/{GET} {maid} "{escaped(name)}"' for name in files], 'maid')]:
            for requested in (1, 2, 3, 2147483647):
                number = min(requested, 3)
                command = GET + suffix if requested == 1 else page + str(requested) + suffix
                expected = links[(number - 1) * 24:number * 24]
                if number > 1:
                    expected += [f'/{page}{number - 1}{suffix}']
                if number < 3:
                    expected += [f'/{page}{number + 1}{suffix}']
                requests.append((command, header, expected))
        # A final header bounds the last page. The next test uses a separate reply key.
        client.send(requests[0][0])
        client.expect(MESSAGE + r'player\.separator')
        for (_, _, expected), (next_cmd, next_header, _) in zip(requests, requests[1:] + [(GET, 'player', [])]):
            client.send(next_cmd)
            seen = []
            while True:
                result = client.expect(r'TLM_BACKUP click=(.+)|' + MESSAGE + next_header + r'\.separator')
                if result[1] is None:
                    break
                seen.append(result[1])
            require(seen == expected, f'Wrong page links {len(seen)}/{len(expected)}: {seen[:2]}')
        require(inventory_count(game, PHOTO) == 0, 'Listing pages granted a photo')
        print('PASS: 50 maids and 50 snapshots, 24/24/2, ordered links, previous, next and INT_MAX', flush=True)
    finally:
        index.write_bytes(original)
        for path in copies:
            require(path.parent == folder and path.is_file() and not path.is_symlink() and path.read_bytes() == saved,
                    'Unexpected page fixture change')
            path.unlink()
    require(sorted((p.name for p in folder.glob('*.dat')), reverse=True) == names, 'Page fixture not restored')


def check_backup_inputs(game, client, names):
    """Only swap files on the disposable server with scheduled ticks frozen after restart."""
    folder = backups(game.cwd.parent, OWNER, MAID_ID)
    index = folder.parent / 'index.dat'
    snapshot = folder / names[-1]
    original = index.read_bytes()
    saved = snapshot.read_bytes()
    raw = gzip.decompress(original)
    key = identifier(MAID_ID).encode('utf-8')
    # An unnamed NBT root compound, one named maid compound and a final TAG_End.
    root = b'\x0a\x00\x00'
    require(raw.startswith(root + b'\x0a' + struct.pack('>H', len(key)) + key)
            and raw.endswith(b'\x00\x00') and raw.count(key) == 1, 'Unexpected backup index layout')
    bad = raw.replace(key, b'!' * len(key), 1)
    mixed = bad[:-1] + raw[len(root):]
    listing = f'{GET} {identifier(MAID_ID)}'
    get_file = f'{listing} "{snapshot.name}"'
    reply = MESSAGE + r'(player\.no_data|player\.separator|file\.not_found|file\.success)|TLM_BACKUP key=command\.failed'
    game.command('tick freeze', 'The game is frozen')
    try:
        check_backup_pages(game, client, index, snapshot, raw, key, names)
        for stage, payload, cause in unreadable_nbt():
            for path, command, expected in [(snapshot, get_file, 'file.not_found'), (index, GET, 'player.no_data')]:
                path.write_bytes(payload)
                result = client.command(command, reply)
                require(result[1] == expected, f'{stage} {path.name}: {result[0]}')
                require(inventory_count(game, PHOTO) == 0 and path.read_bytes() == payload,
                        f'{stage}: granted a photo or modified {path.name}')
                check_read_failure(game, path, cause)
                path.write_bytes(saved if path == snapshot else original)
            print(f'PASS: {stage} ({cause}) snapshot and index refused, no photo, both files unchanged')
        rejected_key = 'Ignoring 1 invalid maid backup index entries for ' + identifier(OWNER)
        for stage, payload in [('corrupt', bad), ('mixed', mixed)]:
            # Both listings read the index. Fetching a named snapshot checks its own identity instead.
            before = game.log.read_text().count(rejected_key)
            compressed = gzip.compress(payload)
            index.write_bytes(compressed)
            if stage == 'corrupt':
                client.command(GET, MESSAGE + r'player\.no_data')
                client.command(listing, MESSAGE + r'maid\.not_found')
                require(inventory_count(game, PHOTO) == 0, 'Listing an invalid index granted a photo')
                result = client.command(get_file, reply)
                require(result[1] == 'file.success', f'Valid snapshot unavailable without index entry: {result[0]}')
                check_photo(game, 12)
            else:
                retrieve(game, client, names, 'mixed index')
            game.command(f'clear TlmTest {PHOTO}', 'Removed 1 item')
            require(game.log.read_text().count(rejected_key) > before, f'{stage}: did not encounter malformed key')
            require('!' * len(key) not in game.log.read_text(), 'Malformed index key leaked')
            require(index.read_bytes() == compressed and snapshot.read_bytes() == saved,
                    f'{stage}: index or snapshot changed during retrieval')
    finally:
        snapshot.write_bytes(saved)
        index.write_bytes(original)
        game.command('tick unfreeze', 'The game is running normally')
    print('PASS: bad-only index hid both listings but allowed a valid file; mixed index listed only the valid maid')


def check_markers(data, copies=1):
    for item, _ in (*INVENTORY.values(), *EQUIPMENT.values()):
        require(data.count(f'id: "{item}"') == copies, f'Expected {copies} stack(s) of {item}')


def set_inventory(game, *, clear=False):
    for path, (item, count) in INVENTORY.items():
        value = '{}' if clear else f'{{id:"{item}",count:{count}}}'
        game.command(f'data modify entity {MAID} {path} set value {value}', 'Modified entity data')
    for slot, (item, count) in EQUIPMENT.items():
        key = 'armor.head' if slot == 'head' else 'weapon.' + slot
        value = 'minecraft:air' if clear else f'{item} {count}'
        game.command(f'item replace entity {MAID} {key} with {value}', 'Replaced a slot')
    if clear:
        data = game.command(f'data get entity {MAID}', r'has the following entity data: (.*)')[1]
        check_markers(data, copies=0)


def rotate(game):
    setup(game)
    game.command('summon touhou_little_maid:maid 4.5 80 4.5 {NoAI:1b,PersistenceRequired:1b,UUID:'
                 + MIN_HASH + ',Owner:' + OTHER_OWNER + '}', 'Summoned new')
    set_inventory(game)
    history = []
    for xp in (11, 12, 13, 14):
        game.send(f'tlm maid {MAID} xp {xp}')
        require(entity_data(game, EXPERIENCE) == str(xp), 'XP command did not reach the maid')
        if history:
            # Exercise the original unsuffixed layout first, separately from the same-second burst.
            time.sleep(1.05)
        game.command('tick sprint 3600', 'Sprint completed')
        deadline = time.monotonic() + 8
        while True:
            files = sorted(backups(game.cwd.parent, OWNER, MAID_ID).glob('*.dat'))
            if len(files) == min(len(history) + 1, 3) and files[-1] not in history:
                try:
                    if gzip.decompress(files[-1].read_bytes()):
                        break
                except EOFError:
                    pass  # Writer is still finishing the gzip stream.
            require(time.monotonic() < deadline, f'Missing scheduled backup for {xp}: {files}')
            time.sleep(0.1)
        history.append(files[-1])
        require(files == history[-3:], 'Retention removed the wrong snapshot')
    require(gzip.decompress(files[0].parent.parent.joinpath('index.dat').read_bytes()), 'Missing backup index')
    print('PASS: offline owner, four scheduled writes, three retained:', [f.name for f in files])
    return [f.name for f in reversed(files)]


def burst(game, scheduled):
    require(all(re.fullmatch(r'\d{4}(-\d{2}){5}\.dat', name) for name in scheduled), 'Changed legacy file layout')
    game.send('tlm_backup_burst')
    for xp in range(1, 15):
        result = game.expect(rf'TLM_BURST xp={xp} .*|Command failed|Unexpected error')
        require('ok=true' in result[0], 'Expected distinct filenames and descending XP: ' + result[0])
    result = game.expect(r'TLM_BURST_DONE errors=(\d+) elapsedMs=(\d+)')
    require(result[1] == '0' and int(result[2]) < 12000, 'Did not verify same-second writes')
    folder = backups(game.cwd.parent, OWNER, MAID_ID)
    names = sorted((p.name for p in folder.glob('*.dat')), reverse=True)
    require(len(names) == 3 and not set(names).intersection(scheduled) and not list(folder.glob('*.tmp')),
            f'Unexpected burst rotation: {names}')
    print('PASS: 14 writes with no reused names; last three snapshots have XP 14, 13 and 12:', names)
    return names


def misplaced_snapshots(work, names):
    # Deliberately misfile two real snapshots in the disposable offline fixture. Never change the originals.
    wrong_maid = '[I; 0, 0, 0, 10]'
    wrong_id = backups(work, OWNER, wrong_maid)
    wrong_id.mkdir()
    shutil.copyfile(backups(work, OWNER, MAID_ID) / names[0], wrong_id / names[0])
    wrong_owner = backups(work, OWNER, MIN_HASH)
    wrong_owner.mkdir()
    source = max(backups(work, OTHER_OWNER, MIN_HASH).glob('*.dat'))
    shutil.copyfile(source, wrong_owner / source.name)
    return [(wrong_maid, names[0]), (MIN_HASH, source.name)]


def maid_fields(xp):
    yield from [('UUID', MAID_ID), ('Owner', OWNER), (EXPERIENCE, str(xp))]
    yield PROFILE + '.model_id', f'"{MODEL}"'
    yield VOICE, '"littlemaid_peco"'
    for path, (item, count) in INVENTORY.items():
        yield path + '.id', f'"{item}"'
        yield path + '.count', str(count)
    for slot, (item, count) in EQUIPMENT.items():
        yield f'equipment.{slot}.id', f'"{item}"'
        yield f'equipment.{slot}.count', str(count)


def check_no_dropped_photo(game):
    ground = 'execute if entity @e[type=minecraft:item,nbt={Item:{id:"touhou_little_maid:photo"}}]'
    require(game.command(ground, 'Test failed|Test passed')[0] == 'Test failed', 'Photo dropped on the ground')


def check_photo(game, xp):
    require(inventory_count(game, PHOTO) == 1, 'Expected exactly one photo')
    check_no_dropped_photo(game)
    info = f'Inventory[{{id:"{PHOTO}"}}].components."touhou_little_maid:maid_info"'
    check_markers(entity_data_for(game, 'TlmTest', info))
    for field, expected in maid_fields(xp):
        require(entity_data_for(game, 'TlmTest', info + '.' + field) == expected, f'Wrong photo field: {field}')


def retrieve(game, client, names, dimension):
    listing = GET + ' ' + identifier(MAID_ID)
    client.command(GET, MESSAGE + r'player\.separator')
    client.send(listing)
    maid_links = []
    while True:
        result = client.expect(r'TLM_BACKUP click=(.+)|' + MESSAGE + r'maid\.separator')
        if result[1] is None:
            break
        maid_links.append(result[1])
    require(maid_links == ['/' + listing], f'{dimension}: unexpected maid list {maid_links}')
    # Check the structured links in order, then fetch the oldest surviving file, not the current entity.
    client.send(f'{listing} "{names[-1]}"')
    links = []
    while True:
        result = client.expect(r'TLM_BACKUP click=(.+)|' + MESSAGE + r'file\.(success|not_found)')
        if result[1] is None:
            break
        links.append(result[1])
    require(links == [f'/{listing} "{name}"' for name in names] and result[2] == 'success',
            f'{dimension}: expected {names}, got links={links}, retrieval={result[2]}')
    check_photo(game, 12)
    print(f'PASS: {dimension} interactive index, ordered links and photo with original UUID, owner, XP and inventory')


def check_remote_chunk(game, loaded, pos='2056 80 2056'):
    status = game.command('execute if loaded ' + pos, 'Test passed|Test failed')
    require((status[0] == 'Test passed') == loaded, f'Expected remote chunk loaded={loaded}: {status[0]}')


def check_remote_original(game):
    check_remote_chunk(game, True)
    remote = '@e[type=touhou_little_maid:maid,tag=tlm_test,x=2056,y=80,z=2056,distance=..2,limit=1]'
    for field, expected in maid_fields(14):
        require(entity_data_for(game, remote, field) == expected, f'Wrong original {field}')


def unload_original(game):
    # Offline owner. Keep the spawn platform and the second owner's maid loaded as a control.
    game.command('forceload add 2056 2056', 'to be force loaded')
    prepare_entity_chunk(game, '2056 80 2056')
    game.command('setblock 2056 79 2056 minecraft:stone', 'Changed the block')
    game.command(f'tp {MAID} 2056.5 80 2056.5', 'Teleported')
    check_remote_original(game)
    game.command('forceload remove 2056 2056', 'Unmarked chunk')
    game.command('tick sprint 500', 'Sprint completed')
    check_remote_chunk(game, False)
    # MaidWorldData.get marks the data dirty. Do not call the probe until after a real save/stop/restart.
    require(game.command(f'execute if entity {MAID}', 'Test passed|Test failed')[0] == 'Test failed',
            'Remote original did not unload before shutdown')


def check_presence(game, *, loaded, indexed, remote='2056 80 2056'):
    state = game.command('tlm_backup_state', r'TLM_BACKUP_STATE loaded=(true|false) indexed=(true|false)')
    require(state.groups() == (str(loaded).lower(), str(indexed).lower()), f'Wrong UUID state: {state[0]}')
    if indexed:
        row = f'TLM_BACKUP_ROW {identifier(OWNER)} {identifier(MAID_ID)} minecraft:overworld ' + remote.replace(' ', ', ')
        game.expect(re.escape(row))
        check_remote_chunk(game, False, remote)
    # No tag or distance filter: even a restored copy with a new UUID or lost tags must count.
    total = game.command('execute if entity @e[type=touhou_little_maid:maid]', r'Test passed\. Count: (\d+)|Test failed')
    require(total[1] == ('2' if loaded else '1'), f'Wrong number of loaded maids: {total[0]}')
    other = '@e[type=touhou_little_maid:maid,tag=!tlm_test,x=4,y=80,z=4,distance=..3,limit=1]'
    require(entity_data_for(game, other, 'UUID') == MIN_HASH and entity_data_for(game, other, 'Owner') == OTHER_OWNER,
            'The second owner lost their maid in the overworld')


def reload_original(game):
    game.command('forceload add 2056 2056', 'to be force loaded')
    prepare_entity_chunk(game, '2056 80 2056')
    check_remote_original(game)
    check_presence(game, loaded=True, indexed=False)


def check_restored(game):
    check_presence(game, loaded=True, indexed=False)
    restored = '@e[type=touhou_little_maid:maid,tag=tlm_test,x=8,y=80,z=8,distance=..4,limit=1]'
    data = game.command(NETHER + f'data get entity {restored}', r'has the following entity data: (.*)')[1]
    check_markers(data)
    for field, expected in maid_fields(12):
        value = game.command(NETHER + f'data get entity {restored} {field}',
                             r'has the following entity data: (.*)|No entity was found|Found no elements.*')[1]
        require(value == expected, f'Wrong restored {field}: {value}')


def check_maid_commands(game, client):
    maid = f'tlm maid {identifier(MAID_ID)}'
    for command in [f'{maid} xp 20', f'{maid} no_ai false']:
        client.command(command, r'TLM_BACKUP key=command\.unknown\.(command|argument)')
    require(entity_data(game, EXPERIENCE) == '14' and entity_data(game, 'NoAI') == '1b', 'Non-operator changed state')
    game.command('op TlmTest', 'Made TlmTest a server operator')
    for xp in (20, 14):
        client.command(f'{maid} xp {xp}', r'TLM_BACKUP key=commands\.touhou_little_maid\.maid\.xp\.success')
        require(entity_data(game, EXPERIENCE) == str(xp), 'Operator XP command failed')
    for disabled in ('false', 'true'):
        client.command(f'{maid} no_ai {disabled}', r'TLM_BACKUP key=commands\.touhou_little_maid\.maid\.no_ai\.success')
        result = game.command('execute if entity @e[tag=tlm_test,nbt={NoAI:1b}]', 'Test passed|Test failed')
        require((result[0] == 'Test passed') == (disabled == 'true'), 'Operator AI command failed')
    game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
    print('PASS: unprivileged backup/XP/AI commands refused, operator XP and AI toggles applied')


def check_delivery(game, client, name):
    path = backups(game.cwd.parent, OWNER, MAID_ID) / name
    saved = path.read_bytes()
    command = f'{GET} {identifier(MAID_ID)} "{name}"'
    game.command('give TlmTest minecraft:stone 2304', 'Gave')
    require(inventory_count(game, 'minecraft:stone') == 2304, 'Expected 36 occupied slots')
    game.command('tick freeze', 'The game is frozen')
    try:
        for mode in ('survival', 'creative'):
            if mode == 'creative':
                game.command('gamemode creative TlmTest', 'game mode to Creative')
            result = client.command(command, MESSAGE + r'file\.(\w+)')
            if mode == 'survival':
                client.command('full', 'TLM_BACKUP screenshot full')
            check_no_dropped_photo(game)
            require(result[1] == 'full' and inventory_count(game, PHOTO) == 0
                    and inventory_count(game, 'minecraft:stone') == 2304,
                    f'{mode}: full inventory changed or wrong response {result[0]}')
        game.command('gamemode survival TlmTest', 'game mode to Survival')
        game.command('clear TlmTest minecraft:stone 64', r'Removed 64 item')
        require(client.command(command, MESSAGE + r'file\.(\w+)')[1] == 'success', 'Retry did not give a photo')
        client.command('retry', 'TLM_BACKUP screenshot retry')
        check_photo(game, 12)
        require(inventory_count(game, 'minecraft:stone') == 2240 and path.read_bytes() == saved, 'Wrong retry side effects')
        game.command('clear TlmTest', r'Removed|No items')
    finally:
        game.command('tick unfreeze', 'The game is running normally')
    print('PASS: survival/creative full, no photo dropped, one-slot retry and unchanged backup')


def try_photo(client):
    client.command('USE', 'TLM_BACKUP done USE')
    return client.command('RESULT', r'TLM_BACKUP done (REFUSED|RESTORED)')[1]


def hidden_conflict(game, client):
    # Vanilla accepts a summon in a section it has never tracked. No tracking-end event has fired.
    pos = '4104 80 4104'
    check_remote_chunk(game, False, pos)
    game.command('summon touhou_little_maid:maid 4104.5 80 4104.5 {Tags:["tlm_untracked"],NoAI:1b,'
                 'NoGravity:1b,PersistenceRequired:1b,UUID:' + MAID_ID + ',Owner:' + OWNER + '}', 'Summoned new')
    check_presence(game, loaded=False, indexed=True, remote=pos)
    result = try_photo(client)
    game.command('forceload add 4104 4104', 'to be force loaded')
    prepare_entity_chunk(game, pos)
    target = '@e[type=touhou_little_maid:maid,tag=tlm_untracked,x=4104,y=80,z=4104,distance=..2,limit=1]'
    require(entity_data_for(game, target, 'UUID') == MAID_ID and entity_data_for(game, target, 'Owner') == OWNER,
            'Original hidden identity missing on chunk load')
    nether = '@e[type=touhou_little_maid:maid,x=8,y=80,z=8,distance=..4,limit=1]'
    other = game.command(NETHER + f'data get entity {nether} UUID', r'has the following entity data: (.*)|No entity was found')[1]
    remaining = inventory_count(game, PHOTO)
    print('HIDDEN', result, 'overworld=', MAID_ID, 'nether=', other, 'photos=', remaining)
    require(result == 'REFUSED' and other is None and remaining == 1, 'Restored across an occupied hidden UUID')
    check_photo(game, 12)
    check_presence(game, loaded=True, indexed=False)
    game.command(f'kill {target}', 'Killed')
    game.command('tick sprint 60', 'Sprint completed')
    check_presence(game, loaded=False, indexed=False)


def recover(game, client, names, misplaced):
    require(entity_data_for(game, 'TlmTest', 'UUID') == OWNER, 'Unexpected offline test identity')
    game.command('clear TlmTest', 'Removed|No items were found')
    client.command(f'{GET} {identifier(MAID_ID)} "{names[0]}"', r'TLM_BACKUP key=command\.unknown\.(command|argument)')
    client.command('tlm backup page @s 2', r'TLM_BACKUP key=command\.unknown\.(command|argument)')
    require(inventory_count(game, PHOTO) == 0, 'Non-operator received a backup')
    game.command('op TlmTest', 'Made TlmTest a server operator')
    check_delivery(game, client, names[-1])
    check_backup_inputs(game, client, names)
    for uid, name in [(MAID_ID, '2000-01-01-00-00-00.dat'), *misplaced]:
        result = client.command(f'{GET} {identifier(uid)} "{name}"', MESSAGE + r'file\.(success|not_found)')
        require(result[1] == 'not_found' and inventory_count(game, PHOTO) == 0,
                f'Missing or mismatched snapshot accepted: {uid} {name}')
    retrieve(game, client, names, 'overworld')
    game.command(f'clear TlmTest {PHOTO}', 'Removed 1 item')
    game.command(NETHER + 'tp TlmTest 8.5 80 10.5 180 20', 'Teleported')
    client.command('NETHER', 'TLM_BACKUP done NETHER')
    retrieve(game, client, names, 'nether')
    held = game.command(f'execute if items entity TlmTest weapon.mainhand {PHOTO}', 'Test passed|Test failed')
    require(held[0] == 'Test passed', 'Nether photo not in main hand before use')
    # In 26.2 even OP commands add 20 to the connection's spam counter. Let it decay
    # one per server tick before the non-OP checks without reconnecting or disabling limits.
    sent = client.log.read_text().count('TLM_BACKUP done tlm ')
    require(sent > 0, 'Missing client command observations')
    game.command(f'tick sprint {20 * sent}', 'Sprint completed')
    game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
    # Keep the same photo and player connected for every refusal and the successful retry.
    check_presence(game, loaded=False, indexed=True)
    for loaded in (False, True):
        if loaded:
            reload_original(game)
        require(try_photo(client) == 'REFUSED', 'Restored across an indexed or visible UUID')
        check_photo(game, 12)
        check_presence(game, loaded=loaded, indexed=not loaded)
    check_remote_original(game)
    check_maid_commands(game, client)
    check_photo(game, 12)
    # Remove only this disposable original, without leaving a second copy of its inventory in the tomb.
    set_inventory(game, clear=True)
    game.command(f'kill {MAID}', 'Killed')
    game.command('tick sprint 60', 'Sprint completed')
    check_presence(game, loaded=False, indexed=False)
    hidden_conflict(game, client)
    require(try_photo(client) == 'RESTORED', 'Released UUID remained blocked')
    require(inventory_count(game, PHOTO) == 0, 'Recovered photo was not consumed')
    check_no_dropped_photo(game)
    check_restored(game)
    print('PASS: indexed, visible and untracked UUID conflicts retained one Nether photo; retry restored the older snapshot once')


def prepare_probed_server(artifact, prefix):
    work, port, cp = prepare_server(artifact, prefix)
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'BackupBurstProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/backup-probe.jar')
    return work, port, cp


def check_hidden_uuid(artifact):
    work, port, cp = prepare_probed_server(artifact, 'backup-')
    with server(work, cp, 'hidden', port) as game:
        for prefix in ('', NETHER):
            game.command(prefix + 'forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game, prefix=prefix)
        game.command('tlm_hidden_film', 'TLM_HIDDEN_FILM .*')
        check_remote_chunk(game, False)
        game.command('summon touhou_little_maid:maid 2056.5 80 2056.5 {Tags:["tlm_test"],NoAI:1b,'
                     'NoGravity:1b,PersistenceRequired:1b,UUID:' + MAID_ID + ',Owner:' + OWNER + '}', 'Summoned new')
        require(game.command(f'execute if entity {MAID}', 'Test passed|Test failed')[0] == 'Test failed',
                'Expected an untracked original')
        # Do not ask the probe for world data before saving: its getter marks that data dirty.
    with server(work, cp, 'hidden-restart', port) as game:
        prepare_entity_chunk(game)
        check_remote_chunk(game, False)
        game.command('tlm_backup_state', 'TLM_BACKUP_STATE loaded=false indexed=true')
        row = f'TLM_BACKUP_ROW {identifier(OWNER)} {identifier(MAID_ID)} minecraft:overworld 2056, 80, 2056'
        game.expect(re.escape(row))
        game.command('forceload add 2056 2056', 'to be force loaded')
        prepare_entity_chunk(game, '2056 80 2056')
        require(entity_data(game, 'UUID') == MAID_ID and entity_data(game, 'Owner') == OWNER, 'Wrong saved maid')
        game.command('tlm_backup_state', 'TLM_BACKUP_STATE loaded=true indexed=false')
        require(game.log.read_text().count('TLM_BACKUP_ROW ') == 1, 'Wrong index row count')
    print('PASS: hidden film refusals, discard and retry; never-tracked owner indexed on disk, cleared on tracking')


def check_death_window(artifact):
    work, port, cp = prepare_probed_server(artifact, 'backup-death-')
    config = work / 'server/config'
    config.mkdir()
    with (config / 'touhoulittlemaid-liequan-server.toml').open('x') as settings:
        settings.write('MaidBackupIntervalSeconds = 60\nMaidBackupMaxCount = 1\n')
    # Both UUIDs hash to 1800. At 1200 ticks per period, the only writes are due at 600 and 1800.
    control_id = '[I; 0, 0, 1, 1801]'
    control = '@e[type=touhou_little_maid:maid,tag=tlm_control,limit=1]'
    target_dir = backups(work, OWNER, MAID_ID)
    control_dir = backups(work, OTHER_OWNER, control_id)
    print('Death window artifact:', hashlib.sha256(artifact.read_bytes()).hexdigest(), flush=True)
    with server(work, cp, 'death-window', port) as game:
        setup(game)
        game.command('summon touhou_little_maid:maid 4.5 80 4.5 {Tags:["tlm_control"],NoAI:1b,PersistenceRequired:1b,UUID:'
                     + control_id + ',Owner:' + OTHER_OWNER + '}', 'Summoned new')
        set_inventory(game)
        for selector, xp in ((MAID, 14), (control, 11)):
            game.send(f'tlm maid {selector} xp {xp}')
            require(entity_data_for(game, selector, EXPERIENCE) == str(xp), f'Cannot set XP for {selector}')
        now = int(game.command('time query gametime', r'The game time is (\d+)')[1])
        require(now < 600, f'Missed the first live backup: {now}')
        game.command(f'tick sprint {1700 - now}', 'Sprint completed')
        game.command('tick freeze', 'The game is frozen')
        frozen = int(game.command('time query gametime', r'The game time is (\d+)')[1])
        require(600 <= frozen < 1799, f'Cannot step to the tick before the second backup: {frozen}')
        game.send(f'tick step {1799 - frozen}')
        game.expect(f'TLM_BACKUP_TICK time=1799 dying=false owner={identifier(OWNER)}')
        before = single_snapshot(target_dir, xp=14)
        previous = single_snapshot(control_dir, xp=11)
        raw = gzip.decompress(before.payload)
        for field, expected in maid_fields(14):
            require(entity_data(game, field) == expected, f'Changed before death: {field}')
        for item, _ in (*INVENTORY.values(), *EQUIPMENT.values()):
            require(item.encode() in raw, f'Live backup lacks {item}')
        print('Live target:', before.name, 'snapshot=', hashlib.sha256(before.payload).hexdigest(),
              'index=', hashlib.sha256(before.index).hexdigest(), flush=True)
        game.send(f'tlm maid {control} xp 12')
        require(entity_data_for(game, control, EXPERIENCE) == '12', 'Live control XP unchanged')
        require(game.command('time query gametime', r'The game time is (\d+)')[1] == '1799', 'Missed kill window')
        game.command(f'kill {MAID}', 'Killed')
        game.send('tick step 1')
        game.expect(f'TLM_BACKUP_TICK time=1800 dying=true owner={identifier(OWNER)}')
        require(game.command('time query gametime', r'The game time is (\d+)')[1] == '1800', 'Missed death tick')
        count = game.command('execute if entity @e[type=touhou_little_maid:tombstone]',
                             r'Test passed\. Count: (\d+)|Test failed')
        require(count[1] == '1' and entity_data_for(game, TOMB, 'OwnerId') == OWNER, 'Wrong tombstone or owner')
        items = 'TombstoneItems.stacks'
        film = items + '[{id:"touhou_little_maid:film"}].components."touhou_little_maid:maid_info".UUID'
        require(entity_data_for(game, TOMB, film) == MAID_ID, 'Wrong maid film')
        contents = entity_data_for(game, TOMB, items)
        for item, number in (*INVENTORY.values(), *EQUIPMENT.values(), ('touhou_little_maid:film', 1)):
            path = items + '[{id:"' + item + '"}].count'
            require(contents.count(f'id: "{item}"') == 1 and entity_data_for(game, TOMB, path) == str(number),
                    f'Duplicated or missing {item} in tombstone or nested film')
        require(game.command('execute if entity @e[type=minecraft:item]', 'Test passed|Test failed')[0] == 'Test failed',
                'Death left a loose item')
        print('PASS: all four inventories, both hands and helmet moved exactly once; one film, no loose items')
    # Compare only after normal shutdown. A stalled writer or a missed tick is not a successful skip.
    diagnostics = ('Cannot access overworld for maid backups', 'Failed to initiate backup',
                   'Failed to serialize maid data for backup', 'Failed to delete old backup file',
                   'Error while removing old backups',
                   'Error creating backup data', 'Async backup failed', 'pending maid backups',
                   'Failed to save maid backup', 'Cannot read maid backup index',
                   'Ignoring non-regular maid backup index', 'No space left on device')
    for line in game.log.read_text().splitlines():
        require(not any(message in line for message in diagnostics), f'Inconclusive death window: {line}')
    for folder in (target_dir, control_dir):
        require(not list(folder.parent.rglob('*.tmp')), f'Unpublished temporary file: {folder.parent}')
    current = single_snapshot(control_dir, xp=12)
    require(current.name != previous.name and current.index != previous.index,
            'Live control did not rotate and update its index')
    after = single_snapshot(target_dir)
    if after != before:
        # With a retention limit of one the original may no longer exist in the disposable world.
        baseline = work / 'target-before-death'
        baseline.mkdir()
        (baseline / before.name).write_bytes(before.payload)
        (baseline / 'index.dat').write_bytes(before.index)
        handled = b'MaidTombstoneHandled' in gzip.decompress(after.payload)
        raise ValueError(f'Death changed the last live snapshot or index: {before.name} -> {after.name}, '
                         f'handled_tag={handled}; compare {baseline} with {target_dir}')
    print('PASS: live control rotated at tick 1800; dying maid retained the last live snapshot and owner index')


def jvm_zone(zone):
    options = os.environ.get('JAVA_TOOL_OPTIONS', '')
    return patch.dict(os.environ, JAVA_TOOL_OPTIONS=options + ' -Duser.timezone=' + zone)


def check_clock_rollback(artifact):
    # Only the child JVM's local zone changes. Use actual scheduled saves, never rename a snapshot.
    work, port, cp = prepare_server(artifact, 'backup-clock-')
    config = work / 'server/config'
    config.mkdir()
    with (config / 'touhoulittlemaid-liequan-server.toml').open('x') as settings:
        settings.write('MaidBackupMaxCount = 1\n')
    folder = backups(work, OWNER, MAID_ID)
    control = '[I; 0, 0, 1, 1801]'
    control_folder = backups(work, OTHER_OWNER, control)
    manual = control_folder / 'manual-copy.dat'
    print('Clock test artifact:', hashlib.sha256(artifact.read_bytes()).hexdigest())
    previous = None
    for xp, zone in enumerate(('GMT', 'GMT-08:00', 'GMT-08:00', 'GMT+08:00'), start=11):
        with jvm_zone(zone), server(work, cp, f'clock-{xp}', port) as game:
            if previous is None:
                setup(game)
            else:
                prepare_entity_chunk(game)
                require(entity_data(game, 'UUID') == MAID_ID and entity_data(game, EXPERIENCE) == str(xp - 1),
                        'Original maid did not survive restart')
            if xp == 12:
                # Another owner with no existing files, due on the same tick. Proves the clock went back.
                game.command('summon touhou_little_maid:maid 4.5 80 4.5 {NoAI:1b,PersistenceRequired:1b,UUID:'
                             + control + ',Owner:' + OTHER_OWNER + '}', 'Summoned new')
            game.send(f'tlm maid {MAID} xp {xp}')
            require(entity_data(game, EXPERIENCE) == str(xp), 'Wrong live XP before scheduled save')
            game.command('tick sprint 3600', 'Sprint completed')
        current = single_snapshot(folder)
        print(zone, 'live XP', xp, 'retained', current.name, 'payload', hashlib.sha256(current.payload).hexdigest(),
              'index', hashlib.sha256(current.index).hexdigest())
        if xp == 12:
            fresh = single_snapshot(control_folder)
            print('First snapshot in new zone:', fresh.name)
            require(fresh.name < previous.name, 'Clock rollback was not exercised')
            with manual.open('xb') as copy:
                copy.write(fresh.payload)
        if xp > 12:
            auto = [p for p in control_folder.glob('*.dat') if p != manual]
            require(manual.read_bytes() == fresh.payload and len(auto) == 1 and auto[0].name > fresh.name,
                    'An unrelated .dat file was changed or displaced a scheduled backup')
        if previous:
            require(previous.index != current.index, 'Owner index not updated; inconclusive scheduled write')
            require(previous.name < current.name and not (folder / previous.name).exists(),
                    f'Newest backup did not replace {previous.name} under a distinct later key')
        if xp in (12, 13):
            require(current.name == previous.name[:19] + f'_{xp - 11:06d}.dat', 'Wrong rollback sequence')
        else:
            require(re.fullmatch(r'\d{4}(-\d{2}){5}\.dat', current.name), 'Expected a fresh local timestamp')
        single_snapshot(folder, xp=xp)
        require(not list(folder.parent.rglob('*.tmp')), 'Unpublished temporary file after shutdown')
        previous = current
    print('PASS: latest live XP and distinct ordered filenames across clock rollback, restart and catch-up')


@contextmanager
def scheduled_game(work, cp, port, *, rollback):
    if not rollback:
        with server(work, cp, 'offline', port) as game:
            yield game, rotate(game)
        return
    # The live client must receive working links to the snapshots made AFTER the zone change.
    with jvm_zone('GMT'), server(work, cp, 'offline', port) as game:
        scheduled = rotate(game)
    with jvm_zone('GMT-08:00'), server(work, cp, 'rollback', port) as game:
        prepare_entity_chunk(game)
        for field, expected in maid_fields(14):
            require(entity_data(game, field) == expected, f'Changed before clock rollback burst: {field}')
        yield game, scheduled


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--server-only', action='store_true',
                      help='test backup, retention and the unloaded UUID index without a client')
    mode.add_argument('--death-window', action='store_true',
                      help='only test the scheduled death tick and live control, without a client')
    mode.add_argument('--clock-rollback', action='store_true',
                      help='test scheduled retention with different local zones on dedicated server restarts')
    mode.add_argument('--hidden-uuid', action='store_true',
                      help='test hidden entity identity, film retry and index across a dedicated server restart')
    args = parser.parse_args()
    artifact = verify()
    if args.death_window:
        return check_death_window(artifact)
    if args.clock_rollback:
        return check_clock_rollback(artifact)
    if args.hidden_uuid:
        return check_hidden_uuid(artifact)
    check_long_interval(artifact)
    work, port, cp = prepare_probed_server(artifact, 'backup-')
    if not args.server_only:
        # Clearing natural Nether vegetation can drop roots into the selected slot before /tlm backup get.
        isolate_nether(work)
    with (work / 'checks.log').open('x') as log:
        print(hashlib.sha256(artifact.read_bytes()).hexdigest(), file=log, flush=True)
        with scheduled_game(work, cp, port, rollback=not args.server_only) as (game, scheduled):
            names = burst(game, scheduled)
            if not args.server_only:
                expected = [scheduled[0][:-4] + f'_{xp:06d}.dat' for xp in (14, 13, 12)]
                require(names == expected, f'Wrong post-rollback files: {names}')
            unload_original(game)
        print('rotation:', *scheduled, 'burst:', *names, file=log, flush=True)
        min_ok = len(list(backups(work, OTHER_OWNER, MIN_HASH).glob('*.dat'))) == 3
        print(f'long_interval=True index_write_guard=True min_uuid_hash={min_ok}', file=log, flush=True)
        require(min_ok, 'Backup timing failure for minimum UUID hash')
        if args.server_only:
            with server(work, cp, 'recovery', port) as game:
                prepare_entity_chunk(game)
                check_presence(game, loaded=False, indexed=True)
                reload_original(game)
            print('PASS: unloaded UUID indexed after restart; loading the original cleared the index', file=log)
            print('PASS: scheduled backups, retention, interval boundaries and unloaded UUID index without a client')
            return
        misplaced = misplaced_snapshots(work, names)
        with TestClients() as clients:
            with server(work, cp, 'recovery', port, clients=clients) as game:
                game.command(NETHER + 'forceload add 0 0', 'to be force loaded')
                prepare_entity_chunk(game, prefix=NETHER)
                check_presence(game, loaded=False, indexed=True)
                game.command(NETHER + 'fill 4 79 4 12 86 14 minecraft:stone hollow', 'Successfully filled')
                with client_session(work, artifact, port, game, 'BACKUP') as client:
                    recover(game, client, names, [*misplaced, (MAID_ID, scheduled[0])])
        require(clients.sessions == 1 and set(clients.players) == {'TlmTest'}, 'Unexpected backup client sessions')
        print('PASS: unreadable snapshots and indexes, bad-only and mixed UUIDs, one headless connection', file=log, flush=True)
        print('PASS: permissions, full inventory, overworld and nether list/get, indexed, visible and untracked UUID conflicts, retry', file=log, flush=True)
        with server(work, cp, 'restored', port) as game:
            prepare_entity_chunk(game, prefix=NETHER)
            check_restored(game)
        print('PASS: restored UUID, owner, XP, four inventories, both hands and helmet survived restart', file=log)
    print('PASS: recovered snapshot persisted in the Nether after restart')


if __name__ == '__main__':
    run()
