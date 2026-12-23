"""Offline registered schedule tool: immediate home target, free following, walking, persistence."""

import shutil

from menu_smoke import OWNER
from smoke import build_probe, entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import tick


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'ShiftToolProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/shift-probe.jar')
    errors = []

    def check(uid, action, mode, activity, changed=False, *, moving=False, restart=False):
        row = game.command(f'tlm_test_shift {uid} {action}', f'TLM_SWAP {uid} {action} (.*)')[1]
        age, schedule, phase, active, home, center, radius, search, walk, look, pos, rebuilt, reply = row.split(' ', 12)
        expected = ('Schedule switched' if changed else 'Invalid parameter' if action == 'bad' else
                    '-' if action == 'inspect' else 'Already on')
        require(reply.startswith(expected) and rebuilt == str(changed).lower(), row)
        require((schedule, phase, home) == (mode, activity, str(uid != 9702).lower()), row)
        require(int(age) >= 100 if restart else (30 <= int(age) < 40 if moving else int(age) == 0), row)
        z = (uid - 9700) * 4
        point = str({'work': 8, 'idle': 13, 'rest': 2}[activity]) + f',80,{z}'
        zone = (point, '12' if activity == 'work' else '6', point) if uid != 9702 else ('0,0,0', '8', f'8,80,{z}')
        target = point if uid != 9702 else '-'
        if (center, radius, search) != zone or active != activity:
            errors.append(f'{uid} {action}: expected {activity} {zone}, got {row}')
        if not (moving or restart or action == 'inspect') and (walk, look) != (target, target):
            errors.append(f'{uid} {action}: expected walk/look {target}, got {walk}/{look}')
        if moving and int(pos.split(',')[0]) > 5:
            errors.append('Did not walk toward the sleeping area before the periodic correction: ' + row)

    for stage in ('shift', 'restart'):
        with server(work, cp, stage, port) as game:
            game.command('tick freeze', 'The game is frozen')
            if stage == 'shift':
                game.command('forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game)
            if stage == 'shift':
                game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
                game.command('time set noon', 'Set minecraft:overworld')
                game.command('time pause', 'Paused clock')
                for uid in (9701, 9702, 9703):
                    z = (uid - 9700) * 4
                    data = (f'UUID:[I;0,0,0,{uid}],Tags:["shift_test","shift_{uid}"],Owner:{OWNER},'
                            f'NoAI:{int(uid != 9703)}b,PersistenceRequired:1b,MaidSchedulePos:{{Work:[I;8,80,{z}],'
                            f'Idle:[I;13,80,{z}],Sleep:[I;2,80,{z}],Configured:1b,Dimension:"minecraft:overworld"}}')
                    if uid != 9702:
                        data += ',"fabric:attachments":{"touhou_little_maid:config":{boolean_value:511L,pickup_type:"all",sound_freq:1f}}'
                    if uid == 9703:
                        # A frozen summon has not yet had a physics tick to detect the stone floor.
                        data += ',OnGround:1b'
                    game.command(f'summon touhou_little_maid:maid 8.5 80 {z}.5 ' + '{' + data + '}', 'Summoned new')
                    if uid == 9703:
                        require(entity_data_for(game, '@e[tag=shift_9703,limit=1]', 'OnGround') == '1b', 'Not grounded')
                    check(uid, 'inspect', 'ALL', 'work')
                for time, day, night in [(6000, 'work', 'rest'), (9000, 'work', 'idle'),
                                         (14000, 'idle', 'work'), (18000, 'rest', 'work')]:
                    game.command(f'time set {time}', 'Set minecraft:overworld')
                    check(9701, 'DAY', 'DAY', day, True)
                    check(9701, 'night', 'NIGHT', night, True)
                    check(9701, 'NIGHT', 'NIGHT', night)
                    check(9701, 'bad', 'NIGHT', night)
                    check(9701, 'ALL', 'ALL', 'work', True)
                game.command('time set noon', 'Set minecraft:overworld')
                for uid in (9701, 9702, 9703):
                    check(uid, 'NIGHT', 'NIGHT', 'rest', True)
                tick(game, 30)
                check(9703, 'inspect', 'NIGHT', 'rest', moving=True)
            else:
                for uid in (9701, 9702, 9703):
                    check(uid, 'inspect', 'NIGHT', 'rest', restart=True)
                    who = f'@e[type=touhou_little_maid:maid,tag=shift_{uid},limit=1]'
                    require(entity_data_for(game, who, 'Owner') == OWNER, 'Unexpected owner')
    labels = [line.split('TLM_SUMMARY ')[1].split() for line in (work / 'shift.log').read_text().splitlines()
              if 'TLM_SUMMARY ' in line]
    require(len(labels) == 23, 'Missing tool summaries')
    for uid, action, label in labels:
        expected = 'switch_schedule' if action == 'bad' else 'ai.touhou_little_maid.chat.tool_call.switch_schedule.' + action.lower()
        if label != expected:
            errors.append(f'{uid} {action} summary: {label}, expected {expected}')
    require(not errors, '\n'.join(errors))
    print('PASS: registered schedule tool, 4 times, home/follow, walk before tick 40, no-op, invalid, restart')


if __name__ == '__main__':
    run()
