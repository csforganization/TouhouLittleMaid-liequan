"""Compare idle ticks and repeated three-shot volleys. Never connects a client or uses an existing world."""
import argparse
import re
import shutil
from unittest.mock import patch

import smoke
from load_fixture import live_objects, select_build
from pack_fixture import stage_work_mods


def release(game):
    result = game.command('tlm_burst_release', r'TLM_PROBE (released 96 targets|FAIL).*')
    smoke.require(result[1] != 'FAIL', result[0])
    game.command('tick sprint 600', 'Sprint completed')
    root = 'com.github.tartaricacid.touhoulittlemaid.entity.projectile.'
    for stage in ('idle', 'cycled'):
        if stage == 'cycled':
            # EntityTickList.passive retains the last iteration, including damage sources of removed targets.
            # A snowball hitting the ground changes the list during ticking and replaces that snapshot.
            game.command('fill 7 80 7 9 80 9 minecraft:stone', 'Successfully filled')
            game.command('summon minecraft:snowball 8.5 83 8.5 {Tags:["tlm_turnover"]}', 'Summoned new')
            game.command('execute if entity @e[type=minecraft:snowball,tag=tlm_turnover]', 'Test passed')
            game.command('tick sprint 100', 'Sprint completed')
        types = ['touhou_little_maid:danmaku', 'minecraft:cow', 'minecraft:creeper', 'minecraft:snowball']
        for kind in types:
            check = game.command(f'execute if entity @e[type={kind}]', 'Test failed|Test passed')
            smoke.require(check[0] == 'Test failed', 'Unexpected remaining entity ' + kind)
        rows, heap = live_objects(game, 'gohei-load-')
        counts = [rows.get(root + name, (0, 0))[0] for name in ('EntityDanmaku', 'PlayerDanmaku', 'GoheiDamageSource')]
        print('LIVE', stage, 'bullets', counts[0], 'shot states', counts[1], 'damage sources', counts[2], 'heapBytes', heap)
        if stage == 'cycled':
            smoke.require(not any(counts), 'Discarded bullets or attack state survived entity list turnover')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--default-spread', action='store_true', help='Keep the current default instead of the fixed control trajectory')
    parser.add_argument('--course', choices=('mobs', 'open', 'wall'), default='mobs')
    parser.add_argument('--lithium', action='store_true')
    parser.add_argument('--check-release', action='store_true', help='After the last phase check live objects with jcmd')
    options, artifact, version = select_build(parser)
    work, port, cp = smoke.prepare_server(artifact, 'gohei-load-')
    directory = work / 'server'
    stage_work_mods(directory / 'mods', sample=False, lithium=options.lithium)
    if not options.default_spread and version not in ('1.6.2+mc26.2', '1.7.0+mc26.2'):
        config = directory / 'config/touhoulittlemaid-liequan-server.toml'
        config.parent.mkdir(exist_ok=True)
        config.write_text('PlayerGoheiSpreadDegrees = 0.0\n')
    print('Spread:', 'default' if options.default_spread else 'fixed')
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    smoke.build_probe(directory, cp, api, artifact, 'GoheiLoadProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/burst.jar')
    with patch.object(smoke, 'VERSION', version), smoke.server(work, cp, 'flight', port) as game:
        game.command('forceload add -16 -16 47 47', 'to be force loaded')
        smoke.prepare_entity_chunk(game, '8 80 8')
        smoke.prepare_entity_chunk(game, '24 80 34')
        game.command('difficulty normal', 'difficulty has been set to Normal')
        print('Course:', options.course)
        if options.course != 'mobs':
            game.command('tlm_burst_above', 'TLM_PROBE above course')
            if options.course == 'wall':
                game.command('fill -2 100 6 32 105 6 stone', 'Successfully filled')
        game.command('tick sprint 600', 'Sprint completed')
        # Ordinary and guided bursts alternate after the initial warmup, to expose any residual entities.
        for mode in (0, 1, 4, 4, 1, 0):
            started = game.command(f'tlm_burst_{mode}', r'TLM_PROBE (ready|FAIL).*')
            smoke.require(started[1] == 'ready', started[0])
            game.send('tick sprint 3200')
            result = game.expect(r'TLM_PROBE (PASS|FAIL).*', 60)
            smoke.require(result[1] == 'PASS', result[0])
            if not options.default_spread and version not in ('1.6.2+mc26.2', '1.7.0+mc26.2'):
                windows = int(re.search(r'damageWindows=(\d+)', result[0])[1])
                expected = {0: 0, 1: 2400, 4: 5100}[mode] if options.course == 'mobs' else 0
                smoke.require(windows == expected, f'{options.course}: expected {expected} hit windows, saw {windows}')
            game.expect('Sprint completed with .*')
        if options.check_release:
            release(game)
    print('PASS', version, '8 fake shooters, 96 mobs, two passes, 28800 spawned and removed, no new chunks')


if __name__ == '__main__':
    run()
