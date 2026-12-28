"""Real owner, ordinary and obstructed recalls, home/standby transitions and a saved sit order."""
import argparse
import math

from compat_smoke import CLOTH
from load_fixture import select_build
from menu_smoke import OWNER, setup
from portal_contact_smoke import install_contact_probe
from portal_follow_smoke import RADIUS, follow, pos
from settings_screen import act
from smoke import MAID, client_session, entity_data, prepare_entity_chunk, prepare_server, require, server
from utility_smoke import step


def obstructed(game, control):
    # Only the owner's single stone pillar can support a mob at y=83..85.
    # It is too close to use for a recall. The floor four blocks down is walkable.
    game.command('setblock 23 83 8 stone', 'Changed the block')
    game.command('tp TlmTest 23.5 84 8.5', 'Teleported')
    start = previous = pos(game, MAID)
    target = pos(game, 'TlmTest')
    distances = []
    largest = 0
    for _ in range(12):
        step(game, 5)
        point = pos(game, MAID)
        distances.append(math.dist(point, target))
        largest = max(largest, math.dist(point, previous))
        previous = point
        if distances[-1] < 7:
            break
    require(pos(game, 'TlmTest') == target and largest < 3.5 and point[1] == 80, 'Unexpected teleport')
    print('Obstructed recall, distances every 5 ticks', [round(d, 2) for d in distances], 'largest step', largest)
    if not control:
        require(distances[-1] < 7 and start[0] + 8 < point[0], 'Owner walk interrupted by failed recalls')


def run():
    args, artifact, version = select_build(argparse.ArgumentParser(description=__doc__))
    work, port, cp = prepare_server(artifact, 'follow-standby-')
    install_contact_probe(work, cp, artifact)
    with server(work, cp, 'follow-server', port) as game:
        uid = setup(game)
        game.command('forceload add 16 0 47 15', 'to be force loaded')
        game.command('fill 16 79 0 47 79 15 stone', 'Successfully filled')
        game.command('time set noon', 'Set minecraft:overworld')
        game.command('time pause', 'Paused clock')
        with client_session(work, artifact, port, game, 'FOLLOW', extras=(CLOTH,), probe='SettingsProbe') as client:
            game.command('clear TlmTest', 'Removed|No items were found')
            game.command('tick freeze', 'The game is frozen')
            game.command('tick rate 80', 'Set the target tick rate to 80')
            game.command(f'data merge entity {MAID} {{NoAI:0b}}', 'Modified entity data')
            obstructed(game, args.reference)
            if args.reference:
                print('Control observation', version)
                return
            follow(game, 'safe recall', '45.5 80 8.5')
            x, _, z = pos(game, MAID)
            game.command(f'tp TlmTest {x} 80 {z + 2} 180 20', 'Teleported')
            step(game, 2)
            game.command('tick rate 20', 'Set the target tick rate to 20')
            game.command('tick unfreeze', 'The game is running normally')
            act(client, 'SHIFT_MAID')
            client.expect('TLM_SETTINGS msg message.touhou_little_maid.standby')
            game.command('tick freeze', 'The game is frozen')
            step(game, 10)
            require(entity_data(game, 'Sitting') == '1b', 'Order not saved')
            saved = pos(game, MAID)
            game.command('tp TlmTest 8.5 80 8.5', 'Teleported')
            step(game, 50)
            require(math.dist(saved, pos(game, MAID)) < 0.15, 'Intentional standby ignored')
            game.command(f'tp TlmTest {saved[0]} 80 {saved[2] + 2} 180 20', 'Teleported')
            step(game, 2)
            game.command('tick unfreeze', 'The game is running normally')
            act(client, 'OPEN empty', 'MAID_STATE true false', 'CLEAR_TOASTS', 'SNAP standby', 'MAID_BUTTON resume',
                'MAID_STATE false false', 'SNAP resumed', 'CLOSE')
            game.command('tick freeze', 'The game is frozen')
            require(entity_data(game, 'Sitting') == '0b', 'Still on standby')
            follow(game, 'after resume', '8.5 80 8.5')
            x, _, z = pos(game, MAID)
            game.command(f'tp TlmTest {x} 80 {z + 2} 180 20', 'Teleported')
            step(game, 2)
            game.command('tick unfreeze', 'The game is running normally')
            act(client, 'SHIFT_MAID', 'OPEN empty', 'MAID_STATE true false', 'MAID_BUTTON home',
                'MAID_STATE true true', 'MAID_BUTTON resume', 'MAID_STATE false true', 'CLOSE')
            game.command('tick freeze', 'The game is frozen')
            game.command('tp TlmTest 42.5 80 8.5', 'Teleported')
            step(game, 40)
            require(pos(game, MAID)[0] < 24, 'Resuming in Home mode enabled following')
            x, _, z = pos(game, MAID)
            game.command(f'tp TlmTest {x} 80 {z + 2} 180 20', 'Teleported')
            step(game, 2)
            game.command('tick unfreeze', 'The game is running normally')
            act(client, 'SHIFT_MAID', 'OPEN empty', 'MAID_STATE true true', 'MAID_BUTTON home',
                'MAID_STATE false false', 'CLOSE')
            game.command('tick freeze', 'The game is frozen')
            require(entity_data(game, RADIUS) == '8', 'Stale home radius')
            follow(game, 'after Home off', '42.5 80 8.5')
            x, _, z = pos(game, MAID)
            game.command(f'tp TlmTest {x} 80 {z + 2} 180 20', 'Teleported')
            step(game, 2)
            game.command('tick unfreeze', 'The game is running normally')
            act(client, 'SHIFT_MAID', 'SHIFT_MAID')
            client.expect('TLM_SETTINGS msg message.touhou_little_maid.resume_follow')
            act(client, 'SHIFT_MAID')
            game.command('tick freeze', 'The game is frozen')
            require(entity_data(game, 'Sitting') == '1b', 'No final sit order')
            game.command(f'data merge entity {MAID} {{"fabric:attachments":{{"touhou_little_maid:task":'
                         '{"restrict_center":[I;146,65,83],restrict_radius:12}}}', 'Modified entity data')
            # Fabric applies /data attachment changes after vanilla loading. Save the actual old state,
            # then check the migration on a real world restart.
            require(entity_data(game, 'Sitting') == '1b' and entity_data(game, RADIUS) == '12', 'No legacy fixture')
        game.command('save-all flush', 'Saved the game')
    with server(work, cp, 'restart', port) as game:
        prepare_entity_chunk(game)
        require(entity_data(game, 'UUID') == uid and entity_data(game, 'Owner') == OWNER
                and entity_data(game, 'Sitting') == '1b' and entity_data(game, RADIUS) == '8', 'Restart lost order')
    print('PASS obstructed recall walks, safe recall, explicit standby, backpack resume, Home toggles, old center, restart')


if __name__ == '__main__':
    run()
