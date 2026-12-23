"""Two maids sharing one animated model, attached to a real player with vanilla leads."""
import hashlib
import json
import math
import re

from menu_smoke import OWNER
from model_smoke import request, setup, shot
from smoke import HAND, TestClients, client_session, prepare_server, require, server, verify


def transform(bone):
    x, y, z = [bone[i] / 16 + bone[i + 3] for i in range(3)]
    rx, ry, rz = bone[-3:]

    def rotate(u, v, angle):
        return u * math.cos(angle) - v * math.sin(angle), v * math.cos(angle) + u * math.sin(angle)

    y, z = rotate(y, z, rx)
    z, x = rotate(z, x, ry)
    x, y = rotate(x, y, rz)
    return x, y, z


def validate(text, previous=False):
    rows = [json.loads(v) for v in re.findall(r'TLM_LEASH row (.+)$', text, re.M)]
    stages = ['free', 'held', 'reload'] if previous else ['free', 'held', 'reload', 'turned']
    require([(r['stage'], r['id']) for r in rows] == [(s, i) for s in stages for i in ('7200', '7201')], str(rows))
    for a, b in zip(rows[::2], rows[1::2]):
        require(a['model'] == b['model'] and not a['sitting'] and b['sitting'], 'Expected different poses of the same model')
        if a['stage'] == 'free':
            require('offset' not in a and 'offset' not in b, 'Unexpected loose rope')
            continue
        for row in (a, b):
            require(row['holder'] == 'c6de4cbd-59ca-3417-af5a-6760e70d8788', 'Wrong holder')
            require(math.dist(row['hold'], row['end']) < 1e-6, 'Holder end moved')
            require(math.dist(row['start'], [p + d for p, d in zip(row['position'], row['offset'])]) < 1e-6, 'Inconsistent start')
            x, y, z = [p + q for p, q in zip(transform(row['arm']), transform(row['tip']))]
            yaw = math.radians(row['yaw'])
            delta = [x * math.cos(yaw) - z * math.sin(yaw), 1.5 - y, z * math.cos(yaw) + x * math.sin(yaw)]
            expected = [v * row['scale'] for v in delta]
            error = math.dist(row['offset'], expected)
            if previous:
                require(error > 1 and abs(row['offset'][1] + 9 * row['scale']) < 1e-5, 'Control did not reproduce')
            else:
                # Vanilla yRot uses a float sine lookup table rather than exact sin/cos.
                require(error < 5e-5 and 0 < row['offset'][1] < 2, str((row, expected)))
        require(previous or math.dist(a['offset'], b['offset']) > 0.01, 'Both ropes used the same pose')
    if not previous:
        require(re.findall(r'TLM_LEASH variant (\w+)', text) == ['left', 'tip', 'head', 'empty'], 'Incomplete bone controls')
    return rows


def run(previous=False):
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'models-')
    with TestClients() as clients, server(work, cp, 'leads', port, clients=clients) as game:
        setup(game)
        for i in range(2):
            game.command(f'summon touhou_little_maid:maid {7 + i * 2}.5 80 8.5 '
                         f'{{NoAI:1b,PersistenceRequired:1b,Owner:{OWNER},Sitting:{i}b,UUID:[I;0,0,0,{7200+i}],'
                         '"fabric:attachments":{"touhou_little_maid:profile":{model_id:"authors_and_credits:pajinyi",'
                         'sound_pack_id:"touhou_little_maid"}}}', 'Summoned new')
        with client_session(work, artifact, port, game, 'MODEL_OWNER') as owner, \
                client_session(work, artifact, port, game, 'MODEL_GUEST') as guest:
            game.command('tp TlmGuest 12.5 80 6.5 56 10', 'Teleported')
            request(owner, 'SELECT 0')
            game.command(HAND + 'minecraft:lead 2', 'Replaced a slot')

            def sample(stage):
                for client in (owner, guest):
                    request(client, 'LEASH 7200 ' + stage, 'LEASH 7201 ' + stage)

            sample('free')
            request(owner, 'LEAD 7200', 'LEAD 7201')
            sample('held')
            shot(guest, 'leads')
            for client in (owner, guest):
                request(client, 'RELOAD')
            sample('reload')
            shot(owner, 'pair')
            if not previous:
                game.command('tp TlmGuest 6.5 80 13.5 -158 10', 'Teleported')
                shot(guest, 'front')
                game.command('rotate 00000000-0000-0000-0000-000000001c20 90 0', 'Rotated')
                shot(guest, 'turned')
                sample('turned')
            for client in (owner, guest):
                rows = validate(client.log.read_text(), previous)
                print('ROPE', client.cwd.name, [(r['stage'], r['yaw'], r['offset']) for r in rows[2:]])
    print('PASS: control reproduced' if previous else 'PASS: submitted leash coordinates', hashlib.sha256(artifact.read_bytes()).hexdigest())


if __name__ == '__main__':
    run()
