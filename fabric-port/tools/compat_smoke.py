"""Check only the locally supplied 26.2 integrations. Never run against an existing world."""

import argparse
import json
from zipfile import ZipFile

from smoke import (FARMER, MAID, MODS, client_session, entity_data_for, inventory_count, prepare_server, require,
                   server, verify)

COMMON = tuple(MODS / name for name in (
    'farmers-delight-26.2.jar', 'kaleidoscope-cookery-26.2.jar',
    'jade-26.2.11-fabric.jar', 'jei-26.2-fabric-30.48.0.244.jar'))
MENU = MODS / 'modmenu-20.0.5.jar'
CLOTH = MODS / 'cloth-config-fabric-26.2.171.jar'


def block(game, pos, expected):
    result = game.command(f'execute if block {pos} {expected}', 'Test passed|Test failed')
    require(result[0] == 'Test passed', f'Expected {expected} at {pos}')


def resident(game, tag, task, x, z):
    point = f'[I;{x},80,{z}]'
    cfg = ('{"touhou_little_maid:config":{boolean_value:511L,pickup_type:"all",sound_freq:1.0f},'
           '"touhou_little_maid:task":{task_id:"touhou_little_maid:' + task + '",restrict_center:' + point +
           ',restrict_radius:12,schedule:"all"}}')
    schedule = '{Work:' + point + ',Idle:' + point + ',Sleep:' + point + ',Dimension:"minecraft:overworld"}'
    data = ('{Tags:["' + tag + '"],Owner:[I;1,2,3,4],NoAI:1b,PersistenceRequired:1b,'
            '"fabric:attachments":' + cfg + ',MaidSchedulePos:' + schedule + '}')
    game.command(f'summon touhou_little_maid:maid {x + .5} 80 {z + .5} ' + data, 'Summoned new')


def field(game):
    game.command('gamerule minecraft:random_tick_speed 0', 'Gamerule random_tick_speed is now set to: 0')
    game.send('time set noon')
    resident(game, 'tlm_farmer', 'farm', 4, 5)
    resident(game, 'tlm_test', 'idle', 11, 11)
    game.command('setblock 12 79 11 touhou_little_maid:snack_cabinet', 'Changed the block')
    game.command('setblock 12 80 11 farmersdelight:apple_pie', 'Changed the block')
    game.command('setblock 5 78 5 minecraft:farmland[moisture=7]', 'Changed the block')
    for i in range(3):
        # Place all sections without intermediate neighbor updates destroying the partial crop.
        state = f'kaleidoscope_cookery:rice_crop[age=7,location={i},waterlogged={str(i == 0).lower()}]'
        game.command(f'setblock 5 {79 + i} 5 {state} strict', 'Changed the block')
    game.command('tick sprint 30', 'Sprint completed')
    for i in range(3):
        block(game, f'5 {79 + i} 5', f'kaleidoscope_cookery:rice_crop[location={i},age=7]')
    block(game, '12 80 11', 'farmersdelight:apple_pie[bites=0]')
    for maid in (MAID, FARMER):
        game.command(f'data merge entity {maid} {{NoAI:0b}}', 'Modified entity data')
    game.command('tick sprint 500', 'Sprint completed')
    for i in range(3):
        block(game, f'5 {79 + i} 5', f'kaleidoscope_cookery:rice_crop[location={i},age=0]')
    for item, minimum in [('rice_panicle', 2), ('wild_rice', 1)]:
        count = int(entity_data_for(game, FARMER, f'MaidInventory.stacks[{{id:"kaleidoscope_cookery:{item}"}}].count'))
        require(minimum <= count <= 4, f'Unexpected {item} count: {count}')
    block(game, '12 80 11', 'farmersdelight:apple_pie[bites=1]')
    game.command(f'tlm maid {FARMER} no_ai true', 'no AI to true')
    require(entity_data_for(game, FARMER, '"fabric:attachments"."touhou_little_maid:stats".favorability') == '1',
            'Expected a single work reward for harvesting the three-part rice')
    game.command(f'tp {FARMER} 8.5 80 8.5 0 0', 'Teleported')
    game.command(f'tlm maid {MAID} no_ai true', 'no AI to true')
    game.command(f'tp {MAID} 12.5 80 12.5', 'Teleported')
    print('PASS: mature three-part rice harvested once and apple pie on snack cabinet eaten once')


def add_reload_recipe(work, artifact):
    # A distinct ID proves JEI is displaying the new server data, not the old cache.
    pack = work / 'server/world/datapacks/tlm_probe'
    recipes = pack / 'data/tlm_test/recipe'
    recipes.mkdir(parents=True)
    (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Temporary recipe probe',
                                                          'min_format': [107, 1], 'max_format': [107, 1]}}))
    with ZipFile(artifact) as jar:
        recipe = json.loads(jar.read('data/touhou_little_maid/recipe/altar_recipe/furnace_backpack.json'))
    recipe['ingredients'] = ['minecraft:sponge', 'minecraft:clock']
    same_id = recipes / 'reload_only.json'
    same_id.write_text(json.dumps(recipe))
    # Identical entity, basename, name and fallback model: only the full recipe key distinguishes them.
    recipe['entity'] = 'minecraft:cow'
    recipe.pop('lang', None)
    for group, ingredient in (('a', 'minecraft:clay'), ('b', 'minecraft:brick')):
        (recipes / group).mkdir()
        recipe['ingredients'] = ['minecraft:sponge', ingredient]
        if group == 'b':
            recipe['lang'] = 'tlm_test.missing.translation'
        (recipes / group / 'spawn_box.json').write_text(json.dumps(recipe))
    # Change an existing recipe's alternatives too: an updated ID list alone can hide stale JEI slots.
    quartz = pack / 'data/c/tags/item/storage_blocks/quartz.json'
    quartz.parent.mkdir(parents=True)
    quartz.write_text(json.dumps({'values': ['minecraft:smooth_quartz']}))
    return quartz, same_id


