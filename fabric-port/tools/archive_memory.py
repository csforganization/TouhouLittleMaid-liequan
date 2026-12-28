"""Measure private management snapshots on a disposable server. Requires JDK 25 jcmd."""
import argparse
from hashlib import sha256
import re
import shutil
from unittest.mock import patch

import smoke
from load_fixture import live_objects, select_build
from pack_fixture import stage_work_mods

PREFIX = 'archive-memory-'
PACKAGE = 'com.github.tartaricacid.touhoulittlemaid.'


def live(game, count):
    rows, heap = live_objects(game, PREFIX)
    smoke.require(PACKAGE + 'entity.passive.EntityMaid' not in rows, 'Sample maid is still live')
    entries = rows.get(PACKAGE + 'admin.MaidArchive$Entry', (0, 0))[0]
    smoke.require(entries == count, f'Expected {count} private records, got {entries}')

    def instance_size(cls):
        instances, total = rows[cls]
        smoke.require(instances and total % instances == 0, 'Nonuniform size for ' + cls)
        return total // instances

    tag = 'net.minecraft.nbt.CompoundTag'
    return heap, rows[tag][0], instance_size(tag), instance_size


def disk(work, cp, port):
    directory = work / 'server'
    archive = directory / 'world/dimensions/minecraft/overworld/data/touhou_little_maid/maid_archive.dat'
    smoke.require(work.parent == smoke.fixture_directory() and work.name.startswith(PREFIX)
                  and archive.resolve() == archive and not archive.exists(), 'Expected an empty private world')
    with smoke.server(work, cp, 'export', port) as game:
        for phase in ('heavy', 'current', 'export', 'drop'):
            result = game.command('tlm_sample_' + phase, r'COST (PASS|FAIL).*')
            smoke.require(result[0] == 'COST PASS ' + phase, result[0])
        live(game, 0)
    sample = directory / 'sample-archive.dat'
    smoke.require(sample.resolve() == sample and sample.is_file() and archive.resolve() == archive
                  and not archive.exists(), 'Unexpected archive in fixture')
    archive.parent.mkdir(parents=True, exist_ok=True)
    with sample.open('rb') as source, archive.open('xb') as out:
        shutil.copyfileobj(source, out)

    def identity():
        info = archive.stat()
        return info.st_ino, info.st_mtime_ns, info.st_size, sha256(archive.read_bytes()).hexdigest()

    before = identity()
    for stage in ('read_1', 'read_2'):
        with smoke.server(work, cp, stage, port) as game:
            game.command('tick sprint 1200', 'Sprint completed')
            game.command('save-all flush', 'Saved the game')
            rows, heap = live_objects(game, PREFIX)
            for name, count in [('admin.MaidArchive', 1), ('admin.MaidArchive$Entry', 512),
                                ('migration.MaidSavedData', 0), ('entity.passive.EntityMaid', 0)]:
                actual = rows.get(PACKAGE + name, (0, 0))[0]
                smoke.require(actual == count, f'{name}: expected {count}, got {actual}')
            smoke.require(identity() == before, 'Idle save rewrote the archive')
            print('DISK', stage, 'archive bytes', before[2], 'heap bytes', heap, flush=True)
        smoke.require(identity() == before, 'Shutdown rewrote the archive')
    print('PASS 512 heavy records, one archive, no staging reference, no live maids, two idle saves and stops unchanged')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--disk', action='store_true', help='Restart with a full isolated archive and check idle saves')
    mode.add_argument('--cadence', action='store_true', help='Measure staggered archive updates over two 600-tick cycles')
    args, artifact, version = select_build(parser)
    smoke.require(not args.reference or version in ('1.7.3+mc26.2', '1.7.7+mc26.2'),
                  'Use a verified 1.7.3 or 1.7.7 archive as a control')
    legacy_blanks = version == '1.7.3+mc26.2'
    work, port, cp = smoke.prepare_server(artifact, PREFIX)
    directory = work / 'server'
    mods = directory / 'mods'
    api, = mods.glob('fabric-api-*.jar')
    stage_work_mods(mods, sample=False, lithium=args.lithium)
    smoke.build_probe(directory, cp, api, artifact, 'ArchiveFootprint', server_side=True)
    shutil.copyfile(directory / 'probe.jar', mods / 'test-archive.jar')
    if args.disk:
        smoke.require(not args.reference, 'The disk test requires the current archive loader')
        disk(work, cp, port)
        return
    with patch.object(smoke, 'VERSION', version), smoke.server(work, cp, 'snapshots', port) as game:
        def stage(phase):
            match = game.command('tlm_sample_' + phase, r'COST (PASS|FAIL).*')
            smoke.require(match[0] == 'COST PASS ' + phase, match[0])

        game.command('forceload add 0 0', 'to be force loaded')
        smoke.prepare_entity_chunk(game)
        game.command('tick sprint 1000', 'Sprint completed')
        game.command('tick freeze', 'The game is frozen')
        check = 'legacy' if legacy_blanks else 'current'
        if args.cadence:
            for phase in ('warm', 'drop', 'cadence', check, 'reload', check, 'drop'):
                stage(phase)
            live(game, 0)
            lines = re.findall(r'COST cadence n=512 ticks=1200 writes=1024 peak=\d+ idle=\d+ .*', game.log.read_text())
            smoke.require(len(lines) == 1, 'Missing cadence result')
            print('PASS', version, lines[0])
            return
        for phase in ('warm', 'light', 'heavy'):
            stage(phase)
            if phase != 'warm':
                fresh = live(game, 512)
            stage(check)
            stage('reload')
            if phase != 'warm':
                loaded = live(game, 512)
            stage(check)
            stage('drop')
            base = live(game, 0)
            if phase != 'warm':
                checks = re.findall(r'COST checked blanks=(\d+) private=(\d+) maps=(\d+) type=([\w.$]+)',
                                    game.log.read_text())
                smoke.require(len(checks) >= 2 and checks[-1] == checks[-2], 'Blank count changed after reload')
                blanks, private, maps = map(int, checks[-1][:3])
                backing = checks[-1][3]
                smoke.require(private == maps, 'Backing map count changed')
                for step, (heap, tags, tag_size, size_of) in (('fresh', fresh), ('loaded', loaded)):
                    map_size = size_of(backing)
                    print('BLANKS', phase, step, 'slots', blanks, 'instances', private, 'tagBytes', tag_size,
                          'mapBytes', map_size, 'shallowBytes', private * (tag_size + map_size), 'type', backing)
                    print('ARCHIVE', phase, step, 'count', 512, 'heapBytes', heap, 'baseline', base[0],
                          'deltaBytes', heap - base[0], 'deltaTags', tags - base[1])
        trace = game.log.read_text()
        for n, repeats in ((76, 2), (73, 4)):
            total = n * 512
            instances = total if legacy_blanks else 512
            message = f'COST checked blanks={total} private={instances} maps={instances}'
            smoke.require(trace.count(message) == repeats, 'Unexpected number of empty slot placeholders')
        smoke.require(trace.count('COST independent encoded records 512') == 3, 'Missing round trips')
    print('PASS', version, '512 private records, independent copies, round trips, no live maids or added chunks')


if __name__ == '__main__':
    run()
