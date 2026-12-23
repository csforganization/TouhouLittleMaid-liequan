"""Shift-click real gallery buttons in private Xvfb; compare normal and block-backed model previews."""

from contextlib import contextmanager

from PIL import Image, ImageChops

from shared_block_smoke import screens, switcher
from smoke import (TestClients, client_session, entity_data, entity_data_for, prepare_entity_chunk, prepare_server,
                   require, server, verify)
from switcher_smoke import POS, PROFILE, UID, put
from switcher_view_smoke import OWNER, close, press, rows, single, view


def preview(client, label, source):
    client.send('DETAILS')
    client.expect(f'TLM_DETAILS from={source} shift=true$', 15)
    model = client.expect(r'TLM_SWITCH model (\S+)$', 15)[1]
    client.expect('TLM_SWITCH input DETAILS$', 15)
    expected = 'ChairModelDetailsGui' if source == 'ChairModelGui' else 'MaidModelDetailsGui'
    require(screens([client], label, 'here', capture=True) == [expected], 'No details view')
    return model


def back(client, label):
    client.send('RETURN')
    row = client.expect(r'TLM_DETAILS returned=(\w+) same=(true|false) shift=false$', 15)
    client.expect('TLM_SWITCH input RETURN$', 15)
    require(screens([client], label, 'here') == [row[1]], 'Return result changed')
    return row[1], row[2] == 'true'


def exercise_preview(client, label, command, expected='MaidModelDetailsGui'):
    press(client, command)
    require(screens([client], label, 'here', capture=True) == [expected], f'{command} left details')


