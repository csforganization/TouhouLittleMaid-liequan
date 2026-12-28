"""Exercise first appearance with a 1.0.24 dedicated-server world and no preparation step."""
import argparse
from contextlib import contextmanager, nullcontext
import ctypes
import os
from pathlib import Path
import shutil
import struct
import sys
from unittest.mock import patch

from legacy_migration import ORIGINAL, OLD_VERSION, check_original_warnings, generate, sha
import smoke
from smoke import prepare_entity_chunk, require


@contextmanager
def watch_unrelated(control, files, regions=(), *, baseline=None):
    """On Linux, verify real access events even if tmpfs has noatime. Only watch files in this test copy."""
    if not sys.platform.startswith('linux'):
        print('No inotify, checking file metadata only', flush=True)
        yield {}
        return
    libc = ctypes.CDLL(None, use_errno=True)
    libc.inotify_init1.argtypes = [ctypes.c_int]
    libc.inotify_add_watch.argtypes = [ctypes.c_int, ctypes.c_char_p, ctypes.c_uint32]
    access, opened = 0x00000001, 0x00000020
    event = struct.Struct('=iIII')
    fd = libc.inotify_init1(os.O_NONBLOCK | os.O_CLOEXEC)
    if fd < 0:
        raise OSError(ctypes.get_errno(), 'inotify_init1')
    try:
        watched = {}
        for path in (control, *files, *regions):
            wd = libc.inotify_add_watch(fd, os.fsencode(path), access | opened)
            if wd < 0:
                raise OSError(ctypes.get_errno(), 'inotify_add_watch', path)
            require(wd not in watched, 'Test watch aliases an existing file')
            watched[wd] = path
        # The server harness reads server.properties on every boot. Require both events on that file.
        targets = {}
        if regions:
            for directory in regions:
                # Exercise the directory watch with a known child, not just server.properties.
                with (directory / 'r.0.0.mca').open('rb') as source:
                    require(source.read(1), 'Missing central test region')
                targets[directory] = 0
        scans = {directory.name: 0 for directory in regions}
        listed = set()
        yield scans
        observed = 0
        while True:
            try:
                data = os.read(fd, 65536)
            except BlockingIOError:
                break
            require(data, 'Unexpected inotify EOF')
            offset = 0
            while offset < len(data):
                wd, mask, _, size = event.unpack_from(data, offset)
                name = data[offset + event.size:offset + event.size + size].split(b'\0', 1)[0]
                offset += event.size + size
                require(wd in watched, 'Unknown watch or inotify queue overflow')
                if watched[wd] in targets:
                    directory = watched[wd]
                    if not name:
                        if mask & opened:
                            scans[directory.name] += 1
                        if mask & access:
                            listed.add(directory.name)
                        continue
                    require(name not in regions[directory], f'Unexpected {directory.name} access to {name!r}')
                    if name == b'r.0.0.mca':
                        targets[directory] |= mask
                    continue
                require(watched[wd] == control, f'Unexpected event {mask:#x} on {watched[wd]}')
                observed |= mask
        require(observed & (access | opened) == (access | opened), 'Missing positive control on server.properties')
        if regions:
            require(all(mask & (access | opened) == (access | opened) for mask in targets.values()),
                    'Missing positive directory event control')
            # Main -> validateAndCreateAccess -> DirectoryValidator walks the save on both servers.
            # Count directory opens instead of individual readdir calls, which inotify can coalesce.
            require(listed == set(scans) and all(scans.values()), f'Incomplete directory control: {scans} {listed}')
            if baseline is None:
                print('PASS original sparse regions', sum(len(items) for items in regions.values()),
                      'remote opens=0, directory opens', scans, flush=True)
            else:
                require(scans == baseline, f'Directory opens changed: original {baseline}, target {scans}')
                print('PASS watched sparse regions', sum(len(items) for items in regions.values()),
                      'central reads observed, remote opens=0, extra directory opens=0', scans, flush=True)
        print('PASS inotify control opened+read; unrelated region, entities and offline player events=0', flush=True)
    finally:
        os.close(fd)


