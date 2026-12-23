"""Check Jade's four non-maid providers on a fresh loopback world. No server test mod."""

import argparse
import re

from beacon_smoke import place, state
from compat_smoke import COMMON
from menu_smoke import OWNER
from smoke import (TOMB, client_session, entity_data_for, prepare_entity_chunk, prepare_server,
                   require, server, verify)
from wireless_smoke import counts

JADE = (COMMON[2],)
POST = '7 80 8'
MAT = '12 80 8'
EDGE = '12 80 10'
RELICS = {'diamond': 3, 'emerald': 7}


def fixture(game):
    game.command('forceload add 0 0', 'to be force loaded')
    prepare_entity_chunk(game)
    game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
    place(game, 3, 4.25, -1)
    game.command(f'setblock {POST} touhou_little_maid:altar' +
                 '{CanPlaceItem:1b,StorageBlockStateId:{Name:"minecraft:red_wool"},'
                 'StorageItem:{stacks:[{id:"minecraft:amethyst_shard",count:1}]}}', 'Changed the block')
    game.command('fill 10 80 6 14 80 10 touhou_little_maid:picnic_mat[part=side]{CenterPos:[I;12,80,8]} strict',
                 'Successfully filled')
    game.command(f'setblock {MAT} touhou_little_maid:picnic_mat[part=center]' +
                 '{CenterPos:[I;12,80,8],StorageItem:{stacks:[{id:"minecraft:bread",count:2},'
                 '{},{},{},{},{},{},{},{id:"minecraft:apple",count:5}]}} strict', 'Changed the block')
    game.command('summon touhou_little_maid:tombstone 4.5 80 3.5 {OwnerId:' + OWNER +
                 ',TombstoneItems:{stacks:[{id:"minecraft:diamond",count:3},{},{id:"minecraft:emerald",count:7}]}}',
                 'Summoned new')
    return entity_data_for(game, TOMB, 'UUID')


def stored(game, point):
    raw = game.command(f'data get block {point} StorageItem.stacks', r'has the following block data: (.*)')[1]
    return counts(raw)


def grave(game, uuid):
    require(entity_data_for(game, TOMB, 'OwnerId') == OWNER and entity_data_for(game, TOMB, 'UUID') == uuid,
            'Tombstone identity changed')
    require(counts(entity_data_for(game, TOMB, 'TombstoneItems.stacks')) == RELICS, 'Changed grave inventory')


def check(game, uuid, phase):
    require(state(game, 3) == (4.25, -1, 0), 'Lamp changed')
    require(stored(game, POST) == {'amethyst_shard': 1}, 'Offering changed')
    require(stored(game, MAT) == {'bread': 2, 'apple': 5} and not stored(game, EDGE), 'Wrong picnic contents')
    game.command(f'data get block {EDGE} CenterPos', r'\[I; 12, 80, 8\]')
    grave(game, uuid)
    print('JADE verified fixtures', phase, uuid)


def view(game, client, label, pos, target, items='none'):
    if pos:
        player = 'TlmGuest' if label == 'guest' else 'TlmTest'
        game.command(f'tp {player} {pos}', 'Teleported')
    client.send(label + ' ' + target)
    line = client.expect(f'TLM_JADE shot {label} (.*)')[1]
    require((client.cwd / f'screenshots/{label}.png').is_file(), 'Missing Jade screenshot')
    require(line.startswith(target + ' normal=true items=' + items + ' hud='), line)
    return line


