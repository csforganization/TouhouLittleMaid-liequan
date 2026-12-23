"""Exercise vanilla parrot selection and TLM's dedicated positional sound packet, not the random idle tick."""

import argparse
import re
import shutil
from collections import deque
from zipfile import ZipFile

import sound_smoke
from smoke import (build_probe, client_runtime, client_session, entity_data_for, fabric, prepare_entity_chunk,
                   prepare_server, require, server, verify)
from sound_profile_smoke import VOICE


def exercise(game, client=None):
    def imitate():
        game.command('tlm_test_parrot', r'TLM_MIMIC result .*')

    def mute(tag, value):
        game.command(f'data merge entity @e[tag={tag},limit=1] {{Silent:{value}b}}', 'Modified entity data')

    # Freeze before spawning the bird. Only the console command should ever trigger an imitation.
    game.command('tick freeze', 'The game is frozen')
    game.command('time set 6000', 'Set minecraft:overworld to .* tick')
    game.send('weather clear')
    game.send('difficulty normal')
    # Keep X unique: the existing injury observer identifies the six maids by column.
    game.command('execute as @e[type=touhou_little_maid:maid] at @s run tp @s ~ 160 ~', 'Teleported')
    game.command('summon minecraft:parrot 8.25 81 7.75 {NoAI:1b,NoGravity:1b,Tags:["bird"]}', 'Summoned new')
    game.command('summon minecraft:creeper 13.5 80 8.5 {NoAI:1b,Tags:["control"]}', 'Summoned new')
    imitate()
    mute('control', 1)
    imitate()
    mute('control', 0)
    imitate()
    game.command('tp @e[tag=control,limit=1] 8.5 160 8.5', 'Teleported')
    game.command('tp @e[tag=voice_13,limit=1] 13.5 80 8.5', 'Teleported')
    mute('bird', 1)
    imitate()
    mute('bird', 0)
    # Move the same bird, not the listener or maid. Only the second position is within 16 of TlmTest.
    game.command('tp @e[tag=bird,limit=1] 26.25 81 7.75', 'Teleported')
    imitate()
    if client:
        game.send('tellraw TlmTest "parrot_before_near"')
        client.expect(r'\[CHAT\] parrot_before_near')
    game.command('tp @e[tag=bird,limit=1] 8.25 81 7.75', 'Teleported')
    imitate()
    if client:
        client.expect(r'TLM_AUDIO progress parrot samples=[1-9]\d* ', 18)
        game.command('stopsound TlmTest neutral touhou_little_maid:maid.mode.idle', 'Stopped sound')
        client.expect('TLM_AUDIO end parrot ', 18)
    mute('voice_13', 1)
    imitate()
    if client:
        game.send('tellraw TlmTest "parrot_done"')
        client.expect(r'\[CHAT\] parrot_done')


def check_server(text):
    events = deque(re.findall('TLM_MIMIC (.+)', text))
    print(*events, sep='\n')

    def take(prefix):
        require(events and events[0].startswith(prefix), f'Expected {prefix}, remaining: {events}')
        return events.popleft()[len(prefix):]

    def result(target, *, silent=False, bird_silent=False):
        muted = silent or bird_silent
        flags = f'silent={str(silent).lower()} birdSilent={str(bird_silent).lower()} imitated={str(not muted).lower()}'
        attempts = int(take(f'result {target} {flags} attempts='))
        require(1 <= attempts <= 128 and (not muted or attempts == 128), f'Invalid attempt count: {attempts}')

    def dispatch(x):
        packet = take('dispatch parrot=true radius=16 ')
        prefix = ('PlayMaidSoundAtPosPackage[soundEvent=touhou_little_maid:maid.mode.idle, id=long-test, '
                  f'x={x}, y=81.0, z=7.75, volume=0.7, pitch=')
        require(packet.startswith(prefix) and packet.endswith(']'), 'Unexpected positional packet: ' + packet)
        pitch = float(packet[len(prefix):-1])
        require(0.5 <= pitch <= 2, 'Out-of-range pitch: ' + packet)
        result('touhou_little_maid:maid')
        return packet, pitch

    result('minecraft:creeper')
    result('minecraft:creeper', silent=True)
    result('minecraft:creeper')
    result('touhou_little_maid:maid', bird_silent=True)
    dispatch(26.25)
    near = dispatch(8.25)
    result('touhou_little_maid:maid', silent=True)
    require(not events, f'Extra dispatches: {events}')
    print('PASS: vanilla and maid imitation, silent target and bird controls, two positional dispatches')
    return near


def check_client(text, packet, pitch):
    before, start, rest = text.partition('[CHAT] parrot_before_near')
    during, end, after = rest.partition('[CHAT] parrot_done')
    require(start and end and 'TLM_MIMIC' not in before + after, 'Missing barrier or packet outside near phase')
    require(re.findall('TLM_MIMIC (.+)', during) == ['received ' + packet], 'Unexpected decoded packet(s)')
    require(0 <= during.find('TLM_MIMIC received ') < during.find('TLM_AUDIO request parrot ')
            < during.find('TLM_AUDIO end parrot '), 'Incorrect packet/playback order')
    sound_smoke.check_client(text, pitch)
    print('PASS: near packet only, decoded fields, positional playback, gain, pitch, progress and release')


def audio_profiles(game):
    result = {}
    for x in (5, 7, 9, 11, 13, 28):
        target = f'@e[type=touhou_little_maid:maid,tag=voice_{x},limit=1]'
        result[x] = entity_data_for(game, target, 'UUID'), entity_data_for(game, target, VOICE)
    return result