def check_images(directory):
    # No labels, FPS, buttons or tooltips inside the sampled rectangle at 960x720, GUI scale 2.
    def frame(label):
        with Image.open(directory / (label + '.png')) as im:
            require(im.size == (960, 720), 'Unexpected test resolution')
            return im.convert('RGB').crop((280, 112, 948, 675))

    def bounds(label):
        light = frame(label).convert('L').point(lambda value: 255 if value > 65 else 0)
        count, box = light.histogram()[255], light.getbbox()
        print('PREVIEW pixels', label, count, box, flush=True)
        require(count > 500 and box is not None, f'Empty preview: {label}')
        return box

    for label in ('maid-preview', 'switch-preview', 'away-preview', 'removed-preview', 'chair-preview', 'chair-rider'):
        bounds(label)
    x0, y0, x1, y1 = bounds('no-floor')
    a, b, c, d = bounds('pan')
    require(abs((a+c-x0-x1)/2 - 80) < 10 and abs((b+d-y0-y1)/2 + 32) < 10, 'Wrong GUI pan units')
    zoom = bounds('zoom')
    require(zoom[3]-zoom[1] > (d-b)*1.12, 'Mouse wheel did not enlarge the model')
    for before, after in [('zoom', 'rotate'), ('rotate', 'floor'), ('floor', 'mounted'), ('chair-preview', 'chair-rider')]:
        diff = ImageChops.difference(frame(before), frame(after)).convert('L')
        changed = sum(diff.histogram()[24:])
        print('PREVIEW changed', before, after, changed, flush=True)
        require(changed > 350, f'No visible change between {before} and {after}')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'switcher-')
    with TestClients() as clients, server(work, cp, 'details', port, clients=clients) as game:
        game.command('forceload add 0 0 31 15', 'to be force loaded')
        prepare_entity_chunk(game, POS)
        game.command('fill 0 79 0 31 79 15 stone', 'Successfully filled')
        switcher(game, 'Seed')

        @contextmanager
        def connect():
            with client_session(work, artifact, port, game, 'SWITCHER') as player:
                game.command('tp TlmTest ' + OWNER, 'Teleported')
                press(player, 'EMPTY_SLOT')
                yield player

        with connect() as client:
            owner = entity_data_for(game, 'TlmTest', 'UUID')
            game.command('summon touhou_little_maid:maid 13.5 80 6.5 '
                         f'{{Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b,Owner:{owner},UUID:{UID}}}', 'Summoned new')
            original = entity_data(game, PROFILE)
            press(client, 'MAID_OPEN', 'MAID_SKIN')
            preview(client, 'maid-preview', 'MaidModelGui')
            exercise_preview(client, 'no-floor', 'FLOOR')
            exercise_preview(client, 'pan', 'PAN 40 -16')
            exercise_preview(client, 'zoom', 'ZOOM')
            exercise_preview(client, 'rotate', 'ROTATE 35 -25')
            exercise_preview(client, 'floor', 'FLOOR')
            exercise_preview(client, 'mounted', 'SIDE 3')
            normal = back(client, 'maid-return')
            require(normal[0] == 'MaidModelGui', 'Wrong ordinary picker')
            press(client, 'BACK_TO_MAID', 'MAID_CLOSE', 'CLOSED')
            require(entity_data(game, PROFILE) == original, 'Preview changed the live model')
            press(client, 'OPEN', 'ROW 0', 'NAME Draft', 'TURN', 'SKIN')
            model = preview(client, 'switch-preview', 'ModelSwitcherModelGui')
            returned = back(client, 'switch-return')
            require(single(game) == 'Seed', 'Read-only preview wrote to switcher')
            print('DETAILS return control', normal, 'switcher', returned, flush=True)
            if returned[0] == 'ModelSwitcherModelGui':
                press(client, 'PICK')
                require(view(client, 'draft-return', True) == ('Draft:east', '[0]', '[Seed:north]'), 'Lost draft or live edit')
                require(single(game) == 'Seed', 'Draft escaped before save')
                press(client, 'SAVE')
                close(client)
                require(rows(game) == [('Draft', 'east', model)], 'Saved a different row')
            game.command('summon touhou_little_maid:chair 17.5 80 6.5 {UUID:[I; 0, 0, 0, 6503]}', 'Summoned new')
            chair = '@e[type=touhou_little_maid:chair,limit=1]'
            initial = entity_data_for(game, chair, 'model_id')
            press(client, 'CHAIR_OPEN')
            preview(client, 'chair-preview', 'ChairModelGui')
            exercise_preview(client, 'chair-rider', 'SIDE 0', 'ChairModelDetailsGui')
            seat = back(client, 'chair-return')
            press(client, 'CHAIR_CLOSE', 'CLOSED')
            require(entity_data_for(game, chair, 'model_id') == initial, 'Preview changed the real chair')
        saved = rows(game)
        with connect() as client:
            press(client, 'OPEN', 'ROW 0', 'NAME Unsent', 'SKIN')
            preview(client, 'away-preview', 'ModelSwitcherModelGui')
            game.command('tp TlmTest 29.5 80 8.5', 'Teleported')
            far = screens([client], 'away-preview-result', 'far', capture=True)
            require(rows(game) == saved, 'Moving away wrote a draft')
        with connect() as client:
            press(client, 'OPEN', 'ROW 0', 'NAME Unsent', 'SKIN')
            preview(client, 'removed-preview', 'ModelSwitcherModelGui')
            put(game, POS, 'air replace')
            gone = screens([client], 'removed-preview-result', 'gone', capture=True)
            switcher(game, 'New')
            replaced = screens([client], 'new-switcher', 'here')
            require(single(game) == 'New', 'Removed editor affected new switcher')
            require(entity_data(game, 'UUID') == UID and entity_data(game, 'Owner') == owner
                    and entity_data(game, PROFILE) == original, 'Live maid changed during previews')
            if replaced == ['none']:
                press(client, 'OPEN', 'ROW 0', 'NAME Unsent', 'SKIN')
                preview(client, 'spectator-preview', 'ModelSwitcherModelGui')
                game.command('gamemode spectator TlmTest', 'game mode to Spectator')
                require(screens([client], 'spectator', 'here', capture=True) == ['none'], 'Spectator kept the editor')
                game.command('gamemode survival TlmTest', 'game mode to Survival')
                require(single(game) == 'New', 'Changing game mode saved a draft')
                press(client, 'OPEN', 'ROW 0')
                require(view(client, 'reopened') == ('New:north', '[0]', '[New:north]'), 'Failed to reopen safely')
                close(client)
        print('DETAILS invalidated', far, gone, replaced, 'stored before replacement', saved, flush=True)
    require(clients.sessions == 3 and len(clients.players) == 1, 'Unexpected client restart')
    require(normal == ('MaidModelGui', True) and seat == ('ChairModelGui', True), 'Wrong picker instance')
    require(returned == ('ModelSwitcherModelGui', True) and far == gone == replaced == ['none'],
            'Lost originating switcher or retained invalid details')
    check_images(client.cwd / 'screenshots')
    print('PASS: Shift details, original picker, private draft until save, invalidation, spectator, maid and chair previews')


if __name__ == '__main__':
    run()
