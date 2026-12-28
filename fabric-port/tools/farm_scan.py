"""Budget large searches for unknown plant types. Check real movement, inventory and rejection of a no-op harvest."""
import argparse
import json
import shutil

from pack_fixture import stage_work_mods
from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify


def run(args):
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'farm-scan-')
    directory = work / 'server'
    mods = directory / 'mods'
    api, = mods.glob('fabric-api-*.jar')
    stage_work_mods(mods, sample=args.sample, lithium=args.lithium)
    build_probe(directory, cp, api, artifact, 'FarmScanProbe', server_side=True, entrypoint='main')
    shutil.copyfile(directory / 'probe.jar', mods / 'field.jar')
    pack = directory / 'world/datapacks/field'
    tags = pack / 'data/touhou_little_maid/tags'
    tags.mkdir(parents=True)
    (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Desert seed',
                                                           'min_format': [107, 1], 'max_format': [107, 1]}}))
    for name in ['item/maid_plantable_seeds', 'block/maid_hand_pick_crops']:
        dest = tags / (name + '.json')
        dest.parent.mkdir(exist_ok=True)
        dest.write_text(json.dumps({'values': ['summer_market:dune']}))
    with server(work, cp, 'scan', port) as game:
        game.command('forceload add -16 -16 95 95', 'to be force loaded')
        prepare_entity_chunk(game, '-15 80 -15')
        prepare_entity_chunk(game, '94 80 94')
        game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')
        game.command('fill -16 78 -16 95 79 95 stone', 'Successfully filled')
        game.command('time set noon', 'Set minecraft:overworld')
        game.command('tick sprint 300', 'Sprint completed')
        for stage in ['start', 'check', 'stuck', 'handoff', 'race', 'reload']:
            if stage in ('check', 'handoff'):
                game.command('tick sprint 380', 'Sprint completed')
            if stage == 'reload':
                game.command('datapack disable "file/field"', r'Loaded \d+ advancements')
            result = game.command('tlm_scan_' + stage, r'TLM_PROBE (PASS|FAIL).*')
            require(result[1] == 'PASS' and 'field=' + stage in result[0], result[0])
    print('PASS resumed special soil search, moved home, far planting, hand-pick fallback, live tag removal, stale harvest')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--sample', action='store_true')
    parser.add_argument('--lithium', action='store_true')
    run(parser.parse_args())
