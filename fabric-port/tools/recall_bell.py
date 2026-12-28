"""Single-use owner recall through a real unprivileged client, with both hands and persistent storage."""
import argparse
import re
import shutil
import time
import tomllib
from contextlib import nullcontext

from PIL import Image, ImageChops

from compat_smoke import CLOTH
from pinyin_search import client_mod
from settings_screen import act
from smoke import (HAND, POWER, build_probe, client_session, entity_data_for, inventory_count, prepare_entity_chunk,
                   prepare_server, require, server, verify)

BELL = 'touhou_little_maid:recall_bell'
PHOTO = 'touhou_little_maid:photo'
OFF = HAND.replace('mainhand', 'offhand')
FAR = '2050 80 2050'
NETHER = 'execute in minecraft:the_nether run '
NAMES = ('雪见', '朝雾', '星野', '月影', '红叶', '琉璃', '桑葚', '春雪')


def probe(game, code):
    status = game.command('tlm_bell_' + code, r'TLM_BELL (PASS|FAIL) (.*)')
    require(status[1] == 'PASS' and status[2] == code, status[0])


def equip(game, hand):
    game.command(HAND + (BELL if hand == 'MAIN' else 'stick'), 'Replaced')
    game.command(OFF + (BELL if hand == 'OFF' else 'feather'), 'Replaced')
    require(inventory_count(game, BELL) == 1, 'Wrong bell count')


def open_bell(client, hand, count, *, selected=True):
    act(client, 'BELL ' + hand + ' recall_bell', f'BROWSE 3 {count} 0 ' + ('0 -1 5' if selected else '-1 -1 -1'), 'BELL_SCOPE')


def choose(client, i):
    name = NAMES[i]
    slots = 5 if i == 0 else 0 if i == 4 else 1
    act(client, 'FIND ' + name, f'FILTERED {name} 1 {name}', 'HIT ' + name, f'BROWSE 3 1 0 0 -1 {slots}',
        'HIT 召回为照片', f'BROWSE 3 1 0 0 -2 {slots}')


def assert_kept(game):
    require(inventory_count(game, BELL) == 1 and inventory_count(game, PHOTO) == 0, 'Lost bell or duplicated photo')


def balance(game, client, limit, expected):
    require(entity_data_for(game, 'TlmTest', POWER) == f'{float(expected)}f', f'Expected {expected} P on server')
    act(client, f'BELL_POWER {limit} {expected}')


def fill(game, client, limit, points=None):
    value = limit if points is None else points
    game.command(f'tlm power set TlmTest {value}', 'power point has changed')
    balance(game, client, limit, value)


