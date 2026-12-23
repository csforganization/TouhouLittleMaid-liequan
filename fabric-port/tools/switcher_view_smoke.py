"""Drive two model switcher screens. Never inject save packets or edit a placed switcher's NBT."""

import re
import uuid

from smoke import (HAND, TestClients, build_probe, client_runtime, client_session, entity_data, entity_data_for,
                   fabric, inventory_count, prepare_entity_chunk, prepare_server, require, server, verify)
from switcher_smoke import BLOCK, LEFT, POS, POWER, PROFILE, RIGHT, UID, block_data, matches, put

OWNER = '15.5 80 6.5 0 20'
STORAGE = 'SelectedItem.components."touhou_little_maid:storage_data"'
MODEL = 'touhou_little_maid:hakurei_reimu'


def press(client, *commands):
    for command in commands:
        client.send(command)
        client.expect('TLM_SWITCH input ' + re.escape(command) + '$', 15)


def close(client):
    press(client, 'ESC', 'CLOSED')


def view(client, label, shot=False):
    client.send('VIEW ' + label + (' capture' if shot else ''))
    row = client.expect('TLM_SWITCH view ' + label + r' field=(\S+) rows=(\[.*?\]) live=(\[.*\])$', 15)
    if shot:
        require((client.cwd / 'screenshots' / (label + '.png')).is_file(), 'Missing screenshot ' + label)
    return row[1], row[2], row[3]


def rows(game):
    require(matches(game, f'block {POS} {BLOCK}{{EntityUuid:{UID},Powered:0b}}'), 'Wrong binding/power')
    # Item components may contain stale historical copies. Only the top-level list drives redstone.
    data = game.command(f'data get block {POS} InfoList', r'has the following block data: (.*)')[1]
    return list(zip(*(re.findall(rf'\b{key}: "([^"]*)"', data) for key in ('text', 'direction', 'model_id')), strict=True))


def single(game):
    (name, direction, model), = rows(game)
    require(model == MODEL and direction == 'north', f'Unexpected single row: {model}, {direction}')
    return name


def place(game, client):
    require(inventory_count(game, BLOCK) == 1 and entity_data_for(game, 'TlmTest', STORAGE + '.EntityUuid') == UID,
            'Expected one bound switcher')
    press(client, 'PLACE')
    game.command('tick sprint 10', 'Sprint completed')
    require(matches(game, f'block {POS} {BLOCK}[facing=north]') and not inventory_count(game, BLOCK),
            'Wrong placement or stack not consumed')


def setup(game, client):
    owner = entity_data_for(game, 'TlmTest', 'UUID')
    game.command('summon touhou_little_maid:maid 13.5 80 6.5 '
                 f'{{Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b,Owner:{owner},UUID:{UID}}}', 'Summoned new')
    game.command(HAND + BLOCK, 'Replaced a slot')
    press(client, 'BIND')
    game.command('tick sprint 10', 'Sprint completed')
    place(game, client)
    require(rows(game) == [], 'New switcher was not empty')
    press(client, 'OPEN', 'ADD', 'ROW 0', 'NAME Seed')
    close(client)
    require(single(game) == 'Seed', 'Failed to seed with normal edit and Esc')
    put(game, POS, 'air destroy')
    game.command('tp TlmTest 15.5 80 8.5', 'Teleported')
    game.command('tick sprint 40', 'Sprint completed')
    require(not matches(game, 'entity @e[type=item]'), 'Unexpected leftover drop')
    game.command('tp TlmTest ' + OWNER, 'Teleported')
    stored = entity_data_for(game, 'TlmTest', STORAGE)
    require('Powered:' not in stored and 'text: "Seed"' in stored, 'Wrong data on pickup')
    place(game, client)
    require(single(game) == 'Seed', 'Lost seed after placing again')
    nested = block_data(game).count('"touhou_little_maid:storage_data"')
    print('PLACE storage_data copies in held data and replaced block:', stored.count('"touhou_little_maid:storage_data"'), nested)
    return '"touhou_little_maid:storage_data"' not in stored and not nested


