"""Walk through a lit gate in real time, then recall while still cooling down. One isolated client."""

import math
import re
import shutil
from typing import NamedTuple

from portal_follow_smoke import UID
from portal_smoke import ENTRY, frame, matches, portal
from smoke import (HAND, MAID, build_probe, client_session, entity_data, entity_data_for, prepare_entity_chunk,
                   prepare_server, require, server, verify)


class Sample(NamedTuple):
    time: int
    nanos: int
    age: int
    contact: str
    cooldown: int
    glow: int
    maid: tuple
    owner: tuple
    overlap: bool


def samples(text):
    for row in re.findall(r'TLM_LIVE (.*)$', text, re.M):
        t, nanos, age, contact, cd, glow, positions = row.split(' ', 6)
        coords = re.fullmatch(r'\(([^)]+)\) \(([^)]+)\) (true|false)', positions)
        require(coords is not None, f'Malformed sample: {row}')
        maid, owner = (tuple(map(float, coord.split(', '))) for coord in coords.groups()[:2])
        yield Sample(int(t), int(nanos), int(age), contact, int(cd), int(glow), maid, owner, coords[3] == 'true')


def check(text, start):
    rows = [s for s in samples(text) if start < s.time <= start + 280]
    require([s.time for s in rows] == list(range(start + 1, start + 281)), 'Missing or duplicate server ticks')
    seconds = (rows[-1].nanos - rows[0].nanos) / 1e9
    require(12.5 < seconds < 17 and all(s.age == rows[0].age + i for i, s in enumerate(rows)),
            f'Expected uninterrupted normal speed: 279 intervals in {seconds}s')
    contact = next((i for i, s in enumerate(rows) if s.contact == 'pending'), -1)
    escape = next((i for i, s in enumerate(rows) if s.cooldown), -1)
    recall = next((i for i, s in enumerate(rows) if s.owner == (-23.5, 80., 12.5)), -1)
    require(0 < contact < escape < 80 and 230 <= recall < 250,
            f'Unexpected live sequence: contact={contact}, escape={escape}, owner move={recall}')
    previous = (8.5, 80., 4.5)
    for s in rows[:escape]:
        require(math.dist(previous, s.maid) < 1 and s.owner == (8.5, 80., 12.5) and not s.glow,
                f'Jump, owner drift or premature glow: {s}')
        if s.contact != 'none':
            x, _, z = s.maid
            require(s.contact == 'pending' and 7.5 < x < 10.5 and 7.5 < z < 9.5, f'Contact away from gate: {s}')
        previous = s.maid
    require(rows[escape - 1].contact == 'pending' and rows[escape].cooldown == 300
            and rows[escape].glow == 199, 'Avoidance not tied to physical contact')
    for i, s in enumerate(rows[escape:]):
        require(s.contact == 'none' and 300 - i <= s.cooldown <= 300 and s.glow == max(0, 199 - i),
                f'Retrigger, lost cooldown or stale portal: {s}')
        if i and s.cooldown != rows[escape + i - 1].cooldown - 1:
            x, _, z = s.maid
            require(s.cooldown == 300 and 7.5 < x < 10.5 and 7.5 < z < 9.5, f'Bad cooldown refresh: {s}')
    # A landing can be >10 blocks from the owner. A legitimate immediate recall must end near the owner.
    jumps = []
    for i in range(escape + 1, len(rows)):
        s = rows[i]
        if math.dist(s.maid, rows[i - 1].maid) > 2:
            require(math.dist(rows[i - 1].maid, s.owner) >= 10 and math.dist(s.maid, s.owner) < 5,
                    f'Unexplained jump at +{i + 1}: {s}')
            jumps.append(i)
    after = [i for i in jumps if i >= recall]
    require(len(jumps) <= 2 and len(after) == 1 and math.dist(rows[recall - 1].maid, rows[recall].owner) > 20,
            f'Expected one long-distance recall, got {jumps}')
    require(all(s.owner == (-23.5, 80., 12.5) for s in rows[recall:after[0] + 1]), 'Owner moved during recall')
    print(f'PASS: 280 live ticks ({seconds:.3f}s), contact +{contact+1}, escape +{escape+1}, '
          f'recall +{after[0]-recall+1}, all recall ticks {[i+1 for i in jumps]}, '
          f'overlaps {sum(s.overlap for s in rows)}, final cooldown {rows[-1].cooldown}')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'portal-follow-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'PortalLiveProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/portal-probe.jar')
    with server(work, cp, 'live', port) as game:
        game.command('forceload add -32 -32 47 47', 'to be force loaded')
        prepare_entity_chunk(game)
        frame(game)
        game.command(f'summon touhou_little_maid:maid {ENTRY} '
                     f'{{Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b,UUID:{UID}}}', 'Summoned new')
        with client_session(work, artifact, port, game, 'TAME') as client:
            game.command(HAND + 'minecraft:cake', 'Replaced a slot')
            client.expect('TLM_TEST tamed')
            game.command('tick freeze', 'The game is frozen')
            owner = entity_data_for(game, 'TlmTest', 'UUID')
            require(entity_data(game, 'Owner') == owner, 'Missing owner')
            game.command(f'tp {MAID} 8.5 80 4.5', 'Teleported')
            game.command('tp TlmTest 8.5 80 12.5', 'Teleported')
            portal(game, True)
            game.command(f'data merge entity {MAID} {{NoAI:0b}}', 'Modified entity data')
            start = int(game.command('time query gametime', r'The game time is (\d+) tick')[1])
            print(f'BEGIN live gate time={start}')
            game.command('tick unfreeze', 'The game is running normally')
            game.expect(f'TLM_LIVE {start + 230} ', 25)
            game.command('tp TlmTest -23.5 80 12.5', 'Teleported')
            game.expect(f'TLM_LIVE {start + 280} ', 10)
            require(matches(game, 'block 8 80 8 nether_portal[axis=x]') and entity_data(game, 'UUID') == UID
                    and entity_data(game, 'Owner') == owner and float(entity_data(game, 'Health').rstrip('f')) > 0,
                    'Lit gate or living pair lost')
    check(game.log.read_text(), start)


if __name__ == '__main__':
    run()
