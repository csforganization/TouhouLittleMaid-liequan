"""Capture actual cooking hands on one private client and audit the corresponding server interactions."""
import argparse
import re
import shutil

from chef_screen import work_messages
from compat_smoke import CLOTH, COMMON
from pack_fixture import stage_pack
from settings_screen import act
from smoke import (build_probe, client_runtime, client_session, fabric, prepare_entity_chunk, prepare_server,
                   require, server, verify)
from utility_smoke import step


def probe(game, action):
    reply = game.command('tlm_hand_' + action, r'TLM_HAND (PASS|FAIL) (.*)')
    require(reply[1] == 'PASS' and reply[2] == action, reply[0])


def state(game):
    reply = game.command('tlm_hand_status', r'TLM_HAND (?:state (\w+) (\d+) (\d+) (\d+) (\d+) (\d+)|FAIL .*)')
    require(reply[1], reply[0])
    game.expect('TLM_HAND PASS status')
    return reply[1], *map(int, reply.groups()[1:])


def uses(game):
    trace = game.log.read_text()
    invalid = re.findall(r'TLM_HAND INVALID .*', trace)
    require(not invalid, str(invalid))
    return [(name, int(tick), equipped) for name, tick, equipped in
            re.findall(r'TLM_HAND use (\w+) tick=(\d+) saved=(\w+)', trace)]


def hand(client, shown, equipped, name=''):
    command = f'WORK_HAND {shown} {equipped}'
    client.send(command)
    client.expect('TLM_SETTINGS done ' + re.escape(command) + '$', 6)
    if name:
        act(client, 'FIELD_SNAP prep_' + name)


def prepare(game, client, board, name):
    for _ in range(40):
        step(game, 2)
        phase, tick, fish, oil, result, damage = state(game)
        require(fish == 1 and oil == int(not board) and not result, 'Material consumed before preparation')
        require(phase != 'unreachable', 'Station blocked on refill')
        if phase == 'preparing':
            # The tracker sends the equipment update on the following tick.
            step(game, 1)
            material = 'tropical_fish' if board else 'oil'
            hand(client, material, material, name)
            return
    raise AssertionError('Never prepared the meal')


def work(game, client, board, *, native=False, frames=False):
    prefix = 'native_' if native else ''
    prior = len(uses(game))

    def show(shown, equipped, name=''):
        hand(client, shown, equipped, prefix + name if name else '')

    original = 'air' if board else 'iron_sword'
    tool = 'iron_kitchen_knife' if board else 'kitchen_shovel'
    probe(game, prefix + ('board' if board else 'wok'))
    step(game, 10)
    show(original, original)
    probe(game, 'work')
    if board:
        prepare(game, client, True, prefix + 'interrupted')
        act(client, 'OPEN empty', 'WORK_SLOT tropical_fish', 'SNAP cooking_main_' + prefix + 'fish',
            'WORK_SWAP tropical_fish', 'WORK_SLOT air', 'CLOSE')
        probe(game, 'withdraw')
        step(game, 36)
        status = state(game)
        require(len(uses(game)) == prior and status[4] == 0, 'The withdrawn fish was used or duplicated')
        require(status[0] not in ('unreachable', 'interrupted'), 'Missing input blocked the kitchen ' + str(status))
        show('air', 'air')
        act(client, 'OPEN empty', 'WORK_SWAP air', 'WORK_SLOT tropical_fish', 'CLOSE')
        probe(game, 'return')
    offset = len(uses(game))
    before = len(work_messages(client))
    prepare(game, client, board, prefix + ('fish' if board else 'oil'))
    step(game, 4)
    if board and len(uses(game)) == offset:
        # If a walking target turned her back during preparation she may need two more ticks.
        require(state(game)[2:5] == (1, 0, 0), 'Premature use while turning')
        step(game, 2)
    first = 'tropical_fish' if board else 'oil'
    require(uses(game)[offset:] and uses(game)[offset][0] == first, 'Missing first action')
    show('air', 'air', 'place' if board else 'pour')
    if not board:
        step(game, 6)
        require(state(game)[2:5] == (1, 0, 0), 'Cod must still be in the maid inventory or hand')
        show('cod', 'cod', 'cod')
        step(game, 4)
        require(state(game)[2:5] == (0, 0, 0), 'Cod did not enter the wok')
        show('air', 'air', 'adding')
        step(game, 2)
        show('air', 'air', 'drop')
    step(game, 6 if board else 4)
    show(tool, tool, 'knife' if board else 'shovel')
    step(game, 5)
    shot = 'cut' if board else 'stir'
    show(tool, tool, shot)
    if frames:
        # A single side-on screenshot can hide a raised utensil behind the arm or hair.
        for i in range(1, 6):
            step(game, 1)
            show(tool, tool, shot + '_' + str(i))
    # Verify the tool remains visible across several gaps including a gap longer than one swing.
    serving = False
    for i in range(72):
        phase, tick, fish, oil, out, damage = state(game)
        if out:
            break
        # Check the fresh equip after the long simmer, independently of the first stir.
        if frames and not board and not serving and tick >= 218:
            if phase == 'preparing':
                step(game, 1)
                show(tool, tool, 'serve')
                serving = True
            else:
                step(game, 2)
            continue
        # The five extra frames above already consumed part of our first eight-tick interval.
        step(game, 3 if frames and i == 0 else 8)
        if i < 3:
            show(tool, tool, 'stirring' if not board and i == 1 else '')
    else:
        raise AssertionError('No meal after the witnessed work window')
    if frames and not board:
        require(serving, 'Never equipped spatula to serve after simmering')
    probe(game, 'check')
    actions = uses(game)[offset:]
    food = [first] if board else [first, 'cod']
    tail = actions[len(food):]
    require([name for name, _, _ in actions[:len(food)]] == food and tail
            and all(name == tool for name, _, _ in tail) and all(saved == shown for shown, _, saved in actions), str(actions))
    require(all(10 <= b[1] - a[1] for a, b in zip(actions, actions[1:])), 'Action interval skipped')
    if not board:
        require(len(tail) >= 2, 'Wok never stirred and served')
        probe(game, 'pause')
        step(game, 2)
    else:
        step(game, 30)
    show(original, original, 'rest' if board else 'restore')
    packets = work_messages(client)[before:]
    require(not packets, 'Kitchen still sent transient hand overrides ' + str(packets))
    print('PASS', 'board' if board else 'wok', 'actual hand', actions, 'messages', packets, 'tool wear', state(game)[-1])


