"""Release checks for the Liequan distribution and isolated game tests."""

import hashlib
import json
import os
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
PROPS = dict(line.split('=', 1) for line in (ROOT / 'gradle.properties').read_text().splitlines()
             if '=' in line and not line.startswith('#'))
FABRIC_ID = PROPS['mod_id']
VERSION = f"{PROPS['mod_version']}+mc{PROPS['minecraft_version']}"
FORGE_ROOT = Path(os.environ.get('TLM_FORGE_REFERENCE', ROOT.parent / '.legacy/forge')).resolve()
# Stable content namespace for worlds, data packs and client assets.
MOD_ID = 'touhou_little_maid'
LOCALES = ('zh_cn', 'zh_tw', 'ja_jp', 'en_us')


def require(condition, message):
    if not condition:
        raise ValueError(message)


def check_language_files(names):
    # A built-in pack carries separate language files, including sound and model names.
    assets = f'assets/{MOD_ID}'
    roots = {f'{assets}/lang'}
    roots.update(name.rsplit('/', 1)[0] for name in names
                 if name.startswith(f'{assets}/tlm_custom_pack/') and '/lang/' in name and name.endswith('.json'))
    expected = {f'{root}/{locale}.json' for root in roots for locale in LOCALES}
    actual = {name for name in names if '/lang/' in name and name.endswith('.json')}
    require(len(roots) == 9 and actual == expected,
            f'Expected main and eight built-in language sets, found {len(roots)}; differences: {sorted(actual ^ expected)}')


def check_backpack_translations(jar, backpacks):
    keys = {f'item.{MOD_ID}.{kind}_backpack' for kind in backpacks}
    tank = f'tooltips.{MOD_ID}.tank_backpack'
    keys.update({f'item.{MOD_ID}.crafting_table_backpack.tip', f'item.{MOD_ID}.furnace_backpack.tip',
                 f'{tank}.capacity', f'{tank}.fluid', f'{tank}.empty_fluid'})
    for locale in LOCALES:
        translations = json.loads(jar.read(f'assets/{MOD_ID}/lang/{locale}.json'))
        for key in keys:
            value = translations.get(key)
            require(isinstance(value, str) and value.strip(), f'Missing translation: {locale} {key}')


def check_backpack_loot(jar):
    # Fabric stores 81,000 units per bucket, not the upstream Forge millibuckets.
    tanks = []
    for buckets in (9, 4, 3):
        fluid = {'amount': buckets * 81_000, 'variant': {'fluid': 'minecraft:lava'}}
        fill = {'function': 'minecraft:set_components', 'components': {f'{MOD_ID}:tanks': fluid}}
        tanks.append({'type': 'minecraft:item', 'name': f'{MOD_ID}:tank_backpack', 'functions': [fill]})

    for table, items, empty_weight in (
            ('furnace_or_crafting_table_backpack', [
                {'type': 'minecraft:item', 'name': f'{MOD_ID}:furnace_backpack'},
                {'type': 'minecraft:item', 'name': f'{MOD_ID}:crafting_table_backpack'}], 8),
            ('ender_chest_backpack', [{'type': 'minecraft:item', 'name': f'{MOD_ID}:ender_chest_backpack'}], 4),
            ('tank_backpack', tanks, 12)):
        loot = json.loads(jar.read(f'data/{MOD_ID}/loot_table/chest/{table}.json'))
        entries = items + [{'type': 'minecraft:empty', 'weight': empty_weight}]
        require(loot == {'type': 'minecraft:chest', 'pools': [{'rolls': 1, 'entries': entries}]},
                f'Incorrect chest loot: {table}')


