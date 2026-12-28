"""Form and save a real 1.0.24 altar, furniture and boards, then compare all old fields on two boots."""
import argparse
import json
from pathlib import Path
import shutil
from unittest.mock import patch
from zipfile import ZipFile

import smoke
from legacy_migration import ORIGINAL, OLD_VERSION, check_original_warnings, sha
from smoke import prepare_entity_chunk, require
from switcher_smoke import MODES, UID, mode_list


def probe(work, cp, artifact, label):
    mods = work / 'server/mods'
    api, = mods.glob('fabric-api-*.jar')
    folder = work / label
    folder.mkdir()
    smoke.build_probe(folder, cp, api, artifact, 'LegacyBuildingsProbe', server_side=True)
    shutil.copyfile(folder / 'probe.jar', mods / 'buildings.jar')


def test(game, stage):
    result = game.command('tlm_buildings_' + stage, 'TLM_PROBE (PASS|FAIL) buildings .*')
    require(result[1] == 'PASS', result[0])


def setup(game):
    game.command('forceload add 0 0', 'to be force loaded')
    game.command('tick freeze', 'The game is frozen')
    prepare_entity_chunk(game)
    game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
    game.command('fill 0 89 0 15 89 15 stone', 'Successfully filled')
    game.command('place template touhou_little_maid:altar_south 4 80 4', 'Loaded template')
    game.command('fill 1 90 1 5 90 5 touhou_little_maid:picnic_mat[part=side]{CenterPos:[I;3,90,3]}',
                 'Successfully filled 25 block')
    for pos, block in [
        ('3 90 3', 'picnic_mat[part=center]{CenterPos:[I;3,90,3],StorageItem:{stacks:[' + '{},' * 8 +
         '{id:"minecraft:apple",count:11}]}}'),
        ('7 90 9', 'cchess'), ('9 90 9', 'gomoku'), ('11 90 9', 'wchess'),
        ('1 90 10', 'keyboard{SitId:[I;0,0,0,407]}'),
        ('3 90 10', 'garage_kit{ExtraData:{id:"minecraft:pig",CustomName:"OldPig",Age:-34}}'),
        ('5 90 10', 'statue[is_tiny=true]{StatueSize:"tiny",CoreBlock:1b,CoreBlockPos:[I;5,90,10],'
                    'AllBlocks:[[I;5,90,10]],ExtraMaidData:{id:"minecraft:cat",CustomName:"OldCat"}}'),
        ('1 90 14', 'blue_maid_bed[part=foot,facing=north] strict'),
        ('1 90 13', 'blue_maid_bed[part=head,facing=north]{BedColor:"blue"}'),
        ('9 90 5', 'model_switcher{InfoList:' + mode_list(MODES) + ',EntityUuid:' + UID + ',ListIndex:1}'),
        ('12 90 6', 'maid_beacon[position=down] strict'),
        ('12 91 6', 'maid_beacon[position=up_n_s]{StoragePower:3.25f,PotionIndex:-1,OverflowDelete:1b}')
    ]:
        result = game.command('setblock ' + pos + ' touhou_little_maid:' + block,
                              'Changed the block|Could not set|Unknown block|Expected .*|Incorrect argument')
        require(result[0] == 'Changed the block', 'Block ' + pos + ' ' + result[0])
    for entity in ('box 4.5 90 13.5 {OpenStage:0,TextureIndex:5,NoGravity:1b}',
                   'broom 7.5 90 13.5 {Owner:[I;0,14,0,52],NoGravity:1b}',
                   'fairy 10.5 90 13.5 {FairyType:5,IsBaby:1b,NoAI:1b,NoGravity:1b,PersistenceRequired:1b}'):
        game.command('summon touhou_little_maid:' + entity, 'Summoned new')
    test(game, 'build')
    game.command('data merge block 4 82 6 {StorageItem:{stacks:[{id:"minecraft:diamond",count:1}]}}',
                 'Modified block data')
    test(game, 'record')


def run():
    parser = argparse.ArgumentParser()
    parser.add_argument('old_jar', type=Path)
    old = parser.parse_args().old_jar.resolve(strict=True)
    with ZipFile(old) as bundle:
        info = json.loads(bundle.read('fabric.mod.json'))
    require((info['id'], info['version']) == (ORIGINAL, OLD_VERSION), 'Expected the original 1.0.24 JAR')
    jar = smoke.verify()
    print('Original', sha(old), 'replacement', sha(jar), flush=True)
    with patch.object(smoke, 'VERSION', OLD_VERSION), patch.object(smoke, 'FABRIC_ID', ORIGINAL):
        work, port, cp = smoke.prepare_server(old, 'liequan-')
        root = work / 'server'
        props = root / 'server.properties'
        props.write_text(props.read_text().replace('difficulty=peaceful', 'difficulty=normal'))
        mods = root / 'mods'
        placed = (mods / old.name).rename(mods / 'old.jar')
        probe(work, cp, placed, 'source-probe')
        with smoke.server(work, cp, 'buildings-old', port) as game:
            check_original_warnings(game)
            setup(game)
    before = (root / 'world').rename(work / 'old-world')
    files = {p.relative_to(before): sha(p) for p in before.rglob('*') if p.is_file()}
    reference = sha(root / 'original-buildings.nbt')
    placed.unlink()
    (mods / 'buildings.jar').unlink()
    shutil.copyfile(jar, mods / jar.name)
    probe(work, cp, jar, 'target-probe')
    shutil.copytree(before, root / 'world')
    for stage in ('load', 'take'):
        with smoke.server(work, cp, 'buildings-' + stage, port) as game:
            game.command('tick freeze', 'The game is frozen')
            prepare_entity_chunk(game)
            test(game, stage)
    require(reference == sha(root / 'original-buildings.nbt'), 'Block reference changed')
    require(files == {p.relative_to(before): sha(p) for p in before.rglob('*') if p.is_file()}, 'Original changed')
    print('PASS original 1.0.24 building data, two boots, removal, unchanged old files', len(files))


if __name__ == '__main__':
    run()
