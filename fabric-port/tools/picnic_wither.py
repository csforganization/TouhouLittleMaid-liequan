"""Real Wither contact damage to a picnic mat. Dedicated server only, no test mod."""

import json

from picnic_meal import DROP, PAD, check_drop, pad
from picnic_smoke import BASKET, DROPS, count, mat
from smoke import entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import match
from utility_smoke import step

WITHER = '@e[type=minecraft:wither,limit=1]'
BASKETS = '@e[type=minecraft:item,nbt={Item:{id:"' + BASKET + '"}}]'
CONTENTS = {1: ('bread', 4), 7: ('melon_slice', 2)}


def lunch(game):
    pad(game)
    # Keep the initial 11 apples in the block's components, then change only the live inventory.
    game.command('data modify block 8 80 8 StorageItem.stacks set value '
                 '[{},{id:"minecraft:bread",count:4},{},{},{},{},{},{id:"minecraft:melon_slice",count:2},{}]',
                 'Modified block data')
    require(mat(game) == CONTENTS, 'Wrong live inventory')


def strike(game, x=8, z=8, *, query=False):
    # Keep the boss away from the fixture until the last step. A new boss starts each
    # case without attacks or a destruction countdown carried over from a previous hit.
    game.command('difficulty normal', 'difficulty has been set to Normal')
    game.command('summon minecraft:wither 2.5 80.1 2.5 {NoGravity:1b,Silent:1b}', 'Summoned new')
    if query:
        game.command(f'execute as {WITHER} run loot spawn 8 82 8 mine 8 80 8 minecraft:air', 'Dropped 0')
        require(mat(game) == CONTENTS and not count(game, DROPS), 'Loot query gave away the basket')
    game.command(f'damage {WITHER} 1 minecraft:generic', 'Applied .* damage')
    step(game, 19)
    # Pin the position for the hit without disabling the AI that carries out destroyBlock.
    game.command(f'tp {WITHER} {x}.5 80.1 {z}.5', 'Teleported')
    require(match(game, f'block 8 80 8 {PAD}'), 'Mat broken before tick 20')
    step(game, 1)
    game.command('difficulty peaceful', 'difficulty has been set to Peaceful')
    step(game, 2)
    require(not count(game, WITHER), 'Wither still present')


def gone(game):
    require(match(game, 'blocks 6 80 6 10 80 10 6 87 6 all'), 'Leftover mat parts')


def returned(game):
    gone(game)
    return check_drop(game, [{'slot': slot, 'item': {'id': 'minecraft:' + item, 'count': n}}
                             for slot, (item, n) in CONTENTS.items()])


def custom_loot(game):
    pack = game.cwd / 'world/datapacks/mat_drops'
    table = pack / 'data/touhou_little_maid/loot_table/blocks/picnic_mat.json'
    table.parent.mkdir(parents=True)
    (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Picnic drop override',
                                                          'min_format': [107, 1], 'max_format': [107, 1]}}))
    pool = {'rolls': 1, 'conditions': [{'condition': 'minecraft:block_state_property', 'block': PAD,
                                       'properties': {'part': 'center'}}],
            'entries': [{'type': 'minecraft:item', 'name': 'minecraft:diamond'}]}
    for pools in ([pool], []):
        table.write_text(json.dumps({'type': 'minecraft:block', 'pools': pools}))
        game.command('reload', r'Loaded \d+ advancements')
        game.command('datapack list enabled', 'file/mat_drops')
        lunch(game)
        # With this offset the first part in the Wither's sweep is the center itself.
        strike(game, 9, 9)
        gone(game)
        require(not count(game, BASKETS) and count(game, DROPS) == len(pools), 'Custom loot overridden')
        if pools:
            require('minecraft:diamond' in entity_data_for(game, DROP, 'Item'), 'Custom loot missing')
            game.command('kill ' + DROPS, 'Killed')
    print('PASS: explicit center loot and intentionally empty table both respected')


