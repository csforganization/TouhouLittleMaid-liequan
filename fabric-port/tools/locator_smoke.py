"""Check bell, trumpet and both scrolls after a restart, including clicks at two GUI scales."""

import re

from backup_smoke import NETHER, OTHER_OWNER, check_remote_chunk, identifier
from menu_smoke import OWNER, setup
from smoke import (MAID, TestClients, client_session, entity_data, entity_data_for, prepare_entity_chunk,
                   prepare_server, require, server, verify)

MAIDS = 'touhou_little_maid:maid'
BELL = 'SelectedItem.components."touhou_little_maid:sakuya_bell_'
SECOND = '@e[type=touhou_little_maid:maid,tag=second,limit=1]'
HOME = 'minecraft:overworld'
HELL = 'minecraft:the_nether'


def do(client, *actions):
    for action in actions:
        client.command(action, 'TLM_LOCATE done ' + re.escape(action) + '$')
        if action.startswith('SHOT '):
            require((client.cwd / 'screenshots' / (action.split()[1] + '.png')).is_file(), 'Missing locator screenshot')


def has_marker(game):
    return game.command('execute if data entity TlmTest ' + BELL + 'show"', 'Test failed|Test passed')[0] == 'Test passed'


def bound(game, client, tip, uid):
    do(client, f'BOUND {tip} {identifier(uid)}')
    require(entity_data_for(game, 'TlmTest', BELL + 'uuid"') == uid, 'Different bell UUID on server')
    require(entity_data_for(game, 'TlmTest', BELL + 'tip"') == '"' + tip + '"', 'Different bell name on server')


def visible(game, selector, *, prefix=''):
    return game.command(prefix + 'execute if entity ' + selector, 'Test passed|Test failed')[0] == 'Test passed'


def near_player(game, tag):
    return visible(game, f'@e[type={MAIDS},tag={tag},x=8.5,y=80,z=10.5,distance=..2]')


def bind_and_unload(work, artifact, port, game):
    uid = setup(game)
    with client_session(work, artifact, port, game, 'LOCATE') as client:
        require(entity_data_for(game, 'TlmTest', 'UUID') == OWNER, 'Not the isolated owner')
        for i, name in enumerate(('servant_bell', 'red_fox_scroll', 'trumpet', 'servant_bell', 'servant_bell')):
            game.command(f'item replace entity TlmTest hotbar.{i} with touhou_little_maid:{name}', 'Replaced a slot')
        # Independent bindings let recall, rebind and a missing target start with the same real lookup.
        for i in (0, 3, 4):
            do(client, f'SLOT {i}', f'EDIT {identifier(uid)}', f'NAME Maid{i}')
            bound(game, client, f'Maid{i}', uid)
            require(not has_marker(game), 'New bell already has coordinates')
    game.command('forceload add 2056 2056', 'to be force loaded')
    prepare_entity_chunk(game, '2056 80 2056')
    game.command('setblock 2056 79 2056 minecraft:stone', 'Changed the block')
    game.command(f'tp {MAID} 2056.5 80 2056.5', 'Teleported')
    game.command('forceload remove 2056 2056', 'Unmarked chunk')
    game.command('tick sprint 500', 'Sprint completed')
    check_remote_chunk(game, False)
    require(not visible(game, MAID), 'Original did not unload')
    for prefix, pos, owner in ((NETHER, '4104.5 100 4104.5', OWNER), ('', '6152.5 80 6152.5', OTHER_OWNER)):
        # The ungenerated Nether section may later put solid blocks at this height.
        game.command(prefix + f'summon {MAIDS} {pos} ' +
                     '{Tags:["remote"],NoGravity:1b,Invulnerable:1b,NoAI:1b,Owner:' + owner + '}', 'Summoned new')
        require(not visible(game, '@e[tag=remote]', prefix=prefix), 'Remote control became visible')
    return uid


def scroll(client, dimension, n, pos, name):
    do(client, 'SLOT 1', 'LIST', f'DIM {dimension} {n}', 'SHOT ' + name, 'TRACK', f'TARGET {dimension} {pos}')


