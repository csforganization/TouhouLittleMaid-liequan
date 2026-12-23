"""Compare Forge progression with the shipped pack, separately from recipe unlocks and optional Patchouli."""

import argparse
import json
import re
from zipfile import ZipFile

from verify_jar import FORGE_ROOT, LOCALES, MOD_ID, ROOT, require, verify

NS = MOD_ID + ':'
PREFIX = f'data/{MOD_ID}/advancement/'


def forge_nodes():
    nodes = {}
    for src in ('main', 'generated'):
        root = FORGE_ROOT / 'src' / src / 'resources/data' / MOD_ID / 'advancements'
        for path in sorted(root.rglob('*.json')):
            key = path.relative_to(root).with_suffix('').as_posix()
            require(key not in nodes, f'Duplicate Forge node {key}')
            nodes[key] = json.loads(path.read_bytes())
    optional = nodes.pop('grant_book_on_first_join')
    require(optional['type'] == 'forge:conditional' and optional['advancements'][0]['conditions'] == [
        {'type': 'forge:mod_loaded', 'modid': 'patchouli'}], 'Review optional Patchouli advancement')
    require(len(nodes) == 53, 'Review Forge advancement baseline')
    return nodes


def mapped(node):
    for rule in node['criteria'].values():
        trigger = rule['trigger']
        if trigger == NS + 'maid/tamed_maid':
            rule['trigger'] = NS + 'maid_event'
        elif trigger == NS + 'altar/altar_craft':
            rule['trigger'] = NS + 'altar_craft'
            recipe = rule['conditions']['recipe_id']
            require(recipe.startswith(NS + 'altar/'), recipe)
            rule['conditions']['recipe_id'] = NS + recipe.removeprefix(NS + 'altar/')
        elif trigger == 'minecraft:player_killed_entity':
            pred = rule['conditions']['entity'][0]['predicate']
            pred['minecraft:entity_type'] = pred.pop('type')
        elif trigger == 'minecraft:thrown_item_picked_up_by_player':
            item = rule['conditions']['item']
            item['items'], = item['items']
    node.setdefault('requirements', [[key] for key in node['criteria']])
    node.setdefault('sends_telemetry_event', True)
    if 'display' not in node:
        return node
    display = node['display']
    require(display['background'] == NS + 'textures/advancements/backgrounds/stone.png', 'Unexpected background')
    display['background'] = NS + 'advancements/backgrounds/stone'
    for key, default in [('show_toast', True), ('announce_to_chat', True), ('hidden', False), ('frame', 'task')]:
        if display[key] == default:
            del display[key]
    icon = display['icon']
    item = icon.pop('item')
    icon['id'] = NS + 'pink_maid_bed' if item == NS + 'maid_bed' else item
    if icon.get('nbt') == '{Damage:0}':  # Undamaged is already the default on 26.2.
        del icon['nbt']
    elif 'nbt' in icon:
        match = re.fullmatch(r'\{RecipeId:"touhou_little_maid:altar/(\w+)"\}', icon.pop('nbt'))
        require(item == NS + 'entity_placeholder' and match, f'Unmapped item data: {item}')
        ident = NS + match[1]
        icon['components'] = {'minecraft:recipes': [ident], 'minecraft:item_model': ident}
    return node


def compare(artifact, strict):
    expected = {key: mapped(value) for key, value in forge_nodes().items()}
    with ZipFile(artifact) as jar:
        nodes = {name[len(PREFIX):-5]: json.loads(jar.read(name)) for name in jar.namelist()
                 if name.startswith(PREFIX) and name.endswith('.json')}
        optional = nodes.pop('grant_patchouli_book')
        require(optional['fabric:load_conditions'] == [{'condition': 'fabric:all_mods_loaded', 'values': ['patchouli']}],
                'Unexpected Fabric Patchouli condition')
        recipes = {key for key in nodes if key.startswith('recipes/')}
        for key in recipes:
            unlock, = nodes.pop(key)['rewards']['recipes']
            require(unlock == NS + key.split('/')[-1] and f'data/{MOD_ID}/recipe/{unlock[len(NS):]}.json' in jar.namelist(),
                    f'Unresolved recipe unlock {key}')
        languages = {lang: json.loads(jar.read(f'assets/{MOD_ID}/lang/{lang}.json')) for lang in LOCALES}
        for key, value in nodes.items():
            parent = value.get('parent')
            require(not parent or parent.removeprefix(NS) in nodes, f'Orphan {key}: {parent}')
            for table in value.get('rewards', {}).get('loot', []):
                require(f'data/{MOD_ID}/loot_table/{table.removeprefix(NS)}.json' in jar.namelist(), f'Missing reward {table}')
            if 'display' not in value:
                continue
            for field in ('title', 'description'):
                loc = value['display'][field]['translate']
                for lang, keys in languages.items():
                    require(keys.get(loc), f'{lang}: missing {loc}')
            for ident in value['display']['icon'].get('components', {}).get('minecraft:recipes', []):
                name = ident.removeprefix(NS)
                require(f'data/{MOD_ID}/recipe/{name}.json' in jar.namelist()
                        and f'assets/{MOD_ID}/items/{name}.json' in jar.namelist(), f'Missing recipe or icon {ident}')
    changed = sorted(k for k in expected.keys() & nodes.keys() if expected[k] != nodes[k])
    print(f'Forge {len(expected)}; Fabric {len(nodes)}; extra recipe unlocks {len(recipes)}; Patchouli excluded')
    print('Missing:', sorted(expected.keys() - nodes.keys()), 'unexpected:', sorted(nodes.keys() - expected.keys()))
    print('Changed:', changed)
    if strict:
        require(expected == nodes, 'Review packaged advancement differences')
        print('PASS: mapped tree, criteria, requirements, displays and rewards; no gameplay assertions')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true')
    compare(verify(), parser.parse_args().check)
