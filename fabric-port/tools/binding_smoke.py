"""No clients or server probes. Check wireless inventory conservation across authority changes."""

from menu_smoke import OWNER, setup
from smoke import MAID, entity_data, prepare_server, require, server, verify
from wireless_smoke import (ACCESS, BLACK, CHEST, GAP, HOME, MASK, NETHER, OUT, POS, WIRELESS, advance,
                            coords, counts, equip, isolate_nether, modify, nether_room, put)

OTHER = '[I; 1, 2, 3, 4]'
HALF = (10, 80, 9)


def change_level(game, level, maid):
    game.command(f'execute in {level} run tp {MAID} 8.5 80 8.5', 'Teleported')
    print('Arrival:', entity_data(game, 'Pos'))
    advance(game, 210)
    print('After 210 ticks:', entity_data(game, 'Pos'))
    selector = '@e[type=touhou_little_maid:maid,x=8,y=80,z=8,distance=..3,limit=1]'
    for dim in (HOME, NETHER):
        result = game.command(f'execute in {dim} run data get entity {selector} UUID', 'has the following entity data: (.*)|No entity was found')
        print(dim, result[0])
        require(result[1] == (maid if dim == level else None), 'Wrong maid or level')


def owner(game, uuid):
    game.command(f'data merge entity {MAID} {{Owner:{uuid}}}', 'Modified entity data')
    require(entity_data(game, 'Owner') == uuid, 'Owner fixture did not change')


def lock(game, pos, item):
    if item:
        game.command('data merge block ' + coords(pos) + ' {lock:{items:"' + item + '"}}', 'Modified block data')
        game.command(f'data get block {coords(pos)} lock', item)
    else:
        game.command(f'data remove block {coords(pos)} lock', 'Modified block data')
        game.command(f'data get block {coords(pos)} lock', 'Found no elements matching lock')


def diamonds(snbt):
    items = counts(snbt)
    require(not items.keys() - {'diamond'}, 'Unexpected contents: ' + snbt)
    return items.get('diamond', 0)


def box(game, level, pos):
    data = game.command(f'execute in {level} run data get block {coords(pos)} Items', 'has the following block data: (.*)')
    return diamonds(data[1])


def check(game, label, expected, *, paired=False):
    advance(game, 210)
    actual = (box(game, HOME, CHEST), box(game, HOME, HALF) if paired else 0,
              box(game, NETHER, CHEST), diamonds(entity_data(game, 'MaidInventory.stacks')))
    print(f'{label}: chest, second half, nether, maid = {actual}, expected {expected}', flush=True)
    require(sum(actual) == sum(expected), f'{label}: lost or duplicated diamonds')
    require(game.command(f'execute if data entity {MAID} equipment', 'Test passed|Test failed')[0] == 'Test failed',
            'Unexpected equipment')
    return actual == expected


def check_binding(game, *, legacy=False):
    # SNBT key order can differ across JVMs. Assert the individual component values instead.
    data = entity_data(game, GAP)
    require(f'id: "{WIRELESS}"' in data and 'count: 1' in data and f'"{POS}": [I; 9, 80, 9]' in data
            and f'"{OUT}": 0b' in data and f'"{BLACK}": {0 if legacy else 1}b' in data, 'Changed stack: ' + data)
    if legacy:
        mask = ', '.join('1b' if i in (3, 36) else '0b' for i in range(38))
        require(ACCESS not in data and f'"{MASK}": [{mask}]' in data and data.count('minecraft:diamond') == 1
                and 'slot: 0' in data, 'Changed legacy filter: ' + data)
    else:
        require(ACCESS in data and 'owner: ' + OWNER in data and f'dimension: "{HOME}"' in data
                and MASK not in data and 'minecraft:container' not in data, 'Lost binding: ' + data)


def setup_levels(game):
    maid = setup(game)
    nether_room(game)
    game.command(f'setblock {coords(CHEST)} minecraft:chest[facing=north]', 'Changed the block')
    game.command(f'execute in {NETHER} run item replace block {coords(CHEST)} container.0 with minecraft:diamond 4',
                 'Replaced')
    return maid


