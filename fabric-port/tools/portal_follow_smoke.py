"""Check ordinary owner following before and after portal avoidance with one headless client."""

import math
import uuid

from advancement_checks import SPAWN, TAME, progression
from altar_smoke import boxed_maid, click, request
from portal_contact_smoke import install_contact_probe, observe
from portal_smoke import ENTRY, GLOW, frame, matches, portal
from smoke import (HAND, MAID, TestClients, client_session, entity_data, entity_data_for, inventory_count,
                   prepare_entity_chunk, prepare_server, require, server, verify)
from utility_smoke import step

UID = '[I; 0, 0, 0, 6602]'
RADIUS = '"fabric:attachments"."touhou_little_maid:task".restrict_radius'


def pos(game, target):
    raw = entity_data_for(game, target, 'Pos')
    return tuple(float(value.rstrip('d')) for value in raw[1:-1].split(', '))


def follow(game, label, destination, *, walking=False):
    # Default non-home radius 8: start walking at 6 blocks and recall at 10.
    game.command('tp TlmTest ' + destination, 'Teleported')
    owner = pos(game, 'TlmTest')
    previous = pos(game, MAID)
    initial = math.dist(previous, owner)
    require(6 <= initial < 10 if walking else initial >= 20, f'Invalid {label} distance: {initial}')
    largest_move = 0
    for elapsed in range(5, 121, 5):
        step(game, 5)
        current = pos(game, MAID)
        moved = math.dist(previous, current)
        largest_move = max(largest_move, moved)
        distance = math.dist(current, owner)
        print(f'PORTAL {label} +{elapsed}: {initial:.2f} -> {distance:.2f}, moved={moved:.2f}', flush=True)
        if walking:
            require(largest_move < 4, 'Unexpected jump while walking')
        # Being in range does not end a recall: a remaining interpolation step survives /tp.
        if distance < 5 and not observe(game)[1]:
            # Recall interpolation can span two samples; the jump need not be in the last one.
            require(walking or largest_move >= 10, 'No long-distance recall observed')
            require(pos(game, 'TlmTest') == owner, 'Owner moved towards the maid')
            return elapsed
        previous = current
    raise AssertionError(f'Maid did not follow: {label}')


def avoid(game, maid):
    require(entity_data_for(game, maid, 'PortalCooldown') == '0' and not matches(game, f'data entity {maid} {GLOW}'),
            'Already in cooldown or glowing before contact')
    for elapsed in range(1, 41):
        step(game, 1)
        cooldown = int(entity_data_for(game, maid, 'PortalCooldown'))
        if maid == MAID:
            state, moving = observe(game)
            require(state != 'stale' and (cooldown == 300 or not moving), 'Recall during approach or stale contact')
        if cooldown == 300:
            break
    else:
        raise AssertionError('No portal avoidance with AI active')
    glow = int(entity_data_for(game, maid, GLOW))
    require(0 < glow <= 200, 'Missing glow after escape')
    print(f'PORTAL active AI escape +{elapsed}: {pos(game, maid)} cooldown=300 glow={glow}', flush=True)
    return glow


def contact(game):
    frame(game)
    portal(game, True)
    game.command('tp TlmTest 8.5 80 10.5', 'Teleported')
    game.command(f'tp {MAID} {ENTRY}', 'Teleported')
    require(observe(game) == ('none', False) and pos(game, MAID) == (8.5, 80, 8.5), 'Unsettled entry')
    glow = avoid(game, MAID)
    portal(game, False)
    # Do not rewrite entity data here: the same live brain must follow during cooldown.
    step(game, 10)
    require(entity_data(game, 'PortalCooldown') == '290' and int(entity_data(game, GLOW)) == glow - 10,
            'Avoidance refreshed after departure')
    return glow - 10


