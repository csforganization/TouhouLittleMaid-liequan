"""Upgrade only a disposable r194 Fabric world. Never read a player's configuration or save."""

import argparse
from hashlib import sha256
from pathlib import Path
from shutil import copyfile
from unittest.mock import patch

import smoke
from verify_jar import FABRIC_ID, MOD_ID, ROOT, require, verify

R194 = 'a09758d8b9a4ac2be0fb8e02645b3162341685281a10e5b0725899f4bc02cf12'


def snapshot(game):
    smoke.prepare_entity_chunk(game)
    for condition in ('block 10 80 8 touhou_little_maid:snack_cabinet',
                      f'items entity {smoke.MAID} weapon.mainhand touhou_little_maid:film'):
        result = game.command('execute if ' + condition, 'Test passed|Test failed')
        require(result[0] == 'Test passed', condition)
    return tuple(smoke.entity_data(game, key) for key in ('UUID', 'Owner', '"fabric:attachments"."touhou_little_maid:task".task_id'))


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--reference', type=Path, default=ROOT.parent / '.legacy/fabric-r194/a09758d8.jar.ref')
    old = parser.parse_args().reference
    require(sha256(old.read_bytes()).hexdigest() == R194, 'Expected archived r194 JAR')
    artifact = verify()
    work, port, cp = smoke.prepare_server(artifact, 'identity-')
    base = work / 'server'
    mods = base / 'mods'
    current = mods / artifact.name
    current.rename(work / artifact.name)
    previous = mods / 'r194.jar'
    copyfile(old, previous)
    with patch.multiple(smoke, FABRIC_ID=MOD_ID, VERSION='1.0.29+mc26.2'):
        with smoke.server(work, cp, 'old', port) as game:
            game.command('forceload add 0 0', 'to be force loaded')
            smoke.prepare_entity_chunk(game)
            game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
            game.command('setblock 10 80 8 touhou_little_maid:snack_cabinet', 'Changed the block')
            game.command('summon touhou_little_maid:maid 8.5 80 8.5 '
                         '{Tags:["tlm_test"],Owner:[I;1,2,3,4],NoAI:1b,PersistenceRequired:1b}', 'Summoned new')
            game.command(f'item replace entity {smoke.MAID} weapon.mainhand with touhou_little_maid:film', 'Replaced')
            before = snapshot(game)
    previous.rename(work / 'r194.jar')
    (work / artifact.name).rename(current)
    config = base / 'config'
    legacy = [config / f'{MOD_ID}-{kind}.toml' for kind in ('common', 'server')]
    legacy.extend((config / MOD_ID / 'sites').glob('*.json'))
    require(len(legacy) == 5 and not (config / FABRIC_ID).exists(), 'Unexpected r194 files')
    marker = config / MOD_ID / 'settings/legacy-only.yml'
    marker.write_text('# old instance only\n')
    legacy.append(marker)
    saved = {p: (p.stat().st_mtime_ns, sha256(p.read_bytes()).digest()) for p in legacy}
    with smoke.server(work, cp, 'upgraded', port) as game:
        require(snapshot(game) == before, 'Maid identity, owner or task changed')
    require(all((p.stat().st_mtime_ns, sha256(p.read_bytes()).digest()) == v for p, v in saved.items()),
            'Rewrote old configuration')
    for kind in ('common', 'server'):
        require((config / f'{FABRIC_ID}-{kind}.toml').is_file(), 'Missing ' + kind)
    root = config / FABRIC_ID
    for folder in ('settings', 'skills', 'packs/touhou_little_maid-1.0.0'):
        require((root / folder).is_dir(), 'Missing ' + folder)
    for site in ('llm', 'tts', 'stt'):
        require((root / f'sites/{site}.json').is_file(), 'Missing ' + site)
    require(not (root / 'settings' / marker.name).exists(), 'Imported old settings')
    print('PASS: r194 world retained block, held item, maid UUID, owner and task. New config isolated.')


if __name__ == '__main__':
    run()
