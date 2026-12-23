"""Unmodified AI: walk to an empty snack cabinet, place from inventory and eat one serving."""
import argparse

from compat_smoke import COMMON, resident
from picnic_meal import FAVOR
from smoke import entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import match, place, tick


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--compat', action='store_true', help='use the same four optional mods as compat_smoke')
    args = parser.parse_args()
    cases = [('cake_diner', 3, 'minecraft:cake')]
    if args.compat:
        cases.append(('pie_diner', 11, 'farmersdelight:apple_pie'))
    work, port, cp = prepare_server(verify(), 'compat-' if args.compat else 'tasks-', COMMON if args.compat else ())
    uids = {}
    for stage in ('walk', 'restart'):
        with server(work, cp, stage, port) as game:
            game.command('tick freeze', 'The game is frozen')
            if stage == 'walk':
                game.command('forceload add 0 0 15 15', 'to be force loaded')
            prepare_entity_chunk(game)
            if stage == 'walk':
                game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')
                game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
                for tag, x, item in cases:
                    # Cake on ordinary stone is closer than the cabinet and must be ignored.
                    place(game, f'{x - 1} 80 5', 'minecraft:cake')
                    place(game, f'{x} 80 8', 'touhou_little_maid:snack_cabinet')
                    resident(game, tag, 'idle', x, 5)
                    maid = f'@e[tag={tag},limit=1]'
                    game.command(f'data modify entity {maid} MaidInventory.stacks[0] set value '
                                 + '{id:"' + item + '",count:1}', 'Modified entity data')
                    require(item in entity_data_for(game, maid, 'MaidInventory.stacks[0]'), 'Missing input')
                    uids[tag] = entity_data_for(game, maid, 'UUID')
                    game.command(f'data merge entity {maid} {{NoAI:0b}}', 'Modified entity data')
                # Only eligible searches advance the AI delay. Observe each transition independently.
                placed, eaten = {}, set()
                for elapsed in range(250, 12001, 250):
                    tick(game, 250)
                    for tag, x, item in cases:
                        if tag in eaten:
                            continue
                        maid = f'@e[tag={tag},limit=1]'
                        if tag not in placed:
                            if match(game, f'block {x} 81 8 {item}[bites=0]'):
                                placed[tag] = elapsed
                                print('PLACED:', tag, elapsed, entity_data_for(game, maid, 'Pos'))
                                require(item not in entity_data_for(game, maid, 'MaidInventory.stacks'), 'Not debited')
                        elif match(game, f'block {x} 81 8 {item}[bites=1]'):
                            print('FIRST BITE:', tag, elapsed, entity_data_for(game, maid, 'Pos'))
                            game.command(f'tlm maid {maid} no_ai true', 'no AI to true')
                            eaten.add(tag)
                    if len(eaten) == len(cases):
                        break
                require(len(eaten) == len(cases), f'Placed: {placed}, first serving: {eaten}')
            for tag, x, item in cases:
                maid = f'@e[tag={tag},limit=1]'
                require(entity_data_for(game, maid, 'UUID') == uids[tag], 'Diner changed')
                require(match(game, f'block {x - 1} 80 5 minecraft:cake[bites=0]'), 'Non-cabinet cake eaten')
                require(match(game, f'block {x} 81 8 {item}[bites=1]'), f'Missing single serving: {tag}')
                require(item not in entity_data_for(game, maid, 'MaidInventory.stacks') and
                        not match(game, f'data entity {maid} equipment'), 'Meal still in bag or hand')
                require(int(entity_data_for(game, maid, FAVOR)) == 1, 'Wrong credit')
                timer = int(entity_data_for(game, maid, 'FavorabilityManagerCounter.StealEdibleBlock'))
                require(0 < timer <= 3600, 'Missing cooldown')
                print('DINER:', stage, tag, uids[tag], item, 'bites=1 credit=1 cooldown=', timer)
            require(not match(game, 'entity @e[type=minecraft:item]'), 'Dropped item')
    print('PASS: autonomous cabinet placement and first serving, stone controls, credit and restart')


if __name__ == '__main__':
    run()
