"""Model switcher: exercise real side inputs across powered and unpowered dedicated restarts."""

import re

from smoke import (MAID, entity_data, entity_data_for, prepare_entity_chunk, prepare_server,
                   require, server, verify)

BLOCK = 'touhou_little_maid:model_switcher'
POS = '15 80 8'
LEFT, RIGHT = '14 80 8', '16 80 8'
FRONT, BACK = '15 80 7', '15 80 9'
POWER = 'minecraft:redstone_block'
UID = '[I; 0, 0, 0, 6501]'
PROFILE = '"fabric:attachments"."touhou_little_maid:profile".model_id'
MODES = (('hakurei_reimu', 'Alpha', 'south', 0), ('kirisame_marisa', 'Beta', 'west', 90),
         ('izayoi_sakuya', '', 'east', 270))


def put(game, pos, block):
    game.command(f'setblock {pos} {block}', 'Changed the block')


def matches(game, test):
    return game.command('execute if ' + test, 'Test passed|Test failed')[0] == 'Test passed'


def block_data(game):
    raw = game.command(f'data get block {POS}', r'has the following block data: (.*)')[1]
    require(f'id: "{BLOCK}"' in raw, f'Expected switcher, got {raw}')
    return raw


def mode_list(modes):
    return '[' + ','.join(f'{{model_id:"touhou_little_maid:{model}",text:"{text}",direction:"{side}"}}'
                          for model, text, side, _ in modes) + ']'


def index(raw, modes=MODES):
    require('EntityUuid: ' + UID in raw, 'Lost binding: ' + raw)
    for key, column in [('model_id', 0), ('text', 1), ('direction', 2)]:
        prefix = 'touhou_little_maid:' if column == 0 else ''
        require(re.findall(rf'\b{key}: "([^"]*)"', raw) == [prefix + m[column] for m in modes],
                f'Wrong mode order or {key}: {raw}')
    value, = re.findall(r'\bListIndex: (-?\d+)\b', raw)
    return int(value)


def check(game, label, expected):
    actual = index(block_data(game))
    require(actual == expected, f'{label}: expected {expected}, got {actual}')
    check_maid(game, label, actual, MODES[expected])


def check_maid(game, label, actual, mode):
    model = entity_data(game, PROFILE)
    print(label, 'index', actual, 'profile', model, flush=True)
    name, text, _, yaw = mode
    require(model == f'"touhou_little_maid:{name}"' and entity_data(game, 'UUID') == UID,
            f'{label}: wrong maid or model')
    require(float(entity_data(game, 'Rotation[0]').removesuffix('f')) % 360 == yaw, f'{label}: wrong yaw')
    require(entity_data(game, 'Pos') == '[12.5d, 80.0d, 6.5d]', f'{label}: maid not centered')
    if text:
        require(entity_data(game, 'CustomName') in (f'"{text}"', f'{{text: "{text}"}}')
                and entity_data(game, 'CustomNameVisible') == '1b', f'{label}: wrong name')
    else:
        require(not matches(game, f'data entity {MAID} CustomName') and
                not matches(game, 'entity @e[tag=tlm_test,nbt={CustomNameVisible:1b}]'), f'{label}: stale name')


def ready(game):
    for pos in (POS, RIGHT):
        prepare_entity_chunk(game, pos)
    game.command('tick freeze', 'The game is frozen')