def check_utility_backpacks(jar, names):
    assets = f'assets/{MOD_ID}'
    data = f'data/{MOD_ID}'
    code = 'com/github/tartaricacid/touhoulittlemaid'
    backpacks = {'crafting_table': ('CraftingTable', 'crafting_table'),
                 'ender_chest': ('EnderChest', 'ender_chest'),
                 'furnace': ('Furnace', 'furnace'),
                 'tank': ('Tank', 'bucket')}
    required = {f'{code}/client/gui/entity/maid/backpack/UtilityBackpackContainerScreen.class',
                f'{code}/client/renderer/backpack/UtilityBackpackRenderData.class',
                f'{code}/entity/backpack/UtilityBackpack.class',
                f'{code}/inventory/container/backpack/UtilityStorageContainer.class',
                f'{code}/item/ItemTankBackpack.class',
                f'{assets}/textures/gui/sprites/container/slot/tank_input.png',
                f'{assets}/textures/gui/sprites/container/slot/tank_output.png'}
    for kind, (menu, ingredient) in backpacks.items():
        name = kind + '_backpack'
        item = f'{MOD_ID}:{name}'
        required.update({f'{code}/inventory/container/backpack/{menu}BackpackContainer.class',
                         f'{assets}/textures/item/{name}.png', f'{assets}/textures/gui/maid_{kind}.png',
                         f'{assets}/textures/bedrock/entity/backpack/{name}.png'})
        if kind in ('furnace', 'tank'):
            required.update({f'{code}/entity/backpack/{menu}Backpack.class',
                             f'{code}/entity/backpack/data/{menu}BackpackData.class'})
        model = f'{MOD_ID}:item/{name}'
        definition = json.loads(jar.read(f'{assets}/items/{name}.json'))['model']
        icon = json.loads(jar.read(f'{assets}/models/item/{name}.json'))
        require(definition == {'type': 'minecraft:model', 'model': model} and
                icon['parent'] == 'item/generated' and icon['textures']['layer0'] == model,
                f'Incorrect model or texture: {item}')
        geometry = json.loads(jar.read(f'{assets}/models/bedrock/entity/backpack/{name}.json'))['minecraft:geometry']
        require(any(bone.get('cubes') for bone in geometry[0]['bones']), f'Missing geometry: {item}')
        recipe = json.loads(jar.read(f'{data}/recipe/altar_recipe/{name}.json'))
        require(recipe['type'] == f'{MOD_ID}:altar_recipe' and recipe['entity'] == 'minecraft:item' and
                recipe['power'] == 0.2 and recipe['result'] == {'id': item} and
                sorted(recipe['ingredients']) == sorted([f'{MOD_ID}:maid_backpack_middle', f'minecraft:{ingredient}']),
                f'Incorrect altar recipe: {name}')
    require(not required - names, f'Missing utility backpack assets or classes: {sorted(required - names)}')
    check_backpack_translations(jar, backpacks)
    check_backpack_loot(jar)


def check_item_models(jar, names):
    assets = f'assets/{MOD_ID}'
    retired = ('/VanillaConfig.class', '/PointItemRenderer.class', '/YukkuriRenderer.class',
               '/reimu_yukkuri.json', '/marisa_yukkuri.json', '/reimu_yukkuri.png', '/marisa_yukkuri.png',
               '/textures/entity/yukkuri.png', '/textures/book/slime.png', '/entries/overview/vanilla_change.json',
               '/life_point.png', '/life_point.json', '/point_item.json', '/point_item.png')
    leftovers = sorted(name for name in names if name.endswith(retired))
    require(not leftovers, f'Retired vanilla replacements found in JAR: {leftovers}')
    for name in names:
        if name.startswith(f'{assets}/models/') and name.endswith('.json'):
            parent = json.loads(jar.read(name)).get('parent')
            require(parent not in ('builtin/entity', 'minecraft:builtin/entity'), f'Legacy entity parent: {name}')
    for item, particle in (('chair', 'white_wool'), ('garage_kit', 'clay')):
        entry = json.loads(jar.read(f'{assets}/items/{item}.json'))
        model = entry['model']
        base = json.loads(jar.read(f'{assets}/models/item/{item}.json'))
        require(entry.get('oversized_in_gui') and model['type'] == 'minecraft:special' and
                model['base'] == f'{MOD_ID}:item/{item}' and model['model']['type'] == f'{MOD_ID}:{item}_item'
                and base['textures']['particle'] == f'minecraft:block/{particle}'
                and {'gui', 'ground', 'firstperson_righthand', 'thirdperson_righthand'} <= base['display'].keys(),
                f'Incomplete special item model: {item}')
    code = 'com/github/tartaricacid/touhoulittlemaid'
    require({f'{code}/item/ItemEntityPlaceholder.class', f'{code}/client/AltarRecipeDisplay.class'} <= names,
            'Missing altar entity display classes')
    entities = ('reborn_maid', 'spawn_box', 'spawn_lightning_bolt')
    for item in ('entity_placeholder', *entities):
        entry = json.loads(jar.read(f'{assets}/items/{item}.json'))['model']
        base = json.loads(jar.read(f'{assets}/models/item/{item}.json'))
        require(entry['type'] == 'minecraft:model' and entry['model'] == f'{MOD_ID}:item/{item}'
                and base['parent'] in ('item/generated', 'minecraft:item/generated') and base['textures']['layer0'] == entry['model']
                and f'{assets}/textures/item/{item}.png' in names, f'Missing altar icon: {item}')
        if item in ('reborn_maid', 'spawn_box'):
            require('animation' in json.loads(jar.read(f'{assets}/textures/item/{item}.png.mcmeta')), f'Static icon: {item}')
    for locale in ('zh_cn', 'en_us'):
        lang = json.loads(jar.read(f'{assets}/lang/{locale}.json'))
        require(all(lang.get(f'tooltips.{MOD_ID}.entity_placeholder.{key}') for key in ('preview', 'use')),
                f'Missing preview guidance: {locale}')
        require(len({lang[f'jei.{MOD_ID}.altar_craft.{item}.result'] for item in entities}) == len(entities),
                f'Indistinct altar outputs: {locale}')


