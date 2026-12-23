"""No probe: keep four home workers in daylight and check what each actually used."""
from compat_smoke import resident
from smoke import entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import match, place, tick

CASES = [('served', 6, 5), ('empty', 22, 5), ('control', 6, 21), ('farmer', 22, 21)]


def agent(tag):
    return f'@e[tag={tag},limit=1]'


def setup(game):
    game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')
    game.command('gamerule minecraft:random_tick_speed 0', 'Gamerule random_tick_speed is now set to: 0')
    game.command('fill 0 79 0 31 79 31 stone', 'Successfully filled')
    for tag, x, z in CASES:
        if tag == 'farmer':
            place(game, f'{x} 79 {z+4}', 'farmland[moisture=7]')
            place(game, f'{x} 80 {z+4}', 'wheat[age=7]')
        else:
            place(game, f'{x} 79 {z+4}', 'touhou_little_maid:snack_cabinet')
            if tag == 'served':
                place(game, f'{x} 80 {z+4}', 'cake')
        resident(game, tag, 'farm' if tag == 'farmer' else 'torch', x, z)
        if tag != 'farmer':
            game.command(f'data modify entity {agent(tag)} MaidInventory.stacks[0] set value '
                         + '{id:"minecraft:torch",count:4}', 'Modified entity data')
        if tag == 'empty':
            game.command(f'data modify entity {agent(tag)} MaidInventory.stacks[1] set value '
                         + '{id:"minecraft:cake",count:1}', 'Modified entity data')
        game.command(f'data merge entity {agent(tag)} {{NoAI:0b}}', 'Modified entity data')


def run():
    work, port, cp = prepare_server(verify(), 'tasks-')
    errors, identities = [], {}
    for stage in ('jobs', 'restart'):
        with server(work, cp, stage, port) as game:
            game.command('tick freeze', 'The game is frozen')
            if stage == 'jobs':
                game.command('forceload add 0 0 31 31', 'to be force loaded')
            for tag, x, z in CASES:
                prepare_entity_chunk(game, f'{x} 80 {z}')
            if stage == 'jobs':
                setup(game)
                done = set()
                for elapsed in range(250, 5501, 250):
                    tick(game, 250)
                    for tag, x, z in CASES:
                        if tag == 'control' or tag in done:
                            continue
                        state = {'empty': 'cake[bites=0]', 'served': 'cake[bites=1]', 'farmer': 'wheat[age=0]'}[tag]
                        if match(game, f'block {x} 80 {z+4} {state}') or (tag != 'farmer' and not match(
                                game, f'data entity {agent(tag)} MaidInventory.stacks[{{id:"minecraft:torch",count:4}}]')):
                            print('OBSERVED:', tag, elapsed, entity_data_for(game, agent(tag), 'Pos'))
                            game.command(f'tlm maid {agent(tag)} no_ai true', 'no AI to true')
                            done.add(tag)
                    if len(done) == 3 and elapsed >= 2000:
                        break
                for tag, _, _ in CASES:
                    if tag not in done:
                        game.command(f'tlm maid {agent(tag)} no_ai true', 'no AI to true')
            for tag, x, z in CASES:
                maid = agent(tag)
                uid = entity_data_for(game, maid, 'UUID')
                require(identities.setdefault(tag, uid) == uid, 'Changed worker')
                state = {'empty': 'cake[bites=0]', 'served': 'cake[bites=1]', 'control': 'air', 'farmer': 'wheat[age=0]'}[tag]
                floor_ok = match(game, f'block {x} 80 {z+4} {state}')
                above_ok = match(game, f'block {x} 81 {z+4} air')
                bag = entity_data_for(game, maid, 'MaidInventory.stacks')
                if tag == 'farmer':
                    stock_ok = '"minecraft:wheat"' in bag
                else:
                    stock_ok = match(game, f'data entity {maid} MaidInventory.stacks[{{id:"minecraft:torch",count:4}}]') and 'minecraft:cake' not in bag
                credit = match(game, f'data entity {maid} FavorabilityManagerCounter.StealEdibleBlock')
                print('WORK:', stage, tag, uid, 'base', floor_ok, 'above', above_ok, 'bag', stock_ok, 'credit', credit)
                if not (floor_ok and above_ok and stock_ok and credit == (tag == 'served')):
                    errors.append((stage, tag))
            if match(game, 'entity @e[type=minecraft:item]'):
                errors.append((stage, 'drop'))
    print('Differences:', errors)
    require(not errors, 'Shared work/food target failure')
    print('PASS: daylight, occupied and empty cabinets, no-food control, wheat, inventories and restart')


if __name__ == '__main__':
    run()