def check_removal(game):
    require(not matches(game, 'entity @e[type=item]'), 'Unexpected item before removal')
    before = block_data(game)
    require('Powered: 1b' in before and index(before) == 1, 'Expected a powered switcher')
    # Loot queries must not return a second, blank switcher or modify the original.
    amount = game.command(f'loot spawn 15.5 81 8.5 mine {POS} minecraft:diamond_pickaxe', r'Dropped (\d+)')
    require(amount[1] == '0' and not matches(game, 'entity @e[type=item]') and block_data(game) == before,
            'Loot query returned an item or altered the switcher')
    # Vanilla replace skips removal side effects. Destroy follows the normal drops rule.
    put(game, '3 80 8', BLOCK)
    put(game, '3 80 8', 'air replace')
    require(not matches(game, 'entity @e[type=item]'), 'Replace should not create a drop')
    put(game, '3 80 8', BLOCK)
    game.command('gamerule minecraft:block_drops false', 'block_drops.*false')
    put(game, '3 80 8', 'air destroy')
    require(not matches(game, 'entity @e[type=item]'), 'Ignored block_drops false')
    game.command('gamerule minecraft:block_drops true', 'block_drops.*true')

    for pos, bound in [(POS, True), ('21 80 8', False)]:
        if not bound:
            put(game, pos, BLOCK + '[facing=north]')
            put(game, '20 80 8', POWER)
            require(matches(game, f'block {pos} {BLOCK}{{Powered:1b,ListIndex:0}}'), 'Unexpected unbound state')
        put(game, pos, 'air destroy')
        selector = f'@e[type=item,x={pos.split()[0]}.5,y=80,z=8.5,distance=..2]'
        count = game.command('execute if entity ' + selector, r'Test passed. Count: (\d+)|Test failed')
        require(count[1] == '1', f'{pos}: expected exactly one drop, got {count[0]}')
        stack = entity_data_for(game, selector[:-1] + ',limit=1]', 'Item')
        require(f'id: "{BLOCK}"' in stack and re.search(r'\bcount: 1\b', stack)
                and '"touhou_little_maid:storage_data"' in stack and 'Powered:' not in stack,
                'Wrong switcher drop: ' + stack)
        if bound:
            require(index(stack) == 1, 'Wrong index on bound drop')
        else:
            require('EntityUuid:' not in stack and 'InfoList: []' in stack and 'ListIndex: 0' in stack,
                    'Unexpected configuration on unbound drop')
        print('destroy', pos, stack, flush=True)
    total = game.command('execute if entity @e[type=item]', r'Test passed. Count: (\d+)|Test failed')
    require(total[1] == '2', 'Unexpected drop outside the test locations')


def run():
    work, port, cp = prepare_server(verify(), 'switcher-')
    with server(work, cp, 'edges', port) as game:
        game.command('forceload add 0 0 31 15', 'to be force loaded')
        ready(game)
        game.command('fill 0 79 0 31 79 15 stone', 'Successfully filled')
        game.command('summon touhou_little_maid:maid 12.25 80 6.25 '
                     f'{{Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b,UUID:{UID}}}', 'Summoned new')
        put(game, POS, f'{BLOCK}[facing=north]{{InfoList:{mode_list(MODES)},EntityUuid:{UID},ListIndex:0}}')
        require('Powered: 0b' in block_data(game), 'Legacy configuration should start unpowered')
        put(game, FRONT, POWER)
        require(index(block_data(game)) == 0, 'Front power should not cycle')
        put(game, FRONT, 'air')
        put(game, LEFT, POWER)
        check(game, 'left rise', 1)
        put(game, RIGHT, POWER)
        put(game, LEFT, 'air')
        check(game, 'hand over without a low interval', 1)
        put(game, RIGHT, 'air')
        put(game, RIGHT, POWER)
        check(game, 'right rise', 0)
        put(game, RIGHT, 'air')
        put(game, RIGHT, POWER)
        check(game, 'right wrap', 2)
        put(game, BACK, 'stone')
        put(game, BACK, 'air')
        check(game, 'unrelated update before restart', 2)
        put(game, BACK, 'stone')

    with server(work, cp, 'high', port) as game:
        ready(game)
        require(matches(game, f'block {RIGHT} {POWER}') and matches(game, f'block {LEFT} air'), 'Power changed')
        check(game, 'loaded while high', 2)
        put(game, BACK, 'air')
        check(game, 'unrelated update while still high', 2)
        require('Powered: 1b' in block_data(game), 'Lost powered state')
        # Save the high state. Only the source in the adjacent chunk changes before shutdown.
        game.command('save-all flush', 'Saved the game')
        put(game, RIGHT, 'air')
        check(game, 'falling edge', 2)

    with server(work, cp, 'low', port) as game:
        ready(game)
        require(matches(game, f'block {RIGHT} air'), 'Power restored unexpectedly')
        check(game, 'loaded while low', 2)
        require('Powered: 0b' in block_data(game), 'Did not persist falling edge')
        put(game, LEFT, POWER)
        check(game, 'first left rise after restart wraps', 0)
        put(game, LEFT, 'air')
        put(game, LEFT, POWER)
        check(game, 'second left rise', 1)
        check_removal(game)
    print('PASS: model, name, facing, high/low restart, loot query, replace, drops rule and both single drops')


if __name__ == '__main__':
    run()
