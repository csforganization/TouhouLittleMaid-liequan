"""Dedicated server, no probe. Interrupt two actual meals twice and reject stale progress."""

import json
import math

from menu_smoke import OWNER
from smoke import entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import match


PROGRESS = 'MaidActiveConsumption'
SOUP = {'id': 'minecraft:mushroom_stew', 'count': 1,
        'components': {'minecraft:consumable': {'consume_seconds': 20.0}}}
KEEP = {'id': 'minecraft:emerald', 'count': 3, 'components': {'minecraft:custom_name': 'keep'}}
SHIELD = {'id': 'minecraft:shield', 'count': 1}
SWORD = {'id': 'minecraft:iron_sword', 'count': 1}


def target(i):
    return f'@e[type=touhou_little_maid:maid,tag=meal_{i},limit=1]'


def spawn(game, i):
    # 1: ordinary swap from backpack. 2: already in main hand. Others: save-like data, never run AI.
    hands = {'mainhand': SWORD, 'offhand': KEEP}
    fields = [f'UUID:[I;0,0,0,{5400+i}]', 'Owner:' + OWNER, f'Tags:["meal_{i}"]', 'PersistenceRequired:1b']
    if i <= 2:
        fields.append('Health:8f')
        if i == 1:
            fields.append('MaidInventory:{stacks:' + json.dumps([SOUP] + [{}] * 35) + '}')
        else:
            hands = {'mainhand': SOUP, 'offhand': SHIELD}
    else:
        fields.extend(['NoAI:1b', 'MaidHideInventory:{stacks:[' + json.dumps(KEEP) + ']}'])
        held = {'id': 'minecraft:bread', 'count': 2}
        hands['offhand'] = held
        expected = {**held}
        use = {'Hand': 'OFF_HAND', 'Expected': expected, 'Remaining': 1}
        if i == 4:
            use['Hand'] = 'MAIN_HAND'
        elif i == 5:
            expected['count'] = 1
        elif i == 6:
            expected['components'] = {'minecraft:custom_name': 'other'}
        elif i == 7:
            use['Remaining'] = 0
        elif i == 8:
            use['Remaining'] = 33
        elif i == 9:
            use['Hand'] = 'invalid'
        elif i == 10:
            hands['offhand'] = use['Expected'] = SHIELD
        elif i == 11:
            del use['Expected']
        if i != 3:  # old saves only have equipment and hidden inventory
            fields.append(PROGRESS + ':' + json.dumps(use))
    fields.append('equipment:' + json.dumps(hands))
    game.command(f'summon touhou_little_maid:maid {i+1}.5 80 8.5 ' + '{' + ','.join(fields) + '}', 'Summoned new')


def check(game, stage, previous, health):
    remaining = []
    for i in range(1, 12):
        maid = target(i)
        pending = match(game, 'data entity ' + maid + ' ' + PROGRESS)
        require(pending == (i <= 2 and stage != 'done'), f'{stage} unexpected progress {i}: {pending}')
        if i > 2:
            item = 'shield' if i == 10 else 'bread'
            require(match(game, f'items entity {maid} weapon.offhand minecraft:{item}'), f'{i} changed offhand')
            continue
        hp = float(entity_data_for(game, maid, 'Health').removesuffix('f'))
        # Mushroom stew gives 2.64 once. MaidMiscManager can independently restore one HP
        # per tick, even across restarts. Check every increment instead of assuming at most four.
        gain = hp - health[i - 1]
        require(10.639 < hp < 20 and gain >= -.0001 and math.isclose(gain, round(gain), abs_tol=.0001),
                f'{stage} {i} hp={hp}, previous={health[i - 1]}')
        health[i - 1] = hp
        if pending:
            ticks = int(entity_data_for(game, maid, PROGRESS + '.Remaining'))
            require(0 < ticks < previous[i-1], f'{i} no progress: {ticks}/{previous}')
            remaining.append(ticks)
        else:
            require(match(game, f'items entity {maid} weapon.offhand minecraft:' + ('emerald' if i == 1 else 'shield')), 'Wrong hand')
            main = 'iron_sword' if i == 1 else 'bowl'
            require(match(game, f'items entity {maid} weapon.mainhand minecraft:{main}'), 'Main changed')
            if i == 1:
                require(match(game, f'data entity {maid} MaidInventory.stacks[{{id:"minecraft:bowl",count:1}}]'), 'No bowl')
    require(not match(game, 'entity @e[type=minecraft:item]'), 'Unexpected drops')
    print('PROGRESS', stage, remaining)
    return remaining


def run():
    work, port, cp = prepare_server(verify(), 'tasks-')
    previous = [400, 400]
    health = [10.64, 10.64]
    for stage in ('partial', 'boundary', 'done'):
        with server(work, cp, stage, port) as game:
            game.command('tick freeze', 'The game is frozen')
            if stage == 'partial':
                game.command('forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game)
            if stage == 'partial':
                game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
                game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')
                game.command('time pause', 'Paused clock minecraft:overworld')
                for i in range(1, 12):
                    spawn(game, i)
                game.command('tick sprint 40', 'Sprint completed')
            elif stage == 'boundary':
                game.command('tick sprint 40', 'Sprint completed')
            else:
                game.command('tick sprint 320', 'Sprint completed')
            previous = check(game, stage, previous, health)
    print('PASS: 2 meals through 2 restarts, 9 inactive controls, no extra healing')


if __name__ == '__main__':
    run()
