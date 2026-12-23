"""Dedicated server: reload live meals without advancing time, then save immediately."""

from meal_resume_smoke import PROGRESS, spawn, target
from meal_speed import check, resume
from smoke import entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import match, tick
from utility_smoke import step


def sample(game, i):
    return tuple(entity_data_for(game, target(i), key) for key in
                 (PROGRESS, 'equipment', 'MaidHideInventory.stacks', 'MaidInventory.stacks', 'Health'))


def inactive(game):
    for i in (3, 4, 5):
        maid = target(i)
        require(not match(game, f'data entity {maid} {PROGRESS}'), f'Stale progress on {i}')
        hand = 'mainhand' if i == 4 else 'offhand'
        require(match(game, f'items entity {maid} weapon.{hand} minecraft:mushroom_stew'), f'Consumed on {i}')
        duration = entity_data_for(game, maid, f'equipment.{hand}.components."minecraft:consumable".consume_seconds')
        require(float(duration.removesuffix('f')) == (40 if i == 4 else 20), f'Changed duration on {i}')
        require('bowl' not in entity_data_for(game, maid, 'MaidInventory.stacks'), f'Extra bowl on {i}')


def reload_live(game):
    game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
    game.command('time set noon', 'Set minecraft:overworld')
    game.command('time pause', 'Paused clock')
    for i in (1, 2):
        spawn(game, i)
    step(game, 40)
    remaining = [int(entity_data_for(game, target(i), PROGRESS + '.Remaining')) for i in (1, 2)]
    require(all(350 < n < 370 for n in remaining), f'No autonomous meals: {remaining}')
    check(game, 'initial', remaining)
    before = [sample(game, i) for i in (1, 2)]
    for command in ('merge entity {} {Silent:1b}', 'remove entity {} Brain'):
        for i in (1, 2):
            game.command('data ' + command.replace('{}', target(i)), 'Modified entity data')
            require(sample(game, i) == before[i-1], f'Meal changed at {command} on {i}')
    # NoAI prevents a fresh meal from obscuring an invalidated use.
    for i in (3, 4, 5):
        resume(game, i, 2, main=i == 4)
        require(entity_data_for(game, target(i), PROGRESS + '.Remaining') == '2', f'Inactive fixture {i}')
    game.command(f'data remove entity {target(3)} {PROGRESS}', 'Modified entity data')
    game.command(f'data modify entity {target(4)} equipment.mainhand.components."minecraft:consumable".consume_seconds '
                 'set value 40.0f', 'Modified entity data')
    game.command(f'data modify entity {target(5)} {PROGRESS}.Expected.count set value 2', 'Modified entity data')
    inactive(game)
    step(game, 3)
    inactive(game)
    for i in (1, 2):
        game.command(f'data merge entity {target(i)} {{Silent:0b}}', 'Modified entity data')
    remaining = [n - 3 for n in remaining]
    check(game, 'save', remaining)
    return remaining


def run():
    work, port, cp = prepare_server(verify(), 'tasks-')
    for stage in ('live', 'restart'):
        with server(work, cp, stage, port) as game:
            game.command('tick freeze', 'The game is frozen')
            if stage == 'live':
                game.command('forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game)
            if stage == 'live':
                saved = reload_live(game)
            else:
                left = [int(entity_data_for(game, target(i), PROGRESS + '.Remaining')) for i in (1, 2)]
                require(all(0 < n < previous for n, previous in zip(left, saved)), f'Restart: {left}')
                check(game, 'restart', left)
                tick(game, 320)
                check(game, 'finished', [0, 0])
                inactive(game)
    print('PASS: two live meals, with and without Brain, three cancellations, two bowls through restart')


if __name__ == '__main__':
    run()
