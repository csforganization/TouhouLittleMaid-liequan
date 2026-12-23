"""Exercise saddle carry, body rotation, teleport and a lit gate on an isolated server."""
import argparse
import hashlib
import time

from carry_smoke import check, view
from menu_smoke import actions, setup, OWNER
from portal_smoke import matches, portal
from smoke import (MAID, MAID_COUNT, POWER, TestClients, client_session, entity_data, entity_data_for, prepare_server,
                   prepare_entity_chunk, require, server, verify)


def pose(client, label, model, held=True):
    start = client.log.stat().st_size
    view(client, label, held, held, 509)
    with client.log.open('rb') as log:
        log.seek(start)
        lines = [row for row in log.read().decode().splitlines() if 'TLM_GECKO ' + label + ' ' in row]
    expected = f'TLM_GECKO {label} {model} available=true selected=' + ('vehicle$minecraft:player' if held else '')
    require(len(lines) == 1 and lines[0].endswith(expected), f'Expected {expected}, got {lines}')
    print(lines[0])


def dimension(game, target):
    for _ in range(140):
        if matches(game, 'entity @a[name=TlmTest,nbt={Dimension:"minecraft:' + target + '"}]'):
            return
        time.sleep(.1)
    raise AssertionError('Owner did not enter ' + target)


def verify_pair(game, owner, uid, model, label, target):
    dimension(game, target)
    for _ in range(60):
        if matches(game, "entity " + MAID):
            break
        time.sleep(.1)
    for dim in ['overworld', 'the_nether', 'the_end']:
        result = game.command(f'execute in minecraft:{dim} if entity @e[type=touhou_little_maid:maid,distance=0..]',
                              r'Test passed[.] Count: (\d+)|Test failed')
        require(int(result[1] or '0') == int(dim == target), f'{label}: {dim} {result[0]}')
    check(game, uid, label, 509, True, True)
    require("count: 7" in entity_data(game, "MaidInventory.stacks[5]"), "Inventory changed")
    pose(owner, label, model)