def pulse(game, model=MODEL, side=LEFT, yaw=None):
    put(game, side, POWER)
    try:
        require(entity_data(game, 'UUID') == UID and entity_data(game, PROFILE) == f'"{model}"', 'Wrong active maid')
        if yaw is not None:
            require(float(entity_data(game, 'Rotation[0]').removesuffix('f')) % 360 == yaw, 'Wrong maid facing')
        return entity_data(game, 'CustomName')
    finally:
        put(game, side, 'air')


def received(client, text):
    client.expect(re.escape(f'TLM_SWITCH sync {uuid.UUID(int=6501)} [{text}]') + '$', 15)


def share(game, writer, watcher, name, selected):
    old = single(game)
    press(writer, 'OPEN', 'ROW 0')
    press(watcher, 'OPEN')
    if selected:
        press(watcher, 'ROW 0')
    before = view(watcher, name + '-before')
    require(before == (old + ':north' if selected else '-', '[0]', f'[{old}:north]'), 'Bad opening view')
    press(writer, 'NAME ' + name, 'SAVE')
    # Block replacement can be overwritten by a screen tick before the next END_CLIENT_TICK.
    received(watcher, name + ':north')
    shown = view(watcher, name + '-synced', True)
    require(single(game) == name, 'Writer save missing from server before viewer closed')
    close(writer)
    require(single(game) == name, 'Writer lost their own edit on close')
    close(watcher)
    saved = single(game)
    reopened = []
    for client in (writer, watcher):
        press(client, 'OPEN', 'ROW 0')
        reopened.append(view(client, name + '-reopen'))
    close(writer)
    close(watcher)
    actual = pulse(game)
    print(f'SHARE {name} selected={selected} was={old} shown={shown} afterEsc={saved} reopen={reopened} pulse={actual}')
    expected = (name + ':north', '[0]', f'[{name}:north]')
    return (shown == (expected[0] if selected else '-', *expected[1:]) and saved == name
            and reopened == [expected] * 2 and actual in (f'"{name}"', f'{{text: "{name}"}}'))


def editing(game, a, b):
    press(b, 'OPEN', 'ROW 0')
    press(a, 'OPEN', 'ROW 0', 'TURN', 'SAVE')
    received(b, 'Quick:east')
    require(view(b, 'east') == ('Quick:east', '[0]', '[Quick:east]'), 'Stale direction')
    press(b, 'TURN', 'NAME Draft')
    require(pulse(game, yaw=270) == '"Quick"', 'Draft leaked into the live config')
    received(b, 'Quick:east')
    require(view(b, 'draft', True) == ('Draft:south', '[0]', '[Quick:east]'), 'Pulse lost draft or leaked draft to block')
    press(b, 'SKIN')
    b.send('PICK')
    model = b.expect(r'TLM_SWITCH model (\S+)$', 20)[1]
    b.expect('TLM_SWITCH input PICK$', 15)
    require(model != MODEL and view(b, 'picked', True)[0] == 'Draft:south', 'Lost edits returning from picker')
    press(b, 'SAVE')
    received(a, 'Draft:south')
    require(view(a, 'other-model', True) == ('Draft:south', '[0]', '[Draft:south]'), 'Model change not shared')
    close(a)
    close(b)
    require(rows(game) == [('Draft', 'south', model)] and pulse(game, model, yaw=0) == '"Draft"', 'Stale model or name')

    press(a, 'OPEN', 'ROW 0', *(['ADD'] * 6), 'FASTROW 1 First', 'NAME Second', 'SAVE')
    seven = [('First', 'south', model), ('Second', 'north', MODEL)] + [('', 'north', MODEL)] * 5
    received(a, 'First:south, Second:north' + ', :north' * 5)
    require(rows(game) == seven, 'Same-tick row change lost text')
    press(b, 'OPEN', 'NEXT', 'ROW 6')
    require(view(b, 'seventh', True)[:2] == (':north', '[6]'), 'Seventh row missing')
    press(a, 'NEXT', 'ROW 6', 'DELETE')
    close(a)
    received(b, 'First:south, Second:north' + ', :north' * 4)
    require(view(b, 'shrunk', True)[:2] == ('-', '[0, 1, 2, 3, 4, 5]'), 'Stale page or editor after shrink')
    for i in range(5, 1, -1):
        press(b, 'ROW ' + str(i), 'DELETE')
    close(b)
    require(rows(game) == seven[:2] and pulse(game, yaw=180) == '"Second"', 'Wrong order after shrinking')
    require(matches(game, f'block {POS} {BLOCK}{{ListIndex:1}}'), 'Wrong restart index')
    return seven[:2]


