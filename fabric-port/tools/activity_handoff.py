"""Walk to wheat, change shift on foot or riding, eat at home, sleep, wake and harvest."""
import argparse
import shutil

from menu_smoke import OWNER
from picnic_meal import FOOD, PAD
from smoke import build_probe, entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import match, place, tick

BED = 'touhou_little_maid:pink_maid_bed'
FARMS = (8, 32, 56)


def selector(i):
    return f'@e[type=touhou_little_maid:maid,tag=worker{i},limit=1]'


def spawn(game, i, x):
    center = f'[I;{x},80,8]'
    for z, part in ((10, 'foot'), (9, 'head')):
        game.command(f'setblock {x+2} 80 {z} {BED}[part={part},facing=north] strict', 'Changed the block')
    data = [f'Tags:["worker{i}"],UUID:[I;0,0,0,{4500+i}]', 'Owner:' + OWNER, 'OnGround:1b',
            'MaidSchedulePos:{Work:' + center + ',Idle:' + center + ',Sleep:' + center + ',Configured:1b}',
            '"fabric:attachments":{"touhou_little_maid:config":{boolean_value:511L,pickup_type:"all",sound_freq:1f},'
            '"touhou_little_maid:task":{task_id:"touhou_little_maid:farm",schedule:"day",restrict_center:' +
            center + ',restrict_radius:12}}']
    game.command(f'summon touhou_little_maid:maid {x}.5 80 4.5 ' + '{' + ','.join(data) + '}', 'Summoned new')


def snapshot(game, phase, expected, probe, errors):
    if not probe:
        return
    game.send('tlm_activity')
    for i, state in enumerate(expected, 1):
        row = game.expect(rf'TLM_PHASE {i} (\w+) target=(\S+) walk=(\S+) bed=(\S+) pos=(\S+)|TLM_PHASE end')
        require(row[1], f'Missing worker {i}')
        active, target, walk, bed, pos = row.groups()
        print('OBSERVE', phase, i, active, target, walk, bed, pos)
        if phase == 'start' or phase == 'snack' and i == 4:
            if (active, target) != state[:2] or state[1] != '-' and walk != state[2]:
                errors.append((phase, i, 'setup'))
        elif state and (active != state or target != '-'):
            errors.append((phase, i, 'activity/target'))
        if phase in ('sleep', 'second') and bed != f'{10+24*(i-1)},80,9':
            errors.append((phase, i, 'bed'))
    game.expect('TLM_PHASE end')


def crop(game, x):
    place(game, f'{x} 79 15', 'farmland[moisture=7]')
    place(game, f'{x} 80 15', 'wheat[age=7]')


