"""Natural board AI at the follow/arrival boundary. No players needed for the matrix."""
import shutil

from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import tick

KINDS = ('gomoku', 'cchess', 'wchess')
LANES = ('min', 'four', 'default', 'offline', 'choose', 'approach')


def place(game, kind, x, z):
    for dz, row in enumerate(('up', 'center', 'down'), -1):
        for dx, col in enumerate(('left_', '', 'right_'), -1):
            part = col + row
            game.command(f'setblock {x+dx} 80 {z+dz} touhou_little_maid:{kind}[part={part},facing=south] strict',
                         'Changed the block')


def spawn(game, i, x, z, radius, owner, *, approach=False, choose=False):
    data = ('{UUID:[I;0,0,0,' + str(15000+i) + '],Tags:["ai' + str(i) + '"],Owner:' + owner + ',Brain:{memories:{}},'
            '"fabric:attachments":{"touhou_little_maid:task":{task_id:"touhou_little_maid:' + ('idle' if choose else 'board_games') +
            '",schedule:"all",restrict_center:[I;' + str(x) + ',80,' + str(z) + '],restrict_radius:' + str(radius) + '}}}')
    where = f'{x+2}.1 80 {z}.5' if approach else f'{x}.75 80.125 {z}.5'
    game.command('summon touhou_little_maid:maid ' + where + ' ' + data, 'Summoned new')


def inspect(game, step):
    game.send('tlm_board_ai_status')
    result = []
    for i in range(18):
        line = game.expect(r'TLM_AI (\d+) board_games (\w+) (.*)|TLM_AI end status')
        require(line[1] == str(i), f'Missing or inactive task {i}')
        result.append(dict(p.split('=') for p in line[3].split()))
    game.expect('TLM_AI end status')
    for group, lane in enumerate(LANES):
        print('NATURAL', step, lane, *(row['seat'] + '/' + row['walk'] + '/' + row['dist']
                                     for row in result[3*group:3*group+3]))
    return result


def run():
    jar = verify()
    work, port, cp = prepare_server(jar, 'tasks-')
    folder = work / 'server'
    api, = (folder / 'mods').glob('fabric-api-*.jar')
    build_probe(folder, cp, api, jar, 'BoardAiProbe', server_side=True)
    shutil.copyfile(folder / 'probe.jar', folder / 'mods/board-ai-probe.jar')
    with server(work, cp, 'seeking', port) as game:
        game.command('tick freeze', 'The game is frozen')
        game.command('forceload add 0 0 47 95', 'to be force loaded')
        prepare_entity_chunk(game, '40 80 88')
        game.command('fill 0 79 0 47 79 95 stone', 'Successfully filled')
        game.command('time set noon', 'Set minecraft:overworld')
        for i in range(18):
            x, z = 8+16*(i%3), 8+16*(i//3)
            lane = LANES[i//3]
            place(game, KINDS[i%3], x, z)
            owner = f'[I;0,0,0,{16000+i}]'
            if lane != 'offline':
                game.command(f'summon armor_stand {x}.5 80 {z+2}.5 ' + '{UUID:' + owner + ',NoGravity:1b}', 'Summoned new')
            spawn(game, i, x, z, {'four': 4, 'default': 8}.get(lane, 3), owner,
                  approach=lane == 'approach', choose=lane == 'choose')
        game.command('tlm_board_ai_choose', 'TLM_AI end choose')
        before = inspect(game, 0)
        require(all(row['poi'] == 'true' and row['can'] == 'true' and row['seat'] == 'empty' for row in before), 'Bad setup')
        for step, delta in ((1, 1), (20, 19), (60, 40), (300, 240)):
            tick(game, delta)
            result = inspect(game, step)
    missing = [i for i, row in enumerate(result) if row['seat'] != 'self']
    require(not missing, f'Not seated after 300 ticks: {missing}')
    print('PASS: full boards, follow radii 3/4/8, owner absent, changed task and approach')


if __name__ == '__main__':
    run()
