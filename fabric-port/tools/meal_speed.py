"""Dedicated server: accelerating consumption must not skip the last tick or repeat on reload."""

import json

from meal_resume_smoke import KEEP, OWNER, PROGRESS, SHIELD, SOUP, SWORD, spawn, target
from smoke import entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import match
from utility_smoke import step


def resume(game, i, remaining, main=False):
    fields = [f'UUID:[I;0,0,0,{5400+i}]', 'Owner:' + OWNER, f'Tags:["meal_{i}"]', 'NoAI:1b', 'PersistenceRequired:1b']
    hands = {'mainhand': SOUP, 'offhand': SHIELD} if main else {'mainhand': SWORD, 'offhand': SOUP}
    if not main:
        fields.append('MaidHideInventory:{stacks:[' + json.dumps(KEEP) + ']}')
    use = {'Hand': 'MAIN_HAND' if main else 'OFF_HAND', 'Expected': SOUP, 'Remaining': remaining}
    fields.extend(['equipment:' + json.dumps(hands), PROGRESS + ':' + json.dumps(use)])
    game.command(f'summon touhou_little_maid:maid {i+1}.5 80 8.5 ' + '{' + ','.join(fields) + '}', 'Summoned new')


def check(game, stage, remaining):
    for i, ticks in enumerate(remaining, 1):
        maid = target(i)
        active = match(game, f'data entity {maid} {PROGRESS}')
        actual = int(entity_data_for(game, maid, PROGRESS + '.Remaining')) if active else 0
        require(active == bool(ticks) and actual == ticks, f'{stage} maid {i}: remaining {actual}, expected {ticks}')
        main = i in (2, 5)
        offhand = 'shield' if main else ('mushroom_stew' if active else 'emerald')
        mainhand = ('mushroom_stew' if active else 'bowl') if main else 'iron_sword'
        for hand, item in [('mainhand', mainhand), ('offhand', offhand)]:
            require(match(game, f'items entity {maid} weapon.{hand} minecraft:{item}'), f'{stage} maid {i}: {hand} != {item}')
        hidden = entity_data_for(game, maid, 'MaidHideInventory.stacks') != '[{}]'
        require(hidden == (active and not main), f'{stage} maid {i}: wrong hidden stack')
        inventory = entity_data_for(game, maid, 'MaidInventory.stacks')
        require(inventory.count('minecraft:bowl') == int(not main and not active) and 'mushroom_stew' not in inventory,
                f'{stage} maid {i}: {inventory}')
        if not main and not active:
            require(match(game, f'data entity {maid} MaidInventory.stacks[{{id:"minecraft:bowl",count:1}}]'), 'Bowl count')
            require(entity_data_for(game, maid, 'equipment.offhand.count') == '3', 'Wrong returned stack size')
    require(not match(game, 'entity @e[type=minecraft:item]'), 'Unexpected drops')
    print('SPEED', stage, remaining)


def run():
    work, port, cp = prepare_server(verify(), 'tasks-')
    for stage in ('speed', 'reload'):
        with server(work, cp, stage, port) as game:
            game.command('tick freeze', 'The game is frozen')
            if stage == 'speed':
                game.command('forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game)
            if stage == 'speed':
                game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
                game.command('time set noon', 'Set minecraft:overworld')
                game.command('time pause', 'Paused clock')
                spawn(game, 1)  # autonomous backpack swap
                spawn(game, 2)  # autonomous main hand, default speed
                resume(game, 3, 217)
                resume(game, 4, 218)
                resume(game, 5, 217, main=True)
                for i, rate in [(1, 3), (3, 2), (4, 2), (5, 2)]:
                    game.command(f'attribute {target(i)} touhou_little_maid:maid_use_item_speed base set {rate}',
                                 'The base value for attribute')
                step(game, 108)
                check(game, 'before', [79, 293, 1, 2, 1])
                step(game, 1)
                check(game, 'boundary', [76, 292, 0, 0, 0])
                step(game, 25)
                check(game, 'ai-before', [1, 267, 0, 0, 0])
                step(game, 1)
                check(game, 'ai-boundary', [0, 266, 0, 0, 0])
                game.command('tick sprint 300', 'Sprint completed')
            check(game, stage, [0] * 5)
    print('PASS: odd/even and both hands, speed 3 AI, default control, five bowls through restart')


if __name__ == '__main__':
    run()
