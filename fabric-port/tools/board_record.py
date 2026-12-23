"""Manager-only rank thresholds, old Fabric fields, seated restart and dismount; no clients."""
import re
import shutil

from menu_smoke import OWNER
from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import tick

THRESHOLDS = (2, 8, 24)


def seat(game, i, count):
    # An actual persistent ride pair, not a stand-in Java object. Avoid seat credit during this check.
    maid = ('{id:"touhou_little_maid:maid",UUID:[I;0,0,0,' + str(4600+i) + '],Owner:' + OWNER + ',NoAI:1b,'
            'FavorabilityManagerCounter:{Gomoku:22000},"fabric:attachments":{'
            '"touhou_little_maid:task":{task_id:"touhou_little_maid:board_games",schedule:"all",'
            'restrict_center:[I;8,80,8],restrict_radius:8},"touhou_little_maid:game":{win_counts:{Gomoku:' +
            str(count) + ',Other:37},game_statue:' + str(i % 3) + 'b}}}')
    game.command(f'summon touhou_little_maid:sit {i*4}.5 80 8.5 '
                 '{SitJoyType:"Gomoku",AssociatedBlockPos:[I;8,80,8],Passengers:[' + maid + ']}', 'Summoned new')


def inspect(work):
    text = '\n'.join((work / (name + '.log')).read_text() for name in ('record', 'restart'))
    rows = re.findall(r'TLM_RECORD (\w+) (\d) seated=(true|false) before=(\d+) snapshot=(\d+) live=(\d+) '
                      r'other=(\d+) rank=(\d+) flag=(\d+) points=(\d+)', text)
    require(len(rows) == 12, 'Incomplete snapshot series')
    errors = []
    for index, (phase, number, seated, *values) in enumerate(rows):
        i = index % 3
        require(phase == ('initial', 'award', 'reload', 'leave')[index // 3] and int(number) == i + 1, 'Out of order')
        before = THRESHOLDS[i] + (phase in ('reload', 'leave'))
        expected = (before, before, THRESHOLDS[i] + (phase != 'initial'), 37, i+1+(phase != 'initial'),
                    (2, 1, 2)[i] if phase == 'award' else 0, (8, 0, 4)[i] if phase != 'initial' else 0)
        if seated != str(phase != 'leave').lower() or tuple(map(int, values)) != expected:
            errors.append((phase, i+1, values, expected))
    print('Record differences:', errors)
    require(not errors, 'Board snapshot, cooldown or transient state mismatch')
    print('PASS: rank 2/8/24 crossings, prior snapshots, unrelated keys, cooldowns, seated reload and dismount')


def run():
    jar = verify()
    work, port, cp = prepare_server(jar, 'tasks-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, jar, 'BoardRecordProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/record-probe.jar')
    for name, stages in [('record', ('initial', 'award')), ('restart', ('reload', 'leave'))]:
        with server(work, cp, name, port) as game:
            game.command('tick freeze', 'The game is frozen')
            if name == 'record':
                game.command('forceload add 8 8', 'to be force loaded')
            prepare_entity_chunk(game)
            if name == 'record':
                game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
                for i, count in enumerate(THRESHOLDS, 1):
                    seat(game, i, count)
                tick(game, 8)
            for stage in stages:
                if stage == 'leave':
                    tick(game, 24)
                result = game.command('tlm_record_' + stage, 'TLM_RECORD (done|failed) ' + stage)
                require(result[1] == 'done', str(game.log))
    inspect(work)


if __name__ == '__main__':
    run()
