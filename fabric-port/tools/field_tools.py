"""Observe the tools used during autonomous harvests, including final durability, silk and regrowth."""
import argparse
import json
from kitchen_routes import rooms
from pack_fixture import require, run_probe


def prepare(game):
    rooms(game)
    game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')
    game.command('time set noon', 'Set minecraft:overworld')


def vines(game):
    prepare(game)
    root = game.cwd / 'world/datapacks/test_products'
    tags = root / 'data/touhou_little_maid/tags/item'
    tags.mkdir(parents=True)
    (root / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Produce storage',
                                                          'min_format': [107, 1], 'max_format': [107, 1]}}))
    values = ['minecraft:apple'] + ['kaleidoscope_tavern:' + name for name in
                                    ('grape', 'green_grape', 'gold_grape', 'ice_grape')]
    (tags / 'maid_farm_products.json').write_text(json.dumps({'values': values}))
    game.command('reload', r'Loaded \d+ advancements')


def untag(game):
    inspect(game)
    game.command('datapack disable "file/test_products"', r'Loaded \d+ advancements')
    game.command('tick sprint 320', 'Sprint completed')
    result = game.command('tlm_field_tools_untag', r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])
    print('PASS 3 grape varieties, carried and borrowed shears, fruit protected then available after live reload')


def inspect(game):
    game.command('tick sprint 680', 'Sprint completed')
    result = game.command('tlm_field_tools_check', r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--lithium', action='store_true')
    parser.add_argument('--vines', action='store_true')
    args = parser.parse_args()
    stage = 'vines' if args.vines else 'start'
    run_probe('FieldToolProbe', 'tlm_field_tools_' + stage, before=vines if args.vines else prepare,
              actions=untag if args.vines else inspect, sample=args.vines, lithium=args.lithium)
    print('PASS autonomous field tools, offhand, last wear, silk drops, replant, empty hand and protected equipment')
