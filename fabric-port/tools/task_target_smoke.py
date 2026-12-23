"""Dedicated switch_work_task checks: authority, combat memory and actual hits, not model output."""
import argparse
import json
import shutil
import uuid
from contextlib import ExitStack

from menu_smoke import OWNER
from path_multi_smoke import GUEST
from smoke import (TestClients, build_probe, client_session, entity_data_for, prepare_entity_chunk,
                   prepare_server, require, server, verify)
from utility_smoke import step


def uid(number):
    return str(uuid.UUID(int=number))


def mob(game, kind, key, x, z, extra='', active=False):
    game.command(f'summon {kind} {x} 80 {z} {{UUID:[I;0,0,0,{key}],PersistenceRequired:1b,NoAI:{int(not active)}b'
                 + (',' + extra if extra else '') + '}', 'Summoned new')


def maid(game, key, x, z):
    groups = {'minecraft:pig': 'friendly', 'minecraft:sheep': 'hostile', 'minecraft:wolf': 'hostile',
              'touhou_little_maid:maid': 'hostile', 'minecraft:player': 'hostile'}
    mob(game, 'touhou_little_maid:maid', key, x, z,
        f'Tags:["target_test"],Owner:{OWNER},equipment:{{mainhand:{{id:"minecraft:iron_sword",count:1}}}},'
        + '"fabric:attachments":' + json.dumps({'touhou_little_maid:attack_list': {'attack_groups': groups},
          'touhou_little_maid:task': {'task_id': 'touhou_little_maid:idle', 'schedule': 'all',
                                      'restrict_center': [8, 80, 8], 'restrict_radius': 12}}), True)


def call(game, key, task, subject):
    text = game.command(f'tlm_test_target {key} {task} {subject}', r'TLM_TARGET (\{.*\})|An unexpected error occurred')[1]
    require(text, f'Probe failed {key} {task} {subject}')
    return json.loads(text)


def setup(game):
    game.command('forceload add 0 0', 'to be force loaded')
    prepare_entity_chunk(game)
    game.command('difficulty normal', 'difficulty has been set to Normal')
    game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')
    game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')


def exercise(game, players):
    game.command('tick freeze', 'The game is frozen')
    # The two neutral cows are isolated, have the same age and enough health for the entire run.
    for i, x in enumerate((1, 9)):
        game.command(f'fill {x} 79 1 {x+5} 83 5 glass hollow', 'Successfully filled')
        maid(game, 9301+i, x+1.5, 3.5)
        mob(game, 'cow', 9401+i, x+3, 3.5, f'Tags:["cow{i}"]')
        cow = f'@e[tag=cow{i},limit=1]'
        game.command(f'attribute {cow} minecraft:max_health base set 500', 'The base value for attribute')
        game.command(f'data merge entity {cow} {{Health:500f}}', 'Modified entity data')
    game.command('fill 1 79 9 6 83 14 glass hollow', 'Successfully filled')
    maid(game, 9303, 2.5, 11.5)
    mob(game, 'pig', 9403, 4, 11.5)
    game.command('attribute ' + uid(9403) + ' minecraft:max_health base set 200', 'The base value for attribute')
    game.command('data merge entity ' + uid(9403) + ' {Health:200f}', 'Modified entity data')
    mob(game, 'sheep', 9404, 7, 6)
    mob(game, 'wolf', 9405, 7, 8, 'Owner:' + GUEST)
    mob(game, 'armor_stand', 9406, 7, 10)
    mob(game, 'cow', 9407, 7, 12, 'CustomName:"MaidNoAttack-test"')
    mob(game, 'item_display', 9408, 7, 13)
    mob(game, 'touhou_little_maid:maid', 9409, 7, 14, 'Owner:' + GUEST)
    mob(game, 'chicken', 9410, 7, 15, 'Tags:["dying"]')
    if players:
        for name, x in [('TlmTest', 10), ('TlmGuest', 12)]:
            game.command(f'tp {name} {x} 80 12', 'Teleported')
        maid(game, 9304, 11, 12)
    step(game, 40)
    game.command('kill @e[tag=dying]', 'Killed')
    results = []
    def request(key, task, name):
        results.append(call(game, key, task, name))
    for name in ['none', 'missing', 9408, 9410, 9403, 9404, 9405, 9406, 9407, 9409, 9302, 9301]:
        request(9301, 'attack', name)
    for key in [9301, 9302]:
        request(key, 'attack', key+100)
    request(9303, 'feed_animal', 9403)
    if players:
        for task in ['attack', 'feed_animal']:
            for name in ['TlmTest', 'TlmGuest']:
                request(9304, task, name)
    step(game, 80)
    for key in [9301, 9302, 9303]:
        request(key, 'inspect', key+100)
    request(9301, 'attack', 9404)  # ignored even though explicitly hostile in this maid's list
    request(9302, 'attack', 'missing')
    step(game, 40)
    for key in [9301, 9302, 9303]:
        request(key, 'inspect', key+100)
    step(game, 40)
    for key in [9301, 9302, 9303]:
        request(key, 'inspect', key+100)
    if players:
        for name in ['TlmTest', 'TlmGuest']:
            request(9304, 'inspect', name)
    return results