def prepare_session(artifact, ysm, *, bell=False, client_extras=()):
    server_mods = (COMMON[-1],) if bell else ()
    client_mods = (*client_extras, *server_mods)
    mixins = ['WorkHandProbeMixin', 'CookingNativeProbeMixin']
    if ysm:
        from ysm_maid import package, seed_worker_looks
        server_mods += (package('*server-fabric-*-linux-x64.jar', 'server'),)
        client_mods += (package('*client-fabric-*.jar', 'client'),)
        mixins.append('CookingEquipmentProbeMixin')
    root, port, cp = prepare_server(artifact, 'recall-bell-' if bell else 'chef-screen-', server_mods)
    if ysm:
        seed_worker_looks(root, 'bell' if bell else 'cookery')
    directory = root / 'server'
    mods = directory / 'mods'
    api, = mods.glob('fabric-api-*.jar')
    pack = stage_pack(mods)
    build_probe(directory, [*cp, *mods.glob('forgeconfigapiport-*.jar'), *pack], api, artifact, 'CookingHandProbe',
                server_side=True, extra_mixins=('CookingHandProbeMixin',), extra_probes=('RecallBellProbe',) if bell else ())
    shutil.copyfile(directory / 'probe.jar', mods / 'cooking-test.jar')
    extras = (*pack, CLOTH, *client_mods)
    build_probe(root, [*fabric('client'), *client_runtime()[1], *extras], api, artifact,
                'KitchenJeiProbe' if bell else 'SettingsProbe', extra_mixins=mixins)
    return root, port, cp, extras


def sow(game, client, native):
    prefix = 'native_' if native else ''
    probe(game, 'plot')
    before = len(work_messages(client))
    for _ in range(90):
        step(game, 2)
        reply = game.command('tlm_hand_sowing', r'TLM_HAND (?:crop (\w+)|FAIL .*)')
        require(reply[1], reply[0])
        game.expect('TLM_HAND PASS sowing')
        if reply[1] == 'wheat_seeds':
            break
    else:
        raise AssertionError('Never equipped seed')
    step(game, 1)
    hand(client, 'wheat_seeds', 'wheat_seeds', prefix + 'seed')
    act(client, 'OPEN empty', 'WORK_SLOT wheat_seeds', 'SNAP planting_main_' + prefix + 'seed',
        'WORK_SWAP wheat_seeds', 'WORK_SLOT air', 'CLOSE')
    step(game, 40)
    hand(client, 'iron_sword', 'iron_sword')
    probe(game, 'reseed')
    game.command('tick unfreeze', 'The game is running normally')
    game.command('tick sprint 160', 'Sprint completed')
    game.command('tick freeze', 'The game is frozen')
    probe(game, 'planted')
    require(not work_messages(client)[before:], 'Unexpected temporary animation for seed')
    game.command('clear TlmTest minecraft:wheat_seeds', 'Removed 1')
    print('PASS real seed in hand and slot 40, withdrawal cancelled planting, fresh seed used, sword restored')


