"""Observe loaded maid poses on two private clients, across sitting, reload and server restart."""
import hashlib
import json
import math
import re
import shutil
from zipfile import ZipFile, ZIP_DEFLATED

from menu_smoke import OWNER
from model_smoke import request, shot
from smoke import (TestClients, client_session, entity_data_for, prepare_entity_chunk, prepare_server,
                   require, server, verify)

DOLL = 'authors_and_credits:pajinyi'
LEGACY = 'motion_test:regions'
PARTS = ['helmet', 'chestPlate', 'chestPlateLeft', 'chestPlateMiddle', 'chestPlateRight', 'leggings',
         'leggingsLeft', 'leggingsMiddle', 'leggingsRight', 'bootsLeft', 'bootsRight']
BANDS = ['Cold', 'Ocean', 'Medium', 'Warm']
SELECT = '@e[tag=motion0,limit=1]'


def fixture(work, artifact):
    base = 'assets/touhou_little_maid/tlm_custom_pack/touhou_little_maid-1.0.0/assets/authors_and_credits/'
    ids = ['touhou_little_maid:animation/maid/default/armor/temp/' + b.lower() + '.js' for b in BANDS]
    ids.append('touhou_little_maid:animation/maid/default/status/sasimono.js')
    info = {'pack_name': 'Temperature test', 'icon': 'motion_test:textures/entity/regions.png',
            'model_list': [{'model_id': LEGACY, 'name': 'Regions', 'animation': ids}]}
    paths = [work / name / 'config/touhoulittlemaid-liequan/packs/regions.zip' for name in ('tlmtest', 'tlmguest')]
    for p in paths:
        p.parent.mkdir(parents=True)
    with ZipFile(artifact) as jar, ZipFile(paths[0], 'x', ZIP_DEFLATED) as pack:
        geo = json.loads(jar.read(base + 'models/entity/pajinyi.json'))
        names = [part + 'Temp' + band for part in PARTS for band in BANDS] + ['sasimonoShow', 'sasimonoHidden']
        geo['geometry.model']['bones'].extend({'name': name, 'pivot': [0, 0, 0]} for name in names)
        pack.writestr('assets/motion_test/maid_model.json', json.dumps(info))
        pack.writestr('assets/motion_test/models/entity/regions.json', json.dumps(geo))
        pack.writestr('assets/motion_test/textures/entity/regions.png', jar.read(base + 'textures/entity/pajinyi.png'))
    shutil.copyfile(*paths)


