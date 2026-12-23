"""Follow a lamp through dismantling, item persistence and placement. No commands grant the returned item."""

import argparse
import re
import shutil

from beacon_smoke import LAMP, place, state
from beacon_view_smoke import PLAYERS, observe, press
from shared_block_smoke import screens, server_view, walk_away
from smoke import (TestClients, await_insert, build_probe, client_session, entity_data_for, prepare_entity_chunk,
                   prepare_server, require, server, verify)
from storage_transfer import count
from switcher_smoke import matches, put
from wireless_smoke import advance

DROPS = '@e[type=minecraft:item]'
STORAGE = '"touhou_little_maid:storage_data"'
FULL = (31.75, 3, 1)


def configure(work, cost, cap):
    cfg = work / 'server/config/touhoulittlemaid-liequan-common.toml'
    cfg.parent.mkdir(exist_ok=True)
    cfg.write_text(f'[misc]\nShrineLampEffectCost = {cost}\nShrineLampMaxStorage = {cap}\n')


def init(game):
    game.command('forceload add 0 0', 'to be force loaded')
    prepare_entity_chunk(game)
    game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
    place(game, 8, *FULL[:2])
    game.command('data merge block 8 81 8 {OverflowDelete:1b}', 'Modified block data')
    require(state(game, 8) == FULL and count(game, DROPS) == 0, 'Bad lamp fixture')


def gone(game, x):
    for y in (80, 81):
        require(matches(game, f'block {x} {y} 8 minecraft:air'), f'Left half at {x} {y}')


def check_item(game, target, path, expected):
    stack = entity_data_for(game, target, path)
    tag = entity_data_for(game, target, path + '.components.' + STORAGE)
    require(f'id: "{LAMP}"' in stack and 'count: 1' in stack and stack.count(STORAGE) == 1, stack)
    require('EffectCostPerPulse' not in stack and 'MaxStorage' not in stack, 'Sync-only data escaped: ' + stack)
    p, effect, flag = expected
    values = set(re.findall(r'\b(\w+): ([-\d.]+[fb]?)\b', tag))
    require(values == {('StoragePower', f'{p}f'), ('PotionIndex', str(effect)), ('OverflowDelete', f'{flag}b')}, tag)
    print('CARRIED', target, stack, flush=True)
    return stack


def ground(game, x, expected, total):
    gone(game, x)
    select = f'@e[type=minecraft:item,x={x},y=80,z=8,distance=..3'
    require(count(game, DROPS) == total and count(game, select + ']') == 1, 'Unexpected number of drops')
    item = select + ',limit=1]'
    return entity_data_for(game, item, 'UUID'), check_item(game, item, 'Item', expected)


def pure(work, cp, port):
    lamps = [(8, 81, FULL), (3, 80, (2.25, -1, 0))]
    with server(work, cp, 'break', port) as game:
        init(game)
        place(game, 3, 2.25, -1)
        before = []
        for i, (x, y, fields) in enumerate(lamps, 1):
            require(state(game, x) == fields, 'Wrong pre-break state')
            put(game, f'{x} {y} 8', 'air destroy')
            advance(game, 30)
            before.append(ground(game, x, fields, i))
    configure(work, 112.5, 0.0)
    with server(work, cp, 'recover', port) as game:
        prepare_entity_chunk(game)
        after = [ground(game, x, fields, 2) for x, _, fields in lamps]
        require([uid for uid, _ in before] == [uid for uid, _ in after], 'Dropped entity changed across restart')
    print('PASS: one item per lamp after upper and lower destruction; same UUIDs and fields after restart')


def inventory(game, holder=None):
    require(count(game, DROPS) == 0, 'Unexpected ground item')
    for name in PLAYERS:
        contents = entity_data_for(game, name, 'Inventory')
        if name == holder:
            require(contents.count('Slot: ') == 1 and contents.count(LAMP) == 1, contents)
            check_item(game, name, 'SelectedItem', FULL)
        else:
            require(contents == '[]', contents)