def observe(game, client):
    off = view(game, client, 'off', '3.5 80 11.5 180 0', '3,81,8')
    require('存储P点：4.25' in off and '消耗P点：0.00/小时' in off, off)
    game.command('data merge block 3 81 8 {PotionIndex:0}', 'Modified block data')
    on = view(game, client, 'on', None, '3,81,8')
    require('消耗P点：0.90/小时' in on and re.search('存储P点：4.2[45]', on), on)
    base = view(game, client, 'base', '3.5 80 11.5 180 20', '3,80,8')
    require('存储P点' not in base and '消耗P点' not in base, base)
    view(game, client, 'altar', '7.5 80 11.5 180 20', '7,80,8', 'touhou_little_maid:altar=minecraft:amethyst_shard*1')
    game.command(f'data merge block {POST} {{StorageItem:{{stacks:[{{}}]}}}}', 'Modified block data')
    view(game, client, 'empty', None, '7,80,8')
    food = 'touhou_little_maid:picnic_mat=minecraft:apple*5,minecraft:bread*2'
    view(game, client, 'center', '12.5 80 11.5 180 27', '12,80,8', food)
    view(game, client, 'edge', '12.5 80 13.5 180 27', '12,80,10', food)
    game.command(f'data modify block {MAT} StorageItem.stacks[8].count set value 3', 'Modified block data')
    view(game, client, 'changed', None, '12,80,10', food.replace('*5', '*3'))


def recovered(game):
    require(game.command('execute if entity ' + TOMB, 'Test passed|Test failed')[0] == 'Test failed', 'Grave still present')
    require(counts(entity_data_for(game, 'TlmTest', 'Inventory')) == RELICS, 'Wrong recovery')
    require(not stored(game, POST) and stored(game, MAT) == {'bread': 2, 'apple': 3} and not stored(game, EDGE),
            'Updated offerings or food did not persist')
    power, effect, _ = state(game, 3)
    require(4 < power < 4.25 and effect == 0, 'Not consuming power')


def exercise(work, artifact, port, game, uuid):
    loot = 'touhou_little_maid:tombstone=minecraft:diamond*3,minecraft:emerald*7'
    with client_session(work, artifact, port, game, 'TOMB_OWNER', extras=JADE, probe='JadeProbe') as owner:
        game.command('clear TlmTest touhou_little_maid:smart_slab_init', 'Removed|No items were found')
        require(entity_data_for(game, 'TlmTest', 'UUID') == OWNER, 'Wrong owner')
        observe(game, owner)
        with client_session(work, artifact, port, game, 'TOMB_GUEST', extras=JADE, probe='JadeProbe') as guest:
            game.command('clear TlmGuest touhou_little_maid:smart_slab_init', 'Removed|No items were found')
            require(entity_data_for(game, 'TlmGuest', 'UUID') != OWNER, 'Wrong guest')
            view(game, guest, 'guest', '4.5 80 6.0 180 22', 'grave', loot)
            guest.send('take')
            guest.expect('TLM_JADE server denied')
            grave(game, uuid)
            for name in ('TlmTest', 'TlmGuest'):
                require(entity_data_for(game, name, 'Inventory') == '[]', 'Unexpected transfer')
        game.expect('TlmGuest left the game')
        view(game, owner, 'owner', '4.5 80 6.0 180 22', 'grave', loot)
        owner.send('take')
        owner.expect('TLM_JADE take')
        for _ in range(80):
            if game.command('execute if entity ' + TOMB, 'Test passed|Test failed')[0] == 'Test failed':
                break
        recovered(game)
    game.expect('TlmTest left the game')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server-only', action='store_true', help='Only check sample data and restart')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'compat-', JADE)
    with server(work, cp, 'initial', port) as game:
        uuid = fixture(game)
        check(game, uuid, 'initial')
    with server(work, cp, 'reloaded', port) as game:
        prepare_entity_chunk(game)
        check(game, uuid, 'reloaded')
        if not args.server_only:
            exercise(work, artifact, port, game, uuid)
    if not args.server_only:
        with server(work, cp, 'recovered', port) as game:
            prepare_entity_chunk(game)
            require(game.command('execute if entity ' + TOMB, 'Test passed|Test failed')[0] == 'Test failed',
                    'Tombstone returned on reload')
            require(not stored(game, POST) and stored(game, MAT) == {'bread': 2, 'apple': 3}, 'Stale inventory')
        print('PASS: Jade live lamp, offering and edge; guest previews but cannot take; owner recovered once')
    print('PASS: four Jade targets survive save and restart')


if __name__ == '__main__':
    run()
