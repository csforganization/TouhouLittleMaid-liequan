"""Distinguish an actual pre-unload rescue from a queued move into an unloaded world section."""

import argparse
import re
import shutil

from backup_smoke import OTHER_OWNER, OWNER, identifier
from portal_smoke import matches
from smoke import (TestClients, build_probe, client_session, entity_data_for, prepare_entity_chunk,
                   prepare_server, require, server, verify)

IDS = set(range(6801, 6809))
FOLLOW = set(range(6801, 6807))
ACTIVE = set(range(6801, 6804))
HOME, OFFLINE = 6807, 6808
ANCHOR = '2056 2056'
SOURCE = '2072 2056'


def observe(game, *, index=False):
    game.send('tlm_recall_index' if index else 'tlm_recall_visible')
    rows = {}
    for uid in sorted(IDS):
        row = game.expect(rf'TLM_RECALL id={uid} (.*) indexed=(true|false|unread)$')
        require((row[2] != 'unread') == index, 'Unexpected index read')
        rows[uid] = row[1], row[2]
    return rows


def check_markers(game):
    count = game.command('execute if entity @e[type=touhou_little_maid:maid]', r'Test passed\. Count: (\d+)|Test failed')
    require(count[1] == str(len(IDS)), 'Unexpected number of maids')
    for uid in sorted(IDS):
        target = f'@e[type=touhou_little_maid:maid,tag=r{uid},limit=1]'
        require(entity_data_for(game, target, 'UUID') == f'[I; 0, 0, 0, {uid}]'
                and entity_data_for(game, target, 'Owner') == (OTHER_OWNER if uid == OFFLINE else OWNER)
                and entity_data_for(game, target, 'MaidInventory.stacks[{id:"minecraft:diamond"}].count') == str(uid - 6800),
                f'Identity or inventory changed on {uid}')


def prepare_border(game):
    # Adjacent to a forced chunk: tracked, but outside the entity ticking area. Normal AI cannot
    # recall the maid before the pre-unload hook gets to run. Check the actual status, not just tickets.
    game.command(f'forceload add {ANCHOR}', 'to be force loaded')
    prepare_entity_chunk(game, '2056 80 2056')
    game.command('tick sprint 300', 'Sprint completed')


def create(game):
    game.command('forceload add 0 0', 'to be force loaded')
    prepare_entity_chunk(game)
    game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
    game.command('forceload add ' + SOURCE, 'to be force loaded')
    prepare_entity_chunk(game, '2072 80 2056')
    game.command('fill 2064 79 2048 2079 79 2063 stone', 'Successfully filled')
    prepare_border(game)
    game.command('forceload remove ' + SOURCE, 'Unmarked chunk')
    game.command('tick sprint 500', 'Sprint completed')
    for uid in sorted(IDS):
        x = 2065 + (uid - 6801) % 4 * 3
        z = 2052 if uid <= 6804 else 2058
        owner = OTHER_OWNER if uid == OFFLINE else OWNER
        state = [f'Tags:["tlm_recall","r{uid}"]', f'UUID:[I;0,0,0,{uid}]', 'Owner:' + owner,
                 'PersistenceRequired:1b', 'NoAI:' + ('0b' if uid in ACTIVE else '1b'),
                 'MaidInventory:{stacks:[{id:"minecraft:diamond",count:' + str(uid - 6800) + '}' + ',{}' * 35 + ']}']
        if uid == HOME:
            state.append('"fabric:attachments":{"touhou_little_maid:config":{boolean_value:511L,pickup_type:"all",sound_freq:1f}}')
        game.command(f'summon touhou_little_maid:maid {x}.5 80 {z}.5 ' + '{' + ','.join(state) + '}', 'Summoned new')
    check_markers(game)


def at_owner(position):
    x, y, z = map(float, position[1:-1].split(', '))
    return 5.5 <= x <= 11.5 and y == 80 and 7.5 <= z <= 13.5


def depart(game, *, online):
    for uid, (state, _) in observe(game).items():
        flags = (f'ticks=0 home={uid == HOME} movable=true ai={uid in ACTIVE} '
                 f'ownerOnline={online and uid != OFFLINE} ticking=false').lower()
        require(state.startswith('pos=(20') and state.lower().endswith(flags), f'Wrong initial state {uid}: {state}')
    game.command('forceload remove ' + ANCHOR, 'Unmarked chunk')
    game.command('tick sprint 500', 'Sprint completed')
    require(not matches(game, 'loaded 2056 80 2056'), 'Anchor is still loaded')
    rows = observe(game)
    visible = {uid for uid, (state, _) in rows.items() if state != 'absent'}
    returns = re.findall(r'TLM_RECALL return id=(\d+) success=(\w+) moving=(\w+) pos=(\(.*?\)) '
                         r'target=(\(.*?\)) ticks=(\d+) owner=([\da-f-]+)', game.log.read_text())
    for row in returns:
        print('RETURN', *row)
    attempts = [int(row[0]) for row in returns]
    expected = FOLLOW if online else set()
    require(set(attempts) == expected and len(attempts) == len(expected), f'Wrong pre-unload calls: {attempts}')
    require(all(row[5] == '0' and row[6] == identifier(OWNER) for row in returns), 'Not a pre-tick owner recall')
    selected = {int(row[0]) for row in returns if row[1] == 'true'}
    immediate = {int(row[0]) for row in returns if row[2] == 'false' and at_owner(row[3])}
    print('DEPART online=', online, 'selected=', sorted(selected), 'immediate=', sorted(immediate), 'visible=', sorted(visible))
    return selected, immediate, visible


