"""Offline migration refusal and recovery tests. Uses only newly created fixtures."""
import argparse
import ctypes
from contextlib import contextmanager
import gzip
import os
import fcntl
from pathlib import Path
import shutil
import struct
import subprocess
import sys

import smoke
from legacy_migration import generate, sha
from smoke import require

MAID_DATA = Path('dimensions/minecraft/overworld/data/touhou_little_maid')


@contextmanager
def monitor_tables(directory):
    """A healthy .dat must be read once and passed to the overworld cache before chunk load."""
    if not sys.platform.startswith('linux'):
        yield
        return
    libc = ctypes.CDLL(None, use_errno=True)
    libc.inotify_init1.argtypes = [ctypes.c_int]
    libc.inotify_add_watch.argtypes = [ctypes.c_int, ctypes.c_char_p, ctypes.c_uint32]
    closed_read, access, moved_to = 0x10, 1, 0x80
    fd = libc.inotify_init1(os.O_NONBLOCK | os.O_CLOEXEC)
    require(fd >= 0, 'inotify_init1')
    try:
        names = {}
        for name in ('world_data.dat', 'maid_archive.dat'):
            watch = libc.inotify_add_watch(fd, os.fsencode(directory / name), closed_read | access)
            require(watch >= 0 and watch not in names, 'inotify_add_watch')
            names[watch] = name
        parent = libc.inotify_add_watch(fd, os.fsencode(directory), moved_to)
        require(parent >= 0 and parent not in names, 'inotify_add_watch parent')
        yield
        counts = dict.fromkeys(names.values(), 0)
        reads = set()
        replacements = set()
        event = struct.Struct('=iIII')
        while True:
            try:
                data = os.read(fd, 65536)
            except BlockingIOError:
                break
            require(data, 'Unexpected inotify EOF')
            offset = 0
            while offset < len(data):
                wd, mask, _, size = event.unpack_from(data, offset)
                entry = data[offset + event.size:offset + event.size + size].split(b'\0', 1)[0]
                offset += event.size + size
                if wd == parent and mask & moved_to:
                    replacements.add(os.fsdecode(entry))
                    continue
                require(wd in names, 'inotify overflow')
                if mask & closed_read:
                    counts[names[wd]] += 1
                if mask & access:
                    reads.add(names[wd])
        require(all(n == 1 for n in counts.values()) and reads == set(counts), f'Bad table reads {counts} {reads}')
        require(set(counts) <= replacements, f'Missing table replacements {replacements}')
        require(not list(directory.glob('.liequan-*.tmp')), 'Uncommitted table file')
        print('PASS loaded once', counts, 'both tables atomically replaced', flush=True)
    finally:
        os.close(fd)


