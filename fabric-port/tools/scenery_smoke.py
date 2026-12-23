"""Extend the existing six-mod integration session, without starting a second client."""
from contextlib import contextmanager
import json
import os
from pathlib import Path
import subprocess
from unittest.mock import patch
from zipfile import ZipFile

import compat_smoke as compat
import smoke

COLORS = ('pink', 'white', 'black', 'yellow', 'blue', 'green', 'purple')


def probes(work, artifact, extras):
    # One temporary client-only mod with two entry points. Do not alter the application JAR.
    smoke.check_test_space()
    out = work / 'probe'
    out.mkdir()
    api, = (work / 'server/mods').glob('fabric-api-*.jar')
    cp = [*smoke.fabric('client'), *smoke.client_runtime()[1], artifact, *extras]
    with ZipFile(api) as bundle:
        for key in bundle.namelist():
            if key.endswith('.jar'):
                dep = out / Path(key).name
                with dep.open('xb') as stream:
                    stream.write(bundle.read(key))
                cp.append(dep)
    names = ('CompatProbe', 'SceneryProbe')
    subprocess.run(['javac', '-proc:none', '-cp', os.pathsep.join(map(str, cp)), '-d', str(out),
                    *(smoke.ROOT / 'tools' / (name + '.java') for name in names)], check=True, timeout=60)
    with ZipFile(work / 'probe.jar', 'x') as jar:
        for p in out.rglob('*.class'):
            jar.write(p, p.relative_to(out))
        jar.writestr('fabric.mod.json', json.dumps({
            'schemaVersion': 1, 'id': 'tlm_test_probe', 'version': '1.0.0', 'environment': 'client',
            'entrypoints': {'client': ['dev.liequan.smoke.' + name for name in names]},
            'depends': {smoke.FABRIC_ID: '*'}
        }))


def view(client, game):
    # The farmer's harvest stays untouched. Use the diner's decoration slot and leave it empty afterwards.
    game.command(f'tp {smoke.FARMER} 1.5 80 12.5', 'Teleported')
    game.command(f'tp {smoke.MAID} 8.5 80 5.5 -90 0', 'Teleported')
    target = f'data modify entity {smoke.MAID} MaidInventory.stacks[5] set value '
    banner = ('{id:"minecraft:red_banner",count:1,components:{"minecraft:banner_patterns":'
              '[{pattern:"minecraft:cross",color:"yellow"}]}}')
    game.command(target + banner, 'Modified entity data')
    items = ['picnic_basket', *(color + '_maid_bed' for color in COLORS)]
    for slot, name in enumerate(items):
        game.command(f'item replace entity TlmTest hotbar.{slot} with touhou_little_maid:{name}', 'Replaced a slot')
    (client.cwd / 'scene-0').touch(exist_ok=False)
    client.expect('TLM_SCENE placed')
    for x, color in enumerate(COLORS, 5):
        for z, part in [(7, 'head'), (8, 'foot')]:
            compat.block(game, f'{x} 80 {z}', f'touhou_little_maid:{color}_maid_bed[part={part},facing=north]')
        game.command(f'execute if data block {x} 80 7 {{BedColor:"{color}"}}', 'Test passed')
    game.command('tp TlmTest 8.5 81.5 14.5 180 12', 'Teleported')
    for phase, file in [(1, 'banner'), (2, 'basket')]:
        if phase == 2:
            game.command(target + '{}', 'Modified entity data')
        (client.cwd / f'scene-{phase}').touch(exist_ok=False)
        client.expect('TLM_SCENE beds=7 basket=4 maids=2 poles=' + str(2 - phase))
        client.expect('TLM_SCENE captured ' + str(phase))
        smoke.require((client.cwd / 'screenshots' / (file + '.png')).is_file(), file)
    print('PASS: seven placed beds, patterned banner equipped and removed, picnic GUI and hand/ground')


@contextmanager
def session(work, artifact, port, game, scenario, *, extras, probe):
    smoke.require(scenario == 'INTEGRATIONS' and probe == 'CompatProbe', 'Use --client, not --menu-only')
    probes(work, artifact, extras)
    with smoke.client_session(work, artifact, port, game, scenario, extras=extras, probe=probe) as client:
        yield client
        view(client, game)


def run():
    with patch.object(compat, 'client_session', session):
        compat.run()


if __name__ == '__main__':
    run()