def server_limit(game, client, port):
    settings = game.cwd / 'config/touhoulittlemaid-liequan-server.toml'
    baseline = tomllib.loads(settings.read_text())
    require(baseline['PlayerPowerLimit'] == 5, 'Wrong server default')
    fill(game, client, 5, 4.75)
    game.command('op TlmTest', 'Made TlmTest a server operator')
    act(client, 'TREE op', 'ADMIN', 'CHECK power_limit 5.0', 'SHOWN power_limit', 'LAYOUT 480 360',
        'SNAP admin_power', 'BAD power_limit 0', 'BAD power_limit -1', 'BAD power_limit NaN',
        'BAD power_limit 1000.1', 'CHECK_SAVE false false', 'EDIT power_limit 0.01', 'CHECK_SAVE true false',
        'EDIT power_limit 1000.0', 'QUERY PlayerPowerLimit', 'SHOWN power_limit', 'CLICK 重置',
        'CHECK power_limit 5.0', 'CLICK +', 'CHECK power_limit 5.5', 'EDIT power_limit 8.0', 'SAVE')
    client.expect('TLM_SETTINGS msg panel.touhou_little_maid.saved')
    balance(game, client, 8, 4.75)
    fill(game, client, 8, 7.75)
    act(client, 'ADMIN', 'CHECK power_limit 8.0', 'EDIT power_limit 2.5', 'CLICK 改动',
        'SHOWN power_limit', 'POWER_WARNING 2.5', 'LAYOUT 480 360', 'SNAP admin_trim',
        'SCALE 3', 'LAYOUT 320 240', 'SHOWN power_limit', 'CHECK power_limit 2.5',
        'POWER_WARNING 2.5', 'SNAP admin_trim_small', 'SCALE 2', 'LAYOUT 480 360', 'SAVE')
    client.expect('TLM_SETTINGS msg panel.touhou_little_maid.saved')
    balance(game, client, 2.5, 2.5)
    act(client, 'ADMIN', 'CHECK power_limit 2.5', 'QUERY 上限', 'SHOWN power_limit',
        'QUERY PlayerPowerLimit', 'CLICK 重置', 'CHECK power_limit 5.0', 'SAVE')
    client.expect('TLM_SETTINGS msg panel.touhou_little_maid.saved')
    balance(game, client, 5, 2.5)
    # A different operator changes the cap while our window is still editing the old one.
    # A stale reduction must not trim the balance, even momentarily.
    act(client, 'ADMIN', 'EDIT power_limit 1.5')
    probe(game, 'global8')
    balance(game, client, 8, 2.5)
    act(client, 'SAVE')
    client.expect('TLM_SETTINGS msg panel.touhou_little_maid.conflict')
    balance(game, client, 8, 2.5)
    probe(game, 'global5')
    balance(game, client, 5, 2.5)
    print('PASS stale OP limit rejected without trimming the balance')
    act(client, 'ADMIN', 'EDIT power_limit 1.5')
    game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
    act(client, 'TREE user', 'SAVE')
    client.expect('TLM_SETTINGS msg panel.touhou_little_maid.expired')
    balance(game, client, 5, 2.5)
    require(tomllib.loads(settings.read_text()) == baseline, 'Other settings changed')
    print('PASS OP global P limit 5 -> 8 -> 2.5 -> reset 5, invalid fields and deop, only excess removed')
    probe(game, 'global8')
    fill(game, client, 8, 7.75)
    game.command('kick TlmTest tlm_limit_rejoin', 'TlmTest left the game')
    probe(game, 'offline')
    client.send(f'BELL_REJOIN {port}')
    client.expect(rf'Connecting to 127\.0\.0\.1, {port}\b')
    game.expect('TlmTest joined the game')
    act(client, 'TREE user')
    balance(game, client, 2.5, 2.5)
    probe(game, 'global5')
    balance(game, client, 5, 2.5)
    print('PASS one client rejoined with offline balance 7.75 reduced to 2.5 and no refill on raise')


def short_balance(game, client):
    for value, cap, shot in ((4.99, 5, 'bell_short'), (5, 8, 'bell_cost')):
        fill(game, client, 5, value)
        open_bell(client, 'MAIN', 7)
        choose(client, 1)
        if cap == 8:
            # The confirmation window was opened with a full bar and must update in place.
            act(client, 'BELL_COST true')
            probe(game, 'global8')
        balance(game, client, cap, value)
        act(client, 'BELL_COST false', 'SNAP ' + shot)
        if cap == 8:
            fill(game, client, cap)
            act(client, 'BELL_COST true', 'SNAP bell_refilled')
            fill(game, client, cap, value)
            act(client, 'BELL_COST false')
        # An out-of-date client can still have a confirmation in flight.
        act(client, 'BELL_WATCH 0 - 0', 'BELL_TRY 8 0')
        client.expect('TLM_SETTINGS msg panel.touhou_little_maid.result.no_power')
        act(client, 'IN_HAND MAIN recall_bell', 'BELL_END')
        assert_kept(game)
        balance(game, client, cap, value)
    print('PASS short balance and live cap change: no photo, debit, loss or success effect')