def soup(game, client, native):
    prefix = 'native_' if native else ''
    before = len(work_messages(client))
    probe(game, 'soup')
    step(game, 3)
    if not native:
        recipe = 'kaleidoscope_cookery:stockpot/rice_1'
        act(client, 'OPEN tank', 'AUTO', 'TANK_WAIT on', 'SNAP tank_auto', 'TANK_BUTTON on', 'TANK_WAIT off', 'CLOSE')
        probe(game, 'disabled')
        act(client, 'OPEN tank', 'TASK', 'COOKBOOK', 'SEARCH ' + recipe, 'GRID 1 ' + recipe, 'TANK_RICE false', 'CLOSE')
        act(client, 'OPEN tank', 'AUTO', 'TANK_BUTTON off', 'TANK_WAIT on', 'TANK_BUTTON 0', 'TANK_WAIT water', 'TANK_BUTTON lava', 'TANK_WAIT checked',
            'SNAP tank_filter', 'CLOSE')
        probe(game, 'filtered')
        act(client, 'OPEN tank', 'TASK', 'COOKBOOK', 'SEARCH ' + recipe, 'GRID 1 ' + recipe,
            'TANK_RICE false', 'SNAP tank_short', 'CLOSE')
        act(client, 'OPEN tank', 'AUTO', 'TANK_BUTTON 1', 'TANK_BUTTON checked', 'TANK_WAIT lava', 'CLOSE')
        probe(game, 'cleared')
        print('PASS user tank controls on/off, allow list blocks water until cleared and does not draw liquid')
        act(client, 'OPEN tank', 'TASK', 'COOKBOOK', 'SEARCH ' + recipe, 'GRID 1 ' + recipe,
            'TANK_RICE true', 'FILTER', 'GRID 1 ' + recipe, 'SNAP tank_recipe')
        probe(game, 'deny')
        act(client, 'FRESH', 'TANK_RICE false')
        probe(game, 'allow')
        act(client, 'FRESH', 'TANK_RICE true', 'CLOSE')
        print('PASS real chef menu reflects allowed, filtered and allowed tank water without consumption')
    probe(game, 'work')
    for kind, amount in [('bucket', '1000'), ('water_bucket', '0')]:
        for _ in range(75):
            step(game, 2)
            result = game.command('tlm_hand_drawing', r'TLM_HAND (?:water (\w+) (\d+)|FAIL .*)')
            require(result[1], result[0])
            game.expect('TLM_HAND PASS drawing')
            if result[1] == kind:
                require(result[2] == amount, 'Incorrect tank balance ' + result[0])
                break
        else:
            raise AssertionError('Never held ' + kind)
        step(game, 1)
        hand(client, kind, kind, prefix + kind)
        commands = ['OPEN tank', 'WORK_SLOT ' + kind, 'SNAP cooking_main_' + prefix + kind]
        if kind == 'water_bucket':
            commands += ['WORK_SWAP water_bucket', 'WORK_SLOT air']
        act(client, *commands, 'CLOSE')
    step(game, 48)
    probe(game, 'removed')
    probe(game, 'refill')
    game.command('tick unfreeze', 'The game is running normally')
    game.command('tick sprint 1400', 'Sprint completed')
    game.command('tick freeze', 'The game is frozen')
    probe(game, 'rice')
    require(not work_messages(client)[before:], 'Unexpected temporary animation for tank')
    print('PASS tank 1000 -> 0, both buckets matched backpack slot 40, taken full bucket cancelled rice until returned')


