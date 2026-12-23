"""Real dedicated hurt events, client-side sound selection and OpenAL lifetime on the null backend."""

import re
from collections import Counter
from zipfile import ZipFile

from smoke import client_session, prepare_server, require, server, verify


def setup(game, directory, artifact, *, parrot=False):
    # A known long clip makes it possible to interrupt one voice while a second one keeps playing.
    folder = directory / 'config/touhoulittlemaid-liequan/packs/fixture/assets/long-test'
    (folder / 'sounds/maid/ai').mkdir(parents=True)
    (folder / 'maid_sound.json').write_text('{"pack_name":"Long test"}')
    with ZipFile(artifact) as jar:
        clip = jar.read('assets/touhou_little_maid/tlm_custom_pack/touhou_little_maid-1.0.0/assets/'
                        'littlemaid_peco/sounds/maid/ai/tamed14.ogg')
    (folder / 'sounds/maid/ai/hurt1.ogg').write_bytes(clip)
    if parrot:
        (folder / 'sounds/maid/mode').mkdir()
        (folder / 'sounds/maid/mode/idle1.ogg').write_bytes(clip)
    setup_scene(game)


def setup_scene(game):
    game.command('forceload add 0 0 31 15', 'to be force loaded')
    game.command('tick sprint 100', 'Sprint completed')
    game.command('fill 0 79 0 31 79 15 minecraft:stone', 'Successfully filled')
    for x, pack in [(5, 'littlemaid_peco'), (7, 'touhou_little_maid'), (9, 'long-test'),
                    (11, 'littlemaid_peco'), (13, 'long-test'), (28, 'littlemaid_peco')]:
        data = ('{NoAI:1b,PersistenceRequired:1b,Tags:["voice_' + str(x) + '"],"fabric:attachments":{'
                '"touhou_little_maid:profile":{model_id:"touhou_little_maid:hakurei_reimu",sound_pack_id:"' + pack + '"},'
                '"touhou_little_maid:config":{boolean_value:509L,pickup_type:"all",sound_freq:'
                + ('0f' if x == 11 else '1f') + '}}}')
        game.command(f'summon touhou_little_maid:maid {x}.5 80 8.5 ' + data, 'Summoned new')


def play(game, client):
    def wait(pattern):
        return client.expect('TLM_AUDIO ' + pattern, 18)

    def hurt(x, damage='generic'):
        # A random 1 HP heal can erase a 1 HP hit before the next client sample.
        game.command(f'damage @e[tag=voice_{x},limit=1] 5 minecraft:{damage}', r'Applied 5\.0 damage')

    def board():
        game.command('playsound touhou_little_maid:block.gomoku_reset block TlmTest 8.5 80 8.5', 'Played sound')
        wait('end board .*')

    scene = wait('ready driver=null (.*)')[1]
    require(scene == '{5=littlemaid_peco/1.0, 7=touhou_little_maid/1.0, 9=long-test/1.0, '
            '11=littlemaid_peco/0.0, 13=long-test/1.0, 28=littlemaid_peco/1.0}', 'Wrong client scene: ' + scene)
    board()
    for x in (28, 11):
        hurt(x)
        wait(f'damage {x} .*')  # Require the client to see the injury even when there is no voice.
    hurt(5)
    wait('end 5 .*')
    hurt(7, 'in_fire')
    wait('end 7 .*')
    (client.cwd / 'positional').touch()
    wait('end pos .*')
    hurt(9)
    wait('progress 9 .*')
    hurt(13, 'in_fire')
    wait('progress 13 .*')
    game.command('stopsound TlmTest neutral touhou_little_maid:maid.ai.hurt', 'Stopped sound')
    wait('end 9 .*')
    wait(r'progress 13 samples=([1-9]\d*) .*')
    game.command('stopsound TlmTest neutral touhou_little_maid:maid.ai.hurt_fire', 'Stopped sound')
    wait('end 13 .*')
    board()


