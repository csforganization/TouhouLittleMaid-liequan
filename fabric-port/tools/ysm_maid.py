"""YSM's native operator preview, stored model withdrawal and shared look lifetime on a private world."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
from uuid import UUID, uuid4
from zipfile import ZipFile

from compat_smoke import CLOTH
from menu_smoke import OWNER
from settings_screen import act
from smoke import ROOT, client_session, entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify

PLAYER, SHARED, SOLO = UUID(int=9703), UUID(int=9770), UUID(int=9771)
ASTER, BIRCH, CEDAR, DAISY, ELM, FIR = [UUID(int=i) for i in range(9720, 9726)]
NAMES = {ASTER: 'Aster', BIRCH: 'Birch', CEDAR: 'Cedar', DAISY: 'Daisy', ELM: 'Elm', FIR: 'Fir'}


def package(pattern, side):
    path, = Path(os.environ['TLM_YSM_MODS']).resolve().glob(pattern)
    with ZipFile(path) as file:
        meta = json.loads(file.read('fabric.mod.json'))
        require(meta['id'] == 'openysm_showcase_' + side, 'Unexpected Showcase artifact')
        print('Using', meta['id'], meta['version'], hashlib.sha256(path.read_bytes()).hexdigest())
    return path


def record(work, uid):
    path = work / 'server/world/openysm_showcase_server/saved-looks'
    return path / (('' if uid == PLAYER else 'maid-') + str(uid) + '.json')


def new_store(work):
    folder = record(work, PLAYER).parent
    folder.mkdir(parents=True)
    # Showcase 1.2.6 requires an existing world's publications to include its own server identity.
    with (folder.parent / 'server-scope').open('x') as scope:
        scope.write(str(uuid4()))
    return folder


def seed_worker_looks(work, client):
    component_settings(work, client)
    new_store(work)
    for i in (17961, 17962):
        record(work, UUID(int=i)).write_text(json.dumps(dict(model='default', texture='blue', maidMode='PUBLIC')))


def seed(work, yserver):
    core = work / 'showcase-core.jar'
    with ZipFile(yserver) as file:
        path, = [name for name in file.namelist() if name.startswith('META-INF/jars/openysm-showcase-core-')]
        core.write_bytes(file.read(path))
    subprocess.run(['javac', '-proc:none', '-cp', str(core), '-d', str(work), str(ROOT / 'tools/YsmLookFixture.java')],
                   cwd=work, check=True)
    folder = new_store(work)
    blob = folder / f'{SHARED}.look'
    output = subprocess.check_output(['java', '-cp', os.pathsep.join([str(core), str(work)]), 'YsmLookFixture', str(blob)],
                                     cwd=work, text=True)
    digest, packed, unpacked = output.strip().splitlines()[-1].split()
    require(hashlib.sha256(blob.read_bytes()).hexdigest() == digest and blob.stat().st_size == int(packed), 'Look writer')
    shared = dict(model='Mint', texture='mint', blob=str(SHARED),
                  body=dict(sha256=digest, packedBytes=int(packed), unpackedBytes=int(unpacked)))
    (folder / f'{SOLO}.look').write_bytes(blob.read_bytes())
    looks = {PLAYER: dict(shared, name='OfflineTester'), ASTER: dict(shared, maidMode='PUBLIC'),
             BIRCH: dict(shared, maidMode='PUBLIC'), CEDAR: dict(model='default', texture='blue', maidMode='PUBLIC'),
             FIR: dict(shared, blob=str(SOLO), maidMode='PUBLIC'),
             DAISY: dict(model='default', texture='blue', maidMode='PUBLIC', carpetBot=True)}
    for uid, data in looks.items():
        record(work, uid).write_text(json.dumps(data))
    print('Generated shared upload for one player and two maids, packed bytes', packed)
    return blob


def setup(game):
    game.command('forceload add 0 0', 'to be force loaded')
    prepare_entity_chunk(game)
    game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
    for i, (uid, name) in enumerate(NAMES.items()):
        game.command(f'summon touhou_little_maid:maid {7.5 + i} 80 8.5 ' + '{Owner:' + OWNER + ',UUID:[I;0,0,0,'
                     + str(uid.int) + '],CustomName:"' + name + '",NoAI:1b,PersistenceRequired:1b,'
                     + 'MaidInventory:{stacks:[{id:"minecraft:diamond",count:7}]}}', 'Summoned new')


def check_blank(work, uid):
    data = json.loads(record(work, uid).read_text())
    require(data == {'model': '', 'texture': '', 'maidMode': 'PUBLIC'}, f'Unexpected state after revoke {data}')


def check_refs(work, blob, *ids):
    holders = {uid for uid in [PLAYER, *NAMES] if record(work, uid).exists() and
               json.loads(record(work, uid).read_text()).get('blob') == str(SHARED)}
    require(holders == set(ids) and blob.exists() == bool(ids), f'Unexpected holders {holders} exists={blob.exists()}')
    print('TLM_PROBE saved references', len(ids), 'shared .look exists', blob.exists(), 'records',
          [NAMES.get(uid, 'player') for uid in ids])


def row(n, pending=-1):
    return f'BROWSE 0 6 0 {n} {pending} 1'


def component_settings(work, client):
    for side in ('server', client):
        cfg = work / side / 'config/cardinal-components-api.properties'
        cfg.parent.mkdir(parents=True, exist_ok=True)
        cfg.write_text('log-deserialization-warnings = true\nmax-deserialization-warnings = 5\nconfig-version = 2\n')


def run():
    yclient = package('*client-fabric-*.jar', 'client')
    yserver = package('*server-fabric-*-linux-x64.jar', 'server')
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'ysm-owner-', [yserver])
    component_settings(work, 'ysm_client')
    blob = seed(work, yserver)
    with server(work, cp, 'ysm', port) as game:
        setup(game)
        # Index the maids before their owner logs in. Exercise the first periodic owner label
        # refresh while a preview is open, independently of the client's startup speed.
        game.command('tick sprint 20', 'Sprint completed')
        game.command('tick freeze', 'The game is frozen')
        with client_session(work, artifact, port, game, 'YSM_CLIENT', extras=(CLOTH, yclient), probe='SettingsProbe') as client:
            game.command('tick unfreeze', 'The game is running normally')
            game.command('clear TlmTest', 'Removed|No items were found')
            game.command('op TlmTest', 'Made TlmTest a server operator')
            check_refs(work, blob, PLAYER, ASTER, BIRCH)
            act(client, 'TREE op', 'ADMIN', 'PRESS owners', row(0), 'YSM Mint mint true true default default',
                'YSM_WORLD showcase: mint', 'YSM_PREVIEW 0 false', 'LAYOUT 480 360', 'CLEAR_TOASTS', 'SNAP ysm_list',
                'HIT YSM', 'YSM_PREVIEW 1 true', 'LAYOUT 480 360')
            game.command('tick sprint 620', 'Sprint completed')
            act(client, 'SNAP ysm', 'YSM_PREVIEW 1 true', 'SCALE 3', 'LAYOUT 320 240',
                'YSM_PREVIEW 1 true zoom', 'SNAP ysm_small', 'HIT 撤下已保存模型', row(0, -5),
                'LAYOUT 320 240', 'SNAP ysm_revoke', 'HIT 取消', row(0), 'SCALE 2', 'YSM_PREVIEW 1 true')
            print('PASS YSM inspection retained across archive refresh and cancelled withdrawal')
            check_refs(work, blob, PLAYER, ASTER, BIRCH)
            act(client, 'HIT 撤下已保存模型', row(0, -5))
            # Return to the same public model before confirming. Only the saved revision changed.
            act(client, 'YSM_SWITCH VANILLA', 'YSM_SWITCH PUBLIC', 'HIT 确认撤下')
            client.expect('TLM_SETTINGS msg panel.touhou_little_maid.result.changed')
            check_refs(work, blob, PLAYER, ASTER, BIRCH)
            act(client, row(0), 'HIT YSM', 'YSM_PREVIEW 1 true', 'HIT 撤下已保存模型', row(0, -5))
            game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
            act(client, 'TREE user', 'HIT 确认撤下')
            client.expect('TLM_SETTINGS msg panel.touhou_little_maid.expired')
            check_refs(work, blob, PLAYER, ASTER, BIRCH)
            game.command('op TlmTest', 'Made TlmTest a server operator')
            act(client, 'TREE op', 'ADMIN', 'PRESS owners', row(0), 'HIT YSM', 'YSM_PREVIEW 1 true',
                'HIT 撤下已保存模型', row(0, -5), 'HIT 确认撤下')
            client.expect('TLM_SETTINGS msg panel.touhou_little_maid.result.ysm_revoked')
            act(client, row(0), 'YSM default default false false default default', 'YSM_WORLD default default',
                'YSM_PREVIEW 0 false', 'SNAP ysm_after', 'HIT YSM', 'YSM_PREVIEW 0 true', 'LAYOUT 480 360', 'SNAP ysm_default', 'HIT 返回女仆管理')
            check_blank(work, ASTER)
            check_refs(work, blob, PLAYER, BIRCH)
            require(entity_data_for(game, str(ASTER), 'Owner') == OWNER and
                    entity_data_for(game, str(ASTER), 'MaidInventory.stacks[0].count') == '7', 'Revoke changed maid')
            act(client, 'YSM_REVOKE_PLAYER ' + str(PLAYER))
            game.expect('revoked owner ' + str(PLAYER))
            check_refs(work, blob, BIRCH)
            act(client, 'HIT >', row(1), 'YSM Mint mint true true default default', 'YSM_WORLD showcase: mint',
                'HIT 召回为照片', row(1, -2), 'HIT 确认操作', row(1))
            require('touhou_little_maid:photo' in entity_data_for(game, 'TlmTest', 'SelectedItem'), 'Recall missing')
            require('Test failed' in game.command('execute if entity ' + str(BIRCH), 'Test passed|Test failed')[0], 'Still loaded')
            act(client, 'HIT YSM', 'YSM_PREVIEW 1 true', 'LAYOUT 480 360', 'SNAP ysm_stored', 'HIT 撤下已保存模型',
                row(1, -5), 'HIT 确认撤下')
            client.expect('TLM_SETTINGS msg panel.touhou_little_maid.result.ysm_revoked')
            act(client, row(1), 'YSM default default false false default default', 'YSM_PREVIEW 0 false')
            check_blank(work, BIRCH)
            for _ in range(20):
                if not blob.exists():
                    break
                game.command('time query gametime', 'The game time is')
            check_refs(work, blob)
            act(client, 'HIT >', row(2), 'YSM default blue true false default default', 'YSM_WORLD default blue',
                'HIT YSM', 'YSM_PREVIEW 0 true', 'LAYOUT 480 360', 'SNAP ysm_catalog', 'HIT 撤下已保存模型', row(2, -5), 'HIT 确认撤下')
            client.expect('TLM_SETTINGS msg panel.touhou_little_maid.result.ysm_revoked')
            act(client, row(2), 'YSM_WORLD default default', 'HIT >', row(3), 'YSM_ABSENT',
                'HIT >', row(4), 'YSM_ABSENT', 'HIT >', row(5), 'YSM Mint mint true true default default',
                'HIT YSM', 'YSM_PREVIEW 1 true', 'HIT 返回女仆管理', 'HIT 完全删除', row(5, -4))
            solo = blob.with_name(str(SOLO) + '.look')
            require(solo.is_file(), 'Unrelated package lost')
            act(client, 'HIT 确认删除女仆', 'BROWSE 0 5 0 -1 -1 -1', 'CLOSE', 'CHECK hats 3', 'CLOSE')
            require(not record(work, FIR).exists() and not solo.exists(), 'Purge leaked an uploaded package')
            print('TLM_PROBE archive purge released solo YSM upload')
            check_blank(work, CEDAR)
            require(json.loads(record(work, DAISY).read_text())['carpetBot'], 'Changed fake player')
            require(not record(work, ELM).exists(), 'Created unsolicited look')
    with server(work, cp, 'restart', port) as game:
        prepare_entity_chunk(game)
        require(entity_data_for(game, str(ASTER), 'MaidInventory.stacks[0].count') == '7', 'Restart lost inventory')
        require(not record(work, FIR).exists() and not solo.exists(), 'Purge resurrected a saved look')
        for uid in (ASTER, BIRCH, CEDAR):
            check_blank(work, uid)
        check_refs(work, blob)
    for log in work.glob('*.log'):
        data = log.read_text()
        for token in ('OpenYSM maid management unavailable', 'OpenYSM maid preview unavailable', 'Content reference already released',
                      'Could not retire a saved appearance', 'Could not save a', 'Failed to handle packet', 'Mixin apply failed'):
            require(token not in data, (log, token))
    print('PASS YSM inspection, zoom, cancel and deop, live + stored maids, built-in texture, player/maid shared upload release and restart')


if __name__ == '__main__':
    run()
