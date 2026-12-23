"""Use a saddle via actual game-mode inputs, comparing server, owner and observer."""
import ast
import hashlib
import re
import struct
import uuid

from menu_smoke import CONFIG, OWNER, setup, actions
from smoke import (MAID, TestClients, client_session, entity_data, entity_data_for, inventory_count,
                   prepare_server, require, server, verify)
from switcher_smoke import matches

ADV = 'touhou_little_maid:maid_base/pickup_maid'


def snapshot(work):
    # Preserve the flushed entity region and owner data before either client leaves.
    owner = uuid.UUID(bytes=struct.pack('>4i', *map(int, re.findall(r'-?\d+', OWNER))))
    world = work / 'server/world'
    for path in ('dimensions/minecraft/overworld/entities/r.0.0.mca', f'players/data/{owner}.dat'):
        raw = (world / path).read_bytes()
        output = work / 'held' / path
        output.parent.mkdir(parents=True, exist_ok=True)
        with output.open('xb') as f:
            f.write(raw)
        require(raw == (world / path).read_bytes(), 'Snapshot changed during read')
        print('SNAPSHOT', path, hashlib.sha256(raw).hexdigest(), flush=True)


def configure(game, value):
    game.command(f'data modify entity {MAID} {CONFIG} set value {value}L', 'Modified entity data')


def check(game, uid, label, value, held, earned):
    require(entity_data(game, 'UUID') == uid and entity_data(game, 'Owner') == OWNER, 'Identity changed')
    game.send('scoreboard players set #held carry 0')
    game.send(f'execute as {MAID} on vehicle if entity @s[name=TlmTest] run scoreboard players set #held carry 1')
    actual = game.command('scoreboard players get #held carry', r'#held has (\d+) \[carry\]')[1] == '1'
    flags = int(entity_data(game, CONFIG).removesuffix('L'))
    progress = [matches(game, f'entity @a[name={name},advancements={{{ADV}=true}}]') for name in ('TlmTest', 'TlmGuest')]
    print('SERVER_CARRY', label, actual, flags, progress, entity_data(game, 'Pos'), flush=True)
    require((actual, flags, progress) == (held, value, [earned, False]), 'Unexpected server state: ' + label)
    require(inventory_count(game, 'minecraft:saddle') == 1, 'Saddle consumed or duplicated')


def view(client, label, held, pose, value):
    command = f'CARRY {label} {str(held).lower()}'
    client.send(command)
    row = client.expect('TLM_CARRY ' + label + r' held=(\w+) pose=(\w+) home=(\w+) ride=(\w+) xyz=')
    client.expect('TLM_MENU done ' + re.escape(command) + '$')
    require(row.groups() == tuple(str(v).lower() for v in (held, pose, bool(value & 2), bool(value & 4))), label)


