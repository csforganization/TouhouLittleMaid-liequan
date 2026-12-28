"""Exercise real nine-part mills, chef-hat binding and work on both supported Cookery samples."""
import argparse
import json
import re

from compat_smoke import COMMON
from kitchen_routes import rooms
from pack_fixture import run_probe
from smoke import HAND, client_session, entity_data_for, prepare_entity_chunk, require, verify


def setup(game):
    rooms(game)
    prepare_entity_chunk(game, '54 80 54')


def exercise(game):
    for ticks, stage in ((80, 'running'), (140, 'supply'), (1200, 'check')):
        game.command(f'tick sprint {ticks}', 'Sprint completed')
        result = game.command('tlm_mill_' + stage, r'TLM_PROBE (PASS|FAIL).*')
        require(result[1] == 'PASS', result[0])
        if stage == 'running':
            game.command('reload', r'Loaded \d+ advancements')
    trace = game.log.read_text()
    charges = re.findall(r'TLM_HAND use wheat tick=\d+ saved=wheat .* count=(\d+) boxed=true', trace)
    require(charges == ['8', '8', '1'] and 'TLM_HAND INVALID' not in trace, 'Actual held charges ' + str(charges))
    print('PASS all mill parts, 17 wheat in 8+8+1, 11 panicles in 8+3, automatic 8 bones, named stacks, '
          'astrolabe, raised mill, occupied, reload, power and route recovery')
    orders(game)


def orders(game):
    pack = game.cwd / 'world/datapacks/mill_orders'
    recipes = pack / 'data/tlm_mill/recipe'
    recipes.mkdir(parents=True)
    (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Mill orders',
                                                            'min_format': [107, 1], 'max_format': [107, 1]}}))
    for name, items in [('bread', ['kaleidoscope_cookery:flour'] * 3 + ['minecraft:wheat', 'minecraft:apple']),
                        ('cookie', ['minecraft:wheat', 'minecraft:wheat', 'minecraft:carrot'])]:
        (recipes / (name + '.json')).write_text(json.dumps({'type': 'minecraft:crafting_shapeless',
            'ingredients': items, 'result': {'id': 'minecraft:' + name}}))
    (recipes / 'double.json').write_text(json.dumps({'type': 'kaleidoscope_cookery:millstone',
        'ingredient': 'minecraft:obsidian',
        'results': [{'id': 'minecraft:sugar', 'count': 32}, {'id': 'minecraft:iron_nugget', 'count': 20}]}))
    game.command('reload', r'Loaded \d+ advancements')
    for ticks, stage in [(0, 'orders'), (72, 'switch'), (0, 'replace'), (320, 'space'), (860, 'finish'), (0, 'wait')]:
        if ticks:
            game.command(f'tick sprint {ticks}', 'Sprint completed')
        result = game.command('tlm_mill_' + stage, r'TLM_PROBE (PASS|FAIL).*')
        require(result[1] == 'PASS', result[0])
    takeout = 'MILL_TEST player took and refilled' in game.log.read_text()
    print('PASS recipe preparation, shared ingredients, partial or full inventory, output capacity, '
          'two cooks, recipe switch, ownership' + (' including player takeout' if takeout else ''))
    # Vanilla chooses between looking around, walking and resting at random. Check the exact
    # delay after a refill in the tick callback, without assuming when the third walk starts.
    for _ in range(8):
        game.command('tick sprint 600', 'Sprint completed')
        result = game.command('tlm_mill_refilled', r'TLM_PROBE (PASS|WAIT|FAIL).*')
        if result[1] != 'WAIT':
            break
    require(result[1] == 'PASS', result[0])
    print('PASS 64 wheat in eight batches, refilled by shulker box during an idle stroll, resumed within five ticks')


def with_client(game):
    from gohei_use import request
    from utility_smoke import step

    exercise(game)
    # Reuse the filled test world and one player. Keep the client-side interaction prediction
    # and the server-side bind callback in the loop for every part of a real, powered mill.
    mods = game.cwd / 'mods'
    extras = [*mods.glob('sample-*.jar'), *mods.glob(COMMON[1].name)]
    port, = [int(line.split('=')[1]) for line in (game.cwd / 'server.properties').read_text().splitlines()
             if line.startswith('server-port=')]
    hat = 'touhou_little_maid:scarlet_chef_hat'
    recipe = 'kaleidoscope_cookery:millstone/flour_from_wheat'
    with client_session(game.cwd.parent, verify(), port, game, 'MILL', extras=extras, probe='ItemUseProbe') as client:
        game.command('tp TlmTest 10.5 80 12.5 180 38', 'Teleported')
        for z in (11, 10, 9):
            for x in (9, 10, 11):
                game.command(HAND + hat + '[minecraft:custom_data={LiequanRecipe:"' + recipe + '"}]', 'Replaced a slot')
                request(client, f'USE {x} 80 {z} kaleidoscope_cookery:millstone {hat} minecraft:air false UP 0.0')
                item = entity_data_for(game, 'TlmTest', 'SelectedItem')
                require(recipe in item and 'LiequanStation' in item and '[I; 10, 80, 10]' in item,
                        f'Client click {x} 80 {z}: {item}')
        game.command('tick freeze', 'The game is frozen')
        game.command(HAND + 'minecraft:wheat 13', 'Replaced a slot')
        request(client, 'USE 10 80 11 kaleidoscope_cookery:millstone minecraft:wheat minecraft:air false UP 0.0')
        require(entity_data_for(game, 'TlmTest', 'SelectedItem.count') == '5', 'Expected vanilla to accept eight')
        game.command('item replace entity TlmTest weapon.mainhand with air', 'Replaced a slot')
        step(game, 155)
        game.command('time set noon', 'Set minecraft:overworld')
        game.command('tp TlmTest 14.2 80 13.65 111 12', 'Teleported')
        game.command('tlm_mill_watch', 'TLM_PROBE PASS mill watch')
        step(game, 10)
        request(client, 'MILL_HAND iron_sword before')
        game.command('tlm_mill_work', 'TLM_PROBE PASS mill work')
        for _ in range(20):
            step(game, 1)
            if 'minecraft:wheat' in entity_data_for(game, '@e[name=witness,limit=1]', 'equipment.mainhand'):
                break
        else:
            raise AssertionError('The cook never equipped the wheat')
        # Tracking publishes this change at the start of the following server tick.
        step(game, 1)
        request(client, 'MILL_HAND wheat feeding')
        step(game, 12)
        game.command('data get block 10 80 10 InputItem.count', r'has the following block data: 8')
        step(game, 36)
        request(client, 'MILL_HAND iron_sword restored')
        game.command('tick sprint 230', 'Sprint completed')
        result = game.command('tlm_mill_done', r'TLM_PROBE (PASS|FAIL).*')
        require(result[1] == 'PASS', result[0])
    print('PASS 9/9 vanilla client clicks, same center and selected recipe')
    print('PASS client used 8/13 wheat, real maid placed 8/8, visible sword -> wheat -> sword, exact flour yield')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    parser.add_argument('--standalone', action='store_true', help='Use only the compile-time Cookery sample')
    parser.add_argument('--client', action='store_true', help='Also bind all parts from one private Xvfb client')
    args = parser.parse_args()
    run_probe('MillstoneProbe', 'tlm_mill_start', sample=not args.standalone, before=setup,
              actions=with_client if args.client else exercise,
              extra_mixins=('CookingHandProbeMixin',),
              dependencies=COMMON[1:2] if args.standalone else (), lithium=args.lithium)