def initial(game, results):
    maid = setup_levels(game)
    equip(game, CHEST, blacklist=True)
    put(game, CHEST, 0, 'diamond', 2)
    results['baseline'] = check(game, 'Offline owner', (0, 0, 4, 2))
    check_binding(game)
    change_level(game, NETHER, maid)
    results['level'] = check(game, 'Same coordinates in the Nether', (0, 0, 4, 2))
    change_level(game, HOME, maid)
    check_binding(game)
    lock(game, CHEST, 'minecraft:stick')
    put(game, CHEST, 0, 'diamond', 3)
    results['lock'] = check(game, 'Locked after binding', (3, 0, 4, 2))
    lock(game, CHEST, None)
    results['unlocked'] = check(game, 'Unlocked again', (0, 0, 4, 5))
    owner(game, OTHER)
    put(game, CHEST, 0, 'diamond', 5)
    results['owner'] = check(game, 'Changed owner', (5, 0, 4, 5))
    owner(game, OWNER)
    results['restored'] = check(game, 'Owner restored', (0, 0, 4, 10))
    return maid


def pair(game, results):
    game.command(f'setblock {coords(HALF)} minecraft:chest[facing=north,type=right]', 'Changed the block')
    for pos, side in ((CHEST, 'left'), (HALF, 'right')):
        state = game.command(f'execute if block {coords(pos)} minecraft:chest[type={side}]', 'Test passed|Test failed')
        require(state[0] == 'Test passed', 'Not a double chest')
    lock(game, HALF, 'minecraft:stick')
    put(game, HALF, 0, 'diamond', 6)
    put(game, CHEST, 0, 'diamond', 1)
    results['paired'] = check(game, 'Other half locked', (1, 6, 4, 10), paired=True)


def reverse(game, results):
    # Use the same stack; changing direction is not a new authorization.
    lock(game, HALF, 'minecraft:stick')
    modify(game, f'{GAP}.components."{OUT}"', True)
    results['export'] = check(game, 'Export blocked by second half', (0, 0, 4, 17), paired=True)
    lock(game, HALF, WIRELESS)
    advance(game)
    # Vanilla may fill either side of the compound inventory first.
    require(box(game, HOME, CHEST) + box(game, HOME, HALF) == 17, 'Matching key refused')
    require(diamonds(entity_data(game, 'MaidInventory.stacks')) == 0, 'Export left items on maid')
    print('PASS: current bauble matches lock, 17 exported')
    lock(game, HALF, 'minecraft:apple')
    modify(game, f'{GAP}.components."{OUT}"', False)
    advance(game, 210)
    require(box(game, HOME, CHEST) + box(game, HOME, HALF) == 17 and diamonds(entity_data(game, 'MaidInventory.stacks')) == 0,
            'Stale key accepted')
    lock(game, HALF, None)
    results['changed-key'] = check(game, 'Changed lock removed', (0, 0, 4, 17), paired=True)


def legacy(game, results):
    equip(game, CHEST, markers=['diamond'], disabled=[3, 36], legacy=True)
    check_binding(game, legacy=True)
    put(game, CHEST, 0, 'diamond', 8)
    results['legacy'] = check(game, 'Legacy coordinates only', (8, 0, 4, 17), paired=True)
    check_binding(game, legacy=True)


def run():
    work, port, cp = prepare_server(verify(), 'binding-')
    isolate_nether(work)
    results = {}
    with server(work, cp, 'initial', port) as game:
        maid = initial(game, results)
        pair(game, results)
    with server(work, cp, 'reloaded', port) as game:
        results['restart'] = check(game, 'Restart while locked', (1, 6, 4, 10), paired=True)
        require(entity_data(game, 'UUID') == maid, 'Wrong maid after restart')
        check_binding(game)
        lock(game, HALF, None)
        results['resume'] = check(game, 'Unlock second half', (0, 0, 4, 17), paired=True)
        reverse(game, results)
        legacy(game, results)
    with server(work, cp, 'legacy-reload', port) as game:
        results['legacy-restart'] = check(game, 'Legacy after restart', (8, 0, 4, 17), paired=True)
        require(entity_data(game, 'UUID') == maid, 'Wrong maid after second restart')
        check_binding(game, legacy=True)
    require(all(results.values()), f'Binding regression: {results}')
    print('PASS: dimension, owner, locks and offline transfer')


if __name__ == '__main__':
    run()
