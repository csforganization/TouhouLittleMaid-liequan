"""Exercise packaged TTS HTTP result handlers, owner changes and playback on two null-output clients."""

import hashlib
import re
import shutil
import subprocess
from typing import NamedTuple

from smoke import build_probe, client_session, entity_data_for, prepare_server, require, server, verify


class Clip(NamedTuple):
    owner: str
    codec: str
    decoder: str
    rate: int
    channels: int
    hz: int
    seconds: float
    stop: bool = False


CLIPS = {
    'mono': Clip('TlmTest', 'libmp3lame', 'Mp3AudioStream', 44100, 1, 440, 5.5),
    'stereo': Clip('TlmTest', 'libmp3lame', 'Mp3AudioStream', 44100, 2, 550, 12, True),
    'vorbis': Clip('TlmGuest', 'libvorbis', 'JOrbisAudioStream', 24000, 1, 660, 2.5),
    'opus': Clip('TlmTest', 'libopus', 'OpusAudioStream', 48000, 1, 880, 2.5),
}


def fixtures(directory):
    expected = {}
    for name, clip in CLIPS.items():
        audio = subprocess.check_output([
            'ffmpeg', '-v', 'error', '-nostdin', '-f', 'lavfi', '-i',
            f'sine=frequency={clip.hz}:duration={clip.seconds}:sample_rate={clip.rate}',
            '-ac', str(clip.channels), '-c:a', clip.codec, '-f', 'mp3' if 'mp3' in clip.codec else 'ogg', 'pipe:1'])
        require(0 < len(audio) < 500000, f'Unexpected fixture size: {name}')
        with (directory / ('voice-' + name)).open('xb') as out:
            out.write(audio)
        expected[name] = len(audio), hashlib.sha256(audio).hexdigest()
        print('Fixture:', name, *expected[name])
    return expected


def transition(game, name):
    game.command('tlm_test_tts ' + name, f'TLM_CASE submitted {name} .*')
    game.expect(f'TLM_CASE result {name} .*', 10)


def view(clients, name, timeout=25):
    for client in clients.values():
        (client.cwd / ('view-' + name)).touch(exist_ok=False)
    for client in clients.values():
        client.expect(f'TLM_VIEW {name} .*', timeout)
        require((client.cwd / 'screenshots' / (name + '.png')).is_file(), f'Missing {name} screenshot')


def face_maids(game, name):
    x = 8.1 if name == 'TlmTest' else 8.9
    game.command(f'tp {name} {x} 80 15.5 180 0', 'Teleported')


def changes(game, clients):
    for name in ('before', 'queued', 'replaced', 'failed', 'current'):
        transition(game, name)
    view(clients, 'fallback')
    for name in ('arm_offline', 'arm_return'):
        game.command('tlm_test_tts ' + name, f'TLM_CASE armed {name} .*')
    game.send('tellraw @a "tlm_before_disconnect"')
    for client in clients.values():
        client.expect(r'\[CHAT\] tlm_before_disconnect')
    game.send('kick TlmGuest tlm_rejoin_test')
    game.expect('TlmGuest left the game')
    transition(game, 'offline')
    guest = clients['TlmGuest']
    (guest.cwd / 'rejoin').touch(exist_ok=False)
    game.expect('TlmGuest joined the game', 45)
    face_maids(game, 'TlmGuest')
    game.send('tellraw TlmGuest "tlm_test_back"')
    guest.expect(r'\[CHAT\] tlm_test_back')
    transition(game, 'returned')
    # Replacement keeps the original 90-second waiting key; only the reply expires at 15 seconds.
    view(clients, 'waiting')
    view(clients, 'clear', timeout=95)


