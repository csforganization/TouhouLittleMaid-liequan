"""Select, but never apply, the built-in Peco voice. Observe a real preview and subtitle."""
import json
import re
import shutil
from zipfile import ZipFile

from appearance_smoke import BASE, closed, observe, open_page, spawn, state
from progression_player_smoke import check_pair
from shared_block_smoke import screens
from smoke import (TestClients, build_probe, client_session, entity_data_for, prepare_entity_chunk,
                   prepare_server, require, server, verify)
from switcher_view_smoke import press
from verify_jar import FORGE_ROOT, LOCALES, MOD_ID, ROOT


def translations(artifact):
    """Derive preview keys from the events offered by the loader, not from existing translations."""
    sources = ROOT / 'src/main/java/com/github/tartaricacid/touhoulittlemaid'
    registry = (sources / 'init/InitSounds.java').read_text()
    fields = dict(re.findall(r'SoundEvent (\w+) = registerSound\("([^"]+)"\)', registry))
    loader = (sources / 'client/sound/CustomSoundLoader.java').read_text()
    events = {fields[name] for name in re.findall(r'buffers.put\(InitSounds\.(\w+)\.location\(\)', loader)}
    base = f'assets/{MOD_ID}/'
    with ZipFile(artifact) as jar:
        sounds = json.loads(jar.read(base + 'sounds.json'))
        require(len(events) == 31 and 'maid.mode.furnace' in events and events <= sounds.keys(), 'Preview event mismatch')
        require(len(sounds) == 44 and set(fields.values()) == sounds.keys(), 'Sound registration mismatch')
        keys = {f'button.{MOD_ID}.{event}' for event in events} | {event['subtitle'] for event in sounds.values()}
        require(len(keys) == 75, 'Unexpected voice key count')
        for name in LOCALES:
            lang = json.loads(jar.read(base + f'lang/{name}.json'))
            missing = sorted(k for k in keys if not lang.get(k, '').strip())
            require(not missing, f'{name}: missing sound labels: {missing}')
        upstream = FORGE_ROOT / 'src/main/resources' / base / 'lang'
        locales = [upstream / (name + '.json') for name in LOCALES]
        checked = 0
        for path in locales:
            original = json.loads(path.read_bytes())
            current = json.loads(jar.read(base + 'lang/' + path.name))
            for key in keys & original.keys():
                require(current.get(key) == original[key], f'{path.name}: mismatched {key}')
                checked += 1
        print('PASS: 31 preview labels and 44 subtitles; matched', checked, 'Forge values across', len(locales), 'locales')


def run():
    artifact = verify()
    translations(artifact)
    work, port, cp = prepare_server(artifact, 'switcher-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'AppearanceProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/appearance-probe.jar')
    with TestClients() as clients, server(work, cp, 'furnace-voice', port, clients=clients) as game:
        game.command('forceload add 0 0 15 15', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
        with client_session(work, artifact, port, game, 'SWITCHER') as player, \
                client_session(work, artifact, port, game, 'SWITCHER_GUEST') as guest:
            spawn(game, entity_data_for(game, 'TlmTest', 'UUID'))
            press(player, 'EMPTY_SLOT', 'WATCH_HURT')
            press(guest, 'WATCH_HURT')
            before = open_page(game, player, 'voice')
            player.send('FURNACE_PAGE')
            page = player.expect(r'TLM_FURNACE page label=熔炉 clips=(\d+) gap=(\d+)$', 15)
            require(int(page[1]) >= 23 and int(page[2]) > 0, page[0])
            player.expect('TLM_SWITCH input FURNACE_PAGE$', 15)
            require(screens([player], 'furnace-page', 'gone', capture=True) == ['MaidSoundPackGui'], 'Wrong page')
            press(player, 'FURNACE_PLAY', 'MAID_ESCAPE', 'CLOSED')
            require(screens([player], 'furnace-subtitle', 'gone', capture=True) == ['none'], 'HUD unavailable')
            press(player, 'SUBTITLES_OFF')
            require(closed(game, player), 'Voice preview left the menu open')
            local, other, view = state(player), state(guest), observe(game)
            require(before['id'] == local['id'] == view['id'] == other['id'] and other['owned'] == 'false'
                    and local['profile'] == view['profile'] == other['profile'] == BASE, 'Preview changed profile')
            check_pair(game)
    # Sound source callbacks and the UI tick run on different executors. Check both after disconnect.
    text = player.log.read_text()
    remote = guest.log.read_text()
    require(text.count('TLM_FURNACE subtitle=女仆：熔炉 pack=littlemaid_peco') == 1
            and text.count('TLM_MAID preview source littlemaid_peco maid.mode.furnace') == 1
            and 'TLM_MAID preview source' not in remote, 'Unexpected preview event')
    audio = re.findall(r'TLM_FURNACE audio littlemaid_peco bytes=(\d+) rate=(\d+) playing=true match=true error=0$', text, re.M)
    require(len(audio) == 1 and min(map(int, audio[0])) > 0, 'Missing playing OpenAL buffer')
    print('PASS: 熔炉 / 女仆：熔炉, local Peco preview, audio bytes/Hz', audio[0], 'profile and advancements unchanged')


if __name__ == '__main__':
    run()
