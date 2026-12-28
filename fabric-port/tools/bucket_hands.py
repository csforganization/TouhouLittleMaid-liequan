"""Exercise real equip/draw/stow stages on a private server or one Xvfb client."""
import argparse
import re
import shutil

from pack_fixture import run_probe
from smoke import (build_probe, client_runtime, client_session, fabric, prepare_entity_chunk, prepare_server,
                   require, server, verify)
from utility_smoke import step


def check(game, name):
    res = game.command('tlm_bucket_' + name, 'TLM_PROBE (PASS|FAIL) bucket .*')
    require(res[1] == 'PASS' and res[0].endswith('bucket ' + name), res[0])


def before(game):
    game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')
    game.command('time set noon', 'Set minecraft:overworld')


def run_server():
    def exercise(game):
        game.command('tick sprint 1200', 'Sprint completed')
        check(game, 'verify')
        game.command('reload', r'Loaded \d+ advancements')
        check(game, 'verify')
        text = game.log.read_text()
        require(text.count('TLM_PROBE bucket ') == 26 and 'TLM_PROBE frozen two real bucket phases' in text, 'coverage')

    def resume(game):
        check(game, 'restart')
        game.command('tick sprint 120', 'Sprint completed')
        check(game, 'race')
        game.command('tick sprint 120', 'Sprint completed')
        check(game, 'winner')
        for phase in ('far', 'near'):
            check(game, phase)
            game.command('tick sprint 160', 'Sprint completed')
            check(game, 'followed')

    run_probe('BucketHandProbe', 'tlm_bucket_start', sample=False, before=before, actions=exercise, restart=resume)
    print('PASS empty/full bucket interrupted, menu, player edits, target, capacity, photos, slabs, gravestones, reload, restart, contest and moving owner')


def status(game):
    msg = game.command('tlm_bucket_status', r'TLM_PROBE (?:actual (\w+) empty=(\d+) full=(\d+) tick=(\d+)|FAIL .*)')
    require(msg[1], msg[0])
    game.expect('TLM_PROBE PASS bucket status')
    return msg[1], int(msg[2]), int(msg[3]), int(msg[4])


def watch(game, client, task):
    from settings_screen import act
    from chef_screen import work_messages
    filled = 'lava_bucket' if task.endswith('lava') else 'water_bucket'
    gear = 'gear' if task.startswith('ysm') else 'native'
    offset = len(client.log.read_text())
    check(game, task)
    step(game, 16)
    require(status(game)[:3] == ('compass', 1, 0), 'lost initial empty bucket')
    act(client, 'WORK_HAND compass compass')
    check(game, 'begin')
    observations = []
    for item, empty, full in (('bucket', 0, 0), (filled, 0, 0), ('compass', 0, 1)):
        for _ in range(32):
            step(game, 2)
            sample = status(game)
            if sample[:3] == (item, empty, full):
                observations.append(sample)
                break
        else:
            raise AssertionError(f'{task} missing {item} {sample}')
        # Hold long enough for the equipment update and the block on the opposite networking queue.
        # A full bucket is clearest near the end of the swing, after the serving arm is lowered.
        step(game, 5 if item == filled else 2)
        require(status(game)[:3] == (item, empty, full), 'changed during render')
        act(client, f'WORK_HAND {item} {item}', f'FIELD_SNAP hold_{task}_{item}')
    trace = client.log.read_text()[offset:]
    if gear == 'gear':
        missing = re.findall(r'TLM_HAND anchor (\w+) swing=\S+ visits=0\b', trace)
        require(not missing, f'{task} hidden equipment during collection {missing}')
    hands = re.findall(r'TLM_HAND ' + gear + r' (\w+) via ', trace)
    require(['bucket', filled, 'compass'] == hands[-3:], f'{task} missing render submission {hands}')
    require(not work_messages(client), 'temporary overlay during physical equip')
    print('PASS', task, 'shulker and equipment', observations, 'rendered', hands, flush=True)


def run_client(ysm):
    from compat_smoke import CLOTH
    from settings_screen import act
    artifact = verify()
    server_mods, extras = (), [CLOTH]
    mixins = ['WorkHandProbeMixin', 'CookingNativeProbeMixin']
    if ysm:
        from ysm_maid import package, seed_worker_looks
        server_mods = (package('*server-fabric-*-linux-x64.jar', 'server'),)
        extras.append(package('*client-fabric-*.jar', 'client'))
        mixins.append('CookingEquipmentProbeMixin')
    root, port, cp = prepare_server(artifact, 'chef-screen-', server_mods)
    if ysm:
        seed_worker_looks(root, 'cookery')
    directory = root / 'server'
    mods = directory / 'mods'
    api, = mods.glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'BucketHandProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', mods / 'bucket-test.jar')
    build_probe(root, [*fabric('client'), *client_runtime()[1], *extras], api, artifact,
                'SettingsProbe', extra_mixins=mixins)
    with server(root, cp, 'bucket', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
        before(game)
        with client_session(root, artifact, port, game, 'COOKERY', extras=extras, probe='SettingsProbe') as client:
            game.command('fill 0 79 0 15 79 15 spruce_planks', 'Successfully filled')
            game.command('fill 3 80 5 13 83 5 stripped_birch_log', 'Successfully filled')
            game.command('fill 3 80 6 13 80 6 spruce_planks', 'Successfully filled')
            game.command('fill 7 81 5 10 82 5 glass_pane', 'Successfully filled')
            game.command('tp TlmTest 9.65 80 11.15 164 18', 'Teleported')
            act(client, 'TREE user', 'WORK_VIEW')
            game.command('tick freeze', 'The game is frozen')
            for model in (('ysm', 'native') if ysm else ('native',)):
                for fluid in ('water', 'lava'):
                    watch(game, client, model + '_' + fluid)
            game.command('tick unfreeze', 'The game is running normally')
            require(len(list((client.cwd / 'screenshots').glob('hold_*.png'))) == (12 if ysm else 6), 'snapshot count')
    print('PASS one client, physical equipment, no work overlays')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--client', action='store_true', help='Use one private Xvfb client')
    parser.add_argument('--ysm', action='store_true', help='Include Showcase look and native look on the same client')
    options = parser.parse_args()
    if options.client or options.ysm:
        run_client(options.ysm)
    else:
        run_server()