def locate(game, client, uid):
    game.command('tp TlmTest 8.5 80 10.5 -45 0', 'Teleported')
    scroll(client, HELL, 2, '4104,100,4104', 'nether')
    scroll(client, HOME, 2, '2056,80,2056', 'overworld')
    do(client, 'SHOT scroll')
    for i in (0, 3, 4):
        do(client, f'SLOT {i}', 'BELL')
        client.expect(r'TLM_LOCATE message message\.touhou_little_maid\.servant_bell\.show_pos ')
        do(client, f'TARGET {HOME} 2056,80,2056')
        bound(game, client, f'Maid{i}', uid)
        require(has_marker(game), 'Server lost locator target')
        game.command('tick sprint 25', 'Sprint completed')
    do(client, 'SHOT bell')
    check_remote_chunk(game, False)
    require(not visible(game, MAID), 'Reading a location loaded a maid')
    print('PASS: red scroll and three bells located the original after restart; hidden Nether target selectable')

    for tag, pos, owner in (('second', '3.5 80 3.5', OWNER), ('foreign', '3.5 80 12.5', OTHER_OWNER)):
        game.command(f'summon {MAIDS} {pos} ' + '{NoAI:1b,Tags:["' + tag + '"],Owner:' + owner + '}', 'Summoned new')
    second = entity_data_for(game, SECOND, 'UUID')
    do(client, 'SLOT 2', 'TRUMPET')
    client.expect(r'TLM_LOCATE message message\.touhou_little_maid\.trumpet\.unloaded_maid .*2个女仆')
    require(near_player(game, 'second') and not near_player(game, 'foreign') and not visible(game, MAID),
            'Trumpet summoned the wrong maid')
    print('PASS: trumpet brought one visible owned maid and reported two missing, not the foreign maid')

    do(client, 'SLOT 3', f'EDIT {identifier(second)}', 'NAME cancel')
    bound(game, client, 'Maid3', uid)
    require(has_marker(game), 'Cancel discarded the original marker')
    do(client, f'EDIT {identifier(second)}', 'NAME Second')
    bound(game, client, 'Second', second)
    rebound = has_marker(game)
    if not rebound:
        do(client, 'CLEARED')
    do(client, 'SHOT rebound')
    print('REBIND old=' + uid, 'new=' + second, 'old_marker=' + str(rebound))

    game.command('forceload add 2056 2056', 'to be force loaded')
    prepare_entity_chunk(game, '2056 80 2056')
    require(entity_data(game, 'UUID') == uid, 'Wrong original loaded')
    scroll(client, HELL, 1, '4104,100,4104', 'remaining')
    do(client, 'SLOT 0', 'BELL')
    game.command('tick sprint 25', 'Sprint completed')
    bound(game, client, 'Maid0', uid)
    require(near_player(game, 'tlm_test') and not has_marker(game), 'Visible recall failed to clear the marker')
    do(client, 'CLEARED')
    game.command('forceload remove 2056 2056', 'Unmarked chunk')
    print('PASS: reloaded original unlisted and recalled, UUID and binding preserved, marker cleared')

    game.command(NETHER + 'forceload add 4104 4104', 'to be force loaded')
    prepare_entity_chunk(game, '4104 100 4104', prefix=NETHER)
    require(visible(game, f'@e[type={MAIDS},tag=remote,x=4104,y=100,z=4104,distance=..3]', prefix=NETHER),
            'Missing remote maid')
    do(client, 'SLOT 1', 'LIST', 'EMPTY')
    # A tracked maid in a different dimension is neither recallable here nor in the unloaded list.
    game.command(f'data merge entity {MAID} {{NoGravity:1b,Invulnerable:1b}}', 'Modified entity data')
    game.command(f'execute as {MAID} in minecraft:the_nether run tp @s 4106.5 100 4104.5', 'Teleported')
    # Without a spatial filter @e searches every level, even inside an `execute in` command.
    local = f'@e[type={MAIDS},tag=tlm_test,distance=0..]'
    destination = f'@e[type={MAIDS},tag=tlm_test,x=4106,y=100,z=4104,distance=..3,limit=1]'
    require(not visible(game, local) and visible(game, destination, prefix=NETHER), 'Dimension transfer failed')
    require(game.command(NETHER + f'data get entity {destination} UUID', 'has the following entity data: (.*)')[1]
            == uid, 'Target changed UUID during transfer')
    do(client, 'SLOT 4', 'BELL')
    client.expect(r'TLM_LOCATE message message\.touhou_little_maid\.servant_bell\.no_result ')
    bound(game, client, 'Maid4', uid)
    missing = has_marker(game)
    if not missing:
        do(client, 'CLEARED')
    do(client, 'SHOT missing', 'SLOT 1', 'LIST', 'EMPTY')
    print('NO_RESULT old_marker=' + str(missing))

    game.command(NETHER + 'forceload remove 4104 4104', 'Unmarked chunk')
    game.command('tick sprint 500', 'Sprint completed')
    require(not visible(game, MAID), 'Transferred maid did not unload')
    do(client, 'SLOT 4', 'BELL')
    client.expect(r'TLM_LOCATE message message\.touhou_little_maid\.servant_bell\.not_same_dimension .*minecraft:the_nether')
    do(client, f'TARGET {HELL} 4106,100,4104', 'SHOT cross-dimension')
    require(has_marker(game) and not visible(game, MAID), 'Wrong remote coordinates or illegal cross-dimension recall')
    game.command(NETHER + 'forceload add 4104 4104', 'to be force loaded')
    prepare_entity_chunk(game, '4104 100 4104', prefix=NETHER)
    require(visible(game, destination, prefix=NETHER), 'Transferred maid did not reload')
    do(client, 'BELL')
    client.expect(r'TLM_LOCATE message message\.touhou_little_maid\.servant_bell\.no_result ')
    require(not has_marker(game), 'Cross-dimension marker survived a failed lookup')
    do(client, 'CLEARED')
    print('PASS: renewed Nether coordinates after unloading, no cross-dimension recall, marker cleared on next miss')
    return rebound, missing