def walk_into_portal(game, owner):
    # Reuse the same brain and let its old cooldown expire outside the unlit frame.
    step(game, 300)
    game.command(f'tp {MAID} 8.5 80 4.5', 'Teleported')
    game.command('tp TlmTest 8.5 80 12.5', 'Teleported')
    portal(game, True)
    previous = pos(game, MAID)
    target = pos(game, 'TlmTest')
    require(previous == (8.5, 80, 4.5) and target == (8.5, 80, 12.5) and observe(game) == ('none', False)
            and entity_data(game, 'PortalCooldown') == '0' and not matches(game, f'data entity {MAID} {GLOW}'),
            'Invalid approach to the lit gate')
    # Nothing moves either entity by command from this point through the post-contact checks.
    for elapsed in range(1, 81):
        step(game, 1)
        current = pos(game, MAID)
        state, moving = observe(game)
        moved = math.dist(previous, current)
        print(f'PORTAL walk-in +{elapsed}: {current} moved={moved:.3f} contact={state}', flush=True)
        require(not moving and moved < 1 and state in ('none', 'pending'), 'Unexpected jump or stale contact on approach')
        if state == 'pending':
            require(7.5 < current[2] < 9.5 and 7.5 < current[0] < 10.5 and pos(game, 'TlmTest') == target,
                    'Contact was not at the portal between maid and owner')
            break
        previous = current
    else:
        raise AssertionError('Did not observe the maid walk into the live portal')
    # The live maid can wander through the stationary player after escaping. Isolate that
    # vanilla push only after the unassisted walk-in, without pinning or teleporting either.
    game.command('team add observer', 'Created team')
    game.command('team modify observer collisionRule never', 'Collision rule for team')
    game.command('team join observer TlmTest', 'Added TlmTest to team')
    require(matches(game, 'entity @a[name=TlmTest,team=observer]'), 'Missing stationary observer')
    glow = avoid(game, MAID)
    # A second physical contact can refresh the vanilla cooldown but must not retrigger glow.
    elapsed = 0
    for delta in (1, 9, 30, 60, 110):
        step(game, delta)
        elapsed += delta
        cooldown = int(entity_data(game, 'PortalCooldown'))
        remaining = int(entity_data(game, GLOW)) if matches(game, f'data entity {MAID} {GLOW}') else 0
        print(f'PORTAL lit after walk-in +{elapsed}: {pos(game, MAID)} cooldown={cooldown} glow={remaining}')
        require(pos(game, 'TlmTest') == target, f'Owner moved at +{elapsed}')
        require(300 - elapsed <= cooldown <= 300 and remaining == max(0, glow - elapsed)
                and observe(game)[0] == 'none' and matches(game, 'block 8 80 8 nether_portal[axis=x]'),
                'Avoidance retriggered or live gate lost')
    require(entity_data(game, 'UUID') == UID and entity_data(game, 'Owner') == owner
            and pos(game, 'TlmTest') == target, 'Pair or destination changed during walk-in')
    game.command('team remove observer', 'Removed team')
    portal(game, False)


