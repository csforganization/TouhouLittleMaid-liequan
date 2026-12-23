"""Compare selected Forge declarations with the packaged Fabric server before and after /reload."""

import argparse
import json
import re
import shutil
from contextlib import ExitStack

import registry_tags
from compare_recipes import BED_COLORS
from compat_smoke import COMMON
from smoke import ROOT, build_probe, client_session, prepare_entity_chunk, prepare_server, require, server, verify
from verify_jar import FORGE_ROOT, MOD_ID

RESOURCE = 'new ResourceLocation(TouhouLittleMaid.MOD_ID,'


def forge_ids():
    src = FORGE_ROOT / 'src'
    java = src / 'main/java/com/github/tartaricacid/touhoulittlemaid'

    def declarations(file, method, count):
        text = (java / 'init' / f'Init{file}.java').read_text(encoding='utf-8')
        prefix = RESOURCE if method == RESOURCE else method + '('
        ids = re.findall(r'\b' + re.escape(prefix) + r'\s*"([a-z0-9_./-]+)"', text)
        require(len(set(ids)) == len(ids) == count, f'Review Forge {file}.{method} extraction: {len(ids)} IDs')
        return set(ids)

    tables = set()
    for folder in ('main', 'generated'):
        root = src / folder / 'resources/data' / MOD_ID / 'loot_tables'
        tables.update(p.relative_to(root).with_suffix('').as_posix() for p in root.rglob('*.json'))
    require(len(tables) == 28, 'Review Forge loot tables')
    triggers = set()
    for path in (java / 'advancements').rglob('*Trigger.java'):
        triggers.update(re.findall(r'new ResourceLocation\(TouhouLittleMaid.MOD_ID, "([a-z0-9_/]+)"',
                                   path.read_text(encoding='utf-8')))
    require(len(triggers) == 4, 'Review Forge triggers')
    return {
        'item': declarations('Items', 'ITEMS.register', 73),
        'block': declarations('Blocks', 'BLOCKS.register', 16),
        'block_entity_type': declarations('Blocks', 'TILE_ENTITIES.register', 15),
        'entity_type': declarations('Entities', 'ENTITY_TYPES.register', 12),
        'menu': declarations('Container', 'CONTAINER_TYPE.register', 14),
        'creative_mode_tab': declarations('CreativeTabs', 'TABS.register', 3),
        'sound_event': declarations('Sounds', 'registerSound', 43),
        'attribute': declarations('Attribute', 'newAttribute', 8),
        'activity': declarations('Entities', 'ACTIVITIES.register', 3),
        'sensor_type': declarations('Entities', 'SENSOR_TYPES.register', 3),
        'memory_module_type': declarations('Entities', 'MEMORY_MODULE_TYPES.register', 3),
        'point_of_interest_type': declarations('Poi', 'POI_TYPES.register', 4),
        'enchantment': declarations('Enchantments', 'ENCHANTMENTS.register', 3),
        'painting_variant': declarations('Painting', 'PAINTING_VARIANTS.register', 1),
        'damage_type': declarations('Damage', RESOURCE, 2),
        'recipe_serializer': declarations('Recipes', 'RECIPE_SERIALIZERS.register', 1),
        'recipe_type': declarations('Recipes', RESOURCE, 1),
        'trigger_type': triggers,
        'loot_function_type': declarations('LootModifier', RESOURCE, 2),
        'loot_table': tables,
    }


def expected_ids(baseline):
    # ID mappings only; a match here is not a gameplay or external datapack compatibility check.
    result = {key: ids.copy() for key, ids in baseline.items()}
    for key, prefix in [('item', ''), ('block', ''), ('loot_table', 'blocks/')]:
        result[key].remove(prefix + 'maid_bed')
        result[key].update(prefix + color + '_maid_bed' for color in BED_COLORS)
    for key in ('recipe_serializer', 'recipe_type'):
        result[key].remove('altar_crafting')
        result[key].add('altar_recipe')
    result['trigger_type'].remove('maid/tamed_maid')
    result['trigger_type'].remove('altar/altar_craft')
    result['trigger_type'].update({'maid_event', 'altar_craft'})
    result['sound_event'].add('gecko_custom')
    result['loot_table'].remove('grant_book_on_first_join')  # Patchouli not installed
    return result


def snapshot(game, strict):
    if strict:
        result = game.command('tlm_test_removed', r'TLM_REMOVED (true|false) .*|Unexpected error|Command failed')
        require(result[1] == 'true', f'Deprecated item stack, tooltip or use mismatch: {game.log}')
    result = game.command('tlm_test_registries', r'TLM_REGISTRIES (\{.*\})$|Unexpected error|Command failed')
    require(result[1], f'No registry snapshot; see {game.log}')
    return json.loads(result[1])


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true', help='fail on any remaining ID difference')
    parser.add_argument('--tags', choices=('base', 'compat', 'multiplayer'),
                        help='check live tags on a base server, with local integrations, or with two headless observers')
    args = parser.parse_args()
    baseline = forge_ids()
    expected = expected_ids(baseline)
    artifact = verify()
    tags = registry_tags.declarations(artifact, expected['block']) if args.tags else None
    work, port, cp = prepare_server(artifact, 'registries-', COMMON if args.tags == 'compat' else ())
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'RegistryProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/registry-probe.jar')
    with server(work, cp, 'registries', port) as game:
        initial = snapshot(game, args.check)
        if tags:
            members = registry_tags.snapshot(game, tags)
            registry_tags.check_members(tags, members, args.tags == 'compat')
        game.command('reload', r'Loaded \d+ advancements')
        restored = snapshot(game, args.check)
        if tags:
            require(registry_tags.snapshot(game, tags) == members, 'Tag members changed on plain reload')
            game.command('forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game)
            game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
            with ExitStack() as stack:
                observers = []
                if args.tags == 'multiplayer':
                    for scenario in ('TAGS_OWNER', 'TAGS_GUEST'):
                        observers.append(stack.enter_context(client_session(work, artifact, port, game, scenario)))
                    # Survival players have higher target priority than the tag-controlled mobs.
                    game.command('gamemode creative @a', 'Creative Mode')
                registry_tags.check_overlay(game, work, tags, members, observers)
                if not observers:
                    registry_tags.check_death_rewards(game)
    require(initial == restored, f'TLM registry IDs changed on /reload; see {game.log}')
    print('PASS: identical TLM registry key sets before and after /reload')
    differences = 0
    for name, ids in expected.items():
        key = 'minecraft:' + name
        require(key in initial, f'Missing runtime registry {key}')
        actual = set(initial[key])
        print(f'{name}: Forge={len(baseline[name])} mapped={len(ids)} Fabric={len(actual)}',
              f'missing={sorted(ids - actual)} extra={sorted(actual - ids)}')
        differences += len(ids ^ actual)
    print(f'{len(expected)} registries compared, {differences} unmapped ID differences (not gameplay verification)')
    if args.check:
        require(not differences, 'Review remaining registry differences')


if __name__ == '__main__':
    run()
