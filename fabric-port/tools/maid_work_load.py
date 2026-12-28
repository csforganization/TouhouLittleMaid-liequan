"""Time 24 working maids using a test-only command in a fresh, local world."""
import argparse
import shutil
from unittest.mock import patch

import smoke
from load_fixture import live_objects, select_build
from pack_fixture import stage_work_mods


def release(game, cycle, current):
    root = 'com.github.tartaricacid.touhoulittlemaid.entity.'
    kinds = ('passive.EntityMaid', 'passive.MaidNavigationManager', 'ai.navigation.MaidUnderWaterPathNavigation',
             'task.cooking.CookingWork', 'task.cooking.KitchenRoute', 'backpack.data.WorkInventory$Stock', 'passive.WorkHand', 'passive.BucketHand')
    for stage in ('active', 'released'):
        if stage == 'released':
            result = game.command('tlm_workers_release', r'TLM_PROBE (released 24 workers|FAIL).*')
            smoke.require(result[1] != 'FAIL', result[0])
            game.command('tick sprint 600', 'Sprint completed')
            check = game.command('execute if entity @e[type=touhou_little_maid:maid]', 'Test failed|Test passed')
            smoke.require(check[0] == 'Test failed', 'The disposable world still has workers')
        rows, heap = live_objects(game, 'work-load-')
        counts = [rows.get(root + name, (0, 0))[0] for name in kinds]
        print('LIVE', cycle, stage, 'maids', counts[0], 'managers', counts[1], 'waterNav', counts[2],
              'cooking', counts[3], 'routes', counts[4], 'heapBytes', heap)
        helpers = ('util.TaskEquipUtil$Tool', 'network.message.WorkHandPackage')
        temporary = [rows.get(root.removesuffix('entity.') + name, (0, 0))[0] for name in helpers]
        print('LIVE_WORK', cycle, stage, 'stock', counts[5], 'hand', counts[6],
              'borrowed', temporary[0], 'packets', temporary[1], 'realBucketHands', counts[7])
        smoke.require(counts[7] <= 8, 'More bucket actions than collectors')
        smoke.require(not counts[6] and not any(temporary), 'Transient work hand, tool or message escaped an action')
        if stage == 'active':
            smoke.require(counts[:2] == [24, 24], 'Previous workers or navigators are still reachable')
            if current:
                smoke.require(counts[3:5] == [8, 8], 'Only the eight chefs should have kitchen state')
                smoke.require(counts[5] <= 24, 'More stock caches than current workers')
        else:
            smoke.require(not any(counts), 'Discarded workers or navigators are still reachable')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true', help='Include the verified local Lithium build')
    parser.add_argument('--check-release', action='store_true', help='Repeat three times, checking live objects with jcmd')
    options, artifact, version = select_build(parser)
    work, port, cp = smoke.prepare_server(artifact, 'work-load-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    stage_work_mods(directory / 'mods', lithium=options.lithium)
    smoke.build_probe(directory, cp, api, artifact, 'MaidWorkLoadProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/workers.jar')
    with patch.object(smoke, 'VERSION', version), smoke.server(work, cp, 'mixed', port) as game:
        game.command('forceload add -16 -16 79 63', 'to be force loaded')
        smoke.prepare_entity_chunk(game, '4 80 8')
        smoke.prepare_entity_chunk(game, '60 80 40')
        game.command('fill -16 78 -16 79 79 63 stone', 'Successfully filled')
        game.command('tick sprint 600', 'Sprint completed')
        for cycle in range(1, 4 if options.check_release else 2):
            if cycle > 1:
                # Empty the eight test furnaces before the next group starts.
                game.command('fill 6 80 24 62 80 24 air replace furnace', 'Successfully filled')
            started = game.command('tlm_workers', r'TLM_PROBE (ready|FAIL).*')
            smoke.require(started[1] == 'ready', started[0])
            game.send('tick sprint 3100')
            done = game.expect(r'TLM_PROBE (PASS|FAIL).*', 90)
            smoke.require(done[1] == 'PASS', done[0])
            game.expect('Sprint completed with .*')
            if options.check_release:
                release(game, cycle, not options.reference)
    print('PASS', version, '24 active maids, 8 per task, bounded loaded area, 2400 measured ticks')


if __name__ == '__main__':
    run()