def check_gohei_enchantments(jar):
    # Forge 1.20.1 rarity determines both weight and the cost *before* the book discount.
    definitions = {'impeding': (5, 4, 10, 15, 8, 2), 'speedy': (2, 2, 25, 30, 10, 4),
                   'enders_ender': (1, 1, 20, 50, 0, 8), 'trajectory_correction': (2, 4, 10, 28, 7, 4)}
    tag = json.loads(jar.read('data/minecraft/tags/enchantment/non_treasure.json'))
    require(not tag.get('replace') and {f'{MOD_ID}:{key}' for key in definitions} <= set(tag['values']),
            'Missing gohei enchantments from the non-treasure pool or replacing other entries')
    items = json.loads(jar.read(f'data/{MOD_ID}/tags/item/gohei_enchantable.json'))
    require(not items.get('replace') and {f'{MOD_ID}:hakurei_gohei', f'{MOD_ID}:sanae_gohei'} <= set(items['values']),
            'Missing enchantable gohei or replacing other entries')
    for name, (weight, levels, low, high, step, cost) in definitions.items():
        entry = json.loads(jar.read(f'data/{MOD_ID}/enchantment/{name}.json'))
        require(entry['weight'] == weight and entry['max_level'] == levels and entry['anvil_cost'] == cost
                and entry['min_cost'] == {'base': low, 'per_level_above_first': step}
                and entry['max_cost'] == {'base': high, 'per_level_above_first': step}
                and entry['supported_items'] == f'#{MOD_ID}:gohei_enchantable' and entry['slots'] == ['mainhand'],
                f'Incorrect gohei enchantment definition: {name}')


def check_recall_bell(jar):
    root = f'assets/{MOD_ID}'
    key = f'{MOD_ID}:item/recall_bell'
    item = json.loads(jar.read(f'{root}/items/recall_bell.json'))['model']
    model = json.loads(jar.read(f'{root}/models/item/recall_bell.json'))
    sprite = f'{root}/textures/item/recall_bell.png'
    texture = jar.read(sprite)
    require(json.loads(jar.read(sprite + '.mcmeta')) == {'animation': {'frametime': 2}},
            'Invalid recall bell animation timing')
    require(item == {'type': 'minecraft:model', 'model': key} and model['textures']['layer0'] == key
            and texture.startswith(b'\x89PNG\r\n\x1a\n') and texture[16:24] == (16).to_bytes(4, 'big') + (16 * 32).to_bytes(4, 'big'),
            'Invalid recall bell item model or texture')
    recipe = json.loads(jar.read(f'data/{MOD_ID}/recipe/altar_recipe/recall_bell.json'))
    expected = ['bell', 'recovery_compass', 'echo_shard', 'ender_eye', 'ghast_tear', 'nether_star']
    require(recipe['type'] == f'{MOD_ID}:altar_recipe' and recipe['entity'] == 'minecraft:item'
            and recipe['power'] == 'max' and recipe['result'] == {'id': f'{MOD_ID}:recall_bell'}
            and sorted(recipe['ingredients']) == sorted('minecraft:' + name for name in expected)
            and 'fabric:load_conditions' not in recipe, 'Incorrect or conditional recall bell recipe')
    keys = [f'item.{MOD_ID}.recall_bell', f'panel.{MOD_ID}.result.no_power', f'panel.{MOD_ID}.bell.need_full',
            f'message.{MOD_ID}.altar.full_power']
    keys.extend(f'tooltips.{MOD_ID}.recall_bell.{k}' for k in ('choose', 'reach', 'cost'))
    keys.extend(f'panel.{MOD_ID}.bell.{k}' for k in ('mine', 'single', 'confirm', 'explain', 'empty', 'received', 'expired', 'need_full'))
    for locale in LOCALES:
        messages = json.loads(jar.read(f'{root}/lang/{locale}.json'))
        require(all(messages.get(k, '').strip() for k in keys), f'Incomplete recall bell messages for {locale}')