def check(lines, parrot_pitch=None):
    requests = [s[8:] for s in lines if s.startswith('request ')]
    expected = ['board block.gomoku_reset vanilla accepted=true', '11 maid.ai.hurt littlemaid_peco accepted=false',
                '5 maid.ai.hurt littlemaid_peco accepted=true', '7 maid.ai.hurt_fire touhou_little_maid accepted=true',
                'pos maid.ai.hurt littlemaid_peco accepted=true', '9 maid.ai.hurt long-test accepted=true',
                '13 maid.ai.hurt_fire long-test accepted=true', 'board block.gomoku_reset vanilla accepted=true']
    tags = ['board', '5', '7', 'pos', '9', '13', 'board']
    if parrot_pitch is not None:
        expected.append('parrot maid.mode.idle long-test accepted=true')
        tags.append('parrot')
    require(requests == expected, f'Wrong sound routing or frequency filtering: {requests}')
    require(Counter(s.split()[1] for s in lines if s.startswith('damage ')) == Counter('28 11 5 7 9 13'.split()),
            'Not all injuries were synchronized')
    for event in ('start', 'release', 'end', 'cache'):
        actual = [s.split()[1] for s in lines if s.startswith(event + ' ')]
        require(actual == [tag for tag in tags if event != 'cache' or tag != 'board'], f'Unexpected {event}: {actual}')
    buffers = []
    playing = {}
    retained = []
    for line in lines:
        event, tag, *fields = line.split()
        if event not in ('start', 'release', 'end', 'cache', 'progress'):
            continue
        data = dict(field.split('=') for field in fields)
        if event == 'cache':
            require(data['match'] == 'true', 'No nonzero PCM matching OpenAL: ' + line)
            continue
        require(data['error'] == '0', line)
        if event == 'start':
            require(data['playing'] == 'true' and float(data['gain']) > 0 and int(data['bytes']) > 0, line)
            require(int(data['Hz']) == (22050 if tag in ('board', '7') else 44100), line)
            if tag == 'parrot':
                require(float(data['gain']) == 0.7 and abs(float(data['pitch']) - parrot_pitch) < 1e-5, line)
            if tag == '13':
                require('9' in playing, 'Long voices did not overlap')
            unique = all(src != data['src'] and buf != data['buf'] for src, buf in playing.values())
            require(tag not in playing and unique, 'Concurrent channel alias: ' + line)
            playing[tag] = data['src'], data['buf']
            if tag == 'board':
                buffers.append(data['buf'])
        elif event == 'release':
            require(playing.pop(tag, None) == (data['src'], data['buf']) and data['sourceLive'] == 'false', line)
            if tag == 'board':
                require(data['bufferLive'] == 'true', 'Vanilla buffer cache lost: ' + line)
            elif data['bufferLive'] != 'false':
                retained.append(tag)
        elif event == 'end':
            require(tag not in playing and int(data['samples']) > 0, line)
            if tag in ('9', '13', 'parrot'):
                require(int(data['samples']) < 44100 * 10, 'Did not interrupt long clip: ' + line)
                if tag == '13':
                    require(int(data['samples']) >= 44100 * 2, 'Second voice did not continue: ' + line)
    require(buffers[0] == buffers[1], f'Vanilla did not reuse its buffer: {buffers}')
    print('PASS: two built-in packs, distance and frequency controls, positional proxy, concurrent stop, board reuse')
    require(not retained, f'Live OpenAL voice buffers after channel release: {retained}')
    print(f'PASS: all {len(tags) - 2} private voice buffers released, vanilla cache retained')


def check_client(text, parrot_pitch=None):
    errors = [s for s in text.splitlines() if re.search(r'OpenAL error|Invalid (?:operation|name)|Error (?:reading|decoding) sound'
                                                       r'|Sound engine failed|Unable to play|Failed to load sound', s, re.I)]
    require(not errors, f'Sound errors: {errors[:3]}')
    lines = re.findall('TLM_AUDIO (.+)', text)
    print(*lines, sep='\n')
    check(lines, parrot_pitch)


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'sound-test-')
    with server(work, cp, 'dedicated', port) as game:
        setup(game, work / 'sound', artifact)
        with client_session(work, artifact, port, game, 'SOUND', probe='SoundProbe') as client:
            play(game, client)
    check_client(client.log.read_text(errors='replace'))


if __name__ == '__main__':
    run()
