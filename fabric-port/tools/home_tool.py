"""Offline dedicated server: compare the registered follow tool to the menu's home constraints."""

import shutil

from menu_smoke import OWNER
from schedule_warning_smoke import record
from smoke import build_probe, entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from switcher_smoke import matches


CASES = ('fresh', 'edge', 'far', 'dimension', 'mixed', 'diagonal', 'near')
REJECT = {'far', 'dimension', 'diagonal'}


def schedule(case):
    if case == 'fresh':
        return record('clear')
    if case == 'diagonal':  # horizontal 32 plus vertical 1
        return record('edge').replace(',80,8', ',81,8')
    if case == 'near':
        return record('edge').replace('40,80,8', '10,80,8')
    return record(case)


def check(game, uid, case, action, enabled, expected_reply):
    row = game.command(f'tlm_test_follow {uid} {action}', f'TLM_FOLLOW {uid} {action} (.*)')[1]
    tick, flag, center, radius, search, reply = row.split(' ', 5)
    who = f'@e[type=touhou_little_maid:maid,tag=home_{uid},limit=1]'
    require(entity_data_for(game, who, 'Owner') == OWNER, 'Owner changed')
    if case != 'fresh' or action != 'inspect' or enabled:
        require(matches(game, f'data entity {who} MaidSchedulePos' + schedule(case)), f'Modified record: {case}')
    x = {'edge': 40, 'mixed': 42, 'near': 10}.get(case, 8)
    expected = ('true', f'{x},80,8', '12', f'{x},80,8') if enabled else ('false', '0,0,0', '8', '8,80,8')
    problem = (flag, center, radius, search) != expected or expected_reply not in reply
    return int(tick), [f'{case} {action}: {row}; expected {expected}, {expected_reply}'] if problem else []


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'HomeToolProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/home-probe.jar')
    errors = []
    for stage in ('tool', 'restart'):
        with server(work, cp, stage, port) as game:
            game.command('tick freeze', 'The game is frozen')
            if stage == 'tool':
                game.command('forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game)
            if stage == 'tool':
                game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
                game.command('time set noon', 'Set minecraft:overworld')
                game.command('time pause', 'Paused clock')
            for uid, case in enumerate(CASES, 9601):
                if stage == 'tool':
                    data = '' if case == 'fresh' else ',MaidSchedulePos:' + schedule(case)
                    game.command('summon touhou_little_maid:maid 8.5 80 8.5 {NoAI:1b,PersistenceRequired:1b,'
                                 f'UUID:[I;0,0,0,{uid}],Tags:["home_test","home_{uid}"],Owner:{OWNER}' + data + '}', 'Summoned new')
                    accept = case not in REJECT
                    reply = 'Follow mode disabled' if accept else ('dimension' if case == 'dimension' else '32')
                    actions = [('inspect', False, '-'), ('stop', accept, reply)]
                    if accept:
                        actions += [('stop', True, 'Already'), ('follow', False, 'Follow mode enabled'),
                                    ('follow', False, 'Already')]
                        if case in ('near', 'fresh'):
                            actions.append(('stop', True, reply))
                else:
                    actions = [('inspect', case in ('near', 'fresh'), '-')]
                ticks = set()
                for args in actions:
                    tick, issues = check(game, uid, case, *args)
                    ticks.add(tick)
                    errors.extend(issues)
                require(len(ticks) == 1, 'Fixture advanced during tool calls')
    require(not errors, '\n'.join(errors))
    print('PASS: registered follow tool, immediate search center, repeated calls, dimension and distance guards, restart')


if __name__ == '__main__':
    run()