def check_quartz(game, client, marker, expected):
    client.expect(r'TLM_COMPAT verified JEI layouts=.*', 90)
    client.expect('TLM_TEST ' + marker, 90)
    # Non-mutating /clear ... 0 sees one normal and two smooth blocks. Counts 1, 3 and 2
    # distinguish the original, appended and replaced tag even if the recipe IDs did not change.
    require(inventory_count(game, 'minecraft:quartz_block') == 1 and inventory_count(game, 'minecraft:smooth_quartz') == 2,
            'Quartz controls changed during reload')
    count = inventory_count(game, '#c:storage_blocks/quartz')
    require(count == expected, f'{marker}: expected {expected} quartz tag matches, got {count}')
    print(f'PASS: {marker}: server quartz tag matches={count}, JEI and synchronized inputs verified')


def check_jade(game, client):
    identity = entity_data_for(game, FARMER, 'UUID')
    initial = entity_data_for(game, FARMER, 'Invulnerable') == '1b'
    for frame, flag in [('jade', initial), ('jade-flipped', not initial), ('jade-restored', initial)]:
        if frame != 'jade':
            game.command(f'data merge entity {FARMER} {{Invulnerable:{int(flag)}b}}', 'Modified entity data')
        text = client.expect(rf'TLM_COMPAT frame={frame} immune={str(flag).lower()} Jade (.*)$')[1]
        require(('无敌' in text) == flag and '模式：农场' in text and '日程表：工作' in text
                and '好感度等级：0' in text and '还需要63点来升级' in text, text)
        require(entity_data_for(game, FARMER, 'UUID') == identity
                and entity_data_for(game, FARMER, 'Invulnerable') == f'{int(flag)}b', 'Changed target or flag')
        require((client.cwd / 'screenshots' / (frame + '.png')).is_file(), f'Missing {frame} screenshot')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--client', action='store_true', help='also run the optional UI checks')
    parser.add_argument('--menu-only', action='store_true', help='check Mod Menu without Cloth or other extras')
    args = parser.parse_args()
    artifact = verify()
    common = () if args.menu_only else COMMON
    work, port, cp = prepare_server(artifact, 'compat-', common)
    if not args.menu_only:
        config = work / 'server/config'
        config.mkdir(exist_ok=True)
        (config / 'touhoulittlemaid-liequan-server.toml').write_text(
            '[ActivityRewards]\nMaidActivityPowerChance = 0\nMaidActivityFavorChance = 100\n')
    with server(work, cp, 'server-compat', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        game.command('tick sprint 100', 'Sprint completed')
        game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
        if args.menu_only:
            with client_session(work, artifact, port, game, 'MENU', extras=(MENU,), probe='ModMenuOnlyProbe') as client:
                client.expect('TLM_TEST no Cloth fallback')
            return
        field(game)
        if args.client:
            with client_session(work, artifact, port, game, 'INTEGRATIONS', extras=(*common, CLOTH, MENU),
                                probe='CompatProbe') as client:
                game.command('gamemode creative TlmTest', 'Creative Mode')
                game.command('item replace entity TlmTest hotbar.1 with minecraft:quartz_block', 'Replaced a slot')
                game.command('item replace entity TlmTest hotbar.2 with minecraft:smooth_quartz 2', 'Replaced a slot')
                check_jade(game, client)
                check_quartz(game, client, 'overlays verified', 1)
                quartz, same_id = add_reload_recipe(work, artifact)
                game.command('reload', r'Loaded \d+ recipes')
                check_quartz(game, client, 'recipes reloaded', 3)
                # A stable key and count must not leave the previous recipe body in either JEI index.
                with ZipFile(artifact) as jar:
                    recipe = json.loads(jar.read('data/touhou_little_maid/recipe/altar_recipe/tank_backpack.json'))
                recipe['ingredients'] = ['minecraft:sponge', 'minecraft:compass']
                same_id.write_text(json.dumps(recipe))
                quartz.write_text(json.dumps({'replace': True, 'values': ['minecraft:smooth_quartz']}))
                game.command('reload', r'Loaded \d+ recipes')
                check_quartz(game, client, 'quartz replaced', 2)
                game.command('datapack disable "file/tlm_probe"', r'Loaded \d+ recipes')
                check_quartz(game, client, 'recipes restored', 1)
                for image in ('jei', 'cloth', 'creative', 'reborn_maid', 'spawn_box', 'spawn_lightning_bolt', 'fallback'):
                    require((client.cwd / 'screenshots' / (image + '.png')).is_file(), f'Missing {image} screenshot')
        else:
            game.command('reload', r'Loaded \d+ recipes')
        game.command('tick sprint 100', 'Sprint completed')
        block(game, '5 79 5', 'kaleidoscope_cookery:rice_crop[age=0,waterlogged=true]')


if __name__ == '__main__':
    run()