def respawn_limit(game, client):
    # Reuse the owner's connection after the last photo has been put away. Both the
    # private limit and the balance must reach the replacement player on the client.
    # The seven photos are in their verification barrel. Remove only the player's
    # ballast now so restored maids cannot pick it up after the non-keep death.
    require(inventory_count(game, PHOTO) == 0 and inventory_count(game, BELL) == 0, 'Unstored recall item')
    game.command('clear TlmTest minecraft:stone', 'Removed 2240')
    game.command('clear TlmTest minecraft:stick', 'Removed 1')
    probe(game, 'limit8')
    fill(game, client, 8, 7.75)
    game.send('spawnpoint TlmTest 8 80 10')
    game.command('scoreboard objectives add deaths deathCount', 'Created new objective')
    game.command('gamerule minecraft:immediate_respawn true', 'immediate_respawn.*true')
    for n, (keep, expected) in enumerate(((True, 7.75), (False, 6.75)), 1):
        # Health and attachments arrive before the client acknowledges the new
        # level. Until that acknowledgment even /kill can report a false success.
        deadline = time.monotonic() + 60
        while game.command('tlm_bell_loaded', r'TLM_BELL ready=(true|false)')[1] != 'true':
            require(time.monotonic() < deadline, 'Player still protected while loading')
            time.sleep(0.25)
        flag = str(keep).lower()
        game.command('gamerule minecraft:keep_inventory ' + flag, 'keep_inventory.*' + flag)
        game.command('kill TlmTest', 'Killed TlmTest')
        game.command('scoreboard players get TlmTest deaths', rf'TlmTest has {n} \[deaths\]')
        deadline = time.monotonic() + 30
        while entity_data_for(game, 'TlmTest', 'Health') != '20.0f':
            require(time.monotonic() < deadline, 'Player did not respawn')
            time.sleep(0.25)
        require(entity_data_for(game, 'TlmTest', '"fabric:attachments"."touhou_little_maid:power_limit"') == '8.0f',
                'Lost player limit on death')
        balance(game, client, 8, expected)
    probe(game, 'limit5')
    balance(game, client, 5, 5)
    print('PASS 8 P maximum survived both respawns, charged death loss once, reset to default clamped balance')


