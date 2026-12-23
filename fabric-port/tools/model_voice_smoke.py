"""Model-bound vs independent voice selection on a dedicated server, through real client controls."""

import json
import shutil
from zipfile import ZipFile

from advancement_checks import MODEL, SOUND
from appearance_smoke import BASE, DEFAULT, PECO, change, closed, hold, observe, spawn, state
from progression_player_smoke import ALTERNATE, ORIGINAL, check_pair, hear_pair
from shared_block_smoke import screens
from smoke import (TestClients, build_probe, client_session, entity_data, entity_data_for, prepare_entity_chunk,
                   prepare_server, require, server, verify)
from switcher_smoke import UID, matches
from switcher_view_smoke import press

MODEL_ID = 'bound_test:sample'
BOUND = MODEL_ID + '/' + PECO
PLAIN = ALTERNATE + '/' + DEFAULT


def pack(work, artifact):
    # Only the isolated clients need the pack. No custom assets or config on the server.
    base = 'assets/touhou_little_maid/tlm_custom_pack/touhou_little_maid-1.0.0/assets/touhou_little_maid/'
    data = {'pack_name': 'Bound voice', 'icon': 'bound_test:textures/entity/sample.png',
            'model_list': [{'model_id': MODEL_ID, 'name': 'Bound sample', 'use_sound_pack_id': PECO}]}
    root = work / 'tlmtest/config/touhoulittlemaid-liequan/packs'
    root.mkdir(parents=True)
    with ZipFile(root / 'bound.zip', 'x') as out, ZipFile(artifact) as jar:
        out.writestr('assets/bound_test/maid_model.json', json.dumps(data))
        for folder, suffix in [('models', 'json'), ('textures', 'png')]:
            path = folder + '/entity/'
            out.writestr('assets/bound_test/' + path + 'sample.' + suffix,
                         jar.read(base + path + 'hakurei_reimu.' + suffix))
    guest = work / 'tlmguest/config/touhoulittlemaid-liequan/packs'
    guest.mkdir(parents=True)
    shutil.copyfile(root / 'bound.zip', guest / 'bound.zip')


def snapshot(game, player, guest, label, expected, earned, *, screen='none', failures=None):
    local, other, view = state(player), state(guest), observe(game)
    require(local['id'] == other['id'] == view['id'] and local['owned'] == 'true' and other['owned'] == 'false'
            and entity_data(game, 'UUID') == UID, 'Not observing the same maid and owner')
    require(local['screen'] == screen and other['screen'] == 'none' and other['menu'] == 'InventoryMenu'
            and view['open'] == str(int(screen != 'none')) and view['paused'] == str(screen != 'none').lower(),
            f'{label}: menu mismatch {local} {other} {view}')
    require(local['profile'] == other['profile'] == view['profile'], f'{label}: inconsistent {local} {other} {view}')
    actual = tuple(key for key in (MODEL, SOUND)
                   if matches(game, f'entity @a[name=TlmTest,advancements={{touhou_little_maid:{key}=true}}]'))
    check_pair(game, *actual)
    result = (view['profile'], actual)
    print('BOUND', label, 'owner+guest+server', result, 'guest earned none', flush=True)
    if result != (expected, earned):
        require(failures is not None, f'{label}: unexpected {result}')
        failures.append((label, result))
    return result


def pick(player):
    press(player, 'MAID_OPEN', 'MAID_SKIN', 'MODEL_PACK ' + MODEL_ID)


