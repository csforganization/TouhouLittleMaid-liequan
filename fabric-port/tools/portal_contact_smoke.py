"""Exercise failed landings, continuous contact and a real spawn egg on a dedicated server."""

import shutil

from portal_smoke import ENTRY, GLOW, UID, departed, escape, frame, matches, portal, snapshot
from smoke import (MAID, build_probe, entity_data_for, prepare_entity_chunk, prepare_server,
                   require, server, verify)
from utility_smoke import step


def install_contact_probe(work, cp, artifact):
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'PortalContactProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/portal-probe.jar')


def observe(game):
    result = game.command('tlm_portal_contact', r'TLM_PORTAL_CONTACT (\w+)(?: moving=(true|false) .*)?')
    require(result[2] is not None, 'Tagged maid unavailable for contact observation')
    return result[1], result[2] == 'true'


def contact(game, expected):
    state, _ = observe(game)
    require(state == expected, f'Expected {expected} contact, got {state}')


def blocked_landing(game):
    game.command(f'summon touhou_little_maid:maid {ENTRY} '
                 f'{{Tags:["tlm_test"],NoAI:1b,Invulnerable:1b,PersistenceRequired:1b,UUID:{UID}}}', 'Summoned new')
    contact(game, 'none')
    step(game, 1)
    contact(game, 'pending')
    initial = snapshot(game, 'contact queued')
    require(initial == ('[8.5d, 80.0d, 8.5d]', 0, 0), 'Unexpected first contact')
    # Cover the whole +/-8 destination range before the next base tick. Keep the frame intact.
    portal(game, False)
    game.command('fill -1 80 -1 18 90 18 stone replace air', 'Successfully filled')
    contact(game, 'pending')
    step(game, 1)
    contact(game, 'none')
    require(snapshot(game, 'blocked landing') == initial, 'Failed escape applied a success effect')
    game.command('fill -1 80 -1 18 90 18 air replace stone', 'Successfully filled')
    departed(game, initial, (1, 20))
    contact(game, 'none')


def continuous_contact(game):
    portal(game, True)
    first = escape(game, 'open landing')
    contact(game, 'none')
    portal(game, True)
    game.command(f'tp {MAID} {ENTRY}', 'Teleported')
    elapsed = 0
    for delta in (1, 19, 20):
        step(game, delta)
        elapsed += delta
        contact(game, 'none')
        require(snapshot(game, f'in portal +{elapsed}') == ('[8.5d, 80.0d, 8.5d]', 300, first[2] - elapsed),
                'Continuous contact should refresh only the vanilla cooldown')
    # Leave the gate burning: neither its continued existence nor proximity is contact.
    game.command(f'tp {MAID} 24.5 80 8.5', 'Teleported')
    departed(game, ('[24.5d, 80.0d, 8.5d]', 300, first[2] - elapsed), (1, 299, 20))
    contact(game, 'none')
    require(matches(game, 'block 8 80 8 nether_portal[axis=x]'), 'Gate no longer active')


def spawn_egg(game):
    fresh = '@e[type=touhou_little_maid:maid,tag=!tlm_test,limit=1]'
    require(not matches(game, 'entity ' + fresh), 'Unexpected second maid')
    game.command('setblock 8 80 7 dispenser[facing=south]', 'Changed the block')
    game.command('item replace block 8 80 7 container.0 with touhou_little_maid:maid_spawn_egg', 'Replaced')
    game.command('setblock 8 80 6 redstone_block', 'Changed the block')
    step(game, 4)
    require(matches(game, f'entity {fresh[:-1]},x=8.5,y=80,z=8.5,distance=..1]') and
            not matches(game, f'entity {fresh[:-1]},nbt={{NoAI:1b}}]') and
            not matches(game, f'data entity {fresh} Owner'), 'Egg did not create an active unowned maid in the gate')
    uid = entity_data_for(game, fresh, 'UUID')
    require(entity_data_for(game, fresh, 'PortalCooldown') == '0' and not matches(game, f'data entity {fresh} {GLOW}'),
            'Egg maid already cooling down before first tick')
    for elapsed in range(1, 41):
        step(game, 1)
        if int(entity_data_for(game, fresh, 'PortalCooldown')) == 300:
            break
    else:
        raise AssertionError('Fresh spawn egg maid did not escape')
    portal(game, False)
    glow = int(entity_data_for(game, fresh, GLOW))
    require(0 < glow <= 200, 'Missing spawn egg avoidance effect')
    print(f'PORTAL spawn egg {uid} escape +{elapsed}: {entity_data_for(game, fresh, "Pos")} glow={glow}')
    step(game, 60)
    require(entity_data_for(game, fresh, 'UUID') == uid and entity_data_for(game, fresh, 'PortalCooldown') == '240'
            and int(entity_data_for(game, fresh, GLOW)) == glow - 60, 'Fresh maid kept escaping without a gate')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'portal-')
    install_contact_probe(work, cp, artifact)
    with server(work, cp, 'contacts', port) as game:
        game.command('forceload add -32 -32 47 47', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('tick freeze', 'The game is frozen')
        game.command('tick rate 100', 'Set the target tick rate to 100')
        frame(game)
        portal(game, True)
        blocked_landing(game)
        continuous_contact(game)
        spawn_egg(game)
    print('PASS: failed landing consumed, continuous contact, departure with live gate and active spawn egg maid')


if __name__ == '__main__':
    run()
