"""Check attachment timing and values with a real death screen, a second client and a server restart."""
import argparse
import re
from unittest.mock import patch

import smoke
from load_fixture import select_build
from menu_smoke import actions
from smoke import (MAID_COUNT, POWER, TestClients, client_session, entity_data_for, prepare_entity_chunk,
                   prepare_server, require, server)


def check(game, owner, guest, expected, label):
    for client in (owner, guest):
        actions(client, f'ATTACHMENTS TlmTest {expected} 7')
    require(entity_data_for(game, 'TlmTest', POWER) == f'{expected}f', label + ': incorrect power on server')
    require(entity_data_for(game, 'TlmTest', MAID_COUNT) == '7', label + ': incorrect maid count on server')
    print('TLM_PROBE PASS', label, 'both clients and server', expected, 'P, 7 maids')


def run():
    options, jar, version = select_build(argparse.ArgumentParser(description=__doc__))
    with patch.object(smoke, 'VERSION', version), TestClients() as pool:
        work, port, cp = prepare_server(jar, 'player-respawn-')
        with server(work, cp, 'respawn', port, clients=pool) as game:
            game.command('forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game)
            game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
            game.command('scoreboard objectives add deaths deathCount', 'Created new objective')
            with client_session(work, jar, port, game, 'MENU_GUEST') as guest, \
                    client_session(work, jar, port, game, 'MENU_OWNER') as owner:
                game.send('spawnpoint TlmTest 8 80 10')
                game.send('tlm maid_num set TlmTest 7')
                game.command('tlm power set TlmTest 2.25', 'power point has changed')
                check(game, owner, guest, 2.25, 'initial')
                for i, (keep, auto, value) in enumerate(((True, False, 2.25), (False, False, 1.25),
                                                         (False, True, .25), (False, False, 0.0),
                                                         (True, True, 0.0)), 1):
                    for rule, enabled in [('keep_inventory', keep), ('immediate_respawn', auto)]:
                        game.command(f'gamerule minecraft:{rule} {str(enabled).lower()}', rule + '.*' + str(enabled).lower())
                    game.command('kill TlmTest', 'Killed TlmTest')
                    game.command('scoreboard players get TlmTest deaths', rf'TlmTest has {i} \[deaths\]')
                    if not auto:
                        actions(owner, 'RESPAWN')
                    check(game, owner, guest, value, f'death {i} keep={keep} immediate={auto}')
                game.command('tlm power set TlmTest 3.75', 'power point has changed')
                check(game, owner, guest, 3.75, 'after command')
        with server(work, cp, 'restored', port, clients=pool) as game:
            with client_session(work, jar, port, game, 'MENU_GUEST') as guest, \
                    client_session(work, jar, port, game, 'MENU_OWNER') as owner:
                check(game, owner, guest, 3.75, 'after restart')
    warnings = 0
    for client in (owner, guest):
        hits = re.findall(r'^.*(?:unknown target|unknown (?:entity|attachment)|未知目标的附件).*$',
                          client.log.read_text(), flags=re.I | re.M)
        warnings += len(hits)
        print(client.log.name, 'unknown targets', len(hits), hits[:1])
    if not options.reference:
        require(warnings == 0, 'Attachment updates reached an unknown entity')
    print('PASS', version, '5 respawns, 2 clients + restart, 7 maids, power preserved/lost once, warnings', warnings)


if __name__ == '__main__':
    run()
