"""Measure active farms, field searches, packed inventories and kitchens in one preloaded world."""
import argparse
import json
import shutil
from unittest.mock import patch

import smoke
from load_fixture import live_objects, select_build
from pack_fixture import stage_work_mods


def work_objects(game, phase, active):
    kinds = ('passive.EntityMaid', 'task.cooking.CookingWork', 'task.cooking.CookingWork$Job',
             'task.cooking.KitchenRoute', 'task.cooking.KitchenSupplies', 'task.cooking.KitchenTank',
             'task.cooking.KitchenTank$Preview', 'task.cooking.ChefCatalog', 'passive.WorkGrip',
             'backpack.data.MaidAutomation', 'backpack.data.TankBackpackData', 'backpack.data.WorkInventory$Stock')
    rows, heap = live_objects(game, 'jobs-load-')
    root = 'com.github.tartaricacid.touhoulittlemaid.entity.'
    counts = {kind.rsplit('.', 1)[1]: rows.get(root + kind, (0, 0))[0] for kind in kinds}
    print('LIVE_COOKS', phase, 'active' if active else 'released', 'heapBytes', heap, counts, flush=True)
    if active:
        smoke.require(counts['EntityMaid'] == 16 and counts['CookingWork'] == 16, 'Expected 16 active cooks')
        smoke.require(counts['WorkGrip'] <= 16, 'More active grips than cooks')
        if phase in ('tap_tank', 'tap_partial', 'tap_wait'):
            smoke.require(counts['TankBackpackData'] == 16, 'Expected 16 tank backpacks')
    else:
        smoke.require(not any(counts.values()), 'Discarded cooks or their work data still reachable')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true', help='Include the verified local Lithium build')
    parser.add_argument('--fixed-seed', action='store_true',
                        help='Use the same flat world seed as --observers for comparing job phases')
    parser.add_argument('--check-release', action='store_true',
                        help='Check live objects during kitchen work and after removal. Do not use these timings.')
    parser.add_argument('--custom-furnace', action='store_true', help='Register an exact Fabric component ingredient')
    parser.add_argument('--fixed-batch', action='store_true', help='With --observers, supply exactly 12 meals each and time all 3,000 ticks')
    parser.add_argument('--cycles', type=int, choices=range(1, 9), default=1,
                        help='Repeat fixed orders in the same server and world, cycling far/near/far')
    actors = parser.add_mutually_exclusive_group()
    actors.add_argument('--audience', action='store_true', help='Check real hand broadcasts to nearby and distant fake observers')
    actors.add_argument('--observers', action='store_true', help='Time the same scenario with no counting mixins')
    phases = ('harvest', 'chores', 'storage', 'no_recipe', 'livestock')
    parser.add_argument('--phases', nargs='+', choices=phases + ('craft_blocked', 'craft_active', 'craft_reserved',
                                                                'wire_filter', 'wire_full', 'wire_move', 'gear_idle',
                                                                'herd_guard', 'herd_empty', 'herd_young', 'dairy_empty', 'dairy_active',
                                                                'staggered_ground', 'beds_ground', 'draw_idle', 'draw_tap', 'draw_blocked', 'draw_sealed',
                                                                'draw_room', 'draw_cauldron', 'draw_yard', 'draw_door',
                                                                'custom_ground', 'wide_ground', 'rare_ground', 'pack_ground', 'plain_ground',
                                                                'chef_missing', 'chef_supply', 'tables_idle', 'shared_kitchen', 'wok_pantry',
                                                                'tap_dry', 'tap_direct', 'tap_bucket', 'tap_blocked', 'tap_tank', 'tap_partial', 'tap_wait',
                                                                'spore_ground', 'colony_ground',
                                                                'feed_idle', 'feed_hungry', 'ripening', 'vacant', 'densefield', 'blocked_water', 'sealed_water', 'furnace_idle',
                                                                'pantry_idle', 'furnace_mixed', 'tank_mixed', 'tank_blocked_mixed', 'furnace_active'), default=phases)
    options, artifact, version = select_build(parser)
    if options.fixed_batch and not options.observers:
        parser.error('--fixed-batch requires --observers')
    if options.cycles > 1 and not options.fixed_batch:
        parser.error('--cycles requires --observers --fixed-batch')
    watching = options.audience or options.observers
    if options.check_release:
        if watching or options.custom_furnace or any(not (p.startswith('tap_') or p == 'wok_pantry') for p in options.phases):
            parser.error('--check-release needs --phases with only tap_* or wok_pantry, without observers')
        print('Untimed kitchen memory check. Explicit GC and live histograms affect timings.')
    if watching:
        if options.phases != phases or options.custom_furnace:
            parser.error('The observer tests prepare their own kitchen and phases')
        if options.audience and options.reference and version != '1.7.11+mc26.2':
            parser.error('Untimed hand message comparisons use the 1.7.11 overlay control')
        options.phases = ('wok_pantry',) * (3 * options.cycles)
    work, port, cp = smoke.prepare_server(artifact, 'jobs-load-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    stage_work_mods(directory / 'mods', lithium=options.lithium)
    if {'custom_ground', 'wide_ground', 'rare_ground'}.intersection(options.phases):
        pack = directory / 'world/datapacks/berry_field'
        data = pack / 'data/touhou_little_maid/tags/item'
        data.mkdir(parents=True)
        (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Plantable crop on dirt',
                                                               'min_format': [107, 1], 'max_format': [107, 1]}}))
        (data / 'maid_plantable_seeds.json').write_text(json.dumps({'values': ['minecraft:sweet_berries', 'minecraft:cactus']}))
    if options.custom_furnace:
        pack = directory / 'world/datapacks/condition'
        data = pack / 'data/summer_market/recipe'
        data.mkdir(parents=True)
        (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Nontrivial smelting ingredient',
                                                               'min_format': [107, 1], 'max_format': [107, 1]}}))
        (data / 'special.json').write_text(json.dumps({
            'type': 'minecraft:smelting', 'ingredient': {'fabric:type': 'fabric:components', 'base': 'minecraft:emerald',
                                                        'components': {'minecraft:enchantment_glint_override': True}},
            'result': {'id': 'minecraft:gold_ingot'}, 'cookingtime': 60}))
    if options.observers or options.fixed_seed:
        with (directory / 'server.properties').open('a') as settings:
            settings.write('level-seed=17600425\n')
        print('Fixed world seed 17600425')
    if options.observers:
        print('Timed observers without packet or preview counters')
    probe = 'KitchenAudienceProbe' if watching else 'MaidJobsLoadProbe'
    counters = ('KitchenAudienceSendMixin', 'KitchenAudiencePreviewMixin', 'KitchenEquipmentCountMixin') if options.audience else ()
    smoke.build_probe(directory, cp, api, artifact, probe, server_side=True, extra_mixins=counters)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/jobs.jar')
    with patch.object(smoke, 'VERSION', version), smoke.server(work, cp, 'jobs', port) as game:
        if options.custom_furnace:
            game.command('datapack list enabled', 'file/condition')
            smoke.require('Parsing error loading recipe' not in game.log.read_text(), 'Invalid component recipe')
        game.command('forceload add -32 -32 95 95', 'to be force loaded')
        smoke.prepare_entity_chunk(game, '-32 80 -32')
        smoke.prepare_entity_chunk(game, '95 80 95')
        game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')
        game.command('fill -32 78 -32 95 79 95 stone', 'Successfully filled')
        game.command('tick sprint 600', 'Sprint completed')
        if options.audience and options.reference:
            game.command('tlm_audience_reference', 'TLM_PROBE prior overlay controls')
        if options.fixed_batch:
            game.command('tlm_audience_fixed', 'TLM_PROBE batch portions=12 chefs=16')
        for index, phase in enumerate(options.phases):
            if watching:
                if options.cycles > 1 and index % 3 == 0:
                    print('Fixed cycle', index // 3 + 1, 'of', options.cycles, flush=True)
                audience = ('far', 'near', 'far')[index % 3]
                game.command('tlm_audience_' + audience, 'TLM_PROBE audience ready')
                game.command('tick sprint 500', 'Sprint completed')
                result = game.command('tlm_audience_ready', r'TLM_PROBE audience chunks (PASS|FAIL)')
                smoke.require(result[1] == 'PASS', result[0])
            game.command('time set noon', 'Set minecraft:overworld')
            game.command('tick sprint 100', 'Sprint completed')
            started = game.command('tlm_jobs_' + phase, r'TLM_PROBE (ready|FAIL).*')
            smoke.require(started[1] == 'ready', started[0])
            if options.check_release:
                game.command('tick sprint 100', 'Sprint completed')
                work_objects(game, phase, True)
            game.send('tick sprint 3100')
            result = game.expect(r'TLM_PROBE (PASS|FAIL).*', 120)
            smoke.require(result[1] == 'PASS', result[0])
            game.expect('Sprint completed with .*')
            if options.check_release:
                game.command('tick sprint 600', 'Sprint completed')
                work_objects(game, phase, False)
            if watching:
                end = 'check' if options.audience else 'timed'
                result = game.command('tlm_audience_' + end, r'TLM_PROBE audience (PASS|FAIL)')
                smoke.require(result[1] == 'PASS', result[0])
    if options.check_release:
        print('PASS', version, len(options.phases), 'groups of 16 cooks removed and released')
    elif options.fixed_batch:
        log = game.log.read_text()
        orders = 3 * options.cycles
        smoke.require(log.count('TLM_METRIC fixed_order n=3000 ') == orders, 'Incomplete timing window')
        smoke.require(log.count('TLM_METRIC wok_pantry meals=192 least=12') == orders, 'Incomplete order')
        print('PASS', version, orders, 'x 192 cooked cod, no fish or oil left, 3000 ticks per order, wall percentiles on final 2400')
    else:
        print('PASS', version, options.phases, 'loaded area, 16 maids, 600 warmup / 2400 measured ticks')


if __name__ == '__main__':
    run()