def from_altar(game, client):
    game.command('tp TlmTest 8 80 8 180 0', 'Teleported')
    request(game, client, 'TAGS DEFAULT')
    click(game, client, -1, 'touhou_little_maid:hakurei_gohei')
    progression(game, TAME)
    require(inventory_count(game, 'minecraft:cake') == 0, 'Unexpected cake before box craft')
    passenger = boxed_maid(game, client)
    progression(game, TAME, SPAWN)
    require(inventory_count(game, 'minecraft:cake') == 1, 'Missing or duplicated cake reward')
    # Keep the empty hand required to interact with the box, regardless of reward slot.
    game.command('clear TlmTest minecraft:cake 1', 'Removed 1 item')
    box = '@e[type=touhou_little_maid:box,limit=1]'
    game.command(f'execute at {box} run tp TlmTest ~ 80 ~2.5 180 0', 'Teleported')
    for stage in (0, 1):
        request(game, client, f'BOX {stage}')
        require(entity_data_for(game, box, 'OpenStage') == str(stage + 1), 'Box did not advance')
    game.command('tick sprint 110', 'Sprint completed')
    game.command('tick freeze', 'The game is frozen')
    fresh = '@e[type=touhou_little_maid:maid,tag=!tlm_test,limit=1]'
    require(not matches(game, 'entity ' + box) and entity_data_for(game, fresh, 'UUID') == passenger
            and not matches(game, f'data entity {fresh} Owner') and not matches(game, f'entity {fresh[:-1]},nbt={{NoAI:1b}}]'),
            'Expected an active unowned maid released from the altar box')

    def client_glow(expected):
        words = (int(v) & 0xffffffff for v in passenger[3:-1].split(','))
        uid = uuid.UUID(hex=''.join(f'{word:08x}' for word in words))
        command = f'GLOW {uid} {str(expected).lower()}'
        client.send(command)
        client.expect('TLM_ALTAR done ' + command + '$', 15)

    # The second frame is perpendicular to the first and clear of the altar.
    game.command('fill 24 79 7 24 83 10 obsidian', 'Successfully filled')
    game.command('fill 24 80 8 24 82 9 air', 'Successfully filled')
    game.command('setblock 24 80 8 fire', 'Changed the block')
    for z in (8, 9):
        for y in (80, 81, 82):
            require(matches(game, f'block 24 {y} {z} nether_portal[axis=z]'), 'Missing Z portal')
    game.command('tp TlmTest 22.5 80 8.5', 'Teleported')
    game.command(f'tp {fresh} 24.5 80 8.5', 'Teleported')
    client_glow(False)
    glow = avoid(game, fresh)
    game.command('fill 24 80 8 24 82 9 air', 'Successfully filled')
    step(game, 10)
    client_glow(True)
    require(int(entity_data_for(game, fresh, GLOW)) == glow - 10, 'Altar maid glow refreshed')
    step(game, 200)
    client_glow(False)
    require(entity_data_for(game, fresh, 'UUID') == passenger and entity_data_for(game, fresh, 'PortalCooldown') == '90'
            and float(entity_data_for(game, fresh, 'Health').rstrip('f')) > 0
            and not matches(game, f'data entity {fresh} {GLOW}'), 'Altar maid lost or timers refreshed')
    print(f'PORTAL altar {passenger}: released, glow false -> true -> false, cooldown=90')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'portal-follow-')
    install_contact_probe(work, cp, artifact)
    with TestClients() as clients, server(work, cp, 'follow', port, clients=clients) as game:
        game.command('forceload add -32 -32 47 47', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill -32 79 -32 47 79 47 stone', 'Successfully filled')
        game.command(f'summon touhou_little_maid:maid {ENTRY} '
                     f'{{Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b,UUID:{UID}}}', 'Summoned new')
        with client_session(work, artifact, port, game, 'TAME') as client:
            require(math.dist(pos(game, MAID), pos(game, 'TlmTest')) < 3, 'Maid outside interaction range')
            progression(game)
            game.command(HAND + 'minecraft:cake', 'Replaced a slot')
            client.expect('TLM_TEST tamed')
            progression(game, TAME)
            game.command('tick freeze', 'The game is frozen')
            owner = entity_data_for(game, 'TlmTest', 'UUID')
            require(entity_data(game, 'UUID') == UID and entity_data(game, 'Owner') == owner, 'Unexpected pair')
            game.command(f'data merge entity {MAID} {{NoAI:0b}}', 'Modified entity data')
            follow(game, 'walk before', '16.5 80 8.5', walking=True)
            require(entity_data(game, RADIUS) == '8', 'Unexpected follow radius')
            follow(game, 'recall before', '40.5 80 8.5')
            # An escape can land on the observer. Vanilla player push momentum survives /tp
            # and spoils the next fixed-owner sample. Keep the position assertion exact.
            game.command('team add before_walk', 'Created team')
            game.command('team modify before_walk collisionRule never', 'Collision rule for team')
            game.command('team join before_walk TlmTest', 'Added TlmTest to team')
            glow = contact(game)
            elapsed = follow(game, 'recall after', '-23.5 80 8.5')
            x, _, z = pos(game, MAID)
            elapsed += follow(game, 'walk after', f'{x + 8} 80 {z}', walking=True)
            remaining = int(entity_data(game, GLOW)) if matches(game, f'data entity {MAID} {GLOW}') else 0
            require(int(entity_data(game, 'PortalCooldown')) == 290 - elapsed and
                    remaining == max(0, glow - elapsed), 'Owner follow changed portal timers')
            require(entity_data(game, 'UUID') == UID and entity_data(game, 'Owner') == owner, 'Pair changed')
            game.command('team remove before_walk', 'Removed team')
            walk_into_portal(game, owner)
        # The first maid can finish inside the future altar footprint (x,z = 4..11).
        # Move her only after the live gate, movement and cooldown assertions are over.
        health = entity_data(game, 'Health')
        game.command(f'data merge entity {MAID} {{NoAI:1b}}', 'Modified entity data')
        game.command(f'tp {MAID} 14.5 80 3.5', 'Teleported')
        require(pos(game, MAID) == (14.5, 80, 3.5), 'First maid not clear of the altar')
        game.command('fill 7 80 8 10 83 8 air replace obsidian', 'Successfully filled')
        game.command('place template touhou_little_maid:altar_south 4 80 4', 'Loaded template "touhou_little_maid:altar_south"')
        game.command('tick unfreeze', 'The game is running normally')
        with client_session(work, artifact, port, game, 'ALTAR') as client:
            from_altar(game, client)
            require(entity_data(game, 'UUID') == UID and entity_data(game, 'Owner') == owner
                    and entity_data(game, 'Health') == health and float(health.rstrip('f')) > 0
                    and not matches(game, 'entity @e[type=touhou_little_maid:tombstone]'),
                    'First maid lost or hurt during the altar test')
            print('PASS: both maids alive, first maid owner and health preserved, no tombstone')
    require(clients.sessions == 2 and len(clients.players) == 1, 'Expected the same client across both sessions')
    print('PASS: owner walk and recall before and after avoidance, walk-in with lit gate, altar box release and client glow')


if __name__ == '__main__':
    run()
