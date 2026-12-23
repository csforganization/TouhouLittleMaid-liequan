"""Model baking, actual GUI submissions, resource reload and synchronized placement on a loopback server."""

import argparse
import hashlib
import json
import math
import re

from menu_smoke import OWNER, place
from smoke import TestClients, client_session, entity_data_for, prepare_server, require, server, verify

MOD = 'touhou_little_maid:'
CHAIR = MOD + 'chair'
KIT = MOD + 'garage_kit'
PLACEHOLDER = MOD + 'entity_placeholder'
FURNITURE = 'next_update_model:japanese_lottery_machine'
DOLL = MOD + 'shanghai_doll'
GECKO = 'geckolib:qingluka'
FOX = 'geckolib:winefox'
PLACED = f'PLACED {FURNITURE} {DOLL} '


def maid_data(model):
    return json.dumps({'id': MOD + 'maid', 'fabric:attachments': {MOD + 'profile': {'model_id': model}}})


HOTBAR = [CHAIR, f'{CHAIR}[{MOD}model_id="{FURNITURE}"]', KIT, f'{KIT}[{MOD}maid_info={maid_data(DOLL)}]',
          KIT + '[touhou_little_maid:maid_info={id:"minecraft:cow"}]', PLACEHOLDER,
          f'{CHAIR}[{MOD}model_id="{GECKO}"]', MOD + 'chair_show', f'{KIT}[{MOD}maid_info={maid_data(FOX)}]']


def request(client, *commands):
    for command in commands:
        client.send(command)
        client.expect('TLM_MODEL done ' + re.escape(command) + '$', 100 if command == 'RELOAD' else 45)


def shot(client, name):
    request(client, 'CLEAR', 'SHOT ' + name)
    require((client.cwd / 'screenshots' / (name + '.png')).is_file(), 'Missing screenshot ' + name)


def inspect(client, slot, failures):
    # Matrix scale at submission: GUI transform x renderer x entity scale x pack item scale.
    item, variant, width = {0: (CHAIR, MOD + 'cushion', 0.5), 1: (CHAIR, FURNITURE, 0.45),
                            2: (KIT, MOD + 'hakurei_reimu', 0.4375), 3: (KIT, DOLL, 0.875 * 0.5 * 0.6 * 1.2),
                            4: (KIT, 'minecraft:cow', None), 5: (PLACEHOLDER, 'plain', None),
                            6: (CHAIR, GECKO, 0.5 * 0.8), 8: (KIT, FOX, 0.875 * 0.5 * 0.65)}[slot]
    sprite = {CHAIR: 'minecraft:block/white_wool', KIT: 'minecraft:block/clay',
              PLACEHOLDER: MOD + 'item/entity_placeholder'}[item]
    prefix = f'TLM_MODEL slot {slot} '
    result = client.command(f'INSPECT {slot}', prefix + '(.*)')[1]
    client.expect(f'TLM_MODEL done INSPECT {slot}$')
    name, *parts = result.split()
    fields = dict(field.split('=', 1) for field in parts)
    special = str(item != PLACEHOLDER).lower()
    if (name != item or fields['registered'] != 'true' or fields['special'] != special
            or fields['variant'] != variant or fields['hitbox'] != 'false'
            or fields['particle'] != sprite or (width is not None and not math.isclose(float(fields['scale']), width, abs_tol=1e-5))):
        failures.append(result)


def animation(client, failures):
    samples = set()
    for _ in range(4):
        sample = client.command('GECKO ' + GECKO, r'TLM_MODEL bones (-?\d+) .* display=(-?\d+) refresh=(\d+) limit=(\d+)')
        require('texture=geckolib:textures/entity/qingluka.png' in sample[0] and 'parallel0' in sample[0], 'Wrong Gecko animation')
        display, refresh, limit = map(int, sample.group(2, 3, 4))
        require(refresh == (display if display > 0 else 60) and limit > 0, 'Invalid animation cap: ' + sample[0])
        samples.add(sample[1])
        client.expect('TLM_MODEL done GECKO ' + GECKO + '$')
    if len(samples) == 1:
        failures.append('Placed Gecko chair has frozen bones: ' + sample[0])