@contextmanager
def sparse_regions(work, world):
    """Mirror the file layout, not the chunk contents, of a 100,000 by 100,000 block pregeneration."""
    require(sys.platform.startswith('linux'), 'The large layout test requires Linux directory watches')
    require(work == work.resolve() and work.parent == smoke.fixture_directory() and work.name.startswith('liequan-')
            and world == work / 'server/world' and world == world.resolve(), 'Not a disposable migration fixture')
    smoke.check_test_space()
    span = range(-50000 // 512, 49999 // 512 + 1)
    total = 2 * len(span) ** 2
    space = os.statvfs(work)
    require(space.f_bavail * space.f_frsize > (3 << 30) + 8192 * total and space.f_favail > total + 50000,
            'Insufficient space or free inodes for the sparse fixture')
    regions = {}
    for group in ('region', 'entities'):
        folder = world / 'dimensions/minecraft/overworld' / group
        require(folder == folder.resolve() and folder.is_dir() and folder.stat().st_uid == os.getuid(),
                'Bad fixture region path')
        existing = {entry.name for entry in folder.iterdir()}
        names = regions[folder] = set()
        for x in span:
            for z in span:
                name = f'r.{x}.{z}.mca'
                # Exclude the spawn, reachable test coordinates, and preexisting level data.
                if max(abs(x), abs(z)) <= 6 or name in existing:
                    continue
                with (folder / name).open('xb') as region:
                    region.truncate(8192)
                names.add(name.encode())
    require(all(len(names) >= 38000 for names in regions.values()), 'Incomplete large layout')
    print('Sparse headers only, range', span.start, span.stop - 1, 'per axis, remote terrain and entity files',
          [len(files) for files in regions.values()], flush=True)
    yield regions
    for folder, names in regions.items():
        remaining = {os.fsencode(entry.name) for entry in folder.iterdir()}
        require(names <= remaining, 'The server removed synthetic distant region files')


def check_target(work, port, cp, jar, *, missing=False, interrupted=False, guards=False, overhead=False,
                 client=False, handoff=False, faults=False, indices=False, writing=False, large=False,
                 baseline=None):
    require(not large or baseline, 'A large layout requires the original directory control')
    root = work / 'server'
    world = root / 'world'
    probe = work / 'encounter'
    probe.mkdir()
    api, = (root / 'mods').glob('fabric-api-*.jar')
    smoke.build_probe(probe, cp, api, jar, 'LegacyWorldProbe', server_side=True)
    shutil.copyfile(probe / 'probe.jar', root / 'mods/check.jar')
    # Inside a 100,000 x 100,000 map, well beyond the owner and all simulated interactions.
    untouched = []
    offline = world / 'players/data/00000000-0000-4000-8000-0000000f4240.dat'
    distant = [world / 'dimensions/minecraft/overworld' / folder / 'r.-90.87.mca' for folder in ('region', 'entities')]
    for path in [*distant, offline]:
        with path.open('xb') as output:
            output.write(b'INTENTIONALLY INVALID UNRELATED TEST FILE')
        os.utime(path, (1000000000, 1000000000))
        untouched.append((path, path.stat()))

    def test(game, stage):
        result = game.command('tlm_migration_' + stage, 'TLM_PROBE (PASS|FAIL).*')
        require(result[1] == 'PASS', result[0])

    def remote(game, *, first):
        for prefix, pos in [('', '2050 80 -2045'), ('execute in minecraft:the_nether run ', '-1021 80 1026')]:
            if first:
                x, _, z = pos.split()
                game.command(prefix + f'forceload add {x} {z}', 'to be force loaded')
            prepare_entity_chunk(game, pos, prefix=prefix)

    def check(log):
        require(not (world / 'liequan-migration').exists(), 'Unexpected migration job')
        for path, before in untouched:
            now = path.stat()
            require((before.st_ino, before.st_mtime_ns, before.st_atime_ns, before.st_size) ==
                    (now.st_ino, now.st_mtime_ns, now.st_atime_ns, now.st_size), f'Unrelated test file changed: {path}')
        text = log.read_text()
        for error in ('/ERROR]', 'Failed to parse', 'Unknown registry', 'Liequan migration: validating',
                      'Missing data pack touhou_little_maid', 'TLM_PROBE FAIL'):
            require(error not in text, error)
        require('Liequan kept original legacy data' not in text or missing or guards or faults or indices or writing,
                'Unexpected damaged inventory')
        print('PASS saved, no full migration, distant region and entity file untouched', log.name, flush=True)

    @contextmanager
    def boot(stage):
        with watch_unrelated(root / 'server.properties', [path for path, _ in untouched], regions, baseline=baseline):
            with smoke.server(work, cp, stage, port) as game:
                yield game
        check(game.log)

    regions = ()
    if client:
        with boot('connected') as game:
            prepare_entity_chunk(game)
            game.command('setblock 8 80 6 ender_chest', 'Changed the block')
            with smoke.client_session(work, jar, port, game, 'LEGACY_CLIENT', probe='LegacyClientProbe') as live:
                def action(cmd):
                    live.command(cmd, 'TLM_PROBE CLIENT ' + cmd + '$')

                game.command('tp TlmTest 6.5 80 8.5 180 20', 'Teleported')
                action('LOGIN')
                action('PREVIEW')
                test(game, 'joined')
                action('OPEN')
                action('CHEST')
                test(game, 'chest')
                action('SHIFT')
                action('MOVED')
                action('CLOSE')
                action('OPEN')
                action('MOVED')
                test(game, 'transferred')
                action('CLOSE')
                action('OPEN_ENDER')
                action('ENDER')
                test(game, 'ender')
                action('CLOSE')
                # The player, without a chunk ticket from the probe, discovers the old far maid.
                game.command('tp TlmTest 2051.5 80 -2042.5 180 20', 'Teleported')
                action('NEAR_BARREL')
                # Seeing the barrel on the client does not imply the server has admitted the entities yet.
                prepare_entity_chunk(game, '2050 80 -2045', sprint=False)
                test(game, 'barrel_closed')
                action('OPEN_BARREL')
                action('BARREL')
                test(game, 'barrel_open')
                action('TAKE_BOX')
                action('BARREL_EMPTY')
                action('CLOSE')
                action('OPEN_BARREL')
                action('BARREL_EMPTY')
                test(game, 'barrel_taken')
                action('PUT_BOX')
                action('BARREL')
                action('CLOSE')
                action('OPEN_BARREL')
                action('BARREL')
                test(game, 'barrel_returned')
                action('CLOSE')
                game.command('tp TlmTest 6.5 80 8.5 180 20', 'Teleported')
                action('LOGIN')
                action('PREVIEW')
                test(game, 'wire')
                action('WIRE')
                action('WIRE_ACK')
                test(game, 'wire_result')
        with boot('persisted') as game:
            prepare_entity_chunk(game)
            test(game, 'persisted')
            game.command('forceload add 2050 -2045', 'to be force loaded')
            prepare_entity_chunk(game, '2050 80 -2045')
            test(game, 'barrel_saved')
        print('PASS actual login, chest, ender chest, distant barrel, shift-click, return and restart before reopen', flush=True)
        return

    if indices:
        for stage in ('indices', 'indices_saved'):
            with boot(stage) as game:
                prepare_entity_chunk(game)
                test(game, stage)
            require('fixture-private-marker' not in game.log.read_text(), 'private field leaked from index')
        print('PASS mixed healthy and invalid archive, world and backup indexes with restart', flush=True)
        return

    if writing:
        for stage in ('writing', 'writing_saved', 'writing_retry'):
            with boot(stage) as game:
                prepare_entity_chunk(game)
                test(game, stage)
                if stage == 'writing':
                    flush = game.command('save-all flush', 'Saved the game|An unexpected error occurred.*')
                    require(flush[0] == 'Saved the game', 'Entity save failed')
                    test(game, 'writing_again')
                game.command('tick sprint 80', 'Sprint completed')
            text = game.log.read_text()
            require('fixture-private-marker' not in text, 'private field leaked during save')
            require('UTFDataFormatException' not in text and 'Failed to save' not in text, 'write error')
            require('All dimensions are saved' in text and 'Exception stopping' not in text, 'shutdown failure')
            require('Ignoring exception loading entity' not in text and 'Skipping Entity' not in text,
                    'entity load error')
        print('PASS actual save-all, shutdown, two restarts, suspended inventory, transient retry and healthy neighbors',
              flush=True)
        return

    if faults:
        (root / 'tlm-faults').touch()
        for stage in ('faults', 'faults_saved', 'faults_retry'):
            with boot(stage) as game:
                prepare_entity_chunk(game)
                if stage == 'faults':
                    game.command('setblock 13 81 10 barrel', 'Changed the block')
                    game.command('forceload add 2050 -2045', 'to be force loaded')
                prepare_entity_chunk(game, '2050 80 -2045')
                test(game, stage)
                game.command('tick sprint 80', 'Sprint completed')
            text = game.log.read_text()
            require('fixture-private-marker' not in text, 'private field leaked')
            backup_root = world / 'dimensions/minecraft/overworld/data/maid_backups'
            for uid in (733, 734):
                require(not list(backup_root.glob(f'*/00000000-0000-0002-0000-{uid:012x}/*.dat')),
                        'Failed snapshot published as an automatic backup')
            require('Ignoring exception loading entity' not in text and 'Skipping Entity' not in text,
                    'entity load error')
        print('PASS malformed carriers, blocked data, source chunk, recovery and two restarts', flush=True)
        return

    if handoff:
        for stage in ('handoff', 'handoff_saved'):
            with boot(stage) as game:
                prepare_entity_chunk(game)
                if stage == 'handoff':
                    game.command('setblock 13 81 10 hopper', 'Changed the block')
                    game.command('tick sprint 80', 'Sprint completed')
                test(game, stage)
        print('PASS functional backpack slots, offhand, hopper, newly dropped nested box and restart', flush=True)
        return

    if guards or overhead:
        for stage in (('guards', 'guards_saved') if guards else ('overhead',)):
            with boot(stage) as game:
                prepare_entity_chunk(game)
                test(game, stage)
                if overhead:
                    game.command('tick sprint 20', 'Sprint completed')
                    test(game, 'overhead_finish')
                    game.command('tick sprint 2', 'Sprint completed')
                    test(game, 'concurrent')
                    game.command('tick sprint 40', 'Sprint completed')
                    test(game, 'concurrent_finish')
        return

    if missing:
        with boot('missing') as game:
            prepare_entity_chunk(game)
            remote(game, first=True)
            test(game, 'missing')
        with boot('missing_saved') as game:
            prepare_entity_chunk(game)
            remote(game, first=False)
            test(game, 'missing_saved')
        from pack_fixture import stage_pack
        stage_pack(root / 'mods', ('FarmersDelight-',))
        with boot('recovered') as game:
            prepare_entity_chunk(game)
            remote(game, first=False)
            test(game, 'recovered')
        require('Liequan kept original legacy data' not in game.log.read_text(), 'Recovered entity still locked')
        print('PASS restored optional dependency on same world, entities and nested inventory', flush=True)
        return

    with (sparse_regions(work, world) if large else nullcontext(())) as regions:
        with boot('unopened') as game:
            game.command('datapack list enabled', r'touhoulittlemaid-liequan \(Fabric mod\).*file/legacy_override')
            prepare_entity_chunk(game)
            test(game, 'untouched')
        if interrupted:
            # Restore selected files only in the disposable simulation, always after a clean stop.
            # The original 1.0.24 world is kept separately for an end-to-end hash check.
            data = world / 'dimensions/minecraft/overworld/data/touhou_little_maid'
            player, = (path for path in (world / 'players/data').glob('*.dat') if path != offline)
            archive = data / 'maid_archive.dat'
            locations = data / 'world_data.dat'
            initial = {f: f.read_bytes() for f in (player, archive, locations)}
            for stage, restore in [('discover', ()), ('lagging_player', (player, locations)),
                                   ('lagging_archive', (archive,)), ('consistent', ())]:
                for path in restore:
                    require(path.read_bytes() != initial[path], f'No change before rollback of {path.name}')
                    path.write_bytes(initial[path])
                with boot(stage) as game:
                    prepare_entity_chunk(game)
                    test(game, stage)
            print('PASS independent player, location index and archive rollback; final restart', flush=True)
            return
        with boot('opened') as game:
            prepare_entity_chunk(game)
            test(game, 'menus')
            remote(game, first=True)
            test(game, 'remote')
        with boot('recheck') as game:
            prepare_entity_chunk(game)
            remote(game, first=False)
            test(game, 'recheck')
        print('PASS on-demand upgrade and two restarts without preparation or a map scan', flush=True)


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('old_jar', type=Path)
    parser.add_argument('--farmers-delight', action='store_true')
    scenario = parser.add_mutually_exclusive_group()
    scenario.add_argument('--interrupted', action='store_true', help='Revert individual saved files only in the test copy')
    scenario.add_argument('--guards', action='store_true', help='Stage duplicate, stale and conflicting UUIDs')
    scenario.add_argument('--indices', action='store_true', help='Mix valid, conflicting and damaged records in saved indexes')
    scenario.add_argument('--faults', action='store_true', help='Reject bad records, save and retry with repaired data')
    scenario.add_argument('--writing', action='store_true', help='Fail active entity writes and verify actual disk records')
    scenario.add_argument('--overhead', action='store_true', help='Measure menu CPU cost with a server-side player')
    scenario.add_argument('--large-map', action='store_true', help='Watch sparse distant region headers on Linux')
    scenario.add_argument('--missing', action='store_true', help='Remove and reinstall the Farmer’s Delight test dependency')
    scenario.add_argument('--client', action='store_true', help='Check actual menu synchronization in one private Xvfb client')
    scenario.add_argument('--handoff', action='store_true', help='Exercise old furnace, tank, hopper, drop and offhand slots')
    args = parser.parse_args()
    if args.client and args.farmers_delight:
        parser.error('The standalone login fixture uses only the base mods on both ends')
    with patch.dict(os.environ, TLM_LEGACY_REAL_CLIENT='1' if args.client else '0',
                    TLM_LEGACY_HANDOFF='1' if args.handoff else '0'):
        run_fixture(args)


def run_fixture(args):
    jar = smoke.verify()
    work, port, cp = generate(args.old_jar.resolve(strict=True), farmers_delight=args.farmers_delight or args.missing)
    root = work / 'server'
    source = (root / 'world').rename(work / 'origin')
    before = {p.relative_to(source): sha(p) for p in source.rglob('*') if p.is_file()}
    (root / 'mods/writer.jar').unlink()
    baseline = None
    if args.large_map:
        world = shutil.copytree(source, root / 'world')
        with patch.object(smoke, 'VERSION', OLD_VERSION), patch.object(smoke, 'FABRIC_ID', ORIGINAL):
            with sparse_regions(work, world) as regions:
                with watch_unrelated(root / 'server.properties', [], regions) as baseline:
                    with smoke.server(work, cp, 'original_layout', port) as game:
                        check_original_warnings(game)
                        prepare_entity_chunk(game)
        world.rename(work / 'original_layout')
    (root / 'mods/old.jar').unlink()
    shutil.copyfile(jar, root / 'mods' / jar.name)
    if args.missing:
        (root / 'mods/sample-0.jar').rename(work / 'removed.jar')
    shutil.copytree(source, root / 'world')
    check_target(work, port, cp, jar, interrupted=args.interrupted, guards=args.guards, overhead=args.overhead,
                 client=args.client, missing=args.missing, handoff=args.handoff, faults=args.faults, indices=args.indices,
                 writing=args.writing, large=args.large_map, baseline=baseline)
    after = {p.relative_to(source): sha(p) for p in source.rglob('*') if p.is_file()}
    require(before == after, 'Source world changed')
    print(f'PASS source unchanged, {len(before)} files', flush=True)


if __name__ == '__main__':
    run()
