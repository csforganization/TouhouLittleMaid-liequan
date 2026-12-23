"""Sustained two-player inventory traffic on the packaged mod, at normal game speed."""

import argparse
import gzip
import subprocess
import time

from backup_smoke import MAID_ID, OWNER, backups, identifier, setup
from crafting_smoke import clear
from menu_smoke import CONFIG, actions, place
from smoke import (MAID, ROOT, TestClients, check_test_space, client_session, entity_data, entity_data_for,
                   prepare_server, require, server, verify)
from storage_transfer import DROPS, GUEST, HOST, MAIDS, count
from wireless_smoke import counts

# Only the initial fixture uses item commands. Every subsequent swap must go through the live menu.
STACKS = (('diamond', 13), ('emerald', 7))


def ticks(game):
    return int(game.command('time query gametime', r'The game time is (\d+)')[1])


def check_server(game, swaps, guest_id, *, owner_online=True):
    require(count(game, '@a') == 1 + owner_online and count(game, MAIDS) == 1, 'Unexpected population')
    require(entity_data(game, 'UUID') == MAID_ID and entity_data(game, 'Owner') == OWNER
            and entity_data_for(game, GUEST, 'UUID') == guest_id, 'Identity changed')
    require(entity_data(game, CONFIG) == '500L', 'Pickup or hidden backpack setting changed')
    require(not count(game, DROPS) and game.command(
        f'execute if data entity {MAID} equipment', 'Test passed|Test failed')[0] == 'Test failed', 'Drop or equipment leak')
    if owner_online:
        require(entity_data_for(game, HOST, 'UUID') == OWNER, 'Unexpected owner')
        actual = counts(entity_data_for(game, HOST, 'Inventory'))
        require(actual == dict([STACKS[swaps % 2]]), f'Owner after {swaps}: {actual}')
    actual = counts(entity_data(game, 'MaidInventory.stacks'))
    require(actual == dict([STACKS[1 - swaps % 2]]), f'Maid after {swaps}: {actual}')
    actual = counts(entity_data_for(game, GUEST, 'Inventory'))
    require(actual == {'lapis_lazuli': 19}, f'Guest after {swaps}: {actual}')


def visit(guest):
    # GUEST requests the bauble menu and config/target edits; DENIED watches for a late open.
    actions(guest, 'GUEST', 'DENIED', 'CHECK_CONFIG')


def slots(owner, swaps):
    for i, slot in enumerate((0, 42)):  # player inventory.0 and maid backpack.0
        name, number = STACKS[(swaps + i) % 2]
        actions(owner, f'SLOT {slot} {number} {name}')  # also requires an empty cursor


def exchange(game, owner, guest, swaps, guest_id):
    actions(owner, 'OPEN', 'SCREEN MAIN 48', 'CHECK_CONFIG')
    slots(owner, swaps)
    visit(guest)
    actions(owner, 'INPUT PICKUP 0', 'INPUT PICKUP 42', 'INPUT PICKUP 0')
    slots(owner, swaps + 1)
    actions(owner, 'ESC', 'CLOSED')
    check_server(game, swaps + 1, guest_id)
    return swaps + 1


def observe_backups(folder, history):
    files = sorted(folder.glob('*.dat'))
    for path in files:
        if path not in history:
            raw = gzip.decompress(path.read_bytes())
            require(b'MaidInventory' in raw, f'Incomplete maid snapshot: {path}')
            history.append(path)
            print('SNAPSHOT', len(history), path.name, 'bytes=', len(raw))
    # The writer publishes the new snapshot then prunes. Don't reject the brief four-file window.
    require(files == history[-3:] or (len(files) == 4 and files == history[-4:]), f'Unexpected retention: {files}')