def setup(game):
    game.command('forceload add 0 0', 'to be force loaded')
    game.command('tick sprint 100', 'Sprint completed')
    game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
    game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')


def saved(game):
    chairs = []
    for model in (FURNITURE, GECKO):
        target = f'@e[type={CHAIR},nbt={{model_id:"{model}"}},limit=1]'
        require(entity_data_for(game, target, 'Owner') == OWNER, 'Wrong chair owner')
        chairs.append(entity_data_for(game, target, 'UUID'))
    data = game.command('data get block 9 80 7 ExtraData', r'has the following block data: (.*)|Found no elements')[1]
    require(data and DOLL in data and MOD + 'maid' in data, 'Lost garage kit model')
    return chairs, data


def check_client(owner, game, failures):
    place(game, 'hotbar.8', HOTBAR[6])
    request(owner, 'SELECT 8', 'PLACE 6')
    for i, stack in enumerate(HOTBAR):
        place(game, f'hotbar.{i}', stack)
    for stage in ('initial', 'reloaded'):
        if stage == 'reloaded':
            request(owner, 'RELOAD')
        animation(owner, failures)
        for slot in (*range(7), 8):
            inspect(owner, slot, failures)
        request(owner, 'SELECT 1' if stage == 'initial' else 'SELECT 3')
        shot(owner, stage)
    request(owner, 'SELECT 1', 'PLACE 7', 'SELECT 3', 'PLACE 9', PLACED + 'false')
    game.command('tp TlmTest 7.5 80 11.5 180 16', 'Teleported')
    shot(owner, 'placed')
    request(owner, 'SELECT 7', 'CROUCH true', PLACED + 'true')
    inspect(owner, 0, failures)
    inspect(owner, 6, failures)
    shot(owner, 'hitbox')
    request(owner, 'CROUCH false', 'SELECT 1', PLACED + 'false')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server-only', action='store_true', help='exercise save/load without a display')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'models-')
    failures = []
    with TestClients() as clients:
        with server(work, cp, 'initial', port, clients=clients) as game:
            setup(game)
            if args.server_only:
                for x, model in ((7, FURNITURE), (6, GECKO)):
                    game.command(f'summon {CHAIR} {x}.5 80 7.5 {{model_id:"{model}",Owner:{OWNER}}}', 'Summoned new')
                game.command(f'setblock 9 80 7 {KIT}{{ExtraData:{maid_data(DOLL)}}}', 'Changed the block')
            else:
                with client_session(work, artifact, port, game, 'MODEL_OWNER') as owner:
                    check_client(owner, game, failures)
                    with client_session(work, artifact, port, game, 'MODEL_GUEST') as guest:
                        game.command('tp TlmGuest 9.5 80 11.5 155 16', 'Teleported')
                        request(guest, PLACED + 'false')
                        animation(guest, failures)
                        shot(guest, 'guest')
            before = saved(game)
        with server(work, cp, 'restart', port, clients=clients) as game:
            game.command('tick sprint 100', 'Sprint completed')
            require(saved(game) == before, 'Chair UUID or kit data changed across restart')
            if not args.server_only:
                with client_session(work, artifact, port, game, 'MODEL_OWNER') as owner:
                    request(owner, PLACED + 'false')
                    animation(owner, failures)
                    for slot in (0, 2, 4, 5, 6, 8):
                        inspect(owner, slot, failures)
                    shot(owner, 'restart')
                require(clients.sessions == 3 and len(clients.players) == 2, 'Unexpected client restarts')
    for client in clients.players.values():
        for line in client.log.read_text().splitlines():
            if re.search(r'Missing block model: minecraft:builtin/entity|Failed to extract garage kit|'
                         r'Missing texture references in model touhou_little_maid:item/|Failed to reload resource packs', line):
                failures.append(line)
    require(not failures, 'Model regression: ' + '\n'.join(failures))
    print(f'PASS: {before}, {clients.sessions} connections, {len(clients.players)} clients; '
          + hashlib.sha256(artifact.read_bytes()).hexdigest())


if __name__ == '__main__':
    run()
