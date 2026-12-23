"""Verify real Nether portal contact, departure and re-entry on a packaged dedicated server."""

from smoke import (MAID, entity_data, entity_data_for, prepare_entity_chunk, prepare_server,
                   require, server, verify)
from utility_smoke import step

ENTRY = '8.5 80 8.5'
UID = '[I; 0, 0, 0, 6601]'
GLOW = 'active_effects[{id:"minecraft:glowing"}].duration'
CONTROL = '@e[type=touhou_little_maid:maid,tag=no_portal,limit=1]'


def matches(game, condition):
    return game.command('execute if ' + condition, 'Test passed|Test failed')[0] == 'Test passed'


def frame(game):
    # Dry solid floor over the full random destination range, no owner, bauble or competing AI.
    for x in (-32, -16, 0, 16, 32):
        game.command(f'fill {x} 70 -32 {x + 15} 79 47 stone', 'Successfully filled')
    for edge in ('7 79 8 10 79 8', '7 83 8 10 83 8', '7 80 8 7 82 8', '10 80 8 10 82 8'):
        game.command('fill ' + edge + ' obsidian', 'Successfully filled')


def portal(game, lit):
    if lit:
        game.command('setblock 8 80 8 fire', 'Changed the block')
    else:
        game.command('fill 8 80 8 9 82 8 air', 'Successfully filled')
    expected = 'nether_portal[axis=x]' if lit else 'air'
    for x in (8, 9):
        for y in (80, 81, 82):
            require(matches(game, f'block {x} {y} 8 {expected}'), f'Bad portal at {x} {y} 8')


def snapshot(game, label):
    require(entity_data(game, 'UUID') == UID and
            matches(game, f'entity {MAID[:-1]},x=8,y=80,z=8,distance=..50]'),
            'Maid lost, replaced or outside the overworld test area')
    pos = entity_data(game, 'Pos')
    cooldown = int(entity_data(game, 'PortalCooldown'))
    glow = int(entity_data(game, GLOW)) if matches(game, f'data entity {MAID} {GLOW}') else 0
    print(f'PORTAL {label}: {pos} cooldown={cooldown} glow={glow}', flush=True)
    return pos, cooldown, glow


def escape(game, label):
    # A random landing can fail; only actual contact while the frame is lit permits retries.
    for n in range(1, 41):
        step(game, 1)
        if int(entity_data(game, 'PortalCooldown')) > 0:
            first = snapshot(game, f'{label} escape tick {n}')
            require(first[1] == 300 and 0 < first[2] <= 200, 'Missing portal cooldown or glow')
            portal(game, False)
            return first
    raise AssertionError('No avoidance while inside a live portal')


def departed(game, before, ticks):
    elapsed = 0
    samples = []
    for delta in ticks:
        step(game, delta)
        elapsed += delta
        samples.append((elapsed, snapshot(game, f'no portal +{elapsed}')))
    pos, cooldown, glow = before
    for elapsed, actual in samples:
        expected = (pos, max(0, cooldown - elapsed), max(0, glow - elapsed))
        require(actual == expected, f'After departure +{elapsed}: expected {expected}, got {actual}')
    return samples[-1][1]


def run():
    work, port, cp = prepare_server(verify(), 'portal-')
    with server(work, cp, 'contact', port) as game:
        game.command('forceload add -32 -32 47 47', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('tick freeze', 'The game is frozen')
        game.command('tick rate 100', 'Set the target tick rate to 100')
        frame(game)
        game.command('summon touhou_little_maid:maid 24.5 80 8.5 '
                     '{Tags:["no_portal"],NoAI:1b,PersistenceRequired:1b}', 'Summoned new')
        portal(game, True)
        game.command(f'summon touhou_little_maid:maid {ENTRY} '
                     f'{{Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b,UUID:{UID}}}', 'Summoned new')
        require(snapshot(game, 'fresh') == ('[8.5d, 80.0d, 8.5d]', 0, 0), 'Expected a fresh maid')
        first = escape(game, 'fresh')
        departed(game, first, (1, 5, 10))
        require(entity_data_for(game, CONTROL, 'Pos') == '[24.5d, 80.0d, 8.5d]' and
                entity_data_for(game, CONTROL, 'PortalCooldown') == '0' and
                not matches(game, f'data entity {CONTROL} {GLOW}'), 'No-contact control moved or glowing')
        departed(game, snapshot(game, 'cooling'), (283, 1))
        portal(game, True)
        game.command(f'tp {MAID} {ENTRY}', 'Teleported')
        second = escape(game, 're-entry')
        departed(game, second, (1, 10))
    with server(work, cp, 'restart', port) as game:
        prepare_entity_chunk(game)
        game.command('tick freeze', 'The game is frozen')
        require(matches(game, 'loaded 8 80 8'), 'Missing forced chunk after restart')
        resumed = snapshot(game, 'restart')
        require(resumed[0] == second[0] and 0 < resumed[1] <= 289, 'Lost saved position or cooldown')
        departed(game, resumed, (10,))
    print('PASS: real portal, single escape, departure, cooldown expiry, re-entry, restart and no-contact control')


if __name__ == '__main__':
    run()
