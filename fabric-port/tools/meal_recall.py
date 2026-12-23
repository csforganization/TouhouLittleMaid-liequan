"""An AI-started meal crosses a non-ticking border, a real unload and owner recall."""

import argparse
import json
import shutil

import recall_unload_smoke as recall
from meal_resume_smoke import KEEP, PROGRESS, SHIELD, SOUP, SWORD
from smoke import (TestClients, build_probe, client_session, entity_data_for, prepare_entity_chunk,
                   prepare_server, require, server, verify)
from task_smoke import match


def who(uid):
    return f'@e[type=touhou_little_maid:maid,tag=r{uid},limit=1]'


def meals(game, ids, stage, done=False):
    result = {}
    for uid in sorted(ids):
        maid = who(uid)
        off = uid % 2 == 1
        require(match(game, 'data entity ' + maid + ' ' + PROGRESS) != done, f'{stage}: bad progress {uid}')
        if not done:
            hand = 'OFF_HAND' if off else 'MAIN_HAND'
            require(entity_data_for(game, maid, PROGRESS + '.Hand') == f'"{hand}"', 'Wrong hand')
            result[uid] = int(entity_data_for(game, maid, PROGRESS + '.Remaining'))
            require(0 < result[uid] < 400, 'Meal never started')
        else:
            slot = 'MaidInventory.stacks[{id:"minecraft:bowl"}].count' if off else 'equipment.mainhand.count'
            require(entity_data_for(game, maid, slot) == '1', 'Bowl missing')
            if not off:
                require(entity_data_for(game, maid, 'equipment.mainhand.id') == '"minecraft:bowl"', 'Main hand changed')
            require(entity_data_for(game, maid, 'MaidHideInventory.stacks') == '[{}]', 'Reserved hand still occupied')
        expected = ('emerald' if done else 'mushroom_stew') if off else 'shield'
        require(match(game, f'items entity {maid} weapon.offhand minecraft:{expected}'), 'Wrong offhand')
    print('MEALS', stage, sorted(ids), result)
    require(not match(game, 'entity @e[type=minecraft:item]'), 'Unexpected loose stack')
    return result


def start(game):
    recall.create(game)
    game.command('tick freeze', 'The game is frozen')
    game.command('time set noon', 'Set minecraft:overworld')
    game.command('time pause', 'Paused clock')
    game.command('fill 2048 79 2048 2063 79 2063 stone', 'Successfully filled')
    # The base fixture never ticks its home control. Give it a real home before enabling ticks.
    home = '[I;2071,80,2058]'
    game.command(f'data merge entity {who(recall.HOME)} '
                 f'{{MaidSchedulePos:{{Work:{home},Idle:{home},Sleep:{home},Configured:1b}}}}', 'Modified entity data')
    for uid in sorted(recall.IDS):
        i = uid - 6800
        hands = {'mainhand': SWORD, 'offhand': KEEP} if i % 2 else {'mainhand': SOUP, 'offhand': SHIELD}
        stacks = [{'id': 'minecraft:diamond', 'count': i}, SOUP if i % 2 else {}] + [{}] * 34
        game.command(f'tp {who(uid)} {2048 + 3 * ((i-1) % 4) + 1}.5 80 {2052 if i <= 4 else 2058}.5', 'Teleported')
        game.command(f'data merge entity {who(uid)} {{NoAI:0b,Health:8f,equipment:{json.dumps(hands)},'
                     'MaidInventory:{stacks:' + json.dumps(stacks) + '}}', 'Modified entity data')
    game.command('tick sprint 24', 'Sprint completed')
    for uid in sorted(recall.IDS - recall.ACTIVE):
        game.command(f'data merge entity {who(uid)} {{NoAI:1b}}', 'Modified entity data')
    game.command('tick sprint 3', 'Sprint completed')
    active = meals(game, recall.IDS, 'active')
    for uid in sorted(recall.IDS):
        x = 2065 + (uid-6801) % 4 * 3
        game.command(f'tp {who(uid)} {x}.5 80 {2052 if uid <= 6804 else 2058}.5', 'Teleported')
    game.command('tick sprint 500', 'Sprint completed')
    rows = recall.observe(game)
    require(all(s.endswith('ticking=false') and s.startswith('pos=(20') for s, _ in rows.values()), 'Not tracked at border')
    require(meals(game, recall.IDS, 'border') == active, 'Non-ticking meals advanced')
    game.command('forceload remove ' + recall.ANCHOR, 'Unmarked chunk')
    game.command('tick sprint 500', 'Sprint completed')
    require(all(s == 'absent' for s, _ in recall.observe(game).values()), 'Source not unloaded')
    return active


def run(online=False):
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'backup-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'RecallProbe', server_side=True, extra_mixins=('RecallReturnMixin',))
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/recall-probe.jar')
    with server(work, cp, 'unloaded', port) as game:
        remaining = start(game)
    moved = set()
    with TestClients() as clients, server(work, cp, 'edge', port, clients=clients) as game:
        require(recall.recover(game, set()) == recall.IDS, 'Lost index entry')
        require(meals(game, recall.IDS, 'reloaded') == remaining, 'Reload changed progress')
        if online:
            with client_session(work, artifact, port, game, 'BACKUP'):
                selected, immediate, moved = recall.depart(game, online=True)
                require(selected == immediate == moved and moved & recall.ACTIVE and moved - recall.ACTIVE, 'Bad landing')
                meals(game, moved, 'landed', True)
        else:
            require(recall.depart(game, online=False) == (set(), set(), set()), 'Unexpected recall')
    with server(work, cp, 'final', port) as game:
        left = recall.IDS - moved
        require(recall.recover(game, moved) == left, 'Unexpected duplicate or omission')
        require(meals(game, left, 'paused') == {k: remaining[k] for k in left}, 'Paused stack changed')
        game.command('forceload add ' + recall.SOURCE, 'to be force loaded')
        prepare_entity_chunk(game, '2072 80 2056')
        game.command('tick sprint 400', 'Sprint completed')
        recall.check_markers(game)
        meals(game, recall.IDS, 'finished', True)
    print('PASS: eight AI meals, unload, index, reload, one bowl each; online:', online)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--client', action='store_true')
    run(parser.parse_args().client)