def verify_tables(work, port, cp, source):
    root = work / 'server'
    world = root / 'world'
    initial = digests(source)
    require((source / MAID_DATA / 'world_data.dat').is_file(), 'Missing original locations')
    smoke.isolate_test_server(root, port)

    def refuse(origin, name, stage, transform):
        shutil.copytree(origin, world)
        table = world / MAID_DATA / name
        require(table.resolve() == table and table.stat().st_nlink == 1, 'Invalid test table')
        old = table.read_bytes()
        require(old.startswith(b'\x1f\x8b') and len(old) > 50, 'Unexpected input table')
        table.write_bytes(transform(old))
        before = digests(world)
        game = smoke.Game(root, 'Server', cp, ['nogui'], work / (stage + '.log'))
        try:
            result = game.expect(r'Liequan migration blocked: cannot read [a-z_]+\.dat|Starting Minecraft server on |Done \(', 150)
            require(result[0].endswith(name), 'Server opened with a corrupt ' + name)
            game.proc.wait(timeout=120)
        finally:
            game.cleanup()
        text = game.log.read_text()
        for message in ('Starting Minecraft server on ', 'Preparing level', 'Done (', 'Error loading saved data',
                        'Exception stopping', 'Encountered an unexpected exception', 'fixture-private-marker'):
            require(message not in text, stage + ': ' + message)
        require(not (root / 'crash-reports').exists(), 'Failure created a crash report')
        after = digests(world)
        relevant = lambda rows: {p: value for p, value in rows.items()
                                 if p.parts[0] in ('dimensions', 'players', 'liequan-migration')}
        require(relevant(before) == relevant(after), 'Rewrote data after rejecting ' + stage)
        require((origin / MAID_DATA / name).read_bytes() == old, 'Changed control table')
        world.rename(work / stage)
        print('PASS blocked before bind, no data rewritten', stage, flush=True)

    refuse(source, 'world_data.dat', 'old_index_cut', lambda data: data[:len(data) // 2])
    shutil.copytree(source, world)
    with smoke.server(work, cp, 'make_archive', port) as game:
        smoke.prepare_entity_chunk(game)
        game.command('summon touhou_little_maid:maid 8.5 80 8.5 {Tags:["table_check"],NoAI:1b,'
                     'PersistenceRequired:1b,UUID:[I;6,1,2,3],Owner:[I;1,2,3,4]}', 'Summoned new')
    healthy = world.rename(work / 'with_archive')
    snapshot = digests(healthy)
    refuse(healthy, 'maid_archive.dat', 'archive_cut', lambda data: data[:len(data) // 2])
    refuse(healthy, 'world_data.dat', 'bad_trailer', lambda data: data[:-1])
    # Valid NBT and gzip, but no data field. The private value must not escape into diagnostics.
    value = b'fixture-private-marker'
    refuse(healthy, 'maid_archive.dat', 'missing_data', lambda data: gzip.compress(
        b'\x0a\x00\x00\x08\x00\x03old' + len(value).to_bytes(2, 'big') + value + b'\x00'))
    shutil.copytree(healthy, world)
    for name in ('world_data.dat', 'maid_archive.dat'):
        path = world / MAID_DATA / name
        path.write_bytes(gzip.decompress(path.read_bytes()))
    for stage in ('raw_restart', 'second_restart'):
        with monitor_tables(world / MAID_DATA):
            with smoke.server(work, cp, stage, port) as game:
                smoke.prepare_entity_chunk(game)
                uid = smoke.entity_data_for(game, '@e[tag=table_check,limit=1]', 'UUID')
                require(uid == '[I; 6, 1, 2, 3]', 'Lost restored entity')
                game.command('summon touhou_little_maid:maid 4.5 80 5.5 {NoAI:1b,PersistenceRequired:1b,'
                             'Owner:[I;1,2,3,4]}', 'Summoned new')
    require(initial == digests(source) and snapshot == digests(healthy), 'Changed an original')
    print('PASS original index, archive, trailer, missing field, uncompressed restore and restart', flush=True)


def cli(jar, *args, ok):
    run = subprocess.run(['java', '-jar', str(jar), *map(str, args)], text=True, capture_output=True, timeout=180)
    require(run.returncode == (0 if ok else 1), f'{args[0]} unexpected exit {run.returncode}: {run.stderr[-400:]}')
    print('CLI', args[0], run.returncode, (run.stdout if ok else run.stderr).splitlines()[-1], flush=True)


def digests(root):
    return {p.relative_to(root): sha(p) for p in root.rglob('*') if p.is_file()}


def cli_cases(work, jar, source):
    initial = digests(source)
    require(initial and Path('session.lock') in initial, 'Missing fixture')
    target = work / 'copy'
    cli(jar, '--prepare', source, work, ok=False)
    cli(jar, '--prepare', source, source / 'self', ok=False)
    with (source / 'session.lock').open('r+b') as lock:
        fcntl.lockf(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        cli(jar, '--prepare', source, target, ok=False)
        cli(jar, '--prepare-backup', source, target, ok=False)
        require(not target.exists(), 'Copied an active world')
    clone = work / 'fixture'
    shutil.copytree(source, clone)
    os.link(clone / 'session.lock', clone / 'hard-link')
    cli(jar, '--prepare', clone, target, ok=False)
    (clone / 'hard-link').unlink()
    (clone / 'session.lock').unlink()
    cli(jar, '--prepare', clone, target, ok=False)
    (clone / 'link').symlink_to(source / 'level.dat')
    cli(jar, '--prepare-backup', clone, target, ok=False)
    (clone / 'link').unlink()
    link = work / 'linked-source'
    link.symlink_to(clone, target_is_directory=True)
    cli(jar, '--prepare-backup', link, target, ok=False)
    link.unlink()
    cli(jar, '--prepare-backup', clone, target, ok=True)
    require(not (clone / 'session.lock').exists(), 'Wrote into backup')
    original = digests(clone)
    audit = target / 'liequan-migration'
    rows = (audit / 'copy.sha256').read_text().splitlines()
    require({Path(line[66:]): line[:64] for line in rows} == original, 'Checksum manifest mismatch')
    require(all(sha(target / p) == value for p, value in original.items()), 'Changed copy')
    cli(jar, '--status', target, ok=False)
    cli(jar, '--prepare', source, target, ok=False)
    cli(jar, '--prepare-backup', target, work / 'repeat', ok=False)
    archive = clone / 'dimensions/minecraft/overworld/data/touhou_little_maid/maid_archive.dat'
    archive.write_bytes(b'existing archive')
    cli(jar, '--prepare-backup', clone, work / 'repeat', ok=False)
    require(initial == digests(source), 'Source modified')
    print('PASS lock, overlap, links, missing lock, duplicate import, manifest, source unchanged', flush=True)


def blocked(work, cp, port, jar, source, mode='truncated'):
    root = work / 'server'
    world = root / 'world'
    initial = digests(source)
    fixture = work / ('damaged-' + mode)
    shutil.copytree(source, fixture)
    bad = Path('dimensions/minecraft/the_nether/entities/r.-2.2.mca')
    if mode == 'truncated':
        with (fixture / bad).open('r+b') as out:
            out.truncate(8123)
    cli(jar, '--prepare', fixture, world, ok=True)
    smoke.isolate_test_server(root, port)
    report = world / 'liequan-migration'
    if mode == 'missing':
        (world / bad).unlink()
    elif mode == 'changed':
        path = next((world / 'players/data').glob('*.dat'))
        path.write_bytes(path.read_bytes() + b'!')
    elif mode == 'interrupted':
        (report / 'installing').write_text('interrupted')
    before = digests(world)
    log = work / ('refused-' + mode + '.log')
    game = smoke.Game(root, 'Server', cp, ['nogui'], log)
    try:
        game.expect('Liequan migration blocked', 180)
        game.proc.wait(timeout=120)
    finally:
        game.cleanup()
    text = log.read_text()
    require('Starting Minecraft server on ' not in text and 'Preparing level' not in text and 'Done (' not in text,
            'Server opened a failed import')
    require('Encountered an unexpected exception' not in text and 'Exception stopping the server' not in text
            and not (root / 'crash-reports').exists(), 'A bad save crashed the validation server')
    reason = {'truncated': '区域头', 'missing': '副本缺少文件', 'changed': '副本已改变',
              'interrupted': '未完成的迁移', 'uninstalled': 'farmersdelight:tomato'}[mode]
    details = (report / 'blocked.txt').read_text()
    require(reason in details and (report / 'pending').is_file(), 'Missing actionable report for ' + mode)
    require(not any(needle in details or needle in text for needle in ('seed-6', 'reply-6', 'fixture-6')),
            'Private fixture fields leaked into diagnostics')
    require(not (report / 'complete').exists() and (report / 'installing').exists() == (mode == 'interrupted')
            and not (world / 'dimensions/minecraft/overworld/data/touhou_little_maid/maid_archive.dat').exists(),
            'Partial import')
    cli(jar, '--status', world, ok=False)
    for p, digest in before.items():
        if p.suffix in ('.mca', '.mcc') or p.parts[0] == 'players' or 'touhou_little_maid' in p.parts:
            require(sha(world / p) == digest, 'Payload rewritten ' + str(p))
    require(initial == digests(source), 'Original world modified')
    world.rename(work / ('blocked-' + mode))
    print('PASS', mode, 'refused before opening port or loading chunks, preserved original', flush=True)


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('old_jar', type=Path)
    parser.add_argument('--index-files', action='store_true', help='Test complete .dat files before any port opens')
    args = parser.parse_args()
    jar = smoke.verify()
    work, port, cp = generate(args.old_jar.resolve(strict=True))
    server = work / 'server'
    source = (server / 'world').rename(work / 'origin')
    (server / 'mods/old.jar').unlink()
    (server / 'mods/writer.jar').unlink()
    shutil.copyfile(jar, server / 'mods' / jar.name)
    if args.index_files:
        verify_tables(work, port, cp, source)
        return
    cli_cases(work, jar, source)
    for case in ('truncated', 'missing', 'changed', 'interrupted'):
        blocked(work, cp, port, jar, source, case)


if __name__ == '__main__':
    run()
