"""Use only locally supplied, hash-matched pack dependencies in disposable test worlds."""
import hashlib
import json
import os
from pathlib import Path
import shutil
from zipfile import ZipFile

from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify

REFERENCE = Path(os.environ.get('TLM_MRPACK', Path.home() / '下载/洌泉女仆扫帚兼容修复.mrpack'))
LOCAL = Path(os.environ.get('TLM_SAMPLE_MODS', Path.home() / '.local/share/SJMCL/.minecraft/versions/洌泉/mods'))
CORE = ('FarmersDelight-', 'kaleidoscope_cookery-', 'kaleidoscope_tavern-', 'drinkbeer-refill-', 'ubesdelight-',
        'kaleidoscope_world_liquor-', 'kaleidoscope_orchard-', 'kaleidoscope_grilling-', 'kaleidoscope_chinesefood-',
        '新年乐事.jar', 'kaleidoscope_end-', 'kaleidoscope-flora-', 'delightlib-', 'moredelight-')


def stage_pack(directory, names=CORE):
    selected = []
    # The installed pack may be newer than the original download. Use its verified server manifest when specified.
    if manifest := os.environ.get('TLM_CFS_MANIFEST'):
        records = json.loads(Path(manifest).read_text(encoding='utf-8'))['mods']['server']
        for name in names:
            choices = [r for r in records if name in r['filename']]
            if not choices and name == 'kaleidoscope_grilling-':
                choices = [r for r in records if r['id'] == 'orient_hotpot_grilling']
            require(len(choices) == 1, 'No unique server dependency for ' + name)
            entry = choices[0]
            require(Path(entry['filename']).name == entry['filename'] and entry['filename'].endswith('.jar'), 'Invalid mod filename')
            data = (LOCAL / entry['filename']).read_bytes()
            require(hashlib.sha256(data).hexdigest() == entry['sha256'], 'Mod checksum mismatch for ' + name)
            dest = directory / f'sample-{len(selected)}.jar'
            dest.write_bytes(data)
            selected.append(dest)
        return selected
    with ZipFile(REFERENCE) as pack:
        index = json.loads(pack.read('modrinth.index.json'))
        for name in names:
            embedded = [n for n in pack.namelist() if n.startswith('overrides/mods/') and name in n and n.endswith('.jar')]
            dest = directory / f'sample-{len(selected)}.jar'
            if embedded:
                require(len(embedded) == 1, 'Ambiguous pack entry for ' + name)
                dest.write_bytes(pack.read(embedded[0]))
            else:
                entries = [f for f in index['files'] if name in f['path'] and f['path'].endswith('.jar')]
                require(len(entries) == 1, 'Ambiguous dependency for ' + name)
                digest = entries[0]['hashes']['sha1']
                source = next((p for p in LOCAL.glob('*.jar') if name in p.name
                               and hashlib.sha1(p.read_bytes()).hexdigest() == digest), None)
                require(source is not None, 'No local match for ' + entries[0]['path'])
                shutil.copyfile(source, dest)
            selected.append(dest)
    return selected


def stage_work_mods(directory, *, sample=True, lithium=False, optional=()):
    names = (CORE if sample else ()) + optional
    if lithium:
        names += ('lithium-',)
    return stage_pack(directory, names) if names else []


def run_probe(name, command, *, sample=True, actions=None, restart=None, before=None, dependencies=(), lithium=False,
              optional=(), extra_mixins=()):
    artifact = verify()
    root, port, cp = prepare_server(artifact, 'liequan-')
    directory = root / 'server'
    mods = directory / 'mods'
    api, = mods.glob('fabric-api-*.jar')
    extras = stage_work_mods(mods, sample=sample, lithium=lithium, optional=optional)
    for dependency in dependencies:
        extras.append(Path(shutil.copyfile(dependency, mods / dependency.name)))
    # One optional addon packages partial Forge config shims. Compile against the real config port first.
    build_probe(directory, [*cp, *mods.glob("forgeconfigapiport-*.jar"), *extras], api, artifact, name,
                server_side=True, extra_mixins=extra_mixins)
    shutil.copyfile(directory / 'probe.jar', mods / 'test-probe.jar')
    with server(root, cp, 'probe', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
        if before:
            before(game)
        require(game.command(command, r'TLM_PROBE (PASS|FAIL).*')[1] == 'PASS', name + ' failed')
        if actions:
            actions(game)
    if restart:
        with server(root, cp, 'after-restart', port) as game:
            prepare_entity_chunk(game)
            restart(game)


if __name__ == '__main__':
    run_probe('PackMealProbe', 'tlm_sample')
