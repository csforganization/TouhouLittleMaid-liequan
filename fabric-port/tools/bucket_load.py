"""Fixed supply rate for comparing 16 real collectors on flat, already loaded terrain."""
import argparse
import re
import shutil
from unittest.mock import patch

from load_fixture import select_build
import smoke


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--rounds', type=int, default=3, choices=(1, 2, 3, 4, 5))
    opt, artifact, version = select_build(parser)
    work, port, cp = smoke.prepare_server(artifact, 'work-load-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    smoke.build_probe(directory, cp, api, artifact, 'BucketLoadProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/bucketload.jar')
    with patch.object(smoke, 'VERSION', version), smoke.server(work, cp, 'buckets', port) as game:
        game.command('forceload add -16 -16 47 47', 'to be force loaded')
        smoke.prepare_entity_chunk(game, '3 80 3')
        smoke.prepare_entity_chunk(game, '29 80 29')
        game.command('fill -1 78 -1 32 79 32 stone', 'Successfully filled')
        game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')
        game.command('tick sprint 300', 'Sprint completed')
        for _ in range(opt.rounds):
            game.command('tlm_bucketload', 'TLM_PROBE ready buckets')
            game.send('tick sprint 2680')
            done = game.expect(r'TLM_PROBE (PASS|FAIL) bucketload .*', 120)
            smoke.require(done[1] == 'PASS', done[0])
            if not opt.reference:
                counts = re.search(r'equipped=(\d+)/(\d+)', done[0])
                smoke.require(counts and min(map(int, counts.groups())) >= 4480, 'No real hand observations')
            game.expect('Sprint completed')
    print('PASS fixed-load collection', version, 'rounds', opt.rounds)


if __name__ == '__main__':
    run()
