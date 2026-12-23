"""Dedicated-only controls for the optional rice, pie and feast integrations."""

from compat_smoke import COMMON, block, resident
from smoke import entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify

ROAST = 'farmersdelight:roast_chicken_block[servings={}]'
PIE = 'farmersdelight:apple_pie[bites=3]'
CABINET = 'touhou_little_maid:snack_cabinet'
PLACES = [('tlm_farmer', 3, 3), ('table', 11, 3), ('feast', 3, 11), ('pie', 11, 11)]
FAVOR = '"fabric:attachments"."touhou_little_maid:stats".favorability'


def who(tag):
    return f'@e[type=touhou_little_maid:maid,tag={tag},limit=1]'


def rice(section):
    water = 'true' if section == 0 else 'false'
    return f'kaleidoscope_cookery:rice_crop[age=6,location={section},waterlogged={water}]'


def foods(game, served):
    block(game, '12 79 3', 'minecraft:stone')
    block(game, '12 80 3', ROAST.format(1))
    block(game, '4 79 11', CABINET)
    block(game, '4 80 11', ROAST.format(0 if served else 1))
    block(game, '12 79 11', CABINET)
    block(game, '12 80 11', 'minecraft:air' if served else PIE)
    for i in range(3):
        block(game, f'4 {79 + i} 3', rice(i))
    require(game.command('execute if entity @e[type=minecraft:item]', 'Test passed|Test failed')[0] == 'Test failed',
            'Loose items after feeding or farming')


def check(game):
    foods(game, True)
    ids = {}
    for tag, _, _ in PLACES:
        maid = who(tag)
        ids[tag] = entity_data_for(game, maid, 'UUID')
        require(entity_data_for(game, maid, 'Owner') == '[I; 1, 2, 3, 4]', f'Wrong owner: {tag}')
        require('id:' not in entity_data_for(game, maid, 'MaidInventory.stacks'), f'Unexpected cargo: {tag}')
        timer = f'execute if data entity {maid} FavorabilityManagerCounter.StealEdibleBlock'
        eaten = game.command(timer, 'Test passed|Test failed')[0] == 'Test passed'
        require(eaten == (tag in ('pie', 'feast')), f'Unexpected feeding timer: {tag}')
        if eaten:
            require(entity_data_for(game, maid, FAVOR) == '1', f'Wrong favorability: {tag}')
        else:
            # Untouched stats may have no attachment; an explicit positive score is never allowed.
            result = game.command(f'data get entity {maid} {FAVOR}',
                                  r'has the following entity data: (.*)|Found no elements matching .*|No entity was found')
            require(result[1] == '0' or result[0].startswith('Found no elements matching'), f'Unexpected score: {tag}')
    require(len(set(ids.values())) == len(PLACES), 'Duplicate identities')
    print('FIELD', list(ids.items()), 'age=6, stone=1, cabinet=0, pie=air, no loose items')
    return ids


def run(mods=COMMON):
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'compat-', mods)
    with server(work, cp, 'edge', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('gamerule minecraft:random_tick_speed 0', 'Gamerule random_tick_speed is now set to: 0')
        game.send('time set noon')
        game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
        # Keep the four work sites farther apart than the five-block snack search radius.
        for tag, x, z in PLACES:
            resident(game, tag, 'farm' if tag == 'tlm_farmer' else 'idle', x, z)
        for pos, state in [('4 78 3', 'minecraft:farmland[moisture=7]'), ('4 79 11', CABINET),
                           ('12 79 11', CABINET), ('12 80 3', ROAST.format(1)),
                           ('4 80 11', ROAST.format(1)), ('12 80 11', PIE)]:
            game.command(f'setblock {pos} {state}', 'Changed the block')
        for i in range(3):
            game.command(f'setblock 4 {79 + i} 3 {rice(i)} strict', 'Changed the block')
        game.command('tick sprint 30', 'Sprint completed')
        foods(game, False)
        for tag, _, _ in PLACES:
            game.command('data merge entity ' + who(tag) + ' {NoAI:0b}', 'Modified entity data')
        game.command('tick sprint 500', 'Sprint completed')
        for tag, _, _ in PLACES:
            game.command(f'tlm maid {who(tag)} no_ai true', 'no AI to true')
        original = check(game)
    with server(work, cp, 'reloaded', port) as game:
        prepare_entity_chunk(game)
        require(check(game) == original, 'Maid identity changed on restart')
        game.command('reload', r'Loaded \d+ recipes')
        require(check(game) == original, 'Maid identity changed on reload')
    print('PASS: four maids, two contrasting feast supports, last pie, immature rice; preserved across restart and reload')


if __name__ == '__main__':
    run()
