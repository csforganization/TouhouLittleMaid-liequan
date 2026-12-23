"""Shared wireless inventories. Vanilla commands only: no fixture mod, UI, or synthetic transfer calls.

Snapshots are vanilla command storage, not extra playable stacks. Keep their contents separate
from the live entity and block sectors. The caller checks both using the cold-world reader.
"""

import json

from menu_smoke import OWNER, WIRELESS
from smoke import prepare_entity_chunk, prepare_server, require, server, verify
from utility_smoke import step
from wireless_smoke import ACCESS, BLACK, GAP, HOME, MASK, OUT, POS, check_no_drops, coords, stack

OWNERS = [json.loads(OWNER.replace('[I;', '[')), [1704096472, 1467759816, -1751369326, -963869454]]
LANES = ('pull', 'push', 'split', 'relay', 'feed', 'owner')
FRAMES = (0, 1, 99, 100, 101, 107, 108, 124, 199, 200, 201, 300)


def gem(count, batch=1, cap=64):
    components = {'minecraft:custom_data': {'batch': batch, 'origin': {'plant': 'north', 'lot': 17}}}
    if cap != 64:
        components['minecraft:max_stack_size'] = cap
    return dict(stack('diamond', count), components=components)


def tool(wear):
    return dict(stack('iron_pickaxe'), components={'minecraft:damage': wear})


def rig(lane):
    """box, hopper, and two (allowed slot, direction, stack) triples. 36/37 are the hands."""
    stone = stack('stone', 64)
    if lane == 'pull':
        return [gem(7), gem(4, 2), stack('emerald', 9)], [gem(63)] + [stone]*4, [(0, False, gem(60)), (0, False, gem(62))]
    if lane == 'push':
        return [gem(59)] + [stone]*26, [gem(63)] + [stone]*4, [(0, True, gem(3)), (0, True, gem(7))]
    if lane == 'split':
        return ([gem(12, 1, 16), gem(13, 2, 16)] + [stone]*25, [gem(15, 1, 16)] + [stone]*4,
                [(0, True, gem(7, 1, 16)), (37, True, gem(6, 2, 16))])
    if lane == 'relay':
        return [gem(2, 2)], [gem(63, 2)] + [stone]*4, [(36, True, gem(7)), (37, False, gem(60))]
    if lane == 'feed':
        return [gem(5, 1, 16)], [gem(4, 1, 16)], [(0, False, gem(14, 1, 16)), (37, False, gem(13, 1, 16))]
    require(lane == 'owner', 'Unknown lane')
    return [tool(13), tool(35), tool(57)], [stone]*4, [(0, False, {}), (0, False, {})]


def pos(i, hopper=False):
    return (2 + 4*(i % 4), 80 + ((1 if LANES[i] == 'feed' else -1) if hopper else 0), 3 + 7*(i//4))


def bauble(i, side, slot, export):
    owner = OWNERS[0 if LANES[i] == 'owner' else side]
    marker = stack('iron_pickaxe' if LANES[i] == 'owner' else 'diamond')
    return {'id': WIRELESS, 'count': 1, 'components': {
        ACCESS: {'owner': owner, 'dimension': HOME}, POS: list(pos(i)), BLACK: False, OUT: export,
        MASK: [k != slot for k in range(38)], 'minecraft:container': [{'slot': 0, 'item': marker}]}}


def inventory(i, side, slot, contents):
    # Matching items in disabled and hidden slots catch a bad slot mask even if the total stays equal.
    bag = [{} for _ in range(36)]
    bag[1], bag[35] = gem(3 + side), gem(9 + i, 2)
    hands = {'mainhand': gem(2), 'offhand': gem(3, 2), 'head': stack('iron_helmet')}
    if slot < 36:
        bag[slot] = contents
    else:
        hands['mainhand' if slot == 36 else 'offhand'] = contents
    return bag, hands


def selector(i, side):
    return f'@e[type=touhou_little_maid:maid,tag=pair{i}_{side},limit=1]'


def configure(game, reverse):
    game.command('fill 0 78 0 15 79 15 stone', 'Successfully filled')
    for i, lane in enumerate(LANES):
        x, y, z = pos(i)
        box, hopper, maids = rig(lane)
        for h, items in enumerate([box, hopper]):
            state = 'hopper[facing=down]' if h else 'chest[facing=north]'
            nbt = {'Items': [dict(v, Slot=j) for j, v in enumerate(items)]}
            if h:
                nbt['TransferCooldown'] = 100
            game.command(f'setblock {coords(pos(i, h))} {state}' + json.dumps(nbt), 'Changed the block')
        for side in ((1, 0) if reverse else (0, 1)):
            slot, export, contents = maids[side]
            tag = f'pair{i}_{side}'
            bag, hands = inventory(i, side, slot, contents)
            body = {'Tags': [tag], 'Owner': OWNERS[side], 'NoAI': True, 'PersistenceRequired': True,
                    'MaidInventory': {'stacks': bag}, 'equipment': hands}
            # Keep UUID and Owner typed: unlike component codecs these fields expect int arrays.
            owner = '[I;' + ','.join(map(str, body.pop('Owner'))) + ']'
            data = '{Owner:' + owner + ',UUID:[I;0,0,0,' + str(17900+i*2+side) + '],' + json.dumps(body)[1:]
            game.command(f'summon touhou_little_maid:maid {x-0.5+side*2} {y} {z+1.5} {data}', 'Summoned new')
            game.command(f'data modify entity {selector(i,side)} {GAP} set value ' + json.dumps(bauble(i, side, slot, export)),
                         'Modified entity data')


def capture(game, label):
    def now():
        return int(game.command('time query gametime', r'The game time is (\d+) tick')[1])

    start = now()
    key = f'wiretest:frames {label}'
    game.send(f'data modify storage {key} set value {{time:{start}}}')
    for i in range(len(LANES)):
        for side in (0, 1):
            game.send(f'data modify storage {key}.m{i}_{side} set from entity {selector(i,side)}')
            game.send(f'data modify storage {key}.b{i}_{side} set from block {coords(pos(i,side))}')
    require(game.command(f'execute if data storage {key}.b5_1.Items', 'Test passed|Test failed')[0] == 'Test passed', 'Missing frame')
    check_no_drops(game, label)
    require(now() == start, 'World moved during snapshot')
    print('SHARED', label, start, flush=True)


def run(stopped, *, reverse=False):
    work, port, cp = prepare_server(verify(), 'wireless-')
    for phase in ('shared', 'restart'):
        with server(work, cp, phase, port) as game:
            if phase == 'shared':
                game.command('forceload add 8 8', 'to be force loaded')
            prepare_entity_chunk(game)
            game.command('tick freeze', 'The game is frozen')
            game.command('tick rate 100', 'Set the target tick rate to 100')
            if phase == 'shared':
                configure(game, reverse)
                previous = 0
                for tick in FRAMES:
                    if tick > previous:
                        step(game, tick - previous)
                    capture(game, f't{tick}')
                    previous = tick
                    if reverse and tick == 100:
                        break  # first transfer completed, next cycle still pending
            else:
                capture(game, 'loaded')
                step(game, 201)
                capture(game, 'again')
                if reverse:
                    # Positive control: change the mismatched credential only, not the tool, filter or inventory.
                    owner = '[I;' + ','.join(map(str, OWNERS[1])) + ']'
                    game.command(f'data modify entity {selector(5,1)} {GAP}.components."{ACCESS}".owner set value {owner}',
                                 'Modified entity data')
                    capture(game, 'bound')
                    step(game, 101)
                    capture(game, 'retrieved')
        stopped(work, phase, reverse)