def dismantle(game, players, i, half):
    breaker = players[i]
    press(breaker, 'CLOSE')
    require(screens([players[1 - i]], half + '-watch', 'here') == ['MaidBeaconGui'], 'Not watching')
    press(breaker, 'BREAK ' + half)
    require(screens(players, half + '-gone', 'gone', capture=True) == ['none', 'none'], 'Stale window')
    server_view(game, 'none', 'none')
    ground(game, 8, FULL, 1)
    # Move the existing item to the breaker; only vanilla pickup populates the inventory.
    game.command(f'tp {DROPS} {PLAYERS[i]}', 'Teleported')
    await_insert(game, LAMP, target=PLAYERS[i])
    inventory(game, PLAYERS[i])
    press(breaker, 'HELD 31.75')


def replace(game, players, i, half):
    press(players[i], 'PLACE')
    require(screens(players, half + '-placed', 'here', capture=True) == ['none', 'none'], 'Stale reopen')
    server_view(game, 'none', 'none')
    facing = 'up_w_e' if i else 'up_n_s'
    require(matches(game, f'block 8 80 8 {LAMP}[position=down]') and
            matches(game, f'block 8 81 8 {LAMP}[position={facing}]'), 'Bad re-placement')
    inventory(game)


def inspect(game, players, label, rate, cap, *, effect=3, balance=31.75, guest=3.0):
    for client in players:
        press(client, 'OPEN')
        press(client, f'RULES {rate} {cap}')
    server_view(game, 'lamp', 'lamp')
    require(not observe(game, players, label, balance, 2.0, guest, effect, True, shot=True), 'Stale controls')


def live(work, artifact, cp, port):
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'EditorProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/editor-probe.jar')
    with TestClients() as clients:
        for stage in ('mine', 'held', 'placed'):
            if stage != 'mine':
                configure(work, 0.0 if stage == 'held' else 112.5, 0.0)
            with server(work, cp, stage, port, clients=clients) as game:
                if stage == 'mine':
                    init(game)
                    game.command('fill 16 79 0 31 79 15 stone', 'Successfully filled')
                else:
                    prepare_entity_chunk(game)
                with client_session(work, artifact, port, game, 'BEACON') as a, \
                        client_session(work, artifact, port, game, 'BEACON_GUEST') as b:
                    players = a, b
                    server_view(game, 'none', 'none')
                    if stage == 'mine':
                        for name, value in zip(PLAYERS, (2, 3)):
                            game.command(f'clear {name} touhou_little_maid:smart_slab_init', 'Removed|No items were found')
                            game.command(f'tlm power set {name} {value}', 'power point has changed')
                        game.command('tp TlmTest 8.5 80 11.4 180 20', 'Teleported')
                        game.command('tp TlmGuest 11.4 80 8.5 90 20', 'Teleported')
                        inventory(game)
                        inspect(game, players, 'original', 0, 10)
                        dismantle(game, players, 0, 'upper')
                        replace(game, players, 0, 'upper')
                        inspect(game, players, 'restored', 0, 10)
                        dismantle(game, players, 1, 'lower')
                    elif stage == 'held':
                        gone(game, 8)
                        inventory(game, PLAYERS[1])
                        press(b, 'HELD 31.75')
                        replace(game, players, 1, 'lower')
                        inspect(game, players, 'rotated', 0, 0)
                        press(a, 'EFFECT 3')
                        press(b, 'TAKE')
                        require(not observe(game, players, 'taken', 30.75, 2.0, 4.0, -1, True), 'Wrong take')
                        for client in players:
                            press(client, 'CLOSE')
                    else:
                        inventory(game)
                        inspect(game, players, 'loaded', 112.5, 0, effect=-1, balance=30.75, guest=4.0)
                        require(walk_away(game, players, 'carry-away', 'MaidBeaconGui') == ['none'], 'Stale distant GUI')
                        server_view(game, 'none', 'lamp')
                        press(b, 'CLOSE')
                require(count(game, DROPS) == 0, 'Unexpected drop on logout')
        require(clients.sessions == 6 and set(clients.players) == set(PLAYERS), 'Unexpected reuse')
    print('PASS: survival upper/lower breaks, two placements, inventory and world restart, shared lamp windows')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--client', action='store_true', help='Use two survival players on private displays')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'beacon-')
    configure(work, 0.0, 10.0)
    if args.client:
        live(work, artifact, cp, port)
    else:
        pure(work, cp, port)


if __name__ == '__main__':
    run()