def bounds(client, scale, rows, dimensions=1):
    result = client.command('BOUNDS', r'TLM_LOCATE layout (\d+)x(\d+) controls=(\d+) outside=(\d+)')
    width, height, controls, outside = map(int, result.groups())
    require((width, height) == (960 // scale, 720 // scale), 'GUI scale not applied')
    require(controls == rows + dimensions + 2, 'Expected dimension buttons, both arrows and a button per record')
    return outside


def page_test(game, client):
    # Six own entries on each scroll in a known order. Use the real death path for the white scroll.
    game.command('item replace entity TlmTest hotbar.5 with touhou_little_maid:white_fox_scroll', 'Replaced a slot')
    for i in range(6):
        name = 'CustomName:{text:"山间远征队的女仆——请带回木头和食物后到村庄集合"},' if i == 2 else ''
        location = '-1234567.5 80 1111111.5' if i == 3 else f'{8200 + i}.5 80 8200.5'
        game.command(f'summon {MAIDS} {location} ' +
                     '{Tags:["pages"],NoAI:1b,' + name + 'Owner:' + OWNER + '}', 'Summoned new')
        game.command(f'summon {MAIDS} {1 + i * 2}.5 80 4.5 ' + '{Tags:["grave' + str(i) + '"],NoAI:1b,Owner:' + OWNER + '}',
                     'Summoned new')
        game.command(f'kill @e[type={MAIDS},tag=grave{i}]', 'Killed')
    require(not visible(game, '@e[tag=pages]'), 'Remote entries were loaded')
    require(game.command('execute if entity @e[type=touhou_little_maid:tombstone]',
                         r'Test passed. Count: (\d+)|Test failed')[1] == '6', 'Wrong tombstone count')
    game.command(f'kill @e[type={MAIDS},tag=foreign]', 'Killed')
    failures = []
    for slot, action, name, pos in ((1, 'LIST', 'red', '8205,80,8200'), (5, 'GRAVES', 'white', '11,80,4')):
        for scale in (2, 3):
            do(client, f'SCALE {scale}', f'SLOT {slot}', action, f'SHOT {name}-{scale}-first')
            if bounds(client, scale, 5):
                failures.append((name, scale))
                do(client, 'CLOSE')
                continue
            if name == 'red' and scale == 3:
                do(client, 'HOVER_NAME', 'SHOT red-3-hover', 'HOVER_POS', 'SHOT red-3-position')
            do(client, 'UP')
            require(not bounds(client, scale, 5), 'Wrapped above first page')
            do(client, 'DOWN', 'DOWN', f'SHOT {name}-{scale}-last')
            require(not bounds(client, scale, 1), 'Last page out of bounds')
            do(client, 'UP')
            require(not bounds(client, scale, 5), 'Wrong first page after navigating back')
            first = '8200,80,8200' if action == 'LIST' else '1,80,4'
            do(client, 'TRACK', f'TARGET {HOME} {first}', action, 'DOWN', 'TRACK', f'TARGET {HOME} {pos}')
            path = 'SelectedItem.components."touhou_little_maid:track_info".'
            require(entity_data_for(game, 'TlmTest', path + 'dimension') == '"' + HOME + '"' and
                    entity_data_for(game, 'TlmTest', path + 'position') == '[I; ' + pos.replace(',', ', ') + ']',
                    'Server did not record the sixth target')
            print(f'PASS: {name} scale {scale} down, up and sixth target {pos}')
    if not failures:
        dimension_test(game, client)
    do(client, 'SCALE 2')
    return failures


def dimension_test(game, client):
    game.command(NETHER + f'summon {MAIDS} 9000.5 100 9000.5 ' +
                 '{Tags:["pages"],NoGravity:1b,NoAI:1b,Owner:' + OWNER + '}', 'Summoned new')
    require(not visible(game, '@e[tag=pages]'), 'Remote dimension-control entry became visible')
    game.command(NETHER + f'summon {MAIDS} 4102.5 100 4104.5 ' +
                 '{Tags:["grave_nether"],NoGravity:1b,NoAI:1b,Owner:' + OWNER + '}', 'Summoned new')
    game.command(NETHER + f'kill @e[type={MAIDS},tag=grave_nether,distance=0..]', 'Killed')
    for slot, action, first in ((1, 'LIST', '8200,80,8200'), (5, 'GRAVES', '1,80,4')):
        do(client, 'SCALE 2', f'SLOT {slot}', action, f'DIM {HOME}', 'DOWN', 'SCALE 3')
        require(not bounds(client, 3, 1, 2), 'Resize lost the second page')
        do(client, f'DIM {HELL} 2', f'SHOT {action.lower()}-other', f'DIM {HOME}')
        require(not bounds(client, 3, 5, 2), 'Dimension switch did not reset to the first page')
        do(client, 'TRACK', f'TARGET {HOME} {first}')
        print(f'PASS: {action} preserved page across resize and reset on dimension change')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'locate-')
    with TestClients() as clients:
        with server(work, cp, 'bind', port, clients=clients) as game:
            uid = bind_and_unload(work, artifact, port, game)
        with server(work, cp, 'lookup', port, clients=clients) as game:
            prepare_entity_chunk(game)
            with client_session(work, artifact, port, game, 'LOCATE') as client:
                rebound, missing = locate(game, client, uid)
                failures = page_test(game, client)
        require(clients.sessions == 2 and len(clients.players) == 1, 'Expected one reconnecting client')
    require(not rebound and not missing, f'Stale bell marker: rebound={rebound}, no_result={missing}')
    print('PASS: cancel kept existing target, rebind and failed lookup cleared old coordinates')
    require(not failures, f'Scroll controls outside window: {failures}')


if __name__ == '__main__':
    run()
