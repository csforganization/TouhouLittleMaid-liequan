"""Offline dedicated test for the registered switch_work_task tool and equipment conservation."""
import argparse
import json
import shutil
import uuid

from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify


def item(name, count=1, damage=0):
    stack = {'id': name if ':' in name else 'minecraft:' + name, 'count': count}
    if damage:
        stack['components'] = {'minecraft:damage': damage}
    return stack


SHEARS = item('shears', damage=17)
ROD = item('fishing_rod', damage=6)
BOX = item('shulker_box')
BOX['components'] = {'minecraft:container': [{'slot': 0, 'item': item('emerald', 23)}]}
FULL = [item('stone', 64)] * 11
FIXTURES = {
    9101: (item('apple', 47), [*FULL, SHEARS]),
    9102: (item('diamond', 37), [SHEARS]),
    9103: (BOX, []),
    9104: (item('diamond', 13), []),
    9105: (BOX, [ROD]),
    9106: (item('apple', 51), [item('stick'), {}, ROD, item('fishing_rod')]),
    9107: ({}, [item('glass_bottle', 2), item('torch'), item('bucket')]),
    9108: ({}, [*FULL, item('cobblestone'), ROD]),
    9109: (item('apple', 5), [SHEARS]),
    9110: ({}, [item('touhou_little_maid:extinguisher'), item('iron_sword', damage=3), ROD]),
}

# Slot numbers are zero-based within the bag; None means no stack may move.
CASES = [
    (9101, 'honey', 11, 'ok'), (9101, 'honey', None, 'same'), (9101, 'idle', None, 'ok'),
    (9106, 'fishing', 2, 'ok'), (9106, 'idle', 1, 'ok'), (9106, 'idle', None, 'same'),
    (9107, 'honey', None, 'partial'), (9107, 'milk', None, 'ok'), (9107, 'torch', None, 'ok'),
    (9107, 'fishing', None, 'missing'), (9107, 'retired', None, 'invalid'),
    (9108, 'fishing', None, 'missing'), (9109, 'shears', 0, 'scheduled'),
    (9110, 'extinguishing', 0, 'ok'), (9110, 'attack', 1, 'target'), (9110, 'fishing', 2, 'ok'),
    (9102, 'shears', None, 'missing'), (9103, 'idle', None, 'same'),
    (9104, 'idle', None, 'same'), (9105, 'fishing', None, 'missing'),
]


def spawn(game, key):
    hand, bag = FIXTURES[key]
    n = key - 9101
    schedule = 'night' if key == 9109 else 'all'
    data = ['Tags:["equip_test"]', 'NoAI:1b', 'PersistenceRequired:1b', f'UUID:[I;0,0,0,{key}]',
            f'Owner:[I;0,0,0,{9200 + key % 2}]',
            'equipment:' + json.dumps({'offhand': item('feather', n + 1), **({'mainhand': hand} if hand else {})}),
            'MaidInventory:{stacks:' + json.dumps(bag + [{}] * (36 - len(bag))) + '}',
            '"fabric:attachments":{"touhou_little_maid:backpack":{type:"touhou_little_maid:small_backpack"},'
            '"touhou_little_maid:task":{task_id:"touhou_little_maid:idle",schedule:"' + schedule +
            '",restrict_center:[I;8,80,8],restrict_radius:8}}']
    game.command(f'summon touhou_little_maid:maid {2 + n % 5 * 2}.5 80 {4 + n // 5 * 4}.5 '
                 + '{' + ','.join(data) + '}', 'Summoned new')


def invoke(game, key, task='inspect'):
    raw = game.command(f'tlm_test_equip {key} {task}', r'TLM_EQUIP (\{.*\})|An unexpected error occurred')[1]
    require(raw, f'No result for {key} {task}: {game.log}')
    return json.loads(raw)


def snapshot(game):
    data = {key: invoke(game, key)['after'] for key in FIXTURES}
    require(game.command('execute if entity @e[type=item]', 'Test passed|Test failed')[0] == 'Test failed',
            'Unexpected dropped items')
    return data


def validate(initial, reports, final, allow_diamonds=False):
    states = initial.copy()
    for key, (hand, bag) in FIXTURES.items():
        state = initial[key]
        require(state['owner'] == str(uuid.UUID(int=9200 + key % 2)) and state['maid'] == str(uuid.UUID(int=key)), state)
        require(state['slots'] == 12 and state['task'] == 'idle' and state['stacks'] ==
                [hand, item('feather', key - 9100), *bag] + [{}] * (36 - len(bag)), state)
        rejected = (9103, 9105) if allow_diamonds else (9102, 9103, 9104, 9105)
        require(state['allowed'] == (key not in rejected), state)
        require((state['activity'] == 'work') == (key != 9109), state)
    errors = []
    for (key, task, slot, status), row in zip(CASES, reports, strict=True):
        if allow_diamonds and key in (9102, 9104):
            slot, status = 0, 'ok'
        before, after = row['before'], row['after']
        require(before == states[key] and row['request'] == task, f'Unrelated mutation before {key} {task}')
        stacks = before['stacks'].copy()
        if slot is not None:
            stacks[0], stacks[slot + 2] = stacks[slot + 2], stacks[0]
        expected = dict(before, task=before['task'] if status == 'invalid' else task, stacks=stacks)
        name = 'touhou_little_maid:' + task
        success = 'Switched to task ' + name
        reply = {'ok': success, 'same': 'Already on task ' + name,
                 'missing': success + ', but a required item is missing',
                 'partial': success + ', but some requirements are missing',
                 'invalid': "Unknown task_id '" + name + "'",
                 'scheduled': success + ', but current scheduled is NIGHT, not in work time',
                 'target': 'The task switch succeeded, but no target entity id provided'}[status]
        if after != expected or (reply not in row['reply'] if status == 'invalid' else reply != row['reply']):
            errors.append((key, task))
            print('MISMATCH', key, task, 'expected', reply, 'received', row['reply'], 'changed stacks',
                  [(i, a, b) for i, (a, b) in enumerate(zip(stacks, after['stacks'], strict=True)) if a != b])
        states[key] = after
    require(states == final, 'Unrelated maid changed across tool calls')
    require(not errors, f'Equipment or callback errors: {errors}')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--allow-diamonds', action='store_true', help='control with no backpack blacklist')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    (directory / 'config').mkdir()
    with (directory / 'config/touhoulittlemaid-liequan-common.toml').open('x') as config:
        denied = [] if args.allow_diamonds else ['minecraft:diamond']
        config.write('[maid]\nMaidBackpackBlackList = ' + json.dumps(denied) + '\n')
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'TaskEquipProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/equip-probe.jar')
    for stage in ('equip', 'equip-restart'):
        with server(work, cp, stage, port) as game:
            if stage == 'equip':
                game.command('forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game)
            game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')
            game.command('tick freeze', 'The game is frozen')
            if stage == 'equip':
                game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
                for key in FIXTURES:
                    spawn(game, key)
                initial = snapshot(game)
                reports = [invoke(game, key, task) for key, task, *_ in CASES]
                final = snapshot(game)
            else:
                restored = snapshot(game)
    require(restored == final, 'State changed on restart')
    validate(initial, reports, final, args.allow_diamonds)
    print('PASS: registered tool, two owners, exact stacks, rejected returns, schedule and restart')


if __name__ == '__main__':
    run()
