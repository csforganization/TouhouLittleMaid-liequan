"""Generate real Fabric 1.0.24 worlds, then migrate and verify them with the packaged mod."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import time
from unittest.mock import patch
from zipfile import ZipFile

import smoke
from smoke import require, prepare_entity_chunk

ORIGINAL = 'touhou_little_maid'
OLD_VERSION = '1.0.24+mc26.2'


def sha(file):
    with file.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def check_original_warnings(game):
    # This exact old artifact ships a client accessor in the dedicated server mixin list.
    text = game.log.read_text()
    lines = re.search(r'Error loading class: net/minecraft/client/particle/Particle .*?\n.*?'
                      r'Particle was not found touhou_little_maid_fabric.mixins.json:accessor.ParticleAccessor '
                      r'from mod touhou_little_maid\n', text)
    if lines and len(game.errors) == 1 and 'Error loading class: net/minecraft/client/particle/Particle ' in game.errors[0]:
        print('Original 1.0.24 ParticleAccessor warning confirmed', flush=True)
        game.errors.pop()


def generate(artifact, *, farmers_delight=False):
    with ZipFile(artifact) as jar:
        meta = json.loads(jar.read('fabric.mod.json'))
        require((meta['id'], meta['version']) == (ORIGINAL, OLD_VERSION), 'Wrong original mod')
    print('Original', OLD_VERSION, sha(artifact), flush=True)
    with patch.object(smoke, 'VERSION', OLD_VERSION), patch.object(smoke, 'FABRIC_ID', ORIGINAL):
        work, port, cp = smoke.prepare_server(artifact, 'liequan-')
        root = work / 'server'
        mods = root / 'mods'
        if farmers_delight:
            from pack_fixture import stage_pack
            stage_pack(mods, ('FarmersDelight-',))
        jar = (mods / artifact.name).rename(mods / 'old.jar')
        api, = mods.glob('fabric-api-*.jar')
        smoke.build_probe(root, cp, api, jar, 'LegacyWorldWriter', server_side=True)
        shutil.copyfile(root / 'probe.jar', mods / 'writer.jar')
        pack = root / 'world/datapacks/legacy_override'
        pack.mkdir(parents=True)
        (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {
            'description': 'Migration test', 'min_format': [107, 1], 'max_format': [107, 1]}}))
        # Unopened, player-placed containers may still roll tables that use the legacy filling function later.
        with ZipFile(artifact) as bundle:
            loot = json.loads(bundle.read('data/touhou_little_maid/loot_table/chest/tank_backpack.json'))
        entries = loot['pools'][0]['entries'][:3]
        loot['pools'] = [dict(rolls=1, entries=[entry]) for entry in entries]
        table = pack / 'data/legacy_test/loot_table/old_tanks.json'
        table.parent.mkdir(parents=True)
        table.write_text(json.dumps(loot))
        with smoke.server(work, cp, 'old', port) as game:
            check_original_warnings(game)
            for prefix, x, z in [('', 0, 0), ('', 2050, -2045), ('execute in minecraft:the_nether run ', -1021, 1026)]:
                game.command(f'{prefix}forceload add {x} {z}', 'to be force loaded')
                for attempt in range(180):
                    if attempt: time.sleep(0.5)
                    game.command('tick sprint 100', 'Sprint completed')
                    if game.command(prefix + f'execute if loaded {x} 80 {z}', 'Test passed|Test failed')[0] == 'Test passed':
                        break
                else:
                    raise ValueError('Legacy chunk did not load')
            game.command('execute in minecraft:the_nether run fill -1024 79 1024 -1013 87 1035 air',
                         'Successfully filled|No blocks were filled')
            game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
            game.command('setblock 10 80 14 chest{LootTable:"legacy_test:old_tanks",LootTableSeed:71L}', 'Changed the block')
            result = game.command('tlm_migration_source', 'TLM_PROBE (PASS|FAIL).*')
            require(result[1] == 'PASS', result[0])
            game.command('tick sprint 60', 'Sprint completed')
            game.command('forceload remove 2050 -2045', 'Unmarked chunk')
            game.command('execute in minecraft:the_nether run forceload remove -1021 1026', 'Unmarked chunk')
            game.command('tick sprint 600', 'Sprint completed')
            game.command('datapack list enabled', r'touhou_little_maid \(Fabric mod\).*file/legacy_override')
            # A real player may stop the server after the grave has appeared but before the body is gone.
            game.command('tick freeze', 'The game is frozen')
            game.command('tlm_migration_death', 'TLM_PROBE PASS old-death true false')
        return work, port, cp


def check_target(work, port, cp, jar):
    root = work / 'server'
    world = root / 'world'
    report = world / 'liequan-migration'
    probe = work / 'target'
    probe.mkdir()
    api, = (root / 'mods').glob('fabric-api-*.jar')
    smoke.build_probe(probe, cp, api, jar, 'LegacyWorldProbe', server_side=True)
    shutil.copyfile(probe / 'probe.jar', root / 'mods/check.jar')

    def test(game, stage):
        result = game.command('tlm_migration_' + stage, 'TLM_PROBE (PASS|FAIL).*')
        require(result[1] == 'PASS', result[0])

    def load(game, prefix, x, z):
        for attempt in range(180):
            if attempt:
                time.sleep(0.2)
            game.command('tick sprint 100', 'Sprint completed')
            if game.command(prefix + f'execute if loaded {x} 80 {z}', 'Test passed|Test failed')[0] == 'Test passed':
                return
        raise ValueError('Remote chunk did not load')

    with smoke.server(work, cp, 'first', port) as game:
        game.command('datapack list enabled', r'touhoulittlemaid-liequan \(Fabric mod\).*file/legacy_override')
        prepare_entity_chunk(game)
        test(game, 'offline')
        for prefix, x, z in [('', 2050, -2045), ('execute in minecraft:the_nether run ', -1021, 1026)]:
            game.command(f'{prefix}forceload add {x} {z}', 'to be force loaded')
            load(game, prefix, x, z)
        test(game, 'containers')
    subprocess.run(['java', '-jar', str(jar), '--status', str(world)], check=True)
    rows = (report / 'maids.tsv').read_text().splitlines()
    expected = 21
    require(len(rows) == expected and len({row.split('\t')[0] for row in rows}) == expected, 'Archive uniqueness')
    print('\n'.join(rows), flush=True)
    graves = (report / 'graves.tsv').read_text().splitlines()
    require(len(graves) == 3 and {row.split('\t')[2][-2:] for row in graves[1:]} == {'0a', '0f'},
            'Missing grave associations')
    require(all(row.split('\t')[3] == '1' and int(row.split('\t')[4]) >= 10 for row in graves[1:]),
            'Incomplete grave contents')
    summary = (report / 'summary.txt').read_text()
    require('stale_locations=1' in summary and 'displays=3' in summary and 'graves=2' in summary
            and 'dying=1' in summary,
            'Wrong legacy location, display or grave accounting')
    require('maids=20 living=4 slab=6 photo=7 film=3 wild=1' in summary, 'Missing inventory variants')
    receipt = sha(report / 'complete')
    with smoke.server(work, cp, 'second', port) as game:
        game.command('datapack list enabled', r'touhoulittlemaid-liequan \(Fabric mod\).*file/legacy_override')
        prepare_entity_chunk(game)
        load(game, '', 2050, -2045)
        load(game, 'execute in minecraft:the_nether run ', -1021, 1026)
        test(game, 'restart')
    require(sha(report / 'complete') == receipt, 'Migration was run twice')
    old_ids = (work / 'old-registry.txt').read_text().splitlines()
    require(len(old_ids) >= 273 and (work / 'missing-registries.txt').read_bytes() == b'',
            'Original registry comparison incomplete or missing keys')
    for name in ('first', 'second'):
        log = (work / f'{name}.log').read_text()
        require(('Liequan migration: complete' in log) == (name == 'first'), 'Wrong boot guard')
        require('Missing data pack touhou_little_maid' not in log, 'Lost pack selection')
        if (work / 'origin/datapacks/legacy_override/data/legacy_test/loot_table/old_tanks.json').exists():
            require('TLM_PROBE CHECK old tank loot=' in log, 'Legacy loot table skipped')
        require('/ERROR]' not in log and 'Failed to parse' not in log and 'Unknown registry' not in log,
                'Check new server log ' + name)
    subprocess.run(['java', '-jar', str(jar), '--status', str(world)], check=True)
    for leaf in ('graves.tsv', 'maids.tsv', 'copy.sha256', 'summary.txt', 'complete'):
        file = report / leaf
        correct = file.read_bytes()
        try:
            file.write_bytes(correct[:-1])
            status = subprocess.run(['java', '-jar', str(jar), '--status', str(world)], capture_output=True)
            require(status.returncode == 1, 'Accepted changed receipt ' + leaf)
        finally:
            file.write_bytes(correct)
    print('PASS exact original → Liequan and restart, report integrity, data pack priority', flush=True)


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('old_jar', type=Path)
    parser.add_argument('--farmers-delight', action='store_true',
                        help='stage the local verified Farmers Delight, prove missing contents block the upgrade and retry')
    args = parser.parse_args()
    jar = smoke.verify()
    work, port, cp = generate(args.old_jar.resolve(strict=True), farmers_delight=args.farmers_delight)
    server = work / 'server'
    source = (server / 'world').rename(work / 'origin')
    before = {p.relative_to(source): sha(p) for p in source.rglob('*') if p.is_file()}
    (server / 'mods/old.jar').unlink()
    (server / 'mods/writer.jar').unlink()
    shutil.copyfile(jar, server / 'mods' / jar.name)
    target = server / 'world'
    if args.farmers_delight:
        from legacy_safety import blocked
        saved = (server / 'mods/sample-0.jar').rename(work / 'removed.jar')
        blocked(work, cp, port, jar, source, 'uninstalled')
        saved.rename(server / 'mods/sample-0.jar')
    subprocess.run(['java', '-jar', str(jar), '--prepare', str(source), str(target)], check=True)
    for path, digest in before.items():
        if path != Path('session.lock'):
            require(sha(target / path) == digest, f'Changed input file {path}')
    check_target(work, port, cp, jar)
    if args.farmers_delight:
        for stage in ('first', 'second'):
            require('TLM_PROBE CHECK nested crop=9' in (work / (stage + '.log')).read_text(), 'No real modded item')
    after = {p.relative_to(source): sha(p) for p in source.rglob('*') if p.is_file()}
    require(before == after, 'Source files changed')
    print(f'PASS source unchanged, {len(before)} files', flush=True)


if __name__ == '__main__':
    run()
