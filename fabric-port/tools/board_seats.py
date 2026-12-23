"""Cloning a board must not clone authority over a live seat, including after reload."""
import re
import shutil

from menu_smoke import OWNER
from path_multi_smoke import GUEST
from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify

KINDS = {3: 'gomoku', 8: 'cchess', 13: 'wchess'}


def inspect(work):
    lines = '\n'.join((work / (name + '.log')).read_text() for name in ('seats', 'copies', 'saved'))
    rows = re.findall(r'TLM_SEAT (\w+) (\d+) (\d+) ([0-9a-f-]{36}) (\d+)', lines)
    data = {(phase, int(x), int(z)): (uid, int(maid)) for phase, x, z, uid, maid in rows}
    require(len(data) == len(rows) == 39, 'Incomplete observations')
    errors = []
    for x, kind in KINDS.items():
        source = data['original', x, 3]
        target = data['occupy', x, 8]
        require(source[1] == 11300 + x, 'Fixture did not seat ' + kind)
        for phase in ('copied', 'reload', 'occupy', 'remove', 'final'):
            if data[phase, x, 3] != source:
                errors.append((kind, phase, 'original seat lost'))
            if phase in ('copied', 'reload'):
                for z in (8, 13):
                    if data[phase, x, z][1]:
                        errors.append((kind, phase, z, 'foreign passenger'))
            elif target[0] == source[0] or target[1] != 11800 + x or data[phase, x, 8] != target:
                errors.append((kind, phase, 'no independent second seat'))
    print('Seat differences:', errors)
    require(not errors, 'Copied board shares or removes another seat')
    print('PASS: three games, six independent seats after two reloads and removal of unused clones')


def run():
    jar = verify()
    work, port, cp = prepare_server(jar, 'tasks-')
    folder = work / 'server'
    api, = (folder / 'mods').glob('fabric-api-*.jar')
    build_probe(folder, cp, api, jar, 'BoardSeatProbe', server_side=True)
    shutil.copyfile(folder / 'probe.jar', folder / 'mods/seat-probe.jar')
    for name in ('seats', 'copies', 'saved'):
        with server(work, cp, name, port) as game:
            def observe(phase):
                game.command('tlm_seat_' + phase, 'TLM_SEAT done ' + phase)

            game.command('tick freeze', 'The game is frozen')
            if name == 'seats':
                game.command('forceload add 8 8', 'to be force loaded')
            prepare_entity_chunk(game)
            if name == 'seats':
                game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
                for x, kind in KINDS.items():
                    game.command(f'setblock {x} 80 3 touhou_little_maid:{kind}[part=center,facing=south]', 'Changed the block')
                    for z, owner in ((3, OWNER), (8, GUEST)):
                        tag = ('{NoAI:1b,Owner:' + owner + ',UUID:[I;0,0,0,' + str(11000+100*z+x) + '],'
                               '"fabric:attachments":{"touhou_little_maid:task":{task_id:"touhou_little_maid:board_games",'
                               'schedule:"all",restrict_center:[I;8,80,8],restrict_radius:12}}}')
                        game.command(f'summon touhou_little_maid:maid {x}.5 80 {z}.5 ' + tag, 'Summoned new')
                observe('original')
                for z in (8, 13):
                    game.command(f'clone 2 80 2 14 80 4 2 80 {z-1} masked', 'Successfully cloned')
                observe('copied')
            elif name == 'copies':
                observe('reload')
                observe('occupy')
                for x in KINDS:
                    game.command(f'setblock {x} 80 13 air', 'Changed the block')
                observe('remove')
            else:
                observe('final')
    inspect(work)


if __name__ == '__main__':
    run()