def validate(rows, players):
    errors = []
    def check(ok, msg):
        if not ok:
            errors.append(msg)
    for row in rows:
        a, b, name, task = (row[k] for k in ('before', 'after', 'name', 'task'))
        require(a['maid'] == b['maid'] and a['owner'] == b['owner'] and a['tick'] == b['tick'], row)
        if name.isdecimal():
            require(a['subject'] == uid(int(name)), row)
        if task == 'inspect':
            require(a == b, row)
            continue
        require(b['task'] == task, row)
        reply = row['reply']
        if name in ('9401', '9402'):
            check('successfully set to' in reply and b['lock'] == b['hurt'] == b['subject'] and b['stamp'] == b['tick'],
                  'explicit neutral ' + name)
            continue
        if name == '9410':
            require(not b['alive'], row)
        expected = 'no target entity' if name == 'none' else ('no living entity' if name in ('missing', '9408', '9410')
                                                             else 'excluded by attack rules')
        check(expected in reply, f'{task}/{name}: {reply}')
        for prop in ('lock', 'hurt', 'stamp'):
            check(a[prop] == b[prop], f'{task}/{name}: {prop} {a[prop]} -> {b[prop]}')
    for i in (1, 2, 3):
        snapshots = [r['after'] for r in rows if r['task'] == 'inspect' and r['name'] == str(9400+i)]
        hit, end, later = snapshots
        if i == 3:
            check(all(s['hp'] == 200 and not s['wear'] and s['lock'] == '-' for s in snapshots), 'unauthorized culling')
            continue
        check(hit['hp'] < 500 and hit['wear'] > 0 and hit['lock'] == hit['hurt'] == hit['subject'], f'no hit {i}')
        check(end['lock'] == end['hurt'] == later['lock'] == later['hurt'] == '-' and
              end['hp'] == later['hp'] and end['wear'] == later['wear'], f'continued past neutral timeout {i}')
    if players:
        check(len(rows) == 32, 'missing player cases')
        for row in rows[-2:]:
            s = row['after']
            check(s['hp'] == 20 and not s['wear'] and s['hurt'] == s['lock'] == '-', 'player harm ' + row['name'])
    require(not errors, 'Target errors: ' + '; '.join(errors))


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--players', action='store_true')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    (directory / 'config').mkdir()
    with (directory / 'config/touhoulittlemaid-liequan-common.toml').open('x') as out:
        out.write('[maid]\nMaidAttackIgnore = ["minecraft:sheep"]\n')
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'TaskTargetProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/target-probe.jar')
    with TestClients() as clients, server(work, cp, 'targets', port, clients=clients) as game:
        setup(game)
        with ExitStack() as stack:
            if args.players:
                for action in ['ADMIN', 'ADMIN_GUEST']:
                    stack.enter_context(client_session(work, artifact, port, game, action))
                for name, who in [('TlmTest', OWNER), ('TlmGuest', GUEST)]:
                    require(entity_data_for(game, name, 'UUID') == who, 'Identity mismatch')
            rows = exercise(game, args.players)
    validate(rows, args.players)
    print('PASS: explicit targeting, denials, neutral timeout and actual damage; players:', args.players)


if __name__ == '__main__':
    run()
