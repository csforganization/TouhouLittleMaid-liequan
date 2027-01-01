"""Exercise normal-speed owner travel with the real idle AI on snow and control terrain."""
import shutil

from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import enable_test_rewards


def observe(artifact, *, check_interruption=False):
    root, port, cp = prepare_server(artifact, 'snow-follow-')
    enable_test_rewards(root)
    directory = root / 'server'
    mods = directory / 'mods'
    api, = mods.glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'SnowFollowProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', mods / 'test-snow.jar')
    with server(root, cp, 'follow', port) as game:
        game.command('forceload add 0 0 111 127', 'to be force loaded')
        prepare_entity_chunk(game)
        prepare_entity_chunk(game, '104 80 120')
        game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')
        game.command('weather clear', 'Set the weather to clear')
        game.command('fill 0 79 0 111 79 127 stone', 'Successfully filled')
        for i, layers in enumerate([0, 0, 1, 1, 1, 4, 8, 1]):
            z = 16 * i
            if i not in (0, 2):
                game.command(f'fillbiome 0 76 {z} 111 87 {z+15} snowy_plains', 'biome entry')
            if layers:
                game.command(f'fill 0 80 {z} 111 80 {z+15} snow[layers={layers}]', 'Successfully filled')
        for x in range(8, 112, 16):
            game.command(f'fill {x} 80 112 {x+7} 80 127 snow[layers=4]', 'Successfully filled')
        require(game.command('tlm_snow_follow', 'TLM_FOLLOW (start|fail).*')[1] == 'start', 'setup')
        if check_interruption:
            result = game.expect('TLM_INTERRUPT (pass|fail).*', 80)
            require(result[1] == 'pass', result[0])
        game.expect('TLM_FOLLOW end', 80)
    lines = (root / 'follow.log').read_text().splitlines()
    rows = [dict(pair.split('=') for pair in line.split('TLM_LANE ')[1].split()) for line in lines if 'TLM_LANE ' in line]
    for r in rows:
        print(r)
    require(len(rows) == len({r['name'] for r in rows}) == 8, 'missing lane')
    return rows


def run():
    rows = observe(verify(), check_interruption=True)
    for r in rows:
        require(int(r['warps']) == 0 and float(r['peak']) < 10 and int(r['stall']) < 8 and int(r['route']) > 100, r)
        require(int(r['conflict']) == int(r['stoppedPickup']) == int(r['during']) == 0, r)
        if r['name'] in ('plain', 'cold', 'warm_snow'):
            require(int(r['before']) + int(r['during']) + int(r['after']) == int(r['favor']) == 0, r)
        else:
            require(int(r['after']) > 0 and int(r['favor']) == 1, r)
    print('PASS: snow follow, stationary play and cooldown')


if __name__ == '__main__':
    run()