def voice(player, sound):
    press(player, 'MAID_OPEN', 'MAID_SOUND', 'SELECT_SOUND ' + sound, 'APPLY_SOUND', 'MAID_ESCAPE', 'CLOSED')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'switcher-')
    pack(work, artifact)
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'AppearanceProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/appearance-probe.jar')
    failures = []
    with TestClients() as clients:
        with server(work, cp, 'voice-enabled', port, clients=clients) as game:
            game.command('forceload add 0 0 15 15', 'to be force loaded')
            prepare_entity_chunk(game)
            game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
            with client_session(work, artifact, port, game, 'SWITCHER') as player, \
                    client_session(work, artifact, port, game, 'SWITCHER_GUEST') as guest:
                owner = entity_data_for(game, 'TlmTest', 'UUID')
                spawn(game, owner)
                press(player, 'EMPTY_SLOT')
                pick(player)
                snapshot(game, player, guest, 'tab-only', BASE, (), screen='MaidModelGui')
                hold(player)
                change(game, 'closed', None)
                press(player, 'APPLY_BOUND')
                require(closed(game, player), 'Stale click reopened the picker')
                snapshot(game, player, guest, 'late', BASE, ())
                pick(player)
                press(player, 'APPLY_BOUND')
                snapshot(game, player, guest, 'survival', BOUND, (MODEL, SOUND), screen='MaidModelGui')
                require(screens([player], 'bound-model', 'gone', capture=True) == ['MaidModelGui'], 'No model view')
                press(player, 'MODEL_PACK ' + ORIGINAL, 'APPLY_MODEL', 'MAID_ESCAPE', 'CLOSED')
                snapshot(game, player, guest, 'unbound', ALTERNATE + '/' + PECO, (MODEL, SOUND))
                voice(player, DEFAULT)
                for key in (MODEL, SOUND):
                    game.send('advancement revoke TlmTest only touhou_little_maid:' + key)
                snapshot(game, player, guest, 'reset', PLAIN, ())
        config = directory / 'config/touhoulittlemaid-liequan-common.toml'
        text = config.read_text()
        require(text.count('MaidChangeModel = true') == 1, 'Unexpected initial config')
        config.write_text(text.replace('MaidChangeModel = true', 'MaidChangeModel = false'))
        with server(work, cp, 'voice-disabled', port, clients=clients) as game:
            prepare_entity_chunk(game)
            with client_session(work, artifact, port, game, 'SWITCHER') as player, \
                    client_session(work, artifact, port, game, 'SWITCHER_GUEST') as guest:
                snapshot(game, player, guest, 'before-denial', PLAIN, ())
                press(player, 'EMPTY_SLOT')
                pick(player)
                press(player, 'APPLY_BOUND')
                player.expect('模型切换功能已禁用', 15)
                denied = snapshot(game, player, guest, 'denied', PLAIN, (), screen='MaidModelGui', failures=failures)
                press(player, 'MAID_ESCAPE', 'CLOSED')
                require(closed(game, player), 'No exit after denial')
                hear_pair(game, player, guest, denied[0].split('/')[1])
        with server(work, cp, 'voice-restart', port, clients=clients) as game:
            prepare_entity_chunk(game)
            with client_session(work, artifact, port, game, 'SWITCHER') as player, \
                    client_session(work, artifact, port, game, 'SWITCHER_GUEST') as guest:
                saved = snapshot(game, player, guest, 'persisted', PLAIN, (), failures=failures)
                require(saved == denied and entity_data(game, 'Owner') == owner, 'Denied state changed on disk')
                press(player, 'EMPTY_SLOT')
                if saved != (PLAIN, ()):
                    # Reset the failing build only after recording both observations.
                    voice(player, DEFAULT)
                    game.send('advancement revoke TlmTest only touhou_little_maid:' + SOUND)
                    snapshot(game, player, guest, 'control-reset', PLAIN, ())
                voice(player, PECO)
                snapshot(game, player, guest, 'independent', ALTERNATE + '/' + PECO, (SOUND,))
                voice(player, DEFAULT)
                game.send('advancement revoke TlmTest only touhou_little_maid:' + SOUND)
                snapshot(game, player, guest, 'before-creative', PLAIN, ())
                game.command('gamemode creative TlmTest', 'game mode to Creative')
                pick(player)
                press(player, 'APPLY_BOUND', 'MODEL_PACK ' + ORIGINAL, 'MAID_ESCAPE', 'CLOSED')
                snapshot(game, player, guest, 'creative', BOUND, (MODEL, SOUND))
                hear_pair(game, player, guest, PECO)
        require(clients.sessions == 6 and len(clients.players) == 2, 'Unexpected client restarts')
    print('BOUND completed 6 sessions, 2 clients; differences:', failures, flush=True)
    require(not failures, 'Rejected model changed voice or progression')
    print('PASS: model-bound sound follows model permission; explicit voice remains independent')


if __name__ == '__main__':
    run()
