"""Pair natural AI states with the owner's synchronized Bedrock poses across a cold server restart."""
import json
import re
import shutil

from model_smoke import request
from smoke import TestClients, build_probe, client_session, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import tick
from task_target_smoke import OWNER, mob, setup, uid

DOLL = 'touhou_little_maid:hakurei_reimu'
LANES = [('ranged_attack', 'minecraft:bow'), ('trident_attack', 'minecraft:trident'),
         ('danmaku_attack', 'touhou_little_maid:hakurei_gohei'), ('crossbow_attack', 'minecraft:crossbow'),
         ('ranged_attack', 'minecraft:bow'), ('idle', 'minecraft:iron_sword')]
STAGES = ('initial', 'fight', 'clear', 'again', 'change', 'save', 'restart')


def spawn(game):
    for x in range(0, 16, 3):
        game.command(f'fill {x} 80 0 {x} 86 15 stone', 'Successfully filled')
    for i, (task, weapon) in enumerate(LANES, 1):
        x = 3 * i - 1.5 if i < 6 else 14.5
        data = {'touhou_little_maid:profile': {'model_id': DOLL, 'sound_pack_id': 'touhou_little_maid'},
                'touhou_little_maid:task': {'task_id': 'touhou_little_maid:' + task, 'schedule': 'all',
                                           'restrict_center': [8, 80, 8], 'restrict_radius': 16},
                'touhou_little_maid:backpack': {'type': 'touhou_little_maid:small_backpack'}}
        if i == 6:
            # Simulate legacy animation flags, including an unrelated high bit.
            data['touhou_little_maid:animation'] = {'boolean_value': 31}
        extra = (f'Owner:{OWNER},Tags:["aim_test"],equipment:{{mainhand:{{id:"{weapon}",count:1}}}},'
                 '"fabric:attachments":' + json.dumps(data))
        if i in (1, 4, 5):
            extra += ',MaidInventory:{stacks:[{id:"minecraft:arrow",count:32}' + ',{}' * 35 + ']}'
        mob(game, 'touhou_little_maid:maid', 10200+i, x, 4.5 if i != 6 else 1.5, extra, i < 6)
        if i <= 4:
            mob(game, 'pig', 10300+i, x, 4.5)
            game.command(f'ride {uid(10200+i)} mount {uid(10300+i)}', 'started riding|now riding')
        elif i == 5:
            game.command(f'attribute {uid(10205)} minecraft:movement_speed base set 0', 'The base value for attribute')
    tick(game, 60)


def targets(game, wave):
    for i in range(1, 6):
        key = 10400 + wave * 10 + i
        mob(game, 'husk', key, 3*i-1.5, 11.5, 'Tags:["aim_enemy"]')
        game.command(f'attribute {uid(key)} minecraft:max_health base set 500', 'The base value for attribute')
        game.command(f'data merge entity {uid(key)} {{Health:500f}}', 'Modified entity data')


def observations(work):
    def rows(text, name):
        result = {}
        for line in re.findall('TLM_AIM' + name + ' (.*)', text):
            label, number, *record = line.split()
            key = label, int(number)
            require(key not in result, 'Repeated sample: ' + line)
            result[key] = record
        return result

    state = rows(''.join((work / f'{key}.log').read_text() for key in ('aim', 'restart')), '')
    view = rows((work / 'tlmtest.log').read_text(), '_VIEW')
    require(state.keys() == view.keys() == {(k, i) for k in STAGES for i in range(1, 7)}, 'Incomplete pose samples')
    return state, view


def inspect(work):
    state, view = observations(work)
    failures = []
    for label in STAGES:
        for i in range(1, 7):
            s, v = state[label, i], view[label, i]
            lx, ly, rx, ry = map(float, v[-4:])
            active = (label in ('fight', 'again') and i < 6 or label in ('change', 'save') and i in (1, 4, 5))
            riding = i <= 4 and not (i == 1 and label == 'change')
            task = 'idle' if i == 2 and label in ('change', 'save', 'restart') else LANES[i-1][0]
            target = (10400 if label == 'fight' else 10410) + i if active else 0
            # The trident's special action overrides only the pitching arm while drawing.
            trident = i == 2 and v[4] == 'true'
            pitch = -91.58 <= rx <= -90 if trident else rx == -1.396
            raised = (lx, ly, ry) == (-1.396, 0.785, -0.174) and pitch
            print('AIM', label, i, *s, *v[-4:])
            if s[:5] != v[:5] or v[5] != DOLL or int(v[6]) < 1:
                failures.append(('sync/pose', label, i))
            if s[:3] != [task, str(riding).lower(), str(active).lower()] or int(s[5]) != target:
                failures.append(('AI', label, i))
            if active and (not raised or int(s[6]) <= 0 or (i == 4 and s[3] != s[4])):
                failures.append(('combat', label, i))
            if not active and (s[3:5] != ['false', 'false'] or max(map(abs, [lx, ly, rx, ry])) > 0.01):
                failures.append(('stale', label, i))
            if int(s[7]) != (25 if i == 6 else 4 * active + 2 * (i == 4 and s[3] == 'true')):
                failures.append(('flags', label, i))
    for i in (1, 4, 5):
        if not int(state['again', i][6]) < int(state['save', i][6]) == int(state['restart', i][6]):
            failures.append(('weapon wear', i))
    require(not failures, f'Pose failures: {failures}')
    print('PASS: live attack, target loss, remount transition, weapon switch, idle, restart and legacy pose')


def run():
    jar = verify()
    work, port, cp = prepare_server(jar, 'tasks-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, jar, 'AimProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/aim-probe.jar')
    with TestClients() as clients:
        for restart in (False, True):
            with server(work, cp, 'restart' if restart else 'aim', port, clients=clients) as game:
                if restart:
                    prepare_entity_chunk(game)  # Peaceful: remove surviving enemies before reacquisition.
                else:
                    setup(game)
                with client_session(work, jar, port, game, 'MODEL_OWNER') as player:
                    if not restart:
                        game.command('gamemode spectator TlmTest', 'game mode to Spectator')
                    game.command('tp TlmTest 8.5 85 8.5 180 30', 'Teleported')
                    game.command('tick freeze', 'The game is frozen')

                    def sample(label):
                        game.command('tlm_aim_' + label, 'TLM_AIM_DONE ' + label)
                        request(player, 'AIM ' + label)

                    if restart:
                        tick(game, 60)
                        sample('restart')
                        continue
                    spawn(game)
                    sample('initial')
                    targets(game, 0)
                    tick(game, 90)
                    sample('fight')
                    game.command('kill @e[tag=aim_enemy]', 'Killed')
                    tick(game, 60)
                    sample('clear')
                    targets(game, 1)
                    tick(game, 70)
                    sample('again')
                    game.command(f'ride {uid(10201)} dismount', 'stopped riding|dismounted')
                    game.command('tlm_aim_idle', 'TLM_AIM_IDLE')
                    game.command(f'item replace entity {uid(10203)} weapon.mainhand with minecraft:stick', 'Replaced')
                    tick(game, 48)
                    sample('change')
                    game.command(f'ride {uid(10201)} mount {uid(10301)}', 'started riding|now riding')
                    tick(game, 65)
                    sample('save')
        require(clients.sessions == 2 and len(clients.players) == 1, 'Did not reuse the owner client')
    inspect(work)


if __name__ == '__main__':
    run()