def reload_playing(game, client, artifact):
    # Replace only the test pack. The same server-side maid must use the new clip without reconnecting.
    sample = client.cwd / 'config/touhoulittlemaid-liequan/packs/fixture/assets/long-test/sounds/maid/ai/hurt1.ogg'
    root = 'assets/touhou_little_maid/tlm_custom_pack/touhou_little_maid-1.0.0/assets/'
    with ZipFile(artifact) as jar:
        require(sample.read_bytes() == jar.read(root + 'littlemaid_peco/sounds/maid/ai/tamed14.ogg'),
                'Unexpected original hurt clip')
        replacement = jar.read(root + 'touhou_little_maid/sounds/maid/ai/hurt5.ogg')
    game.send('tellraw TlmTest "reload_before"')
    client.expect(r'\[CHAT\] reload_before')
    for hz in (44100, 22050):
        game.command('damage @e[tag=voice_9,limit=1] 5 minecraft:generic', r'Applied 5\.0 damage')
        client.expect(f'TLM_AUDIO start 9 .* Hz={hz} ', 18)
        client.expect(r'TLM_AUDIO progress 9 samples=[1-9]\d* ', 18)
        if hz == 44100:
            sample.write_bytes(replacement)
            (client.cwd / 'reload').touch(exist_ok=False)
            client.expect('TLM_RELOAD done', 90)
        else:
            client.expect('TLM_AUDIO end 9 ', 18)
    game.send('tellraw TlmTest "reload_after"')
    client.expect(r'\[CHAT\] reload_after')


def check_reload(text):
    before, start, rest = text.partition('[CHAT] reload_before')
    middle, end, after = rest.partition('[CHAT] reload_after')
    old, done, new = middle.partition('TLM_RELOAD done')
    require(start and end and done and middle.count('TLM_RELOAD begin') == 1, 'Missing reload barriers')
    require(0 <= old.find('TLM_AUDIO progress 9 ') < old.find('TLM_RELOAD begin') < old.find('TLM_AUDIO release 9 '),
            'Reload did not interrupt a playing voice')
    require(all(old.count(event) == 1 for event in ('Reloading ResourceManager:', 'Sound engine started',
                                                    'Custom pack loading time:')), 'Incomplete resource reload')
    for part, hz in ((old, 44100), (new, 22050)):
        events = re.findall(r'TLM_AUDIO (.+)', part)
        # Health is sampled independently on the render thread, not by the audio executor.
        require(sum(s.startswith('damage 9 ') for s in events) == 1, 'Missing or repeated injury')
        sequence = ' '.join(s.split()[0] for s in events if not s.startswith('damage '))
        require(re.fullmatch(r'request start cache(?: progress)+ release end', sequence), f'Unexpected reload events: {events}')
        require(all(s.split()[1] == '9' and ('error=' not in s or s.endswith('error=0')) for s in events), events)
        require('request 9 maid.ai.hurt long-test accepted=true' in events and 'cache 9 choices=1 match=true' in events,
                'Expected exactly one nonzero decoded choice matching playback')
        source, = [s for s in events if s.startswith('start ')]
        fields = dict(field.split('=') for field in source.split()[2:])
        require(int(fields['Hz']) == hz and fields['playing'] == 'true' and float(fields['gain']) > 0, source)
        require('release 9 src={src} buf={buf} sourceLive=false bufferLive=false error=0'.format(**fields) in events,
                'Voice source or private buffer survived release')
        require(re.search(r'TLM_AUDIO end 9 samples=[1-9]\d* ', part), 'No sample progress')
    print('PASS: live reload interrupted 44100 Hz hurt, same maid played 22050 Hz, both private buffers released')
    # Keep the original strict routing checks for the surrounding scenario and all engine diagnostics.
    return before + middle.replace('TLM_AUDIO ', 'RELOAD_AUDIO ') + after


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--server-only', action='store_true', help='only check imitation and dispatch before filtering')
    mode.add_argument('--reload', action='store_true', help='also replace a playing clip during a client resource reload')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'parrot-test-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'ParrotProbe', server_side=True, extra_mixins=('ParrotSendProbeMixin',))
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/parrot.jar')
    if not args.server_only:
        build_probe(work, [*fabric('client'), *client_runtime()[1]], api, artifact, 'SoundProbe',
                    extra_mixins=('ParrotReceiveProbeMixin',))
        with server(work, cp, 'before-restart', port) as game:
            sound_smoke.setup(game, work / 'sound', artifact, parrot=True)
            profiles = audio_profiles(game)
    with server(work, cp, 'dedicated', port) as game:
        if args.server_only:
            sound_smoke.setup_scene(game)
            exercise(game)
        else:
            prepare_entity_chunk(game)
            prepare_entity_chunk(game, '28 80 8')
            require(audio_profiles(game) == profiles, 'Changed maid or voice after restart')
            print('PASS: all six UUID/voice pairs restored before playback')
            with client_session(work, artifact, port, game, 'SOUND', probe='SoundProbe') as client:
                sound_smoke.play(game, client)
                if args.reload:
                    reload_playing(game, client, artifact)
                    require(audio_profiles(game) == profiles, 'Changed UUID or voice during reload')
                exercise(game, client)
    packet, pitch = check_server(game.log.read_text())
    if not args.server_only:
        text = client.log.read_text()
        check_client(check_reload(text) if args.reload else text, packet, pitch)


if __name__ == '__main__':
    run()