def exercise(game, clients):
    for x, name in ((5, 'TlmTest'), (11, 'TlmGuest')):
        face_maids(game, name)
        owner = entity_data_for(game, name, 'UUID')
        game.command(f'summon touhou_little_maid:maid {x}.5 80 8.5 ' +
                     '{NoAI:1b,PersistenceRequired:1b,Owner:' + owner + '}', 'Summoned new')
    for name, client in clients.items():
        client.expect('TLM_TTS ready ' + name + ' .*')
    changes(game, clients)
    for name, clip in CLIPS.items():
        # Let the first group expire so even a slow renderer can capture the final reply alone.
        if name == 'opus':
            view(clients, 'between')
        game.command('tlm_test_tts ' + name, 'TLM_TTS dispatch ' + name + ' .*')
        receiver = clients[clip.owner]
        receiver.expect('TLM_TTS received .*', 10)
        receiver.expect('TLM_TTS progress .*', 12)
        if clip.stop:
            game.command(f'stopsound {clip.owner} neutral touhou_little_maid:maid.ai_chat', 'Stopped sound')
        receiver.expect('TLM_TTS end .*', 15)
        if name in ('mono', 'vorbis', 'opus'):
            view(clients, name)
    view(clients, 'expired')
    transition(game, 'removed')
    # A subsequent message on both connections fences the negative recipient checks.
    game.send('tellraw @a "tlm_test_end_of_audio"')
    for client in clients.values():
        client.expect(r'\[CHAT\] tlm_test_end_of_audio')


def validate_stream(name, progress, end):
    clip = CLIPS[name]
    fields = dict(s.split('=') for s in end.split())
    expected = {'decoder': clip.decoder, 'rate': str(clip.rate), 'channels': str(clip.channels),
                'closed': '1', 'detached': 'true', 'pending': '0', 'retained': '0', 'sourceLive': 'false',
                'mismatch': 'false', 'error': '0'}
    require(expected.items() <= fields.items(), f'{name} wrong decoder or lifetime: {end}')
    decoded, played, queued, nonempty = (int(fields[k]) for k in ('decoded', 'played', 'queued', 'nonempty'))
    require(queued == int(fields['deleted']) and queued >= nonempty >= 1, 'Lost queue entries: ' + end)
    require(decoded > 0 and int(fields['peak']) > 500 and
            abs(int(fields['cycles']) * clip.rate / decoded - clip.hz) < 0.06 * clip.hz, 'Unexpected PCM: ' + end)
    require(progress[0] == clip.decoder and clip.rate / 4 < int(progress[1]) <= played <= decoded
            and int(fields['playing']) >= 2, 'No actual playback: ' + end)
    if clip.stop:
        require(played < 3 * clip.rate and decoded >= 4 * clip.rate, 'Long clip not interrupted: ' + end)
    else:
        require(abs(decoded / clip.rate - clip.seconds) < 0.2 and played / clip.rate > clip.seconds - 0.4,
                'Short or overlong stream: ' + end)
        if clip.seconds > 4:
            require(nonempty > 4, 'No refill past initial queue: ' + end)
    print(name, end)


