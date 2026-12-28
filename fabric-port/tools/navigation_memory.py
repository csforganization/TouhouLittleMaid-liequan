"""Count live path nodes after searches in a new, isolated dedicated server. Requires JDK 25 jcmd."""
import argparse
import re
import shutil
import statistics
from unittest.mock import patch

import smoke
from load_fixture import live_objects, select_build
from pack_fixture import stage_work_mods


def live(game):
    rows, heap = live_objects(game, 'nav-memory-')
    root = 'com.github.tartaricacid.touhoulittlemaid.entity.'
    smoke.require(rows[root + 'passive.EntityMaid'][0] == 48, 'Wrong number of resident maids')
    nodes, size = rows.get('net.minecraft.world.level.pathfinder.Node', (0, 0))
    water, _ = rows.get(root + 'ai.navigation.MaidUnderWaterPathNavigation', (0, 0))
    return nodes, size, water, heap


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    parser.add_argument('--benchmark', action='store_true', help='Repeat short and wide searches after warming up')
    args, artifact, version = select_build(parser)
    work, port, cp = smoke.prepare_server(artifact, 'nav-memory-')
    directory = work / 'server'
    mods = directory / 'mods'
    api, = mods.glob('fabric-api-*.jar')
    stage_work_mods(mods, sample=False, lithium=args.lithium)
    smoke.build_probe(directory, cp, api, artifact, 'NavigationMemoryProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', mods / 'test-navigation.jar')
    with patch.object(smoke, 'VERSION', version), smoke.server(work, cp, 'paths', port) as game:
        game.command('forceload add -16 -16 79 63', 'to be force loaded')
        smoke.prepare_entity_chunk(game, '4 80 8')
        smoke.prepare_entity_chunk(game, '60 80 40')
        game.command('fill -16 78 -16 79 79 63 stone', 'Successfully filled')
        game.command('tick sprint 600', 'Sprint completed')
        game.command('tick freeze', 'The game is frozen')
        visits = {}
        for phase in ('spawn', 'small', 'wide', 'repeat', 'water', 'return'):
            if phase in ('water', 'return'):
                block = 'water' if phase == 'water' else 'air'
                game.command('fill 20 80 13 43 82 34 ' + block, 'Successfully filled')
            pattern = r'TLM_NAV (FAIL|\w+ count=48 radius=\d+ visited=(\d+) checksum=(-?\d+) chunks=0).*'
            result = game.command('tlm_nav_' + phase, pattern)
            smoke.require(result[1].startswith(phase + ' '), result[0])
            visits[phase] = result[2], result[3]
            nodes, size, water, heap = live(game)
            print('LIVE', phase, 'nodes', nodes, 'nodeBytes', size, 'waterNav', water, 'heapBytes', heap, flush=True)
            if not args.reference:
                smoke.require(water == (48 if phase in ('water', 'return') else 0), 'Unexpected water navigation')
                smoke.require(nodes < 48 * 256, 'Finished searches still retain the expanded node sets')
            if args.benchmark and phase in ('small', 'repeat'):
                # No histogram, explicit collection or profiler inside these measured windows.
                for _ in range(16):
                    check = game.command('tlm_nav_' + phase, pattern)
                    smoke.require(check[0] == result[0], 'Search changed during benchmark')
                samples = re.findall(r'TLM_METRIC ' + phase + r' n=48 cpuUs=([\d.]+) bytes=([\d.]+) wallUs=([\d.]+)',
                                     game.log.read_text())
                smoke.require(len(samples) == 17, 'Missing measurements for ' + phase)
                medians = [statistics.median(map(float, col)) for col in zip(*samples[5:])]
                print('MEDIAN', phase, '12 batches of 48, per search: cpuUs=%.3f bytes=%.1f wallUs=%.3f' % tuple(medians))
        smoke.require(visits['wide'] == visits['repeat'] and visits['small'] == visits['return'] and
                      int(visits['wide'][0]) > 48 * 2000 and int(visits['water'][0]) > 48 * 20, 'Unstable traversal')
        for x, z, block in ((52, 23, 'lapis_block'), (47, 25, 'water'), (47, 18, 'lava'),
                            (48, 29, 'oak_fence_gate'), (56, 24, 'powder_snow'), (56, 27, 'oak_slab'),
                            (59, 23, 'campfire'), (59, 18, 'sweet_berry_bush[age=3]')):
            if block.startswith('sweet_berry_bush'):
                game.command(f'setblock {x} 79 {z} dirt', 'Changed the block')
            game.command(f'setblock {x} 80 {z} {block}', 'Changed the block')
        terrain = game.command('tlm_nav_terrain', r'TLM_NAV (FAIL|terrain ok).*')
        smoke.require(terrain[1] == 'terrain ok', terrain[0])
    print('PASS', version, '48 maids, short and wide searches, water, repeated land search and preserved A* paths')


if __name__ == '__main__':
    run()