def exercise(game, owner, guest, guest_id, minutes):
    folder = backups(game.cwd.parent, OWNER, MAID_ID)
    level = game.cwd / 'world/level.dat'
    check_server(game, 0, guest_id)
    game.command('save-all flush', 'Saved the game')
    previous = level.stat().st_mtime_ns
    history = sorted(folder.glob('*.dat'))
    baseline = len(history)
    saves = swaps = 0
    first = ticks(game)
    start = time.monotonic()
    print(f'BEGIN natural time: tick={first} target={minutes * 60}s existing_snapshots={baseline}')
    while True:
        swaps = exchange(game, owner, guest, swaps, guest_id)
        current = ticks(game)
        elapsed = time.monotonic() - start
        free = check_test_space() / 2**30
        stamp = level.stat().st_mtime_ns
        if stamp != previous:
            previous = stamp
            saves += 1
            print('LEVEL WRITE', saves, stamp)
        observe_backups(folder, history)
        print(f'SAMPLE swaps={swaps} elapsed={elapsed:.2f}s tick={current} owner={STACKS[swaps % 2]} '
              f'maid={STACKS[1 - swaps % 2]} guest=lapis:19 platform_drops=0 free={free:.2f}GiB')
        if elapsed >= minutes * 60:
            break
    require(swaps >= 3 * minutes and current - first >= 18 * minutes * 60, 'Insufficient menu or tick progress')
    require(saves >= 2 and len(history) - baseline >= 4, 'Expected two world writes and four scheduled backups')
    require(sorted(folder.glob('*.dat')) == history[-3:], 'Did not retain only the newest three snapshots')
    require(identifier(MAID_ID).encode() in gzip.decompress((folder.parent / 'index.dat').read_bytes()), 'Missing index')
    print(f'PASS: uninterrupted pair {elapsed:.2f}s, {current - first} natural ticks, {swaps} swaps and guest refusals, '
          f'{saves} level writes, {len(history) - baseline} new backups, last three retained')
    return swaps


def check_saved(work, swaps):
    # Use the vanilla libraries already unpacked for this run. Do not launch another server or load mods.
    check_test_space()
    subprocess.run(['java', '-Xmx256m', '-XX:-UsePerfData', f'-Djava.io.tmpdir={work}', '-cp', '*',
                    str(ROOT / 'tools/CheckSoakSave.java'), str(swaps)], cwd=work, check=True, timeout=45)


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--minutes', type=int, default=12, help='minimum real time together, 12 to 60 (default 12)')
    minutes = parser.parse_args().minutes
    require(12 <= minutes <= 60, 'Choose 12 to 60 minutes for this bounded soak')
    jar = verify()
    work, port, cp = prepare_server(jar, 'soak-')
    with TestClients() as clients:
        with server(work, cp, 'initial', port, clients=clients) as game:
            setup(game)  # includes 100 preparation ticks before either client joins, outside the measurement
            game.command(f'data modify entity {MAID} {CONFIG} set value 500L', 'Modified entity data')
            game.command(f'data modify entity {MAID} MaidInventory.stacks[0] set value '
                         '{id:"minecraft:emerald",count:7}', 'Modified entity data')
            with client_session(work, jar, port, game, 'MENU_GUEST') as guest:
                guest_id = entity_data_for(game, GUEST, 'UUID')
                require(guest_id != OWNER, 'Guest is the owner')
                clear(game, user=GUEST)
                game.command('item replace entity TlmGuest inventory.0 with minecraft:lapis_lazuli 19', 'Replaced a slot')
                with client_session(work, jar, port, game, 'MENU_OWNER') as owner:
                    clear(game)
                    place(game, 'inventory.0', 'minecraft:diamond 13')
                    swaps = exercise(game, owner, guest, guest_id, minutes)
                visit(guest)
                check_server(game, swaps, guest_id, owner_online=False)
                with client_session(work, jar, port, game, 'MENU_OWNER') as owner:
                    check_server(game, swaps, guest_id)
                    swaps = exchange(game, owner, guest, swaps, guest_id)
                    print('PASS: guest refused while owner offline, owner rejoined and exchanged, swaps=', swaps)
        with server(work, cp, 'restored', port, clients=clients) as game:
            with client_session(work, jar, port, game, 'MENU_OWNER') as owner, \
                    client_session(work, jar, port, game, 'MENU_GUEST') as guest:
                check_server(game, swaps, guest_id)
                swaps = exchange(game, owner, guest, swaps, guest_id)
                print('PASS: state restored before input, exchanged again after restart, swaps=', swaps)
    require(clients.sessions == 5 and set(clients.players) == {HOST, GUEST}, 'Wrong connection count')
    print('PASS: 5 connections, 2 reused headless client JVMs, 2 clean dedicated-server boots')
    check_saved(work, swaps)


if __name__ == '__main__':
    run()