def validate(log):
    def rows(key):
        return [json.loads(v) for v in re.findall(r'TLM_MOTION ' + key + ' (.+)$', log, re.M)]

    frames = rows('frame')
    labels = ['start', 'move', 'matrix-start', 'sit', 'matrix-reload', 'rise', 'matrix-restart']
    require([f['label'] for f in frames] == labels, 'Missing rendered sample')
    require(len({f['pose'][0] for f in frames}) >= 4, 'No movement across frames')
    for frame in frames:
        pose = frame['pose']
        require(frame['temperature'] == 'MEDIUM' and frame['defaultTemperature'] == 'null', str(frame))
        require(frame['bones'] == 127 and frame['actions'] >= 9, str(frame))
        sitting = frame['label'] in ('sit', 'matrix-reload')
        require(frame['sitting'] == sitting and -0.201 <= pose[0] <= 0 and -0.451 < pose[3] < -0.349, str(frame))
        require(pose[1:3] == ([-1, 0.75] if sitting else [0, 0]), str(frame))
    samples = rows('sample')
    require(len(samples) == 99 and samples[:33] == samples[33:66] == samples[66:], 'Poses drifted on reload')
    for i, sample in enumerate(samples[:33]):
        n = i % 32
        expected = 0.5 if n & 2 else 0.1 * math.sin(n * 5.25 * 0.075) - 0.1
        require(sample['index'] == i and sample['tail'] == (not n & 2)
                and abs(sample['pose'][0] - expected) < 1e-6, str(sample))
    require(samples[0]['pose'] == samples[32]['pose'], 'State leaked across frames')
    normal = rows('normal')
    require(len(normal) == 24, 'Missing normal swing control')
    for i, values in enumerate(normal):
        n = i % 8
        x = math.cos(n * 0.67) * 0.35
        z = 0.05 - math.radians(40)
        expected = [-x, 0, z, x, 0, -z]
        t = n % 4 / 4
        j = 3 if n < 4 else 0
        expected[j] -= 1.2 * math.sin((1 - (1 - t) ** 4) * math.pi) - 0.525 * math.sin(t * math.pi)
        expected[j + 2] -= 0.4 * math.sin(t * math.pi)
        require(all(abs(a - b) < 1e-6 for a, b in zip(values, expected, strict=True)), str((n, values, expected)))
    armor = rows('armor')
    require(len(armor) == 27, 'Missing armor sample')
    for row in armor:
        band = BANDS[sum(row['t'] >= t for t in (0.15, 0.55, 0.95))]
        require(row['visible'] == sorted([p + 'Temp' + band for p in PARTS] + ['sasimonoHidden']), str(row))
    return samples[:33]


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'models-')
    fixture(work, artifact)
    with TestClients() as clients:
        for restart in (False, True):
            with server(work, cp, 'restart' if restart else 'initial', port, clients=clients) as game:
                if not restart:
                    game.command('forceload add 0 0', 'to be force loaded')
                prepare_entity_chunk(game)
                if not restart:
                    game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
                    game.command('time set noon', 'Set minecraft:overworld')
                    for i, model in enumerate([DOLL, LEGACY]):
                        game.command(f'summon touhou_little_maid:maid {8 + i * 6}.5 80 8.5 '
                                     f'{{Tags:["motion{i}"],NoAI:1b,PersistenceRequired:1b,Owner:{OWNER},'
                                     f'UUID:[I;0,0,0,{7100+i}],"fabric:attachments":{{"touhou_little_maid:profile":'
                                     '{model_id:"' + model + '",sound_pack_id:"touhou_little_maid"}}}', 'Summoned new')
                    game.command(f'item replace entity {SELECT} weapon.mainhand with diamond_sword', 'Replaced')
                require(entity_data_for(game, SELECT, 'Owner') == OWNER, 'Lost owner')
                with client_session(work, artifact, port, game, 'MODEL_OWNER') as owner, \
                        client_session(work, artifact, port, game, 'MODEL_GUEST') as guest:
                    game.command('tp TlmTest 8.5 80 11.5 180 14', 'Teleported')
                    game.command('tp TlmGuest 11.5 80 8.5 90 14', 'Teleported')

                    def both(label, sit=False):
                        for player in (owner, guest):
                            request(player, f'MOTION {label} {str(sit).lower()}')

                    if restart:
                        both('matrix-restart')
                        continue
                    shot(owner, 'float')
                    both('start')
                    both('move')
                    both('matrix-start')
                    game.command(f'data merge entity {SELECT} {{Sitting:1b}}', 'Modified entity data')
                    shot(owner, 'sitting')
                    both('sit', True)
                    for player in (owner, guest):
                        request(player, 'RELOAD')
                    shot(guest, 'reload')
                    both('matrix-reload', True)
                    game.command(f'data merge entity {SELECT} {{Sitting:0b}}', 'Modified entity data')
                    shot(owner, 'rise')
                    both('rise')
    a, b = [validate((work / (name + '.log')).read_text()) for name in ('tlmtest', 'tlmguest')]
    require(a == b and clients.sessions == 4 and len(clients.players) == 2, 'Pose or connection mismatch')
    print('PASS: both clients, world poses and 33 samples across reload/restart, armor and normal controls',
          hashlib.sha256(artifact.read_bytes()).hexdigest())


if __name__ == '__main__':
    run()
