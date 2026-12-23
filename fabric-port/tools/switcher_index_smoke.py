"""Characterize Forge's cursor after list edits. Matching the reference is not a usability verdict."""

import argparse

from smoke import (build_probe, client_runtime, client_session, entity_data, fabric, prepare_server, require, server, verify)
from switcher_smoke import (BACK, BLOCK, LEFT, MODES, POS, POWER, PROFILE, RIGHT, UID, block_data, check_maid, index,
                            matches, mode_list, put, ready)
from switcher_view_smoke import OWNER, close, press, view

TWO = MODES[:2]
LAST = ('izayoi_sakuya', 'Seven', 'east', 270)
SEVEN = TWO + tuple(('hakurei_reimu', f'Spare{i}', 'north', 180) for i in range(3, 7)) + (LAST,)


def observe(game, label, modes, cursor, applied, powered=False):
    # The active maid can intentionally differ from both the saved cursor and all remaining rows.
    raw = block_data(game)
    require('InfoList: ' in raw and (modes or 'InfoList: []' in raw) and 'storage_data' not in raw,
            f'{label}: missing list or nested storage: {raw}')
    value = index(raw, modes)
    require(f'Powered: {int(powered)}b' in raw, f'{label}: unexpected power: {raw}')
    check_maid(game, f'{label} rows={len(modes)} powered={powered}', value, applied)
    require(value == cursor, f'{label}: expected reference cursor {cursor}, got {value}')


def block_data_at(game, pos):
    return game.command(f'data get block {pos}', r'has the following block data: (.*)')[1]


def pulse(game, label, side, modes, cursor, applied):
    put(game, side, POWER)
    observe(game, label, modes, cursor, applied, True)
    put(game, side, 'air')
    require(matches(game, f'block {POS} {BLOCK}{{ListIndex:{cursor},Powered:0b}}'), f'{label}: bad falling edge')


def replace_list(game, modes):
    # Pure-server control only. Never set the cursor or power with a data command.
    game.command(f'data merge block {POS} {{InfoList:{mode_list(modes)}}}', 'Modified block data')


def start(game):
    game.command('forceload add 0 0 31 15', 'to be force loaded')
    ready(game)
    game.command('fill 0 79 0 31 79 15 stone', 'Successfully filled')
    game.command('summon touhou_little_maid:maid 12.25 80 6.25 '
                 f'{{Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b,UUID:{UID}}}', 'Summoned new')
    put(game, POS, f'{BLOCK}[facing=north]{{InfoList:{mode_list(SEVEN)},EntityUuid:{UID}}}')
    raw = block_data(game)
    require(index(raw, SEVEN) == 0 and 'Powered: 0b' in raw, 'Expected fresh low seven-row fixture')
    put(game, RIGHT, POWER)
    observe(game, 'right wrap before deletion', SEVEN, 6, LAST, True)


def right_after_shrink(game):
    observe(game, 'shrunk while high', TWO, 6, LAST, True)
    put(game, BACK, 'stone')
    observe(game, 'neighbor update while high', TWO, 6, LAST, True)
    put(game, RIGHT, 'air')
    observe(game, 'shrunk falling edge', TWO, 6, LAST)
    for cursor in (5, 4, 3, 2):
        pulse(game, 'right after shrink', RIGHT, TWO, cursor, LAST)
    pulse(game, 'first in range', RIGHT, TWO, 1, TWO[1])
    pulse(game, 'normal reverse', RIGHT, TWO, 0, TWO[0])


def controls(game):
    replace_list(game, SEVEN)
    pulse(game, 'valid before shrink', LEFT, SEVEN, 1, TWO[1])
    replace_list(game, TWO)
    observe(game, 'valid after shrink', TWO, 1, TWO[1])
    pulse(game, 'valid reverse', RIGHT, TWO, 0, TWO[0])
    replace_list(game, SEVEN)
    pulse(game, 'seventh before low edit', RIGHT, SEVEN, 6, LAST)
    replace_list(game, TWO)
    observe(game, 'shrunk while low', TWO, 6, LAST)
    pulse(game, 'left after shrink', LEFT, TWO, 0, TWO[0])
    replace_list(game, ())
    pulse(game, 'empty right', RIGHT, (), -1, TWO[0])
    pulse(game, 'empty left', LEFT, (), 0, TWO[0])
    pulse(game, 'empty before restart', RIGHT, (), -1, TWO[0])