def run():
    work, port, cp = prepare_server(verify(), 'picnic-')
    with server(work, cp, 'contact', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        game.command('tick freeze', 'The game is frozen')
        game.command('gamerule minecraft:spawn_mobs false', 'spawn_mobs.*false')
        prepare_entity_chunk(game)
        game.command('tick rate 100', 'Set the target tick rate to 100')
        game.command('fill 0 79 0 15 79 15 bedrock', 'Successfully filled')
        lunch(game)
        game.command('setblock 9 82 9 stone', 'Changed the block')
        game.command('gamerule minecraft:mob_griefing false', 'mob_griefing.*false')
        strike(game)
        require(match(game, 'block 9 82 9 stone') and mat(game) == CONTENTS and not count(game, DROPS),
                'Ignored mob_griefing')
        game.command('gamerule minecraft:mob_griefing true', 'mob_griefing.*true')
        game.command('gamerule minecraft:block_drops false', 'block_drops.*false')
        strike(game)
        gone(game)
        require(match(game, 'block 9 82 9 air') and not count(game, DROPS), 'Ignored block_drops')
        print('PASS: mob_griefing=false, block_drops=false and control stone')
        game.command('gamerule minecraft:block_drops true', 'block_drops.*true')
        lunch(game)
        strike(game, 5, 5, query=True)
        require(match(game, 'block 6 80 6 air') and mat(game) == CONTENTS and not count(game, DROPS),
                'A corner paid out or changed the center')
        strike(game)
        drop = returned(game)
        print('PASS: loot query, corner then center, one labeled basket with live bread and melon')
    with server(work, cp, 'contact-reload', port) as game:
        game.command('tick freeze', 'The game is frozen')
        prepare_entity_chunk(game, sprint=False)
        game.command('tick rate 100', 'Set the target tick rate to 100')
        require(returned(game) == drop, 'Basket or contents changed on restart')
        game.command('kill ' + DROPS, 'Killed')
        lunch(game)
        # A legacy neighbor has one part inside the normal 5x5, outside the Wither hit box.
        game.command(f'setblock 11 80 8 {PAD}[part=center]', 'Changed the block')
        game.command('data modify block 10 80 8 CenterPos set value [I;11,80,8]', 'Modified block data')
        strike(game)
        require(match(game, f'block 11 80 8 {PAD}[part=center]') and match(game, f'block 10 80 8 {PAD}[part=side]')
                and count(game, BASKETS) == count(game, DROPS) == 1, 'Damaged a neighboring mat')
        game.command('kill ' + DROPS, 'Killed')
        game.command('fill 10 80 8 11 80 8 air', 'Successfully filled 2 block')
        gone(game)
        print('PASS: saved drop UUID and contents, no extra drops, neighboring mat untouched')
        lunch(game)
        strike(game, 9, 9)
        returned(game)
        game.command('kill ' + DROPS, 'Killed')
        lunch(game)
        game.command('setblock 8 80 8 air destroy', 'Changed the block')
        require(not count(game, DROPS) and match(game, f'block 6 80 6 {PAD}[part=side]'),
                'Command removal triggered the Wither-specific recovery')
        # A leftover side can hold its own old items. Do not turn these into another basket.
        game.command(f'setblock 8 80 8 {PAD}[part=side]' +
                     '{CenterPos:[I;8,80,8],StorageItem:{stacks:[{id:"minecraft:bread",count:2}]}}',
                     'Changed the block')
        strike(game)
        require(count(game, DROPS) == 1 and match(game, f'data entity {DROP} Item' + '{id:"minecraft:bread",count:2}'),
                'Orphaned side lost its own food or gave out a basket')
        game.command('kill ' + DROPS, 'Killed')
        game.command('fill 6 80 6 10 80 10 air', 'Successfully filled 16 block')
        print('PASS: center-first hit, no recovery on command removal, orphan side kept its two bread')
        custom_loot(game)


if __name__ == '__main__':
    run()