def validate_changes(logs, dedicated):
    cases = ['before', 'queued', 'replaced', 'failed', 'current', 'offline', 'returned', 'removed']
    require(re.findall(r'TLM_CASE (submitted|result) (\w+)', dedicated) ==
            [(phase, name) for name in cases for phase in ('submitted', 'result')], 'Wrong submission order')
    armed = re.findall(r'TLM_CASE armed arm_(\w+) guest=(\d+) key=(\d+)', dedicated)
    require([a[0] for a in armed] == ['offline', 'return'] and armed[0][1] == armed[1][1]
            and armed[0][2] != armed[1][2], 'Expected two distinct guest requests')
    held = re.findall(r'TLM_CASE submitted (?:offline|returned) maid=\d+ key=(\d+)', dedicated)
    require(held == [a[2] for a in armed], 'Did not release both original callbacks')
    results = re.findall(r'TLM_CASE result (\w+) (.*)', dedicated)
    for name, row in results:
        fields = dict(s.split('=') for s in row.split())
        same = name in ('current', 'returned', 'removed')
        original, owner = fields['original'], fields['owner']
        if name in ('offline', 'returned'):
            require(original == armed[0][1] and owner != original and (owner == 'none') == (name == 'offline'), row)
        elif same:
            require(original == owner and original != armed[0][1], row)
        else:
            require(owner == armed[0][1] and original != owner, row)
        require(fields['main'] == 'true' and fields['sameUuid'] == str(same).lower()
                and fields['alive'] == str(name != 'removed').lower()
                and fields['waiting'] == str(name in ('removed', 'replaced')).lower()
                and fields['reply'] == str(name == 'current').lower(), f'{name}: {row}')
    require(dedicated.count('TlmGuest joined the game') == dedicated.count('TlmGuest left the game') == 2
            and dedicated.index('TlmGuest left the game') < dedicated.index('TLM_CASE submitted offline')
            < dedicated.rindex('TlmGuest joined the game') < dedicated.index('TLM_CASE submitted returned'),
            'Guest did not reconnect between requests')
    for player, text in logs.items():
        wanted = ['tlm_http_current', 'tlm_case_current'] if player == 'TlmTest' else []
        require(re.findall(r'\[CHAT\].*?(tlm_(?:http|case)_\w+)', text) == wanted, f'{player}: stale error or reply')
        require(0 < text.find('[CHAT] tlm_before_disconnect') < text.find('TLM_TTS received '),
                f'{player}: missing disconnect barrier or early packet')
    guest = logs['TlmGuest']
    require(guest.count('Connecting to 127.0.0.1, ') == 2 and guest.index('tlm_before_disconnect')
            < guest.rindex('Connecting to 127.0.0.1, ') < guest.find('[CHAT] tlm_test_back')
            < guest.index('TLM_TTS received '), 'Expected a fresh reply after reconnect only')
    require('发送语音合成请求时出错：tlm_http_current' in logs['TlmTest'], 'Lost normal TTS error')
    print('PASS: guarded callback, stale errors, offline, reconnected, removal and current error fallback')


def validate_views(logs, ids, dedicated):
    stages = {'fallback': (['tlm_case_current', 'waiting'], []), 'waiting': (['waiting'], []), 'clear': ([], []),
              'mono': (['tlm_test_reply_mono'], []),
              'vorbis': (['tlm_test_reply_mono', 'tlm_test_reply_stereo'], ['tlm_test_reply_vorbis']),
              'between': ([], []), 'opus': (['tlm_test_reply_opus'], []),
              'expired': ([], [])}
    waiting, = re.findall(r'TLM_CASE submitted replaced maid=\d+ key=(\d+)', dedicated)
    deadlines = {'waiting': waiting}
    for player, text in logs.items():
        seen = set()
        rows = re.findall(r'TLM_VIEW (\w+) now=(\d+) scene=(.*)', text)
        require([row[0] for row in rows] == list(stages), f'{player}: missing bubble views')
        for stage, now, scene in rows:
            actors = dict(re.findall(r'(\d+)=\{([^{}]*)\}', scene))
            require(set(actors) == set(ids.values()), scene)
            for who, labels in zip(('TlmTest', 'TlmGuest'), stages[stage], strict=True):
                entries = [item.split('=') for item in actors[ids[who]].split(', ') if item]
                require([label for _, label in entries] == labels, f'{player} {stage}: {scene}')
                for key, label in entries:
                    lifetime = 90000 if label == 'waiting' else 15000
                    require(0 < int(key) - int(now) <= lifetime and deadlines.setdefault(label, key) == key,
                            f'Wrong or renewed deadline: {label} {key}')
                    seen.add(int(key))
            if stage == 'waiting':
                require(int(now) > int(deadlines['tlm_case_current']), f'Premature text removal: {scene}')
            if stage in ('clear', 'between', 'expired'):
                require(all(int(now) > deadline for deadline in seen), f'Early removal: {scene}')
    print('PASS: shared bubble contents and deadlines, private chat checked separately; inspect both screenshot sets')


