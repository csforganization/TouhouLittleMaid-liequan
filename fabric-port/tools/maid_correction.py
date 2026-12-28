"""Exercise real maid Trajectory Correction, solo and 32-shot volleys in a disposable server."""
import argparse
import shutil

from load_fixture import live_objects
from pack_fixture import stage_work_mods
from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify


def install(root, cp, artifact, *, squad=False):
    api, = (root / 'mods').glob('fabric-api-*.jar')
    build_probe(root, cp, api, artifact, 'MaidCorrectionProbe', server_side=True,
                extra_probes=('MaidSquadProbe',) if squad else ())
    shutil.copyfile(root / 'probe.jar', root / 'mods' / 'maid-correction-probe.jar')


def guide(game, mode):
    result = game.command('tlm_guide_' + mode, f'TLM_PROBE (ready {mode}|FAIL .*)')
    require(result[1] == 'ready ' + mode, result[0])


def released(game):
    game.command('summon minecraft:snowball 8.5 83 8.5', 'Summoned new')
    game.command('tick sprint 600', 'Sprint completed')
    for kind in ('touhou_little_maid:danmaku', 'touhou_little_maid:maid', 'creeper', 'spider', 'snowball'):
        require(game.command(f'execute if entity @e[type={kind}]', 'Test failed|Test passed')[0] == 'Test failed',
                'Unexpected remaining entity ' + kind)
    rows, heap = live_objects(game, 'gohei-load-')
    prefix = 'com.github.tartaricacid.touhoulittlemaid.entity.projectile.'
    counts = {k: rows.get(prefix + k, (0, 0))[0] for k in ('MaidCorrection', 'MaidCorrection$Shot', 'EntityDanmaku')}
    print('Live after turnover', counts, 'heapBytes', heap)
    require(not any(counts.values()), 'Retained a projectile or volley after entity list turnover')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    parser.add_argument('--check-release', action='store_true')
    parser.add_argument('--squad', action='store_true', help='Also exercise eight automatic ranged attackers on the same server')
    parser.add_argument('--miss', action='store_true', help='Move every projectile above the targets for equal flight times')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'gohei-load-')
    root = work / 'server'
    stage_work_mods(root / 'mods', sample=False, lithium=args.lithium)
    install(root, cp, artifact, squad=args.squad)
    with server(work, cp, 'maid-correction', port) as game:
        game.command('forceload add -16 -48 79 79', 'to be force loaded')
        prepare_entity_chunk(game, '8 80 8')
        prepare_entity_chunk(game, '40 80 17')
        game.command('fill 0 79 0 47 79 31 stone', 'Successfully filled')
        game.command('difficulty normal', 'difficulty has been set to Normal')
        game.command('tick sprint 500', 'Sprint completed')
        guide(game, 'control')
        game.command('tick sprint 60', 'Sprint completed')
        guide(game, 'control_end')
        # Include the fake owner's full view and simulation tickets in the measured course.
        game.command('forceload add -80 -64 95 111', 'to be force loaded')
        prepare_entity_chunk(game, '-79 80 110')
        game.command('tick sprint 700', 'Sprint completed')
        guide(game, 'cone')
        guide(game, 'filters')
        for case, result, ticks in [('moving', 'result', 40), ('limit', 'budget', 16),
                                    ('disable', 'straight', 8), ('switch', 'stopped', 8), ('protected', 'safe', 24)]:
            guide(game, case)
            game.command(f'tick sprint {ticks}', 'Sprint completed')
            guide(game, result)
        plain, guided = ('miss', 'guided_miss') if args.miss else ('regular', 'guided')
        for mode in (plain, guided, guided, plain):
            guide(game, mode)
            game.send('tick sprint 1350')
            game.expect('Sprint completed', 180)
            guide(game, 'load_result')
        if args.squad:
            for mode in ('squad_off', 'squad_on', 'squad_tuned', 'squad_eight'):
                guide(game, mode)
                game.send('tick sprint 680')
                game.expect('Sprint completed', 180)
                guide(game, 'squad_report')
        if args.check_release:
            released(game)
    log = (work / 'maid-correction.log').read_text()
    require('All dimensions are saved' in log and 'TLM_PROBE FAIL' not in log and 'Exception stopping' not in log,
            'Unclean shutdown')
    require(log.count('TLM_METRIC guided=') == 4, 'Incomplete load samples')
    require(log.count(' miss=' + str(args.miss).lower() + ' mobs=96') == 4, 'Unexpected course')
    if args.squad:
        require(log.count('TLM_METRIC squad mode=') == 4, 'Incomplete mixed AI samples')
    for line in log.splitlines():
        if 'TLM_METRIC ' in line:
            print(line.split('TLM_METRIC ', 1)[1])
    print('PASS maid-only correction, both gohei, target rules, flight, turn budget, 6400 shots removed')


if __name__ == '__main__':
    run()