def run(active=False):
    model = 'geckolib:zhiban' if active else 'geckolib:winefox'
    print('Travel model', model, 'active AI', active)
    jar = verify()
    print('ARTIFACT', hashlib.sha256(jar.read_bytes()).hexdigest())
    work, port, cp = prepare_server(jar, 'menus-')
    with TestClients() as pool:
        with server(work, cp, 'travel', port, clients=pool) as game:
            uid = setup(game)
            game.command('scoreboard objectives add carry dummy', 'Created new objective')
            game.command(f'data modify entity {MAID} MaidInventory.stacks[5] set value {{id:"minecraft:diamond",count:7}}', "Modified entity data")
            game.command('forceload add 512 512', 'to be force loaded')
            prepare_entity_chunk(game, '520 80 520')
            game.command('fill 512 79 512 527 79 527 stone', 'Successfully filled')
            game.command('data merge entity ' + MAID + ' {"fabric:attachments":{"touhou_little_maid:profile":'
                         '{model_id:"' + model + '",sound_pack_id:"touhou_little_maid"}}}', 'Modified entity data')
            for edge in ('7 79 8 10 79 8', '7 83 8 10 83 8', '7 80 8 7 82 8', '10 80 8 10 82 8'):
                game.command('fill ' + edge + ' obsidian', 'Successfully filled')
            with client_session(work, jar, port, game, 'MENU_GUEST') as guest, \
                    client_session(work, jar, port, game, 'MENU_OWNER') as owner:
                for who in ['TlmGuest', 'TlmTest']:
                    game.command(f'item replace entity {who} weapon.mainhand with minecraft:saddle', 'Replaced a slot')
                game.send('spawnpoint TlmTest 8 80 10')
                game.send('tlm maid_num set TlmTest 1')
                game.command('tlm power set TlmTest 3', 'power point has changed')
                game.command('tp TlmGuest 8.5 80 7.96 0 12', 'Teleported')
                game.command(f'tp {MAID} 8.5 80 9.1 0 0', 'Teleported')
                if active:
                    game.command(f'data merge entity {MAID} {{NoAI:0b}}', 'Modified entity data')
                actions(owner, 'CARRY click true', 'DENIED')
                for label, yaw in [('front', 180), ('turn', 90), ('back', 0)]:
                    actions(owner, f'CARRY yaw {yaw}', 'DENIED', 'DENIED')
                    for client in ([owner] if yaw == 0 else [guest, owner]):
                        pose(client, label, model)
                    if yaw != 0:
                        actions(guest, f"SHOT CARRY_{model.split(':')[1]}_{label}")
                game.command('tp TlmTest 520.5 80 520.5 90 0', 'Teleported')
                verify_pair(game, owner, uid, model, 'same', 'overworld')
                game.command('execute at TlmTest run tp TlmTest ~2 ~ ~-1', 'Teleported')
                verify_pair(game, owner, uid, model, 'relative', 'overworld')
                require('minecraft:diamond' in entity_data(game, 'MaidInventory.stacks[5]'), 'Diamond replaced')
                # The observer loses both entities at long range. Check pairing again before entering the gate.
                for attempt in range(10):
                    if attempt:
                        game.command('tp TlmTest 520.5 80 520.5 90 0', 'Teleported')
                        pose(owner, f'far{attempt}', model)
                    game.command('tp TlmTest 8.5 80 10.5 180 0', 'Teleported')
                    check(game, uid, f'near{attempt}', 509, True, True)
                    pose(guest, f'near{attempt}', model)
                game.command('tp TlmGuest 10.5 80 10.5 90 12', 'Teleported')
                portal(game, True)
                game.command('tp TlmTest 8.5 80 8.5 180 0', 'Teleported')
                verify_pair(game, owner, uid, model, 'gate', 'the_nether')
                game.command('execute in minecraft:overworld run tp TlmTest 8.5 80 10.5 180 0', 'Teleported')
                verify_pair(game, owner, uid, model, 'home', 'overworld')
                require(matches(game, 'entity @a[name=TlmGuest,nbt={Dimension:"minecraft:overworld"}]'), 'Guest left overworld')
                pose(guest, 'returned', model)
                portal(game, False)
                game.command('setblock 8 80 10 minecraft:end_portal', 'Changed the block')
                verify_pair(game, owner, uid, model, 'end', 'the_end')
                game.command('setblock 8 80 10 air', 'Changed the block')
                game.command('execute at TlmTest run setblock ~ ~ ~ minecraft:end_portal', 'Changed the block')
                actions(owner, 'WAIT_CREDITS')
                game.command('tick sprint 500', 'Sprint completed')
                end_offset = owner.log.stat().st_size
                actions(owner, 'END_CREDITS')
                verify_pair(game, owner, uid, model, 'credits', 'overworld')
                require(entity_data_for(game, 'TlmTest', MAID_COUNT) == '1'
                        and entity_data_for(game, 'TlmTest', POWER) == '3.0f', 'Lost player data on End return')
                with owner.log.open('rb') as output:
                    output.seek(end_offset)
                    require(b'TLM_END_DATA power=3.0 maids=1' in output.read(), 'Client lost player data')
                game.command('tp TlmTest 8.5 80 10.5 180 0', 'Teleported')
                actions(owner, 'CARRY air', 'DENIED')
                check(game, uid, 'down', 509, False, True)
                pose(owner, 'down', model, False)
                if active:
                    game.command('tick sprint 30', 'Sprint completed')
                    require(entity_data(game, 'OnGround') == '1b', 'Maid did not land')
                game.command('execute in minecraft:the_nether run tp TlmTest 8 100 8', 'Teleported')
                dimension(game, 'the_nether')
                require(matches(game, 'entity @e[type=touhou_little_maid:maid,distance=0..]'), 'Released maid followed')
                game.command('execute in minecraft:overworld run tp TlmTest 8.5 80 10.5', 'Teleported')
                pose(owner, 'released', model, False)
        with server(work, cp, 'reopened', port, clients=pool) as game:
            prepare_entity_chunk(game)
            require(entity_data(game, 'UUID') == uid and entity_data(game, 'Owner') == OWNER, 'Lost maid or owner')
            require('count: 7' in entity_data(game, 'MaidInventory.stacks[5]'), 'Lost inventory on restart')
    print('PASS: saddle travel', work)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--active', action='store_true')
    run(parser.parse_args().active)