def validate(logs, dedicated, expected):
    validate_changes(logs, dedicated)
    errors = re.findall(r'/ERROR\]: (.*)', dedicated)
    require(errors == ['TTS request failed: tlm_http_current'], 'Unexpected server errors: ' + str(errors))
    require(0 < dedicated.find('Saved the game') < dedicated.find('Stopping server')
            < dedicated.rfind('All dimensions are saved'), 'Missing clean shutdown after save')
    stop = "Stopped sound 'touhou_little_maid:maid.ai_chat' on source 'neutral'"
    require(dedicated.count(stop) == 1 and dedicated.find('TLM_TTS dispatch stereo') < dedicated.find(stop)
            < dedicated.find('TLM_TTS dispatch vorbis'), 'Missing stereo interruption')
    ids = {}
    scenes = []
    for player, text in logs.items():
        ready, = re.findall(r'TLM_TTS ready (\w+) own=(\d+) visible=\[(\d+), (\d+)\]', text)
        require(ready[0] == player, 'Wrong player: ' + str(ready))
        ids[player] = ready[1]
        scenes.append(set(ready[2:]))
    require(len(set(ids.values())) == 2 and all(scene == set(ids.values()) for scene in scenes), 'Wrong audience')
    dispatch = re.findall(r'TLM_TTS dispatch (\w+) owner=(\w+) maid=(\d+) bytes=(\d+)', dedicated)
    require(dispatch == [(n, c.owner, ids[c.owner], str(expected[n][0])) for n, c in CLIPS.items()], str(dispatch))
    for player, text in logs.items():
        names = [n for n, c in CLIPS.items() if c.owner == player]
        require('OpenAL initialized on device No Output' in text and
                0 < text.rfind('TLM_TTS end ') < text.find('[CHAT] tlm_test_end_of_audio') < text.find('Stopping!'),
                'Missing null device or final barrier')
        require(re.findall(r'TLM_TTS (\w+)', text) == ['ready'] + ['received', 'request', 'progress', 'end'] * len(names),
                f'{player} missing, duplicate or out-of-order events')
        errors = re.findall(r'(?im)^.*(?:OpenAL error|Invalid (?:operation|name)|Sound engine failed|Unable to play'
                            r'|Failed to (?:close|read from) audio stream|Exception in thread|Mixin apply failed).*$', text)
        require(not errors, str(errors[:3]))
        packets = re.findall(r'TLM_TTS received (.*)', text)
        require(packets == [f'maid={ids[player]} bytes={expected[n][0]} sha={expected[n][1]}' for n in names],
                f'{player} unexpected packets: {packets}')
        require(re.findall(r'\[CHAT\].*tlm_test_reply_(\w+)', text) == names, f'{player} wrong chat recipients')
        require(re.findall(r'TLM_TTS request (.*)', text) == ['maid.ai_chat accepted=true neutral=true'] * len(names),
                f'{player} unexpected requests')
        progress = re.findall(r'TLM_TTS progress decoder=(\w+) frames=(\d+)', text)
        ends = re.findall(r'TLM_TTS end (.*)', text)
        for name, step, end in zip(names, progress, ends, strict=True):
            validate_stream(name, step, end)
        print(f'PASS: {player} only received its own packets and chat replies: {names}')
    validate_views(logs, ids, dedicated)


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tts-test-')
    directory = work / 'server'
    expected = fixtures(directory)
    # NoAI maids still generate ambient emoji when the last reply expires. Isolate TTS views.
    config = directory / 'config'
    config.mkdir()
    with (config / 'touhoulittlemaid-liequan-common.toml').open('x') as settings:
        settings.write('[maid]\nImageEmojiWeight = 0\nKaomojiEmojiWeight = 0\n')
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'TtsSenderProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/tts-sender.jar')
    with server(work, cp, 'dedicated', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        game.command('tick sprint 100', 'Sprint completed')
        game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
        with client_session(work, artifact, port, game, 'TTS', probe='TtsClientProbe') as owner, \
                client_session(work, artifact, port, game, 'TTS_GUEST', probe='TtsClientProbe') as guest:
            exercise(game, {'TlmTest': owner, 'TlmGuest': guest})
    logs = {player: client.log.read_text() for player, client in [('TlmTest', owner), ('TlmGuest', guest)]}
    validate(logs, game.log.read_text(), expected)
    print('PASS: natural end, refill, early stop and stream cleanup on two headless clients')


if __name__ == '__main__':
    run()