def pixels(work, observer):
    def crop(name, box):
        with Image.open(work / 'bell/screenshots' / ('bell' + name + '.png')) as im:
            require(im.size == (960, 720), str(im.size))
            return im.convert('RGB').crop(box)

    icon = (46, 68, 78, 100)
    base = crop('', icon)
    differences = [ImageChops.difference(base, crop(suffix, icon)) for suffix in ('_shift', '_swing')]
    moved = max(sum(n for n, color in difference.getcolors(1024) if color != (0, 0, 0)) for difference in differences)
    require(moved > 8, f'Static bell icon ({moved} pixels)')
    print('PASS animated bell icon, changed pixels', moved)

    # Keep the hotbar, chat, held items and the player model outside the two side bands.
    def highlights(image):
        colors = image.convert('RGB').getcolors(image.width * image.height)
        gold = sum(n for n, (r, g, b) in colors if r > 205 and g > 145 and g - b > 60)
        jade = sum(n for n, (r, g, b) in colors if g > 196 and b > 169 and g - r > 67)
        return gold, jade

    def sides(image):
        return tuple(sum(pair) for pair in zip(highlights(image.crop((270, 219, 414, 604))),
                                               highlights(image.crop((546, 219, 690, 604)))))

    # Reject stale confirmation frames and check the sprite in the shoulder region, away
    # from the hand, before retaining a real, unmodified screenshot from each short burst.
    def choose_frame(name, early, first):
        camera = 'first' if first else name
        directory = work / 'bell/screenshots'
        options = []
        for path in sorted(directory.glob('bell_' + camera + '_frame_*.png')):
            age = int(path.stem.rsplit('_', 1)[1])
            if early != (age <= 12):
                continue
            with Image.open(path) as shot:
                rgb = shot.convert('RGB')
            colors = rgb.crop((180, 155, 710, 516)).getcolors(960 * 720)
            if sum(n for n, (r, g, b) in colors if r > 212 and g > 195 and b > 150) > 12000:
                continue
            # In first person the bell starts just below the shoulder and rises into the
            # photo. Include that lower arc, and use the same visibility test as below.
            icon = rgb.crop((739, 288, 873, 521) if first else (315, 322, 431, 427))
            if first:
                bright = highlights(icon)
                if early and bright[0] <= 80 or not early and bright[1] <= 35:
                    continue
            colors = icon.getcolors(icon.width * icon.height)
            gold = sum(n for n, (r, g, b) in colors if r > 173 and g > 101 and g - b > 44 and r - g > 17)
            jade = sum(n for n, (r, g, b) in colors if g > 150 and b > 134 and g - r > 35 and b - r > 20)
            amount = gold - jade if early else jade - gold
            if amount > (120 if first else 45):
                options.append((amount, sum(sides(rgb)), path))
        require(options, 'No world frame with the expected sprite for ' + name)
        pixels, stars, path = max(options)
        shutil.copyfile(path, directory / ('bell_' + name + '.png'))
        print('TLM_BELL frame', name, path.name, 'sprite contrast', pixels, 'side pixels', stars)

    for key in ('flash', 'photo', 'hidden', 'first', 'first_photo'):
        choose_frame(key, key in ('flash', 'first'), key.startswith('first'))
    values = {k: sides(crop('_' + k, (0, 0, 960, 720))) for k in ('flash', 'photo', 'hidden', 'done')}
    if observer:
        with Image.open(work / 'guest/screenshots/bell_guest.png') as shot:
            values['guest'] = sides(shot)
    first = [highlights(crop('_' + k, (624, 196, 921, 552))) for k in ('first', 'first_photo')]
    print('TLM_BELL world pixels', values, 'first person', first)
    require(values['done'] == (0, 0), 'Lingering world particles')
    require(all(sum(colors) >= 42 for k, colors in values.items() if k != 'done'), 'Missing visible world particles')
    require(first[0][0] > 80 and first[1][1] > 35, 'First-person bell or photo outside the viewport')
    print('PASS first and third person, world particles, F1 and expiry')


