"""Real image bubble on two displays: animation, same-id replacement and pack removal."""
import hashlib
import json
import re
import shutil

from model_smoke import request, setup
from smoke import TestClients, build_probe, client_session, prepare_server, require, server, verify


def packs(client):
    from PIL import Image, ImageDraw
    for name, colors in [('first', ['#ff3010', '#20ed45']), ('next', ['#205aff', '#ffd020']), ('still', ['#2ae0eb'])]:
        root = client.cwd / 'resourcepacks' / ('bubble-' + name)
        folder = root / 'assets/bubbletest/textures/chat_bubble/maid_emoji'
        folder.mkdir(parents=True)
        meta = {'pack': {'description': 'Image bubble control', 'min_format': 88, 'max_format': 88},
                'filter': {'block': [{'namespace': 'touhou_little_maid', 'path': 'textures/chat_bubble/maid_emoji/.*'}]}}
        (root / 'pack.mcmeta').write_text(json.dumps(meta))
        frames = []
        for index, color in enumerate(colors):
            image = Image.new('RGB', (16, 12), color)
            paint = ImageDraw.Draw(image)
            for x in (4, 10):
                paint.rectangle((x, 3, x + 1, 4), 'black')
            paint.line([(4, 7 + index), (7, 9 - index), (11, 7 + index)], 'black')
            frames.append(image)
        if name == 'still':
            frames[0].save(folder / 'face-32x24.png')
            (folder / 'invalid.gif').write_bytes(b'not a GIF')
            (folder / 'oversize.gif').write_bytes(b'GIF89a\xff\xff\xff\xff\x00\x00\x00;')
        else:
            frames[0].save(folder / 'face-32x24.gif', save_all=True, append_images=frames[1:], duration=[650, 900], loop=0)


def select(client, name):
    client.send('EMOJI_PACK ' + name)
    client.expect('TLM_MODEL done EMOJI_PACK ' + name + '$', 100)


def frame(client, name, color):
    request(client, f'EMOJI_FRAME {name} {color}')
    require((client.cwd / 'screenshots' / (name + '.png')).is_file(), 'Missing ' + name)


def validate(text, key, previous=False):
    changes = re.findall(r'TLM_GIF pack (\w+) old=(\w+) resource=(\S+) size=(\d+x\d+)', text)
    path = 'bubbletest:textures/chat_bubble/maid_emoji/face-32x24.'
    expected = [('first', 'none', path + 'gif', '32x24')]
    if not previous:
        expected += [('next', 'closed', path + 'gif', '32x24'), ('still', 'closed', path + 'png', '32x24')]
        require(changes[-1][0:2] == ('off', 'none') and changes[-1][2].endswith('.png'), str(changes))
    require(changes[:len(expected)] == expected, str(changes))
    rows = re.findall(r'TLM_GIF frame (\w+) color=(\w+) key=(\d+) texture=(-?\d+) tick=(\d+)', text)
    want = [('before', 'SimpleTexture')] if previous else [('red', 'ffff3010'), ('green', 'ff20ed45'),
            ('loop', 'ffff3010'), ('blue', 'ff205aff'), ('yellow', 'ffffd020'), ('still', 'png')]
    require([r[:2] for r in rows] == want and all(r[2] == key for r in rows), str(rows))
    if previous:
        require('Bad PNG Signature' in text, 'Missing PNG reader rejection')
    else:
        ids = [r[3] for r in rows]
        require(ids[0] == ids[1] == ids[2] and ids[3] == ids[4] and len(set(ids)) == 3, str(ids))
        require('Bad PNG Signature' not in text and 'Failed to load texture' not in text, 'PNG decoder saw GIF')
        for stem in ('invalid', 'oversize'):
            require(text.count('Skipping GIF emoji bubbletest:textures/chat_bubble/maid_emoji/' + stem + '.gif') == 1, stem)
    return rows


def run(previous=False):
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'models-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'BubbleImageProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/image-probe.jar')
    (directory / 'config').mkdir()
    (directory / 'config/touhoulittlemaid-liequan-common.toml').write_text('[maid]\nImageEmojiWeight = 0\nKaomojiEmojiWeight = 0\n')
    with TestClients() as clients, server(work, cp, 'images', port, clients=clients) as game:
        setup(game)
        game.command('summon touhou_little_maid:maid 8.5 80 8.5 {NoAI:1b,PersistenceRequired:1b,UUID:[I;0,0,0,7300]}', 'Summoned new')
        with client_session(work, artifact, port, game, 'MODEL_OWNER') as owner, \
                client_session(work, artifact, port, game, 'MODEL_GUEST') as guest:
            viewers = (owner, guest)
            for client, pos in zip(viewers, ['TlmTest 8.5 80 13.5 180 -5', 'TlmGuest 13.5 80 8.5 90 -5']):
                game.command('tp ' + pos, 'Teleported')
                packs(client)
                select(client, 'first')
            key, entity = game.command('tlm_bubble_image', r'TLM_IMAGE added=(\d+) id=(\d+)').groups()
            for client in viewers:
                request(client, f'BUBBLE {entity} active', 'CLEAR')
                if previous:
                    frame(client, 'before', 'SimpleTexture')
                else:
                    for name, color in [('red', 'ffff3010'), ('green', 'ff20ed45'), ('loop', 'ffff3010')]:
                        frame(client, name, color)
                    select(client, 'next')
                    frame(client, 'blue', 'ff205aff')
                    frame(client, 'yellow', 'ffffd020')
                    select(client, 'still')
                    frame(client, 'still', 'png')
                    select(client, 'off')
                print('FRAMES', client.cwd.name, validate(client.log.read_text(), key, previous))
            game.command('tlm_bubble_image', 'TLM_IMAGE remaining=0')
            for client in viewers:
                request(client, f'BUBBLE {entity} clear')
    print('PASS: GIF rejection' if previous else 'PASS: GIF animation and release', hashlib.sha256(artifact.read_bytes()).hexdigest())


if __name__ == '__main__':
    run()
