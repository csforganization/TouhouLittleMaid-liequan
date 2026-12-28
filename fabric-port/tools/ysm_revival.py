"""A normal tomb, shrine and six-post revival with Showcase's real maid picker on one survival client."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import tomllib
from unittest.mock import patch
from zipfile import ZipFile

import smoke
from altar_smoke import MATERIALS, POSTS, posts
from compat_smoke import CLOTH
from menu_smoke import OWNER
from settings_screen import act
from smoke import (POWER, TOMB, await_insert, client_session, entity_data_for, inventory_count, prepare_entity_chunk,
                   prepare_server, require, server, verify)
from storage_smoke import FILM, INFO, SHRINE, conflict, retry
from ysm_maid import ASTER, BIRCH, PLAYER, check_refs, component_settings, package, record, seed

ID = f'[I; 0, 0, 0, {ASTER.int}]'
NAME = 'touhou_little_maid:film'
GRAVE = f'TombstoneItems.stacks[{{id:"{NAME}"}}]'
LOOK = f'RENDER {ASTER.int} showcase: mint'
PICKER = f'PICKER {ASTER.int}'
PUBLIC = 'MODE_BUTTON 公开 maid_mode_changed'
LOCAL = 'MODE_BUTTON 本地 maid_mode_changed'


def saved(work):
    return json.loads(record(work, ASTER).read_text())


def assert_public(work, blob, original):
    require(saved(work) == original, 'Publication changed or still awaiting revival')
    check_refs(work, blob, PLAYER, ASTER, BIRCH)
    require(hashlib.sha256(blob.read_bytes()).hexdigest() == original['body']['sha256'], 'Changed look body')


def identity(game):
    count = game.command('execute if entity @e[type=touhou_little_maid:maid]', r'Test passed. Count: (\d+)|Test failed')
    require(count[1] == '1' and entity_data_for(game, str(ASTER), 'Owner') == OWNER, 'Wrong maid count or owner')
    require(float(entity_data_for(game, str(ASTER), 'Health').removesuffix('f')) > 0, 'Not alive')
    require('minecraft:diamond' not in entity_data_for(game, str(ASTER), 'MaidInventory'), 'Duplicated tomb loot')
    require(inventory_count(game, 'minecraft:diamond') == 7 and inventory_count(game, NAME) == 0, 'Lost loot or duplicate film')


def use(game, client, pos, item):
    act(client, f'BLOCK {pos} {item}')
    game.command('tick sprint 10', 'Sprint completed')


def damage(game):
    game.command('tp ' + str(ASTER) + ' 8.5 80 8.5 0 0', 'Teleported')
    game.command('data modify entity ' + str(ASTER) + ' MaidInventory.stacks[0] set value '
                 '{id:"minecraft:diamond",count:7}', 'Modified entity data')
    game.command('damage ' + str(ASTER) + ' 200 minecraft:generic', 'Applied .* damage')
    game.command('tick sprint 50', 'Sprint completed')
    require('Test failed' in game.command('execute if entity ' + str(ASTER), 'Test passed|Test failed')[0], 'Still alive')


def check_grave(game, work, public):
    require(entity_data_for(game, TOMB, GRAVE + '.' + INFO + '.UUID') == ID, 'Wrong film identity')
    data = saved(work)
    require(('maidDeath' in data) == public, 'Wrong pending publication')
    if public:
        require(data['maidDeath']['subject'] == str(ASTER), 'Wrong death subject')
        check_proof(game, 'entity ' + TOMB, GRAVE, data)
    return data


def collect(game, client, work, public=True, pending=None):
    game.command('clear TlmTest', 'Removed|No items were found')
    if pending is None:
        damage(game)
    data = check_grave(game, work, public)
    require(pending is None or pending == data, 'Upgrade changed the pending publication')
    act(client, 'GRAVE')
    await_insert(game, NAME)
    require(inventory_count(game, NAME) == 1 and inventory_count(game, 'minecraft:diamond') == 7, 'Grave transfer')
    require('Test failed' in game.command('execute if entity ' + TOMB, 'Test passed|Test failed')[0], 'Grave stayed')
    print('TLM_PROBE survival death, film and seven diamonds delivered, pending=', public)
    return data


def check_proof(game, target, path, data):
    # Never print the proof; compare the complete marker to the server record with execute if data.
    value = f'{ASTER}/' + data['maidDeath']['token']
    query = path + '.components."minecraft:custom_data"{"openysm_showcase:maid_death":"' + value + '"}'
    require(game.command(f'execute if data {target} {query}', 'Test passed|Test failed')[0] == 'Test passed',
            'Missing death proof in ' + path)


def shrine(game, client, work, blob, original, *, before=False, public=True, pending=None):
    death = collect(game, client, work, public, pending)
    check_refs(work, blob, PLAYER, ASTER, BIRCH)
    game.command(f'setblock {SHRINE} touhou_little_maid:shrine', 'Changed the block')
    use(game, client, SHRINE, NAME)
    if public:
        check_proof(game, 'block ' + SHRINE, FILM, death)
    conflict(game, ID)
    use(game, client, SHRINE, 'air')
    require(saved(work) == death and entity_data_for(game, 'TlmTest', 'Health') == '20.0f', 'Refusal changed state')
    if public:
        check_proof(game, 'block ' + SHRINE, FILM, death)
    retry(game)
    use(game, client, SHRINE, 'air')
    require(game.command(f'data get block {SHRINE} {FILM}', r'has the following block data: (.*)')[1] == '{}',
            'Shrine kept used film')
    require(entity_data_for(game, 'TlmTest', 'Health') == '0.25f', 'Incorrect shrine cost')
    identity(game)
    game.command('effect give TlmTest minecraft:instant_health 1 5', 'Applied effect')
    game.command('tick sprint 20', 'Sprint completed')
    if before:
        require(saved(work) == death, 'The baseline did not reproduce the stuck death record')
        act(client, 'CLEAR_TOASTS', PICKER, 'MODE_BUTTON 公开 unavailable', 'SNAP refused', 'DISMISS_PICKER')
        print('PASS baseline reproduced an alive maid still awaiting revival and a rejected Public button')
    elif public:
        assert_public(work, blob, original)
        game.command('tp TlmTest 8.5 80 12.5 180 2', 'Teleported')
        act(client, LOOK, 'CLEAR_MESSAGES', 'FIELD_SNAP revived', PICKER, LOCAL, PUBLIC, 'SNAP published', 'DISMISS_PICKER', LOOK)
        game.command('tp TlmTest 8.5 80 10.5 180 20', 'Teleported')
        assert_public(work, blob, original)
        print('PASS shrine refused conflicting UUID, then restored uploaded model and accepted Local and Public clicks')
    else:
        require(saved(work) == death, 'Changed local mode')
        act(client, f'RENDER {ASTER.int} default blue', PICKER, PUBLIC, 'DISMISS_PICKER', LOOK)
        assert_public(work, blob, original)
        print('PASS local choice survived shrine, switch to saved publication confirmed')
    game.command(f'setblock {SHRINE} minecraft:air', 'Changed the block')


def recover(game, client, work, blob, original, *, shortcut=False):
    game.command('op TlmTest', 'Made TlmTest a server operator')
    act(client, 'TREE op', 'ADMIN', 'PRESS owners', 'BROWSE 0 1 0 0 -1 0')
    if shortcut:
        before = saved(work)
        act(client, 'YSM Mint mint false true default default', 'HIT YSM', 'LAYOUT 480 360', 'SNAP pending',
            'SCALE 3', 'LAYOUT 320 240', 'SNAP pending_small', 'SCALE 2', 'HIT 召回为照片',
            'BROWSE 0 1 0 0 -2 0', 'HIT 取消', 'BROWSE 0 1 0 0 -1 0')
        identity(game)
        require(saved(work) == before, 'Cancellation changed the pending appearance')
        print('PASS previously revived maid offered recall, cancellation preserved model and live maid')
    act(client, 'HIT 召回为照片',
        'BROWSE 0 1 0 0 -2 0', 'HIT 确认操作', 'BROWSE 0 1 0 0 -1 0', 'CLOSE', 'CLOSE')
    photo = 'touhou_little_maid:photo'
    require(inventory_count(game, photo) == 1, 'No operator recall photo')
    check_proof(game, 'entity TlmTest', 'SelectedItem', saved(work))
    game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
    act(client, 'TREE user')
    use(game, client, '7 79 8', photo)
    identity(game)
    act(client, LOOK, PICKER, LOCAL, PUBLIC, 'DISMISS_PICKER', LOOK)
    assert_public(work, blob, original)
    print('PASS verified repair for previously affected maids via OP recall and normal photo release')


def move_away(game):
    game.command('forceload add 2050 2050', 'to be force loaded')
    prepare_entity_chunk(game, '2050 80 2050')
    game.command('fill 2049 79 2049 2051 79 2051 minecraft:stone', 'Successfully filled')
    game.command(f'tp {ASTER} 2050.5 80 2050.5', 'Teleported')
    game.command('tick sprint 40', 'Sprint completed')
    require(entity_data_for(game, str(ASTER), 'Owner') == OWNER, 'Maid changed before unload')
    game.command('forceload remove 2050 2050', 'Unmarked chunk')
    game.command('tick sprint 600', 'Sprint completed')
    require(game.command('execute if loaded 2050 80 2050', 'Test passed|Test failed')[0] == 'Test failed',
            'Distant area did not unload')


def recover_as_operator(game, work, artifact, port, yclient, blob, original):
    # The operator is neither the owner nor the person who retrieved the tomb.
    with client_session(work, artifact, port, game, 'ADMIN_GUEST', extras=(CLOTH, yclient), probe='YsmRevivalProbe') as op:
        require(entity_data_for(game, 'TlmGuest', 'UUID') != OWNER, 'Operator is the owner')
        require(game.command('execute if entity @a[name=TlmTest]', 'Test passed|Test failed')[0] == 'Test failed',
                'Owner still online')
        game.command('clear TlmGuest', 'Removed|No items were found')
        game.command('op TlmGuest', 'Made TlmGuest a server operator')
        act(op, 'TREE op', 'ADMIN', 'PRESS owners', 'BROWSE 0 1 0 0 -1 0', 'YSM Mint mint false true default default',
            'HIT YSM', 'SNAP pending_remote', 'HIT 召回为照片', 'BROWSE 0 1 0 0 -2 0', 'HIT 确认操作')
        op.expect('TLM_SETTINGS msg panel.touhou_little_maid.result.success')
        act(op, 'BROWSE 0 1 0 0 -1 0', 'CLOSE', 'CLOSE')
        require(game.command('execute if loaded 2050 80 2050', 'Test passed|Test failed')[0] == 'Test failed',
                'Operator recall loaded distant entity chunk')
        check_proof(game, 'entity TlmGuest', 'SelectedItem', saved(work))
        require(entity_data_for(game, 'TlmGuest', 'SelectedItem.' + INFO + '.Owner') == OWNER, 'Photo owner changed')
        game.command('deop TlmGuest', 'Made TlmGuest no longer a server operator')
        act(op, 'TREE user')
        use(game, op, '8 79 8', 'touhou_little_maid:photo')
        act(op, f'OBSERVE {ASTER.int} showcase:{original["body"]["sha256"]} mint')
        require(game.command('clear TlmGuest touhou_little_maid:photo 0', 'Found .* matching item|No items were found')[0]
                == 'No items were found', 'Operator retained the photo')
        assert_public(work, blob, original)
    game.command('forceload add 2050 2050', 'to be force loaded')
    prepare_entity_chunk(game, '2050 80 2050')
    game.command('tick sprint 80', 'Sprint completed')
    require(game.command('execute if entity @e[type=touhou_little_maid:maid,x=2050,y=80,z=2050,distance=..12]',
                         'Test passed|Test failed')[0] == 'Test failed', 'Old region restored a second maid')
    game.command('forceload remove 2050 2050', 'Unmarked chunk')
    print('PASS independent operator recalled unloaded maid with owner offline, photo used once, original region revisited')


def altar(game, client, work, blob, original):
    collect(game, client, work)
    game.command('place template touhou_little_maid:altar_south 4 80 4', 'Loaded template')
    game.command('tp TlmTest 8 80 8 180 0', 'Teleported')
    game.command('tlm power set TlmTest 1', 'power point has changed')
    # Hold on to the very same film. Stage every other offering in a different hotbar slot.
    for item, pos in zip(('touhou_little_maid:hakurei_gohei', *MATERIALS), ('8 83 4', *POSTS)):
        game.command(f'item replace entity TlmTest hotbar.8 with {item}', 'Replaced')
        use(game, client, pos, item)
    posts(game, MATERIALS)
    use(game, client, POSTS[-1], NAME)
    posts(game)
    require(entity_data_for(game, 'TlmTest', POWER) == '0.5f', 'Altar cost')
    identity(game)
    act(client, LOOK, PICKER, LOCAL, PUBLIC, 'DISMISS_PICKER', LOOK)
    assert_public(work, blob, original)
    print('PASS six-post altar restored the same model, consumed 0.5 P and accepted republication')


def setup(game):
    game.command('forceload add 0 0', 'to be force loaded')
    prepare_entity_chunk(game)
    game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
    game.send('time set noon')
    game.command('gamerule minecraft:natural_health_regeneration false', 'natural_health_regeneration is now set to: false')
    game.command('summon touhou_little_maid:maid 8.5 80 8.5 {Owner:' + OWNER + ',UUID:' + ID
                 + ',CustomName:"Aster",NoAI:1b,PersistenceRequired:1b}', 'Summoned new')


def version(path):
    with ZipFile(path) as file:
        meta = json.loads(file.read('fabric.mod.json'))
        require(meta['id'] == smoke.FABRIC_ID, 'Unexpected comparison mod')
    print('Testing', meta['version'], hashlib.sha256(path.read_bytes()).hexdigest())
    return meta['version']


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument('--baseline', type=Path, help='Reproduce the shrine regression and recovery on an archived JAR')
    modes.add_argument('--upgrade-from', type=Path, help='Leave an old tomb on disk and upgrade before collecting it')
    modes.add_argument('--recover-from', type=Path, help='Upgrade after an old shrine revival and recover from the OP picker')
    parser.add_argument('--offline-op', action='store_true', help='Use a separate OP while owner and maid are offline')
    parser.add_argument('--observer', action='store_true', help='After restart, load the shared model on a clean non-owner client')
    args = parser.parse_args()
    if args.offline_op and not args.recover_from:
        parser.error('--offline-op requires --recover-from')
    artifact = args.baseline.resolve(strict=True) if args.baseline else verify()
    with patch.object(smoke, 'VERSION', version(artifact)):
        exercise(artifact, args)


def exercise(artifact, args):
    yclient = package('*client-fabric-*.jar', 'client')
    yserver = package('*server-fabric-*-linux-x64.jar', 'server')
    previous = args.upgrade_from or args.recover_from
    initial = previous.resolve(strict=True) if previous else artifact
    work, port, cp = prepare_server(initial, 'ysm-revival-', [yserver])
    component_settings(work, 'publish')
    if args.offline_op:
        component_settings(work, 'admin_guest')
    if args.observer:
        component_settings(work, 'model_guest')
    blob = seed(work, yserver)
    original = saved(work)
    pending = None
    config = work / 'server/config/touhoulittlemaid-liequan-common.toml'
    if previous:
        if args.recover_from:
            component_settings(work, 'affected')
        with patch.object(smoke, 'VERSION', version(initial)), server(work, cp, 'old', port) as game:
            setup(game)
            if args.recover_from:
                with client_session(work, initial, port, game, 'AFFECTED', extras=(CLOTH, yclient), probe='YsmRevivalProbe') as client:
                    act(client, 'TREE user', LOOK)
                    shrine(game, client, work, blob, original, before=True)
                (work / 'probe.jar').rename(work / 'prior-probe.jar')
                (work / 'probe').rename(work / 'prior-probe')
                pending = saved(work)
                if args.offline_op:
                    move_away(game)
            else:
                damage(game)
                pending = check_grave(game, work, True)
        old = tomllib.loads(config.read_text())
        require(len(old['vanilla']) == 4 and all(old.pop('vanilla').values()), 'Expected 4 old enabled settings')
        old['render']['EnableCompassTip'] = False
        config.write_text(config.read_text().replace('EnableCompassTip = true', 'EnableCompassTip = false'))
        mods = work / 'server/mods'
        (mods / initial.name).rename(work / 'prior.jar')
        shutil.copyfile(artifact, mods / artifact.name)
    with server(work, cp, 'revival', port) as game:
        require('Public appearances unavailable' not in game.log.read_text(), 'Showcase did not load the world')
        if pending is None:
            setup(game)
        else:
            prepare_entity_chunk(game)
            require(tomllib.loads(config.read_text()) == old, 'Other settings changed during upgrade')
            print('PASS original common settings retained except retired options')
        if args.offline_op:
            require(saved(work) == pending, 'Offline appearance changed on upgrade')
            recover_as_operator(game, work, artifact, port, yclient, blob, original)
        with client_session(work, artifact, port, game, 'PUBLISH', extras=(CLOTH, yclient), probe='YsmRevivalProbe') as client:
            require(entity_data_for(game, 'TlmTest', 'UUID') == OWNER, 'Invalid owner fixture')
            act(client, 'TREE user')
            if args.offline_op:
                identity(game)
                act(client, LOOK, PICKER, LOCAL, PUBLIC, 'DISMISS_PICKER', LOOK)
                assert_public(work, blob, original)
                print('PASS returning owner retained loot, identity, original model and control of publication')
            elif args.recover_from:
                require(saved(work) == pending, 'Unverified appearance changed on startup')
                recover(game, client, work, blob, original, shortcut=True)
            else:
                if pending is None:
                    act(client, LOOK)
                else:
                    game.command('op TlmTest', 'Made TlmTest a server operator')
                    act(client, 'TREE op', 'ADMIN', 'PRESS owners', 'BROWSE 0 1 0 0 -1 0',
                        'YSM Mint mint false true default default', 'HIT YSM', 'AWAITING_FILM',
                        'SNAP awaiting', 'HIT 返回女仆管理', 'CLOSE', 'CLOSE')
                    game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
                    act(client, 'TREE user')
                    require(check_grave(game, work, True) == pending, 'Preview changed a waiting publication')
                    print('PASS uncollected film stayed read-only in the YSM detail panel')
                shrine(game, client, work, blob, original, before=args.baseline is not None, pending=pending)
                if args.baseline:
                    recover(game, client, work, blob, original)
            if not args.baseline:
                act(client, PICKER, LOCAL, 'DISMISS_PICKER', f'CHOOSE_MODEL {ASTER.int} default blue maid_local_applied',
                    f'RENDER {ASTER.int} default blue')
                shrine(game, client, work, blob, original, public=False)
            altar(game, client, work, blob, original)
    with server(work, cp, 'restart', port) as game:
        prepare_entity_chunk(game)
        require(entity_data_for(game, str(ASTER), 'Owner') == OWNER, 'Owner changed on disk')
        assert_public(work, blob, original)
        if args.observer:
            with client_session(work, artifact, port, game, 'MODEL_GUEST', extras=(CLOTH, yclient), probe='YsmRevivalProbe') as guest:
                require(entity_data_for(game, 'TlmGuest', 'UUID') != OWNER, 'Guest reused owner identity')
                game.command('tp TlmGuest 8.5 80 11 180 8', 'Teleported')
                act(guest, 'TREE user', f'OBSERVE {ASTER.int} showcase:{original["body"]["sha256"]} mint',
                    'CLEAR_MESSAGES', 'FIELD_SNAP observed')
            assert_public(work, blob, original)
            print('PASS clean non-owner received the same rendered model and texture without edit permission')
    for path in work.glob('*.log'):
        data = path.read_text()
        for issue in ('Content reference already released', 'Liequan carrier callbacks unavailable',
                      'Could not save a', 'Could not rebind', 'Failed to handle packet', 'Mixin apply failed'):
            require(issue not in data, f'{path.name}: {issue}')
    print('PASS uploaded look retained after restart, shared references and appearance unchanged')


if __name__ == '__main__':
    run()