def exchange(game, client, guest, record):
    origin = '8.5 80 11.5 180 0'
    game.command('tp TlmTest ' + origin, 'Teleported')
    game.command('time set 13150', 'Set minecraft:overworld')
    game.command('time pause', 'Paused clock')
    game.command('setblock 8 81 10 minecraft:light[level=15]', 'Changed the block')
    if guest:
        game.command('tp TlmGuest 8.5 80 6.5 0 8', 'Teleported')
        act(guest, 'TREE user', 'BELL_STYLE guest')
    for i in (6, 5, 4, 3, 2, 1, 0):
        hand = 'MAIN' if i % 2 else 'OFF'
        equip(game, hand)
        limit = {6: 8, 5: 2.5}.get(i, 5)
        if i in (5, 4):
            probe(game, 'global25' if i == 5 else 'global5')
        fill(game, client, limit)
        open_bell(client, hand, 7)
        choose(client, i)
        style, expected, shot, frame = {
            6: ('front', 38, 'bell_flash', 4),
            5: ('fewer', 20, 'bell_first', 4),
            4: ('hidden', 38, 'bell_hidden', 16),
            3: ('off', 0, '-', 0),
            2: ('minimal', 0, '-', 0),
            1: ('clip', 38, 'clip' if record else 'bell_reveal', 1 if record else 16),
            0: ('front', 38, 'bell_photo', 16),
        }[i]
        if guest:
            if i == 4:
                game.command('fill 35 79 10 37 79 12 stone', 'Successfully filled')
                game.command('tp TlmGuest 36.5 80 11.5 90 8', 'Teleported')
            if i == 3:
                game.command('tp TlmGuest 8.5 80 6.5 0 8', 'Teleported')
            if i == 1:
                act(guest, 'BELL_STYLE minimal')
            act(guest, 'BELL_WATCH ' + {6: '38 bell_guest 16', 5: '38 - 0', 3: '38 - 0'}.get(i, '0 - 0'))
        act(client, 'BELL_STYLE ' + style, f'BELL_WATCH {expected} {shot} {frame}')
        if i == 5:
            act(client, 'SNAP bell_recall')
        # Space out the ticks for screenshot passes on software-rendered clients. The
        # other transactions run at the normal rate. Keep the number of effect ticks intact.
        slow = i in (6, 5, 4, 0)
        if slow:
            game.command('tick rate 4', 'Set the target tick rate to 4')
        act(client, 'BELL_DOUBLE' if i == 6 else 'HIT 确认召回', 'IN_HAND ' + hand + ' photo')
        if i == 5:
            game.command('tp TlmTest 9.5 80 11.5 180 0', 'Teleported')
        if guest and i == 3:
            act(guest, 'BELL_ACTIVE')
            game.command('effect give TlmTest invisibility 30 0 true', 'Applied')
        act(client, 'BELL_END moving' if i == 5 else 'BELL_END')
        if guest:
            act(guest, {5: 'BELL_END moving', 3: 'BELL_END interrupted'}.get(i, 'BELL_END'))
        if slow:
            game.command('tick rate 20', 'Set the target tick rate to 20')
        if i == 5:
            game.command('tp TlmTest ' + origin, 'Teleported')
        if i == 2 and guest:
            game.command('effect clear TlmTest invisibility', 'Removed')
        if i == 1:
            act(client, 'FIELD_SNAP bell_done')
        require(inventory_count(game, PHOTO) == 1 and inventory_count(game, BELL) == 0, 'Not an exact exchange')
        require(inventory_count(game, 'minecraft:stone') == 2240, 'Displaced inventory')
        balance(game, client, limit, 0)
        probe(game, 'take' + str(i))
    if guest:
        print('PASS nearby observer, visible source, range, movement and separate settings')
    print('PASS world particles, F1, reduced, minimal, disabled, full inventory, both hands, active, cross-dimension, '
          'stored, slab, photo, film and unloaded')


