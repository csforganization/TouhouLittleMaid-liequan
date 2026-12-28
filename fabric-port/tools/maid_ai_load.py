"""Benchmark idle, empty farms, missing sources, unreachable drops and ranged guards with real maid AI."""
import argparse
import shutil
from unittest.mock import patch

import smoke
from load_fixture import select_build
from pack_fixture import stage_work_mods


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true', help='Include the verified local Lithium build')
    parser.add_argument('--phases', nargs='+', choices=('idle', 'farm', 'dry', 'pickup', 'guard', 'gap', 'widefarm', 'widedry', 'widepool', 'widebank', 'lights', 'widelights', 'widecrops',
                        'leisure', 'wideleisure', 'rest', 'widerest', 'board', 'wideboard', 'hall', 'widehall'),
                        default=('idle', 'farm', 'dry', 'pickup', 'guard', 'gap', 'widefarm', 'widedry'))
    parser.add_argument('--latency', action='store_true', help='Separately diagnose slow ticks using test-only CPU and GC counters')
    options, artifact, version = select_build(parser)
    work, port, cp = smoke.prepare_server(artifact, 'ai-load-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    stage_work_mods(directory / 'mods', sample=False, lithium=options.lithium)
    smoke.build_probe(directory, cp, api, artifact, 'MaidAiLoadProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/ai-probe.jar')
    with patch.object(smoke, 'VERSION', version), smoke.server(work, cp, 'brain', port) as game:
        if options.latency:
            game.command('tlm_ai_latency', 'TLM_PROBE latency enabled')
        wide = any(phase.startswith('wide') for phase in options.phases)
        area = '-64 -64 127 111' if wide else '-16 -16 79 63'
        game.command('forceload add ' + area, 'to be force loaded')
        smoke.prepare_entity_chunk(game, '8 80 8')
        smoke.prepare_entity_chunk(game, '58 80 38')
        if wide:
            smoke.prepare_entity_chunk(game, '-64 80 -64')
            smoke.prepare_entity_chunk(game, '127 80 111')
            for z in range(-64, 112, 44):
                game.command(f'fill -64 78 {z} 127 79 {z + 43} stone', 'Successfully filled')
        else:
            game.command('fill -16 78 -16 79 79 63 stone', 'Successfully filled')
        game.command('tick sprint 600', 'Sprint completed')
        floor = False
        storage = False
        wheat = False
        for phase in options.phases:
            if (phase == 'widecrops') != wheat:
                wheat = not wheat
                if wheat:
                    game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')
                    game.command('fill -56 79 -56 95 79 72 farmland[moisture=7]', 'Successfully filled')
                    game.command('fill -56 80 -56 95 80 72 wheat[age=1]', 'Successfully filled')
                else:
                    game.command('fill -56 80 -56 95 80 72 air', 'Successfully filled')
                    game.command('fill -56 79 -56 95 79 72 stone', 'Successfully filled')
                    game.command('gamerule minecraft:random_tick_speed 3', 'random_tick_speed is now set to: 3')
                game.command('tick sprint 300', 'Sprint completed')
            if phase in ('widepool', 'widebank'):
                # Seal the bottom and sides to exclude waterfalls and fluid updates under the floor.
                if not floor:
                    for z in (-64, 24):
                        game.command(f'fill -64 77 {z} 127 77 {z + 87} stone', 'Successfully filled')
                    floor = True
                for z in (-63, 24):
                    game.command(f'fill -63 78 {z} 126 78 {z + 86} water', 'Successfully filled')
                if phase == 'widebank':
                    game.command('setblock 41 78 8 stone', 'Changed the block')
                    game.command('setblock 41 79 8 water', 'Changed the block')
                game.command('tick sprint 300', 'Sprint completed')
            if phase.endswith('hall') != storage:
                storage = not storage
                # Dense non-ticking block entities share the sections around the beds and tables.
                block = 'barrel' if storage else 'stone'
                game.command('fill 0 78 0 63 78 31 ' + block, 'Successfully filled')
                game.command('tick sprint 200', 'Sprint completed')
            if phase.endswith(('leisure', 'rest', 'hall')):
                clock = 17000 if phase.endswith('rest') else 12100
                game.command(f'time set {clock}', 'Set minecraft:overworld')
            if phase.endswith('lights'):
                game.command('time set noon', 'Set minecraft:overworld')
                game.command('tick sprint 100', 'Sprint completed')
            if phase == 'guard':
                game.command('difficulty normal', 'difficulty has been set to Normal|already set')
                game.command('fill -16 80 24 79 86 24 stone', 'Successfully filled')
                game.command('tick sprint 120', 'Sprint completed')
            if phase == 'gap':
                for x in (10, 30, 50):
                    game.command(f'fill {x} 78 -16 {x + 1} 79 63 air', 'Successfully filled')
                game.command('tick sprint 120', 'Sprint completed')
            started = game.command('tlm_ai_' + phase, r'TLM_PROBE (ready \w+ (\d+)|FAIL).*')
            smoke.require(started[2], started[0])
            game.send(f'tick sprint {int(started[2]) + 60}')
            result = game.expect(r'TLM_PROBE (PASS|FAIL).*', 120)
            smoke.require(result[1] == 'PASS', result[0])
            game.expect('Sprint completed with .*')
            if phase in ('widepool', 'widebank'):
                if phase == 'widebank':
                    game.command('setblock 41 79 8 stone', 'Changed the block')
                for z in (-63, 24):
                    game.command(f'fill -63 78 {z} 126 78 {z + 86} stone', 'Successfully filled')
            if phase == 'gap':
                for x in (10, 30, 50):
                    game.command(f'fill {x} 78 -16 {x + 1} 79 63 stone', 'Successfully filled')
            if phase == 'guard':
                game.command('fill -16 80 24 79 86 24 air', 'Successfully filled')
                game.command('difficulty peaceful', 'difficulty has been set to Peaceful')
    if options.latency:
        records = [line.split('TLM_METRIC latency ', 1)[1] for line in game.log.read_text().splitlines()
                   if 'TLM_METRIC latency ' in line]
        smoke.require([line.split()[0] for line in records] == options.phases, 'Missing latency measurements')
        for record in records:
            print('Tick timing', record)
    print('PASS', version, options.phases, 'real AI ticks, no new chunks')


if __name__ == '__main__':
    run()