def verify():
    lib = ROOT / 'build/libs'
    base = PROPS['archives_base_name']
    path = lib / f'{base}-{VERSION}.jar'
    jars = list(lib.glob('*.jar'))
    require(jars == [path], f'Expected only {path.name}, found {[p.name for p in jars]}; archive old jars before building')
    with ZipFile(path) as jar:
        names = set(jar.namelist())
        migration = 'com/github/tartaricacid/touhoulittlemaid/migration/'
        manifest = jar.read('META-INF/MANIFEST.MF').decode().replace('\r\n ', '')
        require('Main-Class: ' + migration.replace('/', '.') + 'PrepareWorld' in manifest and
                all(migration + name + '.class' in names for name in
                    ('PrepareWorld', 'WorldFiles', 'MigrationIndex', 'LegacyMigration', 'LegacyBackpack', 'LegacyAudit', 'LegacyContainers', 'LegacyRecord')),
                'Standalone migration command or in-game validator missing')
        require(len(names) == len(jar.namelist()) and jar.testzip() is None, 'Duplicate or corrupt entry')
        require(not any(n.startswith('dev/liequan/smoke/') or n.endswith('/probe.jar') for n in names),
                'Test probe leaked into distribution')
        require({n for n in names if n.startswith('fabric.mod.') and n.endswith('.json')} == {'fabric.mod.json'},
                'Unexpected distribution metadata')
        meta = json.loads(jar.read('fabric.mod.json'))
        require(meta['id'] == FABRIC_ID and meta['version'] == VERSION and meta['environment'] == '*',
                'Incorrect mod id, version or environment')
        require(meta['depends']['minecraft'] == '~' + PROPS['minecraft_version'] and
                meta['depends']['fabric-api'] == '>=' + PROPS['minimum_fabric_api'] and
                meta['depends']['fabricloader'] == '>=' + PROPS['minimum_loader_version'], 'Wrong runtime constraints')
        require(meta['name'] == base and FABRIC_ID == base.lower() and FABRIC_ID != MOD_ID and
                meta.get('breaks', {}).get(MOD_ID) == '*' and MOD_ID not in meta.get('provides', []),
                'Independent Fabric identity or old-mod exclusion missing')
        require(meta['custom'][FABRIC_ID]['protocol'] == 10, 'Wrong protocol marker')
        generated = ROOT / 'src/main/generated'
        data_files = list((generated / 'data').rglob('*.json'))
        require(data_files and not (generated / 'data' / FABRIC_ID).exists(), 'Check generated data namespace')
        for source in data_files:
            name = source.relative_to(generated).as_posix()
            require(name in names and jar.read(name) == source.read_bytes(), f'Stale generated entry: {name}')
        check_language_files(names)
        check_recall_bell(jar)
        for lang in LOCALES:
            text = json.loads(jar.read(f'assets/{MOD_ID}/lang/{lang}.json'))
            title = {'zh_cn': '车万女仆：洌泉', 'zh_tw': '車萬女僕：洌泉'}.get(lang, meta['name'])
            require(text.get(f'jade.modName.{MOD_ID}') == text.get(f'modmenu.nameTranslation.{FABRIC_ID}') == title,
                    f'Incorrect Jade or Mod Menu name: {lang}')
            if lang.startswith('zh'):
                require(text.get(f'key.category.{MOD_ID}.main') == title and
                        all(text[f'item_group.{MOD_ID}.{tab}'].startswith(title + '丨')
                            for tab in ('main', 'chair', 'garage_kit')), f'Incorrect category name: {lang}')
            for key, args in [('success', 1), ('full', 0)]:
                value = text.get(f'message.{MOD_ID}.maid_backup.file.{key}')
                require(value and value.count('%s') == args, f'Invalid backup translation: {lang} {key}')
            for key, args in [('dimension', 1), ('rebind', 0), ('denied', 0), ('binding_pos.has', 3)]:
                value = text.get(f'tooltips.{MOD_ID}.wireless_io.{key}')
                require(value and value.count('%s') == args, f'Invalid wireless translation: {lang} {key}')
        for side in ('main', 'client'):
            require(meta['entrypoints'].get(side), f'No {side} entrypoint')
        required = {meta['accessWidener'], meta['icon'], f'LICENSE-MIT_{base}', f'LICENSE-CC_{base}',
                    'com/github/tartaricacid/touhoulittlemaid/network/message/MaidDebugPacket.class',
                    'com/github/tartaricacid/touhoulittlemaid/item/WirelessBinding.class',
                    f'assets/{MOD_ID}/sounds.json', f'assets/{MOD_ID}/book/cchess/BOOK.DAT',
                    f'assets/{MOD_ID}/book/wchess/BOOK.DAT'}
        for group in meta['entrypoints'].values():
            required.update(cls.replace('.', '/') + '.class' for cls in group)
        require('touhou_little_maid_fabric.mixins.json' in meta['mixins'], 'Missing Fabric mixin registration')
        for file in meta['mixins']:
            config = json.loads(jar.read(file))
            if file == 'touhou_little_maid_fabric.mixins.json':
                audio = {'client.ChannelMixin', 'client.ChannelAccessHandleMixin', 'client.SoundEngineMixin'}
                require(audio.issubset(config.get('client', [])), 'Incomplete client audio mixins')
            for side in ('mixins', 'client', 'server'):
                for mixin in config.get(side, []):
                    required.add((config['package'] + '.' + mixin).replace('.', '/') + '.class')
                    require(side == 'client' or (not mixin.startswith('client.') and mixin != 'accessor.ParticleAccessor'),
                            f'Client mixin on server: {mixin}')
        for service in ('AudioFileReader', 'FormatConversionProvider'):
            spi = jar.read('META-INF/services/javax.sound.sampled.spi.' + service).decode()
            providers = [s.partition('#')[0].strip() for s in spi.splitlines()]
            require(any(providers), f'Empty SPI for {service}')
            required.update(cls.replace('.', '/') + '.class' for cls in providers if cls)
        require(not required - names, f'Missing: {sorted(required - names)}')
        require(any(n.startswith(f'assets/{MOD_ID}/tlm_custom_pack/') and n.endswith('/maid_model.json')
                    for n in names), 'Missing default maid models')
        check_item_models(jar, names)
        for item in ('picnic_basket', 'snack_cabinet'):
            textures = json.loads(jar.read(f'assets/{MOD_ID}/models/item/{item}_in_hand.json'))['textures']
            namespace, path_in_atlas = textures['0'].split(':', 1)
            require(textures.get('particle') == '#0' and f'assets/{namespace}/textures/{path_in_atlas}.png' in names,
                    f'Missing held model particle texture: {item}')
        recipes = [n for n in names if n.startswith(f'data/{MOD_ID}/recipe/') and n.endswith('.json')]
        require(recipes, 'Missing recipes')
        for recipe in recipes:
            require(json.loads(jar.read(recipe)).get('type'), f'Missing recipe type: {recipe}')
        check_utility_backpacks(jar, names)
        check_gohei_enchantments(jar)
    print(f'{path.name}: {len(names)} entries, {len(recipes)} recipe JSONs, SHA-256 {hashlib.sha256(path.read_bytes()).hexdigest()}')
    return path


if __name__ == '__main__':
    artifact = verify()
    if os.getenv('GITHUB_OUTPUT'):
        with open(os.environ['GITHUB_OUTPUT'], 'a', encoding='utf-8') as output:
            print('jar=' + artifact.relative_to(ROOT).as_posix(), file=output)