def recover(game, expected):
    prepare_entity_chunk(game)
    rows = observe(game, index=True)
    loaded = {uid for uid, (state, _) in rows.items() if state != 'absent'}
    indexed = {uid for uid, (_, saved) in rows.items() if saved == 'true'}
    print('RESTART loaded=', sorted(loaded), 'indexed=', sorted(indexed), 'missing=', sorted(IDS - loaded - indexed))
    require(loaded == expected, 'Wrong positions with source unloaded')
    prepare_border(game)
    check_markers(game)
    require(all(state != 'absent' and saved == 'false' for state, saved in observe(game, index=True).values()),
            'Reloading originals left a stale index')
    return indexed


def excluded_owners(game):
    # Same player, source chunk and originals. Neither exclusion should even try a landing.
    nether = 'execute in minecraft:the_nether run '
    for mode, dimension in [('spectator', 'overworld'), ('creative', 'the_nether')]:
        game.command(f'gamemode {mode} TlmTest', 'game mode to ' + mode.title())
        if dimension == 'the_nether':
            # Don't carry a long fall from above the Nether roof back into the survival check.
            game.command(nether + 'forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game, '8 160 10', prefix=nether)
            game.command(nether + 'setblock 8 159 10 stone', 'Changed the block')
            game.command(nether + 'tp TlmTest 8.5 160 10.5', 'Teleported')
            game.command(nether + 'forceload remove 0 0', 'Unmarked chunk')
        require(entity_data_for(game, 'TlmTest', 'Dimension') == f'"minecraft:{dimension}"', 'Owner in wrong level')
        for uid, (state, _) in observe(game).items():
            require(state.startswith('pos=(20') and 'ticks=0 ' in state and state.endswith('ticking=false'), state)
            if uid in FOLLOW:
                require('ownerOnline=true' in state, 'Online owner not resolved')
        game.command('forceload remove ' + ANCHOR, 'Unmarked chunk')
        game.command('tick sprint 500', 'Sprint completed')
        require(not matches(game, 'loaded 2056 80 2056'), 'Anchor still loaded')
        require('TLM_RECALL return id=' not in game.log.read_text(), f'Unexpected recall during {mode}/{dimension}')
        require(recover(game, set()) == IDS, f'Missing index during {mode}/{dimension}')
        print(f'PASS: {mode}/{dimension}, no recall, eight indexed and reloaded without reconnecting')
    require(entity_data_for(game, 'TlmTest', 'Pos') == '[8.5d, 160.0d, 10.5d]', 'Owner left the Nether platform')
    game.command('execute in minecraft:overworld run tp TlmTest 8.5 80 10.5', 'Teleported')
    game.command('tick sprint 30', 'Sprint completed')
    require(entity_data_for(game, 'TlmTest', 'fall_distance') == '0.0d', 'Owner still falling')
    game.command('gamemode survival TlmTest', 'game mode to Survival')


def run(online):
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'backup-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'RecallProbe', server_side=True, extra_mixins=('RecallReturnMixin',))
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/recall-probe.jar')
    with server(work, cp, 'offline', port) as game:
        create(game)
        require(depart(game, online=False) == (set(), set(), set()), 'Offline owner caused a recall')
    with TestClients() as clients:
        with server(work, cp, 'restart', port, clients=clients) as game:
            require(recover(game, set()) == IDS, 'Offline unload lost an index entry')
            print('PASS: offline unload, restart, full index, identities and eight inventory markers')
            if not online:
                return
            with client_session(work, artifact, port, game, 'BACKUP'):
                require(entity_data_for(game, 'TlmTest', 'UUID') == OWNER, 'Wrong test owner')
                excluded_owners(game)
                # The only floor within +/-1 vertically is directly under the owner, excluded by proximity.
                game.command('setblock 8 86 10 stone', 'Changed the block')
                game.command('tp TlmTest 8.5 87 10.5', 'Teleported')
                game.command('tick sprint 30', 'Sprint completed')
                require(entity_data_for(game, 'TlmTest', 'Health') == '20.0f', 'Owner hurt before unloading')
                require(depart(game, online=True) == (set(), set(), set()), 'Found a landing in midair')
                require(entity_data_for(game, 'TlmTest', 'Pos') == '[8.5d, 87.0d, 10.5d]', 'Owner left the pillar')
        with server(work, cp, 'floor', port, clients=clients) as game:
            require(recover(game, set()) == IDS, 'Failed landing lost an index entry')
            print('PASS: no safe landing, all eight originals indexed after restart')
            game.command('setblock 8 86 10 air', 'Changed the block')
            with client_session(work, artifact, port, game, 'BACKUP'):
                require(entity_data_for(game, 'TlmTest', 'UUID') == OWNER, 'Wrong returning owner')
                selected, immediate, visible = depart(game, online=True)
    with server(work, cp, 'recover', port) as game:
        indexed = recover(game, visible)
    require(selected & ACTIVE and selected - ACTIVE, 'No valid landing in one of the two groups')
    require(selected == immediate == visible and indexed == IDS - visible, 'Selection, relocation and saved index disagree')
    print('PASS: same-level online pre-unload recall, home and offline controls, restart and reloading both sections')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--client', action='store_true', help='also check pre-unload recall with one private Xvfb player')
    run(parser.parse_args().client)
