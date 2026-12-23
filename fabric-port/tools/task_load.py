"""Check first-load task and schedule behavior without invoking any task or schedule setter."""

import argparse
import shutil

from menu_smoke import OWNER
from smoke import build_probe, entity_data_for, prepare_server, require, server, verify
from storage_transfer import count
from task_smoke import count as item_count
from wireless_smoke import advance

TASK = '"fabric:attachments"."touhou_little_maid:task"'
MAIDS = '@e[type=touhou_little_maid:maid]'
CASES = [(shift + suffix, 'milk', shift) for shift in ('day', 'night', 'all') for suffix in ('_raw', '_saved')]
CASES += [('default', 'idle', 'all'), ('unknown', 'missing_task', 'all')]


def target(tag):
    return f'@e[type=touhou_little_maid:maid,tag={tag},limit=1]'


def pen(game, x, z):
    # Two adjacent walkable cells. No wander, pickup or extra cow can explain a missed bucket.
    game.command(f'fill {x-1} 79 {z-1} {x+2} 82 {z+1} glass hollow', 'Successfully filled')
    game.command(f'summon cow {x+1}.5 80 {z}.5 {{Tags:["pen"],NoAI:1b,PersistenceRequired:1b}}', 'Summoned new')


def spawn(game, i, tag, task, shift, *, memory=False, bucket=True):
    x, z = 2 + i % 3 * 5, 2 + i // 3 * 5
    pen(game, x, z)
    center = f'[I;{x},80,{z}]'
    data = ['Tags:["' + tag + '"]', 'Owner:' + OWNER, 'FavorabilityManagerCounter:{WorkMeal:4800}',
            'MaidSchedulePos:{Work:' + center + ',Idle:' + center + ',Sleep:' + center + ',Configured:1b}']
    if memory and tag == 'all_saved':
        data.append('Brain:{memories:{"minecraft:golem_detected_recently":{value:1b,ttl:12000L}}}')
    elif tag.endswith('_saved'):
        data.append('Brain:{memories:{}}')
    if tag != 'default':
        data.append('"fabric:attachments":{"touhou_little_maid:config":{boolean_value:510L,pickup_type:"all",sound_freq:1f},'
                    '"touhou_little_maid:task":{task_id:"touhou_little_maid:' + task + '",schedule:"' + shift +
                    '",restrict_center:' + center + ',restrict_radius:6}}')
    game.command(f'summon touhou_little_maid:maid {x}.5 80 {z}.5 ' + '{' + ','.join(data) + '}', 'Summoned new')
    if bucket:
        game.command('item replace entity ' + target(tag) + ' weapon.mainhand with bucket', 'Replaced a slot')
    return entity_data_for(game, target(tag), 'UUID')


def inspect(game, ids, phase):
    require(count(game, MAIDS) == count(game, '@e[type=cow,tag=pen]') == len(ids), 'Population changed')
    require(not count(game, '@e[type=item]'), 'Unexpected loose items')
    filled = []
    for tag, task, shift in CASES:
        maid = target(tag)
        require(entity_data_for(game, maid, 'UUID') == ids[tag] and entity_data_for(game, maid, 'Owner') == OWNER,
                'Identity changed: ' + tag)
        state = entity_data_for(game, maid, TASK)
        require('task_id: "touhou_little_maid:' + task + '"' in state and f'schedule: "{shift}"' in state, state)
        full = game.command(f'data get entity {maid}', 'has the following entity data: (.*)')[1]
        empty, milk = (item_count(full, item) for item in ('bucket', 'milk_bucket'))
        require(empty + milk == 1, f'{tag}: {empty} empty, {milk} full')
        if milk:
            filled.append(tag)
    print('Milk buckets at', phase, filled)
    return filled


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--memory', action='store_true', help='add a test-only memory via little_maid_extension')
    memory = parser.parse_args().memory
    jar = verify()
    work, port, cp = prepare_server(jar, 'task-load-')
    if memory:
        directory = work / 'server'
        api, = (directory / 'mods').glob('fabric-api-*.jar')
        build_probe(directory, cp, api, jar, 'MemoryProbe', server_side=True, entrypoint='little_maid_extension')
        shutil.copyfile(directory / 'probe.jar', directory / 'mods/memory-probe.jar')

    def lifetime(game):
        slot = 'Brain.memories."minecraft:golem_detected_recently".'
        require(entity_data_for(game, target('all_saved'), slot + 'value') == '1b', 'Missing sentinel value')
        return int(entity_data_for(game, target('all_saved'), slot + 'ttl').removesuffix('L'))

    with server(work, cp, 'first', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        game.command('tick freeze', 'The game is frozen')
        advance(game)
        game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')
        ids = {case[0]: spawn(game, i, *case, memory=memory) for i, case in enumerate(CASES)}
        require(len(set(ids.values())) == len(CASES), 'Missing maid')
        print('Identities:', ids)
        advance(game, 400)
        noon = inspect(game, ids, 'noon')
        game.command('time set night', 'Set minecraft:overworld to time marker minecraft:night')
        advance(game, 400)
        night = inspect(game, ids, 'night')
        if memory:
            before = lifetime(game)
    with server(work, cp, 'restored', port) as game:
        game.command('tick freeze', 'The game is frozen')
        advance(game, 400)
        resumed = inspect(game, ids, 'reloaded night')
        game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')
        advance(game, 400)
        final = inspect(game, ids, 'reloaded noon')
        if memory:
            after = lifetime(game)
            require(0 < after < before < 12000, f'Memory TTL reset: {before}, {after}')
            print('PASS: sentinel TTL', 12000, before, after)
    if memory:
        for stage in ('first', 'restored'):
            builds = (work / (stage + '.log')).read_text().count('TLM_TEST assembling core behaviors')
            require(builds == 2 * len(CASES), f'{stage}: {builds} brain builds')
            print(f'PASS: {stage}, one constructor and one load per maid ({builds} builds)')
    expected = [tag for tag, task, shift in CASES if task == 'milk']
    require(final == expected, 'Wrong result after two shifts and reload')
    require(noon == [tag for tag in expected if not tag.startswith('night')] and night == resumed == expected,
            f'First-load mismatch: noon={noon}, night={night}, restored={resumed}')
    print('PASS: first load, day/night/all shifts, default and absent task, one bucket each across restart')


if __name__ == '__main__':
    run()