def initial(work, artifact, port, cp, clients):
    results = {}
    with server(work, cp, 'share', port, clients=clients) as game:
        game.command('forceload add 0 0 31 15', 'to be force loaded')
        prepare_entity_chunk(game, POS)
        game.command('fill 0 79 0 31 79 15 stone', 'Successfully filled')
        with client_session(work, artifact, port, game, 'SWITCHER') as a:
            game.command('tp TlmTest ' + OWNER, 'Teleported')
            results['flat-storage'] = setup(game, a)
            with client_session(work, artifact, port, game, 'SWITCHER_GUEST') as b:
                game.command('tp TlmGuest 17.5 80 8.5 90 20', 'Teleported')
                press(b, 'EMPTY_SLOT')
                results['unselected'] = share(game, a, b, 'Control', False)
                results['guest-view'] = share(game, a, b, 'OwnerEdit', True)
                results['owner-view'] = share(game, b, a, 'GuestEdit', True)
                press(a, 'OPEN', 'ROW 0', 'FAST Quick')
                view(a, 'fast-save', True)
                results['same-tick'] = single(game) == 'Quick'
                close(a)
                print('Control and two-way checks:', results)
                require(all(results.values()), f'Lost switcher edits: {results}')
                return editing(game, a, b)


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'switcher-')
    api, = (work / 'server/mods').glob('fabric-api-*.jar')
    build_probe(work, [*fabric('client'), *client_runtime()[1]], api, artifact, extra_mixins=('SwitcherSyncMixin',))
    with TestClients() as clients:
        expected = initial(work, artifact, port, cp, clients)
        with server(work, cp, 'reload', port, clients=clients) as game:
            prepare_entity_chunk(game, POS)
            require(rows(game) == expected and matches(game, f'block {POS} {BLOCK}{{ListIndex:1}}'), 'Lost switcher on restart')
            require('"touhou_little_maid:storage_data"' not in block_data(game), 'Stale nested data after restart')
            with client_session(work, artifact, port, game, 'SWITCHER') as a, \
                    client_session(work, artifact, port, game, 'SWITCHER_GUEST') as b:
                game.command('tp TlmTest ' + OWNER, 'Teleported')
                game.command('tp TlmGuest 17.5 80 8.5 90 20', 'Teleported')
                press(b, 'EMPTY_SLOT')
                for client, index, field in ((a, 0, 'First:south'), (b, 1, 'Second:north')):
                    press(client, 'OPEN', f'ROW {index}')
                    require(view(client, 'reload', True) == (field, '[0, 1]', '[First:south, Second:north]'), 'Wrong reloaded view')
                close(b)
                close(a)
                require(rows(game) == expected and pulse(game, expected[0][2], RIGHT, 0) == '"First"', 'Wrong reloaded pulse')
        require((clients.sessions, len(clients.players)) == (4, 2), 'Expected two reused clients')
    print('PASS: bind, pickup, replace, two-way sharing, same-tick save/switch, model, yaw, draft, shrink, restart, 4 sessions/2 clients')


if __name__ == '__main__':
    run()
