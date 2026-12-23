"""Reload live entities while using a weapon. No player, target injection or AI calls."""
import shutil
from typing import NamedTuple

from aim_pose import LANES, spawn, targets
from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import tick
from task_target_smoke import setup, uid


class State(NamedTuple):
    aiming: bool
    charging: bool
    using: bool
    target: int
    wear: int


def sample(game, label):
    game.send('tlm_aim_' + label)
    rows = {}
    for i, (task, _) in enumerate(LANES, 1):
        row = game.expect(r'TLM_AIM ' + label + r' (.*)', 15)[1].split()
        require(row[:3] == [str(i), task, str(i <= 4).lower()], f'{label} task or mount changed: {row}')
        aiming, charging, using = (v == 'true' for v in row[3:6])
        target, wear, bits = map(int, row[6:])
        require(bits == (25 if i == 6 else 4 * aiming + 2 * charging), f'{label} flags: {row}')
        rows[i] = State(aiming, charging, using, target, wear)
    game.expect('TLM_AIM_DONE ' + label, 15)
    require(rows.pop(6) == State(False, False, False, 0, 0), 'Idle control changed')
    return rows


def interrupt(game):
    # Sensors have independent phases. Freeze each shooter at the first active draw, not at a guessed tick.
    pending = set(range(1, 6))
    for age in range(1, 61):
        tick(game, 1)
        for i, row in sample(game, 'fight').items():
            if i not in pending or not row.using:
                continue
            require(row == State(True, i == 4, True, 10400 + i, 0), f'Bad initial draw {i}: {row}')
            game.command(f'data merge entity {uid(10200+i)} {{NoAI:1b}}', 'Modified entity data')
            pending.remove(i)
            print('INTERRUPT', i, age)
        if not pending:
            break
    require(not pending, f'No natural draw: {pending}')
    for i, row in sample(game, 'clear').items():
        require(row == State(False, False, False, 0, 0), f'Leaked draw {i}: {row}')
        game.command(f'data merge entity {uid(10200+i)} {{NoAI:0b}}', 'Modified entity data')


def fired(game, label, before):
    tick(game, 100)
    rows = sample(game, label)
    for i, row in rows.items():
        require(row.aiming and row.target == 10400 + i and row.wear > before[i], f'No new shot {i}: {row}')
    wear = {i: row.wear for i, row in rows.items()}
    print('FIRED', label, wear)
    return wear


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'AimProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/aim-probe.jar')
    with server(work, cp, 'interrupt', port) as game:
        game.command('tick freeze', 'The game is frozen')
        setup(game)
        spawn(game)
        baseline = sample(game, 'initial')
        require(all(row == State(False, False, False, 0, 0) for row in baseline.values()), 'Not idle')
        targets(game, 0)
        interrupt(game)
        first = fired(game, 'again', {i: 0 for i in baseline})
        for i in first:
            game.command(f'data remove entity {uid(10200+i)} Brain', 'Modified entity data')
        for i, row in sample(game, 'change').items():
            require(row == State(False, False, False, 0, first[i]), f'Missing Brain handoff {i}: {row}')
        last = fired(game, 'save', first)
    with server(work, cp, 'restart', port) as game:
        # The fixture starts in peaceful mode. Check restored wear and mounts with no targets left.
        prepare_entity_chunk(game)
        for i, row in sample(game, 'restart').items():
            require(row == State(False, False, False, 0, last[i]), f'Restart {i}: {row}')
    print('PASS: five interrupted draws, reshot with and without Brain, mounts, idle and restart')


if __name__ == '__main__':
    run()
