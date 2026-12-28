"""Exercise the new OP settings and shots on a save/restarted dedicated server."""
import shutil
import tomllib

from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify


def command(game, name, metric=None):
    output = game.command('tlm_volley_' + name, r'TLM_PROBE (ready ' + name + r'|FAIL .*)')
    require(output[1] == 'ready ' + name, output[0])
    if metric:
        require(metric in game.log.read_text(), metric)


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    root = work / 'server'
    config = root / 'config'
    config.mkdir(exist_ok=True)
    (config / 'touhoulittlemaid-liequan-common.toml').write_text('[maid]\nDanmakuRange = 36\n')
    saved = config / 'touhoulittlemaid-liequan-server.toml'
    saved.write_text('MaidGoheiQuickChargeTicksPerLevel = 7\nMaidGoheiDamage = 4.75\nMaidGoheiMagicDamage = 1.5\nPlayerGoheiDamage = 8.75\n'
                     'PlayerGoheiMagicDamage = 4.0\nPlayerGoheiQuickChargeTicksPerLevel = 0.5\n')
    api, = (root / 'mods').glob('fabric-api-*.jar')
    build_probe(root, cp, api, artifact, 'MaidTuningProbe', server_side=True)
    shutil.copyfile(root / 'probe.jar', root / 'mods' / 'maid-tuning-probe.jar')

    with server(work, cp, 'tune', port) as game:
        command(game, 'tune', 'TLM_METRIC admin maid_fields=27')
    first = tomllib.loads(saved.read_text())
    require(first['MaidGoheiQuickChargeTicksPerLevel'] == 2.25, 'Fractional draw not persisted')
    require(first['MaidGoheiTrajectoryCorrection'] is True, 'OP correction switch not persisted')
    require([first[k + 'GoheiCorrection' + field] for k in ('Maid', 'Player')
             for field in ('DegreesPerLevel', 'TotalDegrees')] == [.375, 12.75, .625, 30.0], 'Independent correction settings')
    require(first['MaidGoheiDamage'] == 4.75 and first['MaidGoheiMagicDamage'] == 1.5, 'Legacy damage values')
    require(first['PlayerGoheiDamage'] == 8.75 and first['PlayerGoheiMagicDamage'] == 4.0, 'Player values')
    require(first['MaidGoheiLargeGroupBullets'] == 3 and first['MaidGoheiRange'] == 20, 'OP changes on disk')

    with server(work, cp, 'tune-restart', port) as game:
        game.command('forceload add -16 -64 79 95', 'to be force loaded')
        prepare_entity_chunk(game, '45 80 15')
        game.command('fill 0 79 0 47 79 31 stone', 'Successfully filled')
        game.command('time set noon', 'Set minecraft:overworld')
        game.command('difficulty normal', 'difficulty has been set to Normal')
        command(game, 'reload', 'TLM_METRIC tiers hakurei+sanae=2/5/3')
        require('TLM_METRIC combined both=hakurei+sanae' in game.log.read_text(), 'Combined offhand check missing')
        command(game, 'flight')
        game.command('tick sprint 60', 'Sprint completed')
        command(game, 'landed', 'TLM_METRIC flight lifetime=1,5')
        command(game, 'fast')
        command(game, 'no_group', 'TLM_METRIC no_group=scan-free')
        command(game, 'short_range')
        game.command('tick sprint 120', 'Sprint completed')
        command(game, 'quiet', 'TLM_METRIC range common=36 personal=8 rejected=12')
        for name, gap in [('cadence', 29), ('quick_cadence', 27)]:
            command(game, name)
            game.command('tick sprint 200', 'Sprint completed')
            command(game, 'cadence_report', f'TLM_METRIC cadence interval={gap}')
        for suffix, average in [('bare', 22.0), ('one', 21.375), ('two', 20.75), ('three', 20.125), ('reset', 7.0)]:
            command(game, 'fraction_' + suffix)
            game.command('tick sprint 490', 'Sprint completed')
            command(game, 'fraction_report', f'TLM_METRIC fractional average={average} ')
        for profile in ['stock', 'eight', 'short_life', 'off', 'min_gap', 'max_gap']:
            command(game, profile)
            ticks = 900 if profile == 'max_gap' else 280
            game.command(f'tick sprint {ticks}', 'Sprint completed')
            command(game, 'profile_report', f'TLM_METRIC profile={profile} ')

    require(tomllib.loads(saved.read_text()) == first, 'The probe left changed configuration behind')
    for stage in ['tune', 'tune-restart']:
        log = (work / (stage + '.log')).read_text()
        require('All dimensions are saved' in log and 'TLM_PROBE FAIL' not in log
                and 'Failed to load config' not in log and 'Exception stopping' not in log, stage)
    print('PASS persisted 27 OP fields, original damage presets, rejected atomic edits, both gohei, ranges, tiers, speed, fan, cap, enchants and AI cadence')


if __name__ == '__main__':
    run()