def run(plain=False, record=False, observer=False, kitchen_ysm=False):
    artifact = verify()
    search = () if plain else (client_mod(),)
    if kitchen_ysm:
        require(not observer, 'The shared kitchen session uses exactly one player')
        import cooking_hands
        from jei_transfer_smoke import check_altar_pages
        work, port, cp, extras = cooking_hands.prepare_session(artifact, True, bell=True, client_extras=search)
    else:
        work, port, cp = prepare_server(artifact, 'recall-bell-')
        mods = work / 'server/mods'
        api, = mods.glob('fabric-api-*.jar')
        build_probe(work / 'server', cp, api, artifact, 'RecallBellProbe', server_side=True)
        shutil.copyfile(work / 'server/probe.jar', mods / 'bell-test.jar')
        extras = (CLOTH, *search)
    with server(work, cp, 'bell-test', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
        # Let the server generate the Nether before starting software rendering on slow machines.
        game.command(NETHER + 'forceload add 0 0', 'to be force loaded')
        probe(game, 'foreign')
        deadline = time.monotonic() + 90
        while game.command(NETHER + 'execute if loaded 8 80 8', 'Test passed|Test failed')[0] != 'Test passed':
            require(time.monotonic() < deadline, 'Nether entity chunk did not become ready')
            time.sleep(0.4)
        owner_probe = 'KitchenJeiProbe' if kitchen_ysm else 'SettingsProbe'
        with client_session(work, artifact, port, game, 'BELL', extras=extras, probe=owner_probe) as client:
            game.command('clear TlmTest', 'Removed|No items')
            server_limit(game, client, port)
            row = ('camera', 'film', 'photo', 'smart_slab_has_maid', 'servant_bell', 'recall_bell', 'trumpet',
                   'red_fox_scroll', 'white_fox_scroll', 'hakurei_gohei', 'sanae_gohei', 'power_point',
                   'inventory_astrolabe', 'scarlet_chef_hat', 'alice_doll', 'kappa_compass', 'magic_protect_bauble',
                   'ibuki_gourd')
            for i, name in enumerate(row):
                slot = ('hotbar.' if i < 9 else 'inventory.') + str(i % 9)
                game.command('item replace entity TlmTest ' + slot + ' with touhou_little_maid:' + name, 'Replaced')
            act(client, 'TREE user', 'BELL_INVENTORY', 'LAYOUT 480 360', 'SNAP bell_items', 'CLOSE')
            game.command('clear TlmTest', 'Removed')
            equip(game, 'MAIN')
            act(client, 'TREE user')
            act(client, 'BELL_STYLE all', 'IN_HAND MAIN recall_bell', 'FIELD_SNAP bell_held')
            equip(game, 'OFF')
            act(client, 'IN_HAND OFF recall_bell', 'BELL_STYLE all', 'FIELD_SNAP bell_left')
            equip(game, 'MAIN')
            open_bell(client, 'MAIN', 0, selected=False)
            act(client, 'SNAP bell_empty', 'CLOSE', 'IN_HAND MAIN recall_bell')
            assert_kept(game)
            game.command('forceload add 2050 2050', 'to be force loaded')
            prepare_entity_chunk(game, FAR)
            game.command('setblock ' + FAR + ' barrel', 'Changed the block')
            game.command(NETHER + 'fill 10 79 4 12 83 6 air', 'Successfully filled|No blocks were filled')
            probe(game, 'setup')
            game.command('forceload remove 2050 2050', 'Unmarked chunk')
            game.command('tick sprint 600', 'Sprint completed')
            probe(game, 'check')
            game.command('give TlmTest stone 2240', 'Gave')
            require(inventory_count(game, 'minecraft:stone') == 2240, 'Full inventory fixture')
            fill(game, client, 5)
            open_bell(client, 'MAIN', 8)
            act(client, 'BELL_STYLE all', 'LAYOUT 480 360', 'SNAP bell', 'BELL_SCOPE', 'BELL_SCOPE', 'SNAP bell_shift',
                'BELL_SCOPE', 'BELL_SCOPE', 'BELL_SCOPE', 'SNAP bell_swing',
                'HIT 钻石', 'BELL_SCOPE', 'HIT 背包', 'SCALE 3', 'LAYOUT 320 240',
                'SNAP bell_small', 'SCALE 2', 'ROLL left -1', 'BROWSE 3 8 6 -1 -1 -1', 'BELL_SCOPE', 'ROLL left 1',
                'BROWSE 3 8 0 -1 -1 -1', 'HIT 雪见', 'BROWSE 3 8 0 0 -1 5')
            # An owner page must reject management commands, also when the user is an OP.
            for action, index in ((1, 1), (6, -3), (6, -4), (6, -5), (6, 0), (8, 0)):
                act(client, f'BELL_TRY {action} {index}', 'BELL_NOTICE expired', 'BROWSE 3 8 0 0 -1 5')
            game.command('op TlmTest', 'Made TlmTest a server operator')
            act(client, 'TREE op', 'HIT 刷新', 'BROWSE 3 8 0 0 -1 5', 'BELL_TRY 1 0', 'BELL_NOTICE expired',
                'BELL_TRY 6 -4', 'BELL_NOTICE expired', 'FIND 禁用名字', 'FILTERED 禁用名字 0', 'BELL_SCOPE')
            game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
            act(client, 'TREE user')
            if not plain:
                act(client, 'FIND xj', 'FILTERED xj 1 雪见', 'FIND xuejian', 'FILTERED xuejian 1 雪见',
                    'BELL_SCOPE 禁用名字', 'HIT 雪见',
                    'BROWSE 3 1 0 0 -1 5', 'SNAP bell_search')
                print('PASS client JECh full pinyin and initials in the owner recall list')
            choose(client, 3)
            act(client, 'LAYOUT 480 360', 'SNAP bell_check', 'BELL_WATCH 0 - 0', 'HIT 取消', 'BROWSE 3 1 0 0 -1 1',
                'CLOSE', 'IN_HAND MAIN recall_bell', 'BELL_END')
            assert_kept(game)
            balance(game, client, 5, 5)
            open_bell(client, 'MAIN', 8)
            choose(client, 1)
            game.command(HAND + 'apple', 'Replaced')
            act(client, 'BELL_WATCH 0 - 0', 'HIT 确认召回', 'IN_HAND MAIN apple', 'TREE user', 'BELL_END')
            require(inventory_count(game, PHOTO) == 0 and inventory_count(game, 'minecraft:apple') == 1, 'Replaced wrong hand')
            balance(game, client, 5, 5)
            equip(game, 'MAIN')
            open_bell(client, 'MAIN', 8)
            choose(client, 7)
            probe(game, 'transfer')
            act(client, 'BELL_WATCH 0 - 0', 'HIT 确认召回', 'IN_HAND MAIN recall_bell', 'TREE user', 'BELL_END')
            assert_kept(game)
            balance(game, client, 5, 5)
            short_balance(game, client)
            print('PASS bell: owner-only rows, pagination, search, no admin actions, cancel, hand swap and ownership change')
            with (client_session(work, artifact, port, game, 'GUEST', extras=extras, probe='SettingsProbe')
                  if observer else nullcontext()) as guest:
                exchange(game, client, guest, record)
            require(game.command('execute if loaded ' + FAR, 'Test passed|Test failed')[0] == 'Test failed', 'Loaded storage')
            respawn_limit(game, client)
            probe(game, 'global25')
            balance(game, client, 2.5, 2.5)
            if kitchen_ysm:
                # The two foreign maids would be standing inside the new kitchen wall.
                game.command('tp @e[type=touhou_little_maid:maid,y=80,dy=2,x=3,dx=10,z=5,dz=1] 1.5 80 14.5', 'Teleported')
                game.command('setblock 8 81 10 air', 'Changed the block')
                act(client, 'BELL_STYLE all')
                check_altar_pages(client, act, 'SNAP', 'CLOSE')
                cooking_hands.exercise(game, client, True, compare_native=True)
                print('PASS one connection for bell, respawns, JEI, cutting board and wok')
    require(not re.search(r'unknown target|unknown (?:entity|attachment)|未知目标的附件',
                          client.log.read_text(), flags=re.I), 'Unknown attachment target')
    verify_results(work, cp, port, observer)


def verify_results(work, cp, port, observer=False):
    # No further player input is needed. Retain this same world for both restarts.
    pixels(work, observer)
    with server(work, cp, 'bell-release', port) as game:
        probe(game, 'persisted')
        prepare_entity_chunk(game)
        game.command('forceload add 2050 2050', 'to be force loaded')
        prepare_entity_chunk(game, FAR)
        probe(game, 'release')
        probe(game, 'verify')
    with server(work, cp, 'bell-restart', port) as game:
        probe(game, 'persisted')
        prepare_entity_chunk(game)
        prepare_entity_chunk(game, FAR)
        probe(game, 'verify')
    print('PASS 7 single-use recalls, 2 old chest carriers invalidated, no duplicate loot, UUID, owner and items after two restarts')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--plain', action='store_true', help='Do not install JECh')
    parser.add_argument('--record', action='store_true', help='Capture one successful recall as timestamped screenshots')
    parser.add_argument('--observer', action='store_true', help='Verify a second real client inside and outside the effect range')
    parser.add_argument('--kitchen-ysm', action='store_true',
                        help='Reuse this client for JEI altar pages and Showcase cooking equipment')
    args = parser.parse_args()
    run(args.plain, args.record, args.observer, args.kitchen_ysm)