def run(control=False):
    jar = verify()
    digest = hashlib.sha256(jar.read_bytes()).hexdigest()
    work, port, cp = prepare_server(jar, 'menus-')
    with TestClients() as pool:
        with server(work, cp, 'initial', port, clients=pool) as game:
            uid = setup(game)
            game.command('scoreboard objectives add carry dummy', 'Created new objective')
            game.command(f'data merge entity {MAID} ' + '{MaidSchedulePos:{Work:[I;8,80,8],Idle:[I;8,80,8],'
                         'Sleep:[I;8,80,8],Configured:1b},"fabric:attachments":{"touhou_little_maid:task":'
                         '{restrict_center:[I;8,80,8]}}}', 'Modified entity data')
            with client_session(work, jar, port, game, 'MENU_GUEST') as guest, \
                    client_session(work, jar, port, game, 'MENU_OWNER') as owner:
                for name in ('TlmTest', 'TlmGuest'):
                    game.command(f'item replace entity {name} weapon.mainhand with minecraft:saddle', 'Replaced a slot')
                game.command('tp TlmGuest 10.9 80 9.5 90 13', 'Teleported')
                game.command(f'tp {MAID} 8.5 80 8.5 0 0', 'Teleported')
                configure(game, 507)
                require(entity_data(game, 'Pos') == '[8.5d, 80.0d, 8.5d]', 'Maid moved out of reach')

                def both(label, value, held, earned, shot=False):
                    for client in (owner, guest):
                        view(client, label, held, held, value)
                    check(game, uid, label, value, held, earned)
                    if shot:
                        actions(guest, 'SHOT CARRY_' + label)

                actions(guest, 'CARRY click false', 'DENIED')
                both('visitor', 507, False, False)
                actions(owner, 'CARRY click false', 'DENIED')
                both('disabled', 505 if control else 507, False, control)
                configure(game, 511)
                actions(owner, 'CARRY click true', 'DENIED')
                if control:
                    check(game, uid, 'old', 509, False, True)
                    view(owner, 'old', True, False, 509)
                    view(guest, 'old', False, False, 509)
                    actions(guest, 'SHOT CARRY_old')
                    actions(owner, 'SHOT CARRY_old')
                else:
                    both('lift', 509, True, True, True)
                    actions(owner, 'SHOT CARRY_lift')
                    game.command('save-all flush', 'Saved the game')
                    snapshot(work)
                    both('saved', 509, True, True)
                    actions(owner, 'CARRY air')
                    both('down', 509, False, True, True)
                    game.command('tick sprint 100', 'Sprint completed')
                    actions(owner, 'CARRY click true')
                    both('again', 509, True, True)
                    actions(owner, 'CARRY click true')
                    both('release', 509, False, True)
                    game.command('tick sprint 100', 'Sprint completed')
                    actions(owner, 'CARRY click true')
                    both('disconnect', 509, True, True)
            require(not matches(game, f'data entity {MAID} Passengers'), 'Nested passenger after disconnect')
        if not control:
            with server(work, cp, 'reloaded', port, clients=pool) as game:
                game.command('tick sprint 100', 'Sprint completed')
                with client_session(work, jar, port, game, 'MENU_GUEST') as guest, \
                        client_session(work, jar, port, game, 'MENU_OWNER') as owner:
                    both('restart', 509, False, True)
    if control:
        require(digest.startswith('01a627a7'), 'Wrong control')
    print('CONTROL reproduced' if control else 'PASS: saddle carry', digest)


def active():
    """Cross a chunk edge with the owner's movement keys; leave gravity and AI enabled."""
    jar = verify()
    work, port, cp = prepare_server(jar, 'menus-')
    with TestClients() as pool, server(work, cp, 'active', port, clients=pool) as game:
        uid = setup(game)
        game.command('scoreboard objectives add carry dummy', 'Created new objective')
        game.command('forceload add 8 16', 'to be force loaded')
        game.command('fill 0 79 16 15 79 27 minecraft:stone', 'Successfully filled')
        with client_session(work, jar, port, game, 'MENU_OWNER') as owner:
            game.command('item replace entity TlmTest weapon.mainhand with minecraft:saddle', 'Replaced a slot')
            game.command('tp TlmTest 8.5 80 16.1 180 10', 'Teleported')
            game.command(f'tp {MAID} 8.5 80 14.5 0 0', 'Teleported')
            game.command(f'data merge entity {MAID} {{NoAI:0b}}', 'Modified entity data')
            actions(owner, 'CARRY click true')
            view(owner, 'edge', True, True, 509)
            check(game, uid, 'edge', 509, True, True)
            game.command('save-all flush', 'Saved the game')
            snapshot(work)
            with client_session(work, jar, port, game, 'MENU_GUEST') as guest:
                game.command('tp TlmGuest 11.3 80 14.8 90 10', 'Teleported')
                game.command('item replace entity TlmGuest weapon.mainhand with minecraft:saddle', 'Replaced a slot')
                view(guest, 'late', True, True, 509)
                actions(guest, 'SHOT CARRY_late')
                actions(owner, 'CARRY walk', 'DENIED')
                for client in (owner, guest):
                    view(client, 'moved', True, True, 509)
                check(game, uid, 'moved', 509, True, True)
                pos = ast.literal_eval(entity_data_for(game, 'TlmTest', 'Pos').replace('d', ''))
                require(12 < pos[2] < 15, f'Owner did not walk across chunk border: {pos}')
                print('WALK', pos)
                actions(owner, 'CARRY air', 'DENIED')
                game.command('tick sprint 30', 'Sprint completed')
                check(game, uid, 'landed', 509, False, True)
                require(entity_data(game, 'OnGround') == '1b' and entity_data(game, 'Pos[1]') == '80.0d',
                        'Maid did not return to the floor')
                for client in (owner, guest):
                    view(client, 'landed', False, False, 509)
                actions(guest, 'SHOT CARRY_landed')
    print('PASS: active carry', hashlib.sha256(jar.read_bytes()).hexdigest())


if __name__ == '__main__':
    import sys
    active() if sys.argv[1:] == ['--active'] else run()