def restored(game):
    observe(game, 'empty after low restart', (), -1, TWO[0])
    replace_list(game, TWO)
    observe(game, 'restore two', TWO, -1, TWO[0])
    pulse(game, 'right after restore', RIGHT, TWO, 1, TWO[1])
    pulse(game, 'return to zero', RIGHT, TWO, 0, TWO[0])
    replace_list(game, ())
    pulse(game, 'empty again', RIGHT, (), -1, TWO[0])
    # Use a distinct first row so a no-op cannot look like a successful left pulse.
    reversed_rows = TWO[::-1]
    replace_list(game, reversed_rows)
    observe(game, 'restore reversed', reversed_rows, -1, TWO[0])
    pulse(game, 'left after restore', LEFT, reversed_rows, 0, TWO[1])
    unbound = '21 80 8'
    put(game, unbound, f'{BLOCK}[facing=north]{{InfoList:{mode_list(TWO)}}}')
    put(game, '22 80 8', POWER)
    raw = block_data_at(game, unbound)
    require(f'id: "{BLOCK}"' in raw and 'ListIndex: 0' in raw and 'Powered: 1b' in raw
            and 'EntityUuid:' not in raw, 'Unbound switcher advanced or bound: ' + raw)
    require(entity_data(game, PROFILE) == f'"touhou_little_maid:{TWO[1][0]}"',
            'Unbound switcher changed the active maid')


def client_edit(work, artifact, port, game):
    # No data merge in this run: a single survival client removes rows with the actual widgets.
    game.command('tick unfreeze', 'The game is running normally')
    with client_session(work, artifact, port, game, 'SWITCHER') as client:
        game.command('tp TlmTest ' + OWNER, 'Teleported')
        press(client, 'EMPTY_SLOT', 'OPEN', 'NEXT', 'ROW 6')
        require(view(client, 'index-seven', True)[:2] == ('Seven:east', '[6]'), 'Missing last row')
        press(client, 'DELETE')
        for i in range(5, 1, -1):
            press(client, f'ROW {i}', 'DELETE')
        observe(game, 'unsaved deletion', SEVEN, 6, LAST, True)
        close(client)
        observe(game, 'saved via Esc', TWO, 6, LAST, True)
        press(client, 'OPEN', 'ROW 1')
        require(view(client, 'index-two', True) == ('Beta:west', '[0, 1]', '[Alpha:south, Beta:west]'),
                'Reopened view disagrees with server')
        close(client)
        right_after_shrink(game)


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--client', action='store_true', help='use GUI deletion instead of the server controls')
    with_client = parser.parse_args().client
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'switcher-')
    if with_client:
        api, = (work / 'server/mods').glob('fabric-api-*.jar')
        build_probe(work, [*fabric('client'), *client_runtime()[1]], api, artifact)
        with server(work, cp, 'delete', port) as game:
            start(game)
            client_edit(work, artifact, port, game)
    else:
        with server(work, cp, 'shrink', port) as game:
            start(game)
            replace_list(game, TWO)
            observe(game, 'before high restart', TWO, 6, LAST, True)
        with server(work, cp, 'high', port) as game:
            ready(game)
            require(matches(game, f'block {RIGHT} {POWER}') and matches(game, f'block {LEFT} air'), 'Power changed')
            right_after_shrink(game)
            controls(game)
        with server(work, cp, 'low', port) as game:
            ready(game)
            require(all(matches(game, f'block {side} air') for side in (LEFT, RIGHT)), 'Unexpected power source')
            restored(game)
    print('OBSERVED reference cursor behavior:', 'GUI deletion' if with_client else 'server load/controls/restarts',
          '— four right pulses after shrinking had no corresponding row')


if __name__ == '__main__':
    run()
