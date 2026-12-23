"""Dedicated projectile lanes, optionally with two real survival players."""
import argparse
import json
import shutil
from contextlib import ExitStack

from smoke import TestClients, build_probe, client_session, entity_data_for, prepare_server, require, server, verify
from task_target_smoke import OWNER, GUEST, setup
from utility_smoke import step


def validate(text, players, *, ignore_players=False):
    rows = [dict(pair.split('=') for pair in line.split('TLM_FLIGHT ')[1].split())
            for line in text.splitlines() if 'TLM_FLIGHT ' in line]
    lanes = ['same', 'owner', 'team', 'guest'] if players else ['open', 'friendly', 'ignored', 'same', 'other']
    matrix = {(lane, w) for lane in lanes for w in ('bow', 'crossbow', 'trident', 'danmaku', 'piercing')}
    require({(r['lane'], r['weapon']) for r in rows} == matrix and len({r['id'] for r in rows}) == len(rows) == len(matrix), 'shots')
    errors = []
    for r in rows:
        lane, w = r['lane'], r['weapon']
        front, blocked, target = [float(r[k]) for k in ['front', 'blocked', 'target']]
        print('FLIGHT', lane, w, 'wear', r['wear'], 'front/blocker/target', front, blocked, target, 'ticks', r['ticks'])
        # Personal attack lists affect selection, not a shot already in flight. Forge additionally protects
        # every player from maid danmaku; ordinary arrows and tridents protect only owners, allies and config.
        # Without the config override a non-allied player's body stops danmaku without taking damage.
        intercepts = lane == 'other' or (lane == 'guest' and not ignore_players)
        hurt = intercepts and not (lane == 'guest' and w == 'danmaku')
        through = not intercepts or w == 'piercing'
        if (r['online'] != str(players).lower() or r['wear'] != '1' or (front > 0) != (w == 'piercing')
                or (blocked > 0) != hurt or (target > 0) != through
                or lane in ('team', 'owner', 'guest') and (r['allied'] == 'true') != (lane != 'guest')):
            errors.append((lane, w))
    require(not errors, f'Impact errors: {errors}')
    print('PASS: impact lanes', len(rows), 'players', players)


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--players', action='store_true')
    parser.add_argument('--ignore-players', action='store_true', help='also ignore non-allied players on the server')
    args = parser.parse_args()
    players = args.players
    if args.ignore_players and not players:
        parser.error('--ignore-players requires --players')
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    (directory / 'config').mkdir()
    ignored = ['minecraft:sheep']
    if args.ignore_players:
        ignored.append('minecraft:player')
    with (directory / 'config/touhoulittlemaid-liequan-common.toml').open('x') as out:
        out.write('[maid]\nMaidRangedAttackIgnore = ' + json.dumps(ignored) + '\n')
    print('Server MaidRangedAttackIgnore:', ignored)
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'RangedImpactProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/impact-probe.jar')
    with TestClients() as clients, server(work, cp, 'lanes', port, clients=clients) as game, ExitStack() as stack:
        setup(game)
        def fire(lane):
            status = game.command('tlm_lane_' + lane, r'TLM_LANE (done|failed)=\w+|Unexpected error|Command failed')
            require(status[1] == 'done', f'{lane}: {game.log}')
        if players:
            for action in ['ADMIN', 'ADMIN_GUEST']:
                stack.enter_context(client_session(work, artifact, port, game, action))
            for name, who in [('TlmTest', OWNER), ('TlmGuest', GUEST)]:
                require(entity_data_for(game, name, 'UUID') == who, 'Identity mismatch')
            game.command('tick freeze', 'The game is frozen')
            for name in ('TlmTest', 'TlmGuest'):
                game.command(f'tp {name} 12 80 12', 'Teleported')
            step(game, 80)
            fire('same')
            game.command('tp TlmTest 6.5 80 8.5', 'Teleported')
            fire('owner')
            game.command('tp TlmTest 12 80 12', 'Teleported')
            game.command('tp TlmGuest 6.5 80 8.5', 'Teleported')
            fire('guest')
            game.command('team add archers', 'Created team')
            for name in ('TlmTest', 'TlmGuest'):
                game.command('team join archers ' + name, 'Added ' + name + ' to team')
            game.command('effect give TlmGuest instant_health 1 5', 'Applied effect')
            step(game, 40)
            game.command('tp TlmGuest 6.5 80 8.5', 'Teleported')
            fire('team')
        else:
            for lane in ('open', 'friendly', 'ignored', 'same', 'other'):
                fire(lane)
    validate((work / 'lanes.log').read_text(), players, ignore_players=args.ignore_players)


if __name__ == '__main__':
    run()