def continuous(game, client, cycles, *, ysm=False, native=False):
    """Observe the entire job at 20 TPS with no inventory pauses or per-action frame holds."""
    if not cycles:
        return
    game.command('tick rate 20', 'Set the target tick rate to 20')
    kind = 'gear' if ysm else 'native'
    for cycle in range(cycles):
        for board, duration in ((True, 100), (False, 290)):
            tool = 'iron_kitchen_knife' if board else 'kitchen_shovel'
            food = ['tropical_fish'] if board else ['oil', 'cod']
            offset = len(uses(game))
            start = len(client.log.read_text())
            probe(game, ('native_' if native else '') + ('board' if board else 'wok'))
            step(game, 10)
            original = 'air' if board else 'iron_sword'
            hand(client, original, original)
            probe(game, 'work')
            step(game, duration)
            probe(game, 'check')
            if not board:
                probe(game, 'pause')
                step(game, 2)
            hand(client, original, original)
            actions = uses(game)[offset:]
            require([a for a, _, _ in actions[:len(food)]] == food
                    and len(actions) >= len(food) + 2
                    and all(a == tool for a, _, _ in actions[len(food):])
                    and all(a == held for a, _, held in actions)
                    and all(b[1] - a[1] >= 10 for a, b in zip(actions, actions[1:])), str(actions))
            trace = client.log.read_text()[start:]
            hands = re.findall(r'TLM_HAND ' + kind + r' (\w+) via ', trace)
            require(set(food + [tool]) <= set(hands), f'{kind} missing hand in uninterrupted cooking {hands}')
            if ysm:
                check_swing(trace, tool)
            print('PASS continuous 20 TPS', cycle + 1, kind, tool, hands, actions, flush=True)


def check_swing(trace, tool):
    anchors = re.findall(r'TLM_HAND anchor ' + tool + r' swing=(\S+) visits=(\d+)', trace)
    require(any(int(swing) > 0 for swing, _ in anchors) and all(int(count) > 0 for _, count in anchors),
            'Missing rendered tool during swing ' + tool + ' ' + str(anchors))
    print('PASS Showcase swing', tool, anchors)


def exercise(game, client, ysm, *, compare_native=False, farm=False, realtime=0):
    game.command('fill 0 79 0 15 79 15 spruce_planks', 'Successfully filled')
    game.command('fill 3 80 5 13 83 5 stripped_birch_log', 'Successfully filled')
    game.command('fill 3 80 6 13 80 6 spruce_planks', 'Successfully filled')
    game.command('fill 7 81 5 10 82 5 glass_pane', 'Successfully filled')
    game.command('time set 6000', 'Set minecraft:overworld')
    game.command('tp TlmTest 9.65 80 10.65 163 22', 'Teleported')
    game.command('clear TlmTest', 'Removed|No items were found')
    act(client, 'TREE user', 'WORK_VIEW')
    game.command('tick freeze', 'The game is frozen')
    work(game, client, True, frames=ysm and farm)
    work(game, client, False, frames=ysm and farm)
    continuous(game, client, realtime, ysm=ysm)
    if farm:
        game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')
        sow(game, client, False)
        soup(game, client, False)
    expected = {'tropical_fish', 'iron_kitchen_knife', 'oil', 'cod', 'kitchen_shovel', 'iron_sword'}
    if farm:
        expected.update(['wheat_seeds', 'bucket', 'water_bucket'])
    if ysm:
        actual = re.findall(r'TLM_HAND gear (\w+) via ', client.log.read_text())
        require(expected <= set(actual), 'Incomplete external model equipment ' + str(actual))
        print('PASS Showcase hand changes', actual)
        if farm:
            trace = client.log.read_text()
            for tool in ('iron_kitchen_knife', 'kitchen_shovel'):
                check_swing(trace, tool)
            hidden = re.findall(r'TLM_HAND anchor (\w+) swing=\S+ visits=0\b', trace)
            require(not hidden, 'Hidden Showcase equipment in the built-in work model ' + str(hidden))
    if compare_native or not ysm:
        offset = 0
        if compare_native:
            offset = len(client.log.read_text())
            work(game, client, True, native=True)
            work(game, client, False, native=True)
            continuous(game, client, realtime, native=True)
            if farm:
                sow(game, client, True)
                soup(game, client, True)
        actual = re.findall(r'TLM_HAND native (\w+) via ', client.log.read_text()[offset:])
        require(expected <= set(actual), 'Incomplete native arm equipment ' + str(actual))
        print('PASS native arm hand changes', actual)
    game.command('tick unfreeze', 'The game is running normally')
    print('PASS visible equipment matches real hand, shulker and bundle supply, actual removal, replacement and original gear')


def run(ysm=False, realtime=0):
    artifact = verify()
    root, port, cp, extras = prepare_session(artifact, ysm)
    with server(root, cp, 'hands', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
        with client_session(root, artifact, port, game, 'COOKERY', extras=extras, probe='SettingsProbe') as client:
            exercise(game, client, ysm, compare_native=ysm, farm=True, realtime=realtime)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--ysm', action='store_true', help='Also require Showcase to submit the equipped items')
    parser.add_argument('--realtime', type=int, choices=range(4), default=0,
                        help='Extra uninterrupted 20 TPS board and wok cycles per model in the same client')
    options = parser.parse_args()
    run(options.ysm, options.realtime)