def run(probe=False):
    jar = verify()
    work, port, cp = prepare_server(jar, 'shift-')
    if probe:
        directory = work / 'server'
        api, = (directory / 'mods').glob('fabric-api-*.jar')
        build_probe(directory, cp, api, jar, 'ActivityProbe', server_side=True, entrypoint='little_maid_extension')
        shutil.copyfile(directory / 'probe.jar', directory / 'mods/activity-probe.jar')
    errors = []
    with server(work, cp, 'activity', port) as game:
        game.command('tick freeze', 'The game is frozen')
        game.command('forceload add 0 0 95 31', 'to be force loaded')
        for x in (*FARMS, 80):
            prepare_entity_chunk(game, f'{x} 80 8')
        game.command('fill 0 79 0 95 79 31 stone', 'Successfully filled')
        game.command('gamerule minecraft:random_tick_speed 0', 'Gamerule random_tick_speed is now set to: 0')
        game.command('time set 11983', 'Set minecraft:overworld to .* tick')
        for i, x in enumerate(FARMS, 1):
            base = '{CenterPos:[I;' + str(x) + ',80,5]'
            game.command(f'fill {x-2} 80 3 {x+2} 80 7 ' + PAD + '[part=side]' + base + '}', 'Successfully filled 25 block')
            game.command(f'setblock {x} 80 5 ' + PAD + '[part=center]' + base + ',StorageItem:{stacks:[' +
                         '{},' * 8 + FOOD + ']}}', 'Changed the block')
            if i != 1:
                crop(game, x)
            spawn(game, i, x)
        tick(game, 14)
        # The soil stays the work target, but farmers approach from the dry path two blocks short.
        snapshot(game, 'start', [('work', '-', '-'), ('work', '32,79,15', '32,80,13'),
                                 ('work', '56,79,15', '56,80,13')], probe, errors)
        game.command('summon pig 56.5 80 8.5 {Tags:["mount"],NoAI:1b,PersistenceRequired:1b}', 'Summoned new')
        game.command(f'ride {selector(3)} mount @e[tag=mount,limit=1]', 'started riding|now riding|is already riding')
        tick(game, 14)
        snapshot(game, 'mounted', [None, 'idle', 'ride_idle'], probe, errors)
        tick(game, 50)
        if match(game, 'data entity @e[tag=mount,limit=1] Passengers'):
            game.command(f'ride {selector(3)} dismount', 'stopped riding|dismounted')
        tick(game, 480)
        snapshot(game, 'meal', ['ride_idle'] * 3, probe, errors)
        for i, x in enumerate(FARMS, 1):
            ate = match(game, f'data entity {selector(i)} FavorabilityManagerCounter.HomeMeal')
            left = game.command(f'data get block {x} 80 5 StorageItem.stacks[8].count', 'has the following block data: (\\d+)')[1]
            print('MEAL', i, ate, left)
            if not ate or left != '10':
                errors.append(('meal', i, 'apple'))
        # The fourth maid starts at idle. Keep the clock just before rest for the on-foot case.
        game.command('time set 15983', 'Set minecraft:overworld to .* tick')
        place(game, '80 79 10', 'touhou_little_maid:snack_cabinet')
        place(game, '80 80 10', 'cake')
        tick(game, 1)
        spawn(game, 4, 80)
        tick(game, 14)
        if probe:
            # Only the fourth case is directed. Request a real search, not a synthetic TARGET_POS.
            game.command('tlm_activity_snack', 'TLM_SNACK (?:ready|failed)')
        # The worker approaches the front of the cake instead of walking into it.
        snapshot(game, 'snack', [None] * 3 + [('idle', '80,80,10', '80,80,9')], probe, errors)
        tick(game, 480)
        snapshot(game, 'sleep', ['rest'] * 4, probe, errors)
        for i, x in enumerate((*FARMS, 80), 1):
            occupied = match(game, f'block {x+2} 80 9 {BED}[part=head,occupied=true]')
            pos = entity_data_for(game, selector(i), 'Pos')
            print('SLEEP', i, occupied, pos)
            if not occupied or pos != f'[{x+2}.5d, 80.5625d, 9.5d]':
                errors.append(('sleep', i, 'occupied'))
        for x in FARMS[1:]:
            require(match(game, f'block {x} 80 15 wheat[age=7]'), 'Harvested off shift')
        crop(game, FARMS[0])
        game.command('time set 23990', 'Set minecraft:overworld to .* tick')
        tick(game, 900)
        snapshot(game, 'awake', ['work'] * 4, probe, errors)
        for i, x in enumerate((*FARMS, 80), 1):
            free = all(match(game, f'block {x+2} 80 {z} {BED}[part={part},occupied=false]')
                       for z, part in ((9, 'head'), (10, 'foot')))
            print('FREE', i, free)
            if not free:
                errors.append(('awake', i, 'bed'))
            if i < 4:
                wheat = match(game, f'block {x} 80 15 wheat[age=0]') and match(
                    game, f'data entity {selector(i)} MaidInventory.stacks[{{id:"minecraft:wheat",count:1}}]')
                print('RESUME', i, free, wheat)
                if not wheat:
                    errors.append(('awake', i, 'wheat'))
        game.command('time set midnight', 'Set minecraft:overworld to time marker minecraft:midnight')
        tick(game, 600)
        snapshot(game, 'second', ['rest'] * 4, probe, errors)
        check_beds(game, 'SECOND', errors)
    with server(work, cp, 'restart', port) as game:
        game.command('tick freeze', 'The game is frozen')
        prepare_entity_chunk(game, '80 80 8')
        check_beds(game, 'RELOAD', errors)
        game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')
        tick(game, 150)
        for i, x in enumerate((*FARMS, 80), 1):
            maid = selector(i)
            require(entity_data_for(game, maid, 'Owner') == OWNER and
                    entity_data_for(game, maid, 'UUID') == f'[I; 0, 0, 0, {4500+i}]', 'Maid identity changed')
            free = not match(game, f'data entity {maid} sleeping_pos') and all(
                match(game, f'block {x+2} 80 {z} {BED}[part={part},occupied=false]')
                for z, part in ((9, 'head'), (10, 'foot')))
            print('RELEASE', i, free)
            if not free:
                errors.append(('restart', i, 'bed'))
    print('Differences:', errors)
    require(not errors, 'Shift handoff failed')
    print('PASS: three dinners, four sleepers, three harvests, second night, reload and release; observer:', probe)


def check_beds(game, phase, errors):
    for i, x in enumerate((*FARMS, 80), 1):
        maid = selector(i)
        pos = entity_data_for(game, maid, 'Pos')
        sleeping = match(game, f'data entity {maid} sleeping_pos') and entity_data_for(
            game, maid, 'sleeping_pos') == f'[I; {x+2}, 80, 9]'
        print(phase, i, sleeping, pos)
        if not sleeping or pos != f'[{x+2}.5d, 80.5625d, 9.5d]':
            errors.append((phase, i, 'position'))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--observe', action='store_true', help='observe three workers; direct a fourth maid to search for cake')
    run(parser.parse_args().observe)
