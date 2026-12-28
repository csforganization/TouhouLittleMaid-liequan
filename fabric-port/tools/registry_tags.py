"""Compare tag contributions against Forge, then check resolved sets on a packaged 26.2 server."""

import json
import struct
from uuid import UUID
from zipfile import ZipFile

from compare_recipes import BED_COLORS
from smoke import entity_data_for
from verify_jar import FORGE_ROOT, MOD_ID, ROOT, require

TLM = MOD_ID + ':'
DRAGON = 'damage_type/#minecraft:always_hurts_ender_dragons'
TAMING = 'item/#' + TLM + 'maid_tamed_item'
TEMPTATION = 'item/#' + TLM + 'maid_temptation_item'
STAND = 'block/#' + TLM + 'maid_snack_stand_block'
AVOID = 'block/#' + TLM + 'maid_avoid_block'
FAIRY = 'entity_type/#' + TLM + 'maid_fairy_attack_goal'
HALF = 'block/#' + TLM + 'snack_cabinet_half'
FULL = 'block/#' + TLM + 'snack_cabinet_full'
MANTOU_PLATE = 'kaleidoscope_cookery:shengjian_mantou_plate'


def index(files, *, forge=False):
    tags = {}
    for path, raw in files:
        namespace, _, kind, name = path[:-5].split('/', 3)
        if forge:
            kind = {'items': 'item', 'blocks': 'block', 'entity_types': 'entity_type'}.get(kind, kind)
        key = f'{kind}/#{namespace}:{name}'
        doc = json.loads(raw)
        require(key not in tags and doc.keys() <= {'values', 'replace'} and doc.get('replace', False) is False,
                f'Duplicate, replacing or unsupported tag: {path}')
        entries = []
        for entry in doc['values']:
            if isinstance(entry, str):
                entries.append((entry, True))
            else:
                require(entry.keys() <= {'id', 'required'} and isinstance(entry.get('required', True), bool),
                        f'Review tag entry {entry} in {path}')
                entries.append((entry['id'], entry.get('required', True)))
        # Preserve duplicate declarations, optional flags and the distinction between #tag and literal ID.
        tags[key] = sorted(entries)
    return tags


def expected_tags(block_ids):
    roots = [FORGE_ROOT / 'src' / folder / 'resources/data' for folder in ('main', 'generated')]
    tags = index(((p.relative_to(root).as_posix(), p.read_bytes()) for root in roots
                  for p in root.glob('*/tags/**/*.json')), forge=True)
    require(len(tags) == 27, 'Review the Forge tag baseline')
    # Forge TagEntity explicitly scopes this blacklist to 1.20.1. The optional TaCZ damage
    # type is not in either tested Fabric combination; keep the TLM damage entry mandatory.
    removed = tags.pop('entity_type/#industrialforegoing:mob_imprisonment_tool_blacklist')
    require(removed == [(TLM + 'maid', True)], 'Changed Forge capture blacklist')
    tags[DRAGON].remove(('tacz:bullet', False))
    require(tags[DRAGON] == [(TLM + 'danmaku_ender_killer', True)], 'Changed dragon damage tag')
    # The original ID is an item only. Four or five servings need the taller display.
    tags[HALF].remove(('kaleidoscope_cookery:shengjian_mantou', False))
    tags[FULL] = sorted(tags[FULL] + [(MANTOU_PLATE, False)])

    def local(names):
        return sorted((TLM + name, True) for name in names)

    beds = local(color + '_maid_bed' for color in BED_COLORS)
    gohei = ['hakurei_gohei', 'sanae_gohei']
    protections = [kind + '_protect_bauble' for kind in ('explosion', 'fire', 'projectile', 'magic', 'fall', 'drown')]
    additions = {
        'block/#' + TLM + 'maid_bed': beds,
        'item/#' + TLM + 'maid_bed': beds,
        'item/#' + TLM + 'gohei_enchantable': local(gohei),
        'item/#' + TLM + 'maid_plantable_seeds': sorted([
            ('#minecraft:villager_plantable_seeds', True), ('#c:seeds', True),
            ('#kaleidoscope_cookery:cookery_mod_seeds', False), ('minecraft:nether_wart', True)]),
        TEMPTATION: tags[TAMING],
        'item/#c:storage_blocks/quartz': [('minecraft:quartz_block', True)],
        'item/#minecraft:enchantable/durability': local(gohei + protections + ['nimble_fabric', 'ultramarine_orb_elixir']),
        'enchantment/#minecraft:non_treasure': local(['speedy', 'impeding', 'enders_ender', 'trajectory_correction']),
        'timeline/#minecraft:universal': local(['maid_schedule']),
        'block/#carryon:block_blacklist': local(block_ids),
        'entity_type/#carryon:entity_blacklist': local(['tombstone', 'sit', 'broom']),
    }
    require(not tags.keys() & additions.keys(), 'Review overlapping Forge and Fabric tags')
    return tags | additions


def declarations(artifact, block_ids):
    expected = expected_tags(block_ids)
    with ZipFile(artifact) as jar:
        actual = index((p[5:], jar.read(p)) for p in jar.namelist()
                       if p.startswith('data/') and '/tags/' in p and p.endswith('.json'))
    changed = sorted(key for key in expected.keys() | actual.keys() if expected.get(key) != actual.get(key))
    require(not changed, f'Review tag contributions: {changed}')
    print('PASS: 27 Forge tags: 23 unchanged, two remap the plate, one without optional tacz:bullet, one 1.20.1-only blacklist excluded;'
          f' 11 Fabric additions, {len(actual)} tags, {sum(map(len, actual.values()))} entries, no replacement')
    return expected


def snapshot(game, tags):
    # Query registered literals separately: an optional absent mod is not a missing required member.
    keys = set(tags)
    for key, entries in tags.items():
        registry = key.split('/')[0]
        keys.update(f'{registry}/{name}' for name, _ in entries)
    match = game.command('tlm_test_tags ' + ' '.join(sorted(keys)), r'TLM_TAGS (\{.*\})$|Unexpected error|Command failed')
    require(match[1], f'Missing tag snapshot; see {game.log}')
    return {key: set(items) for key, items in json.loads(match[1]).items()}


def check_members(tags, live, integrations):
    optional = missing = 0
    for key, entries in sorted(tags.items()):
        kind, label = key.split('/', 1)
        require(key in live, f'Unbound tag: {key}')
        expected = set()
        for name, required in entries:
            ref = f'{kind}/{name}'
            if ref not in live:
                require(not required, f'{key}: missing required {name}')
                missing += 1
                continue
            optional += not required
            expected.update(live[ref] if name.startswith('#') else {name})
        # Vanilla/shared tags also contain other packs' contributions. TLM tags are fully controlled here.
        extra = live[key] - expected if label.startswith('#' + TLM) else set()
        require(not extra and expected <= live[key], f'{key}: missing={expected - live[key]}, extra={extra}')
    for key, sample in [(AVOID, 'farmersdelight:stove'), (HALF, 'farmersdelight:apple_pie'), (FULL, MANTOU_PLATE),
                        ('item/#' + TLM + 'maid_eat_blocklist_item', 'kaleidoscope_cookery:red_chili')]:
        require((sample in live[key]) == integrations, f'{key}: wrong optional membership for {sample}')
    print(f'PASS: {len(tags)} live tags, {optional} optional references resolved, {missing} absent; '
          f'integrations={integrations}, avoid={len(live[AVOID])}, half={len(live[HALF])}, full={len(live[FULL])}')


def present(game, selector):
    return game.command('execute if entity @e[' + selector + ']', 'Test passed|Test failed')[0] == 'Test passed'


def observed_uuid(game, tag):
    data = entity_data_for(game, f'@e[tag=tlm_{tag},limit=1]', 'UUID')
    require(data.startswith('[I;') and data.endswith(']'), f'Invalid UUID: {data}')
    return str(UUID(bytes=struct.pack('>4i', *map(int, data[3:-1].split(',')))))


def observe(clients, stage, maid, fairies=()):
    expected = {'tempt', 'ender'}
    expected.update({'stick', 'paper', 'cow', 'stand', 'avoid', 'shot'} if stage == 'overlay' else {'cake', 'golem'})
    for client in clients:
        client.send(stage)
    for client in clients:
        state = client.expect(r'TLM_VIEW ' + stage + r' (\S+) (\S+) (\S+)$')
        require(state[1] == maid and state[2] == (','.join(sorted(fairies)) or '-'), f'Client entities: {state[0]}')
        require(set(state[3].split(',')) == expected, f'Client tags: {state[0]}')
    if clients:
        print(f'PASS: {len(clients)} observers, {stage}: server UUIDs and all six tag samples match')


def check_peaceful(game, clients):
    # One loaded chunk, equal exposure to difficulty changes. The peaceful control must survive.
    game.command('difficulty normal', 'Normal')
    controls = {'fairy': TLM + 'fairy', 'persistent': TLM + 'fairy', 'husk': 'minecraft:husk', 'maid': TLM + 'maid'}
    for i, (tag, kind) in enumerate(controls.items()):
        persist = 0 if tag == 'fairy' else 1
        game.command(f'summon {kind} {2 + 3*i}.5 80 2.5 ' +
                     f'{{Tags:["tlm_{tag}"],NoAI:1b,PersistenceRequired:{persist}b}}', 'Summoned new')
    maid = observed_uuid(game, 'maid')
    for difficulty in ('normal', 'peaceful'):
        if difficulty == 'peaceful':
            game.command('difficulty peaceful', 'Peaceful')
        game.command('tick sprint 60', 'Sprint completed')
        allowed = game.command('tlm_test_spawn', 'TLM_SPAWN (.+)$|Unexpected error|Command failed')[1]
        hostile = str(difficulty == 'normal').lower()
        require(allowed == f'fairy={hostile} husk={hostile} maid=true', f'{difficulty}: wrong spawn flags {allowed}')
        alive = {tag for tag, kind in controls.items() if present(game, f'tag=tlm_{tag},type={kind}')}
        print(f'{difficulty}: live controls after 60 ticks: {sorted(alive)}')
        expected = set(controls) if difficulty == 'normal' else {'maid'}
        require(alive == expected, f'{difficulty}: wrong controls {alive ^ expected}')
        fairies = [observed_uuid(game, tag) for tag in ('fairy', 'persistent') if tag in alive]
        observe(clients, difficulty, maid, fairies)
    require(not present(game, 'type=touhou_little_maid:power_point'), 'Discard triggered a fairy death reward')
    print('PASS: ordinary and persistent fairies despawn like a husk, maid survives, no P drop')
    return maid


def check_death_rewards(game):
    # No connected players to pick up the drops. Use the same world and selector as the peaceful check.
    orbs = '@e[type=touhou_little_maid:power_point]'
    require(not present(game, 'type=touhou_little_maid:power_point'), 'Unexpected P after the peaceful checks')
    game.command('difficulty normal', 'Normal')
    game.command('scoreboard objectives add tlm_power dummy', 'Created new objective')
    for baby, drops, total in [(0, True, 16), (1, True, 48), (0, False, 48)]:
        if not drops:
            game.command('gamerule minecraft:mob_drops false', 'mob_drops is now set to: false')
        game.command('summon touhou_little_maid:fairy 8.5 80 8.5 ' +
                     f'{{Tags:["tlm_damage"],IsBaby:{baby}b,NoAI:1b,PersistenceRequired:1b}}', 'Summoned new')
        target = '@e[tag=tlm_damage,limit=1]'
        require(entity_data_for(game, target, 'IsBaby') == f'{baby}b', 'Wrong fairy age')
        game.command(f'damage {target} 100 minecraft:generic', 'Applied')
        game.command('tick sprint 40', 'Sprint completed')
        require(not present(game, 'tag=tlm_damage'), 'Damage control survived')
        game.send('scoreboard players set #sum tlm_power 0')
        game.send(f'execute as {orbs} store result score @s tlm_power run data get entity @s Value')
        game.send(f'execute as {orbs} run scoreboard players operation #sum tlm_power += @s tlm_power')
        current = game.command('scoreboard players get #sum tlm_power', r'#sum has (\d+) \[tlm_power\]')[1]
        require(int(current) == total, f'Expected {total} cumulative hundredths of P, got {current}')
    print('PASS: peaceful 0, normal lethal damage +0.16 P adult, +0.32 P baby, mob_drops=false +0 P')


def fairy_target(game, target):
    # Use a fresh fairy, not an already locked target, and keep both candidates within sight.
    game.command('difficulty normal', 'Normal')
    game.command('summon touhou_little_maid:fairy 8.5 81 8.5 {Tags:["tlm_picker"],PersistenceRequired:1b}', 'Summoned new')
    for _ in range(8):
        game.command('tick sprint 30', 'Sprint completed')
        game.send('execute as @e[tag=tlm_picker] on target run tag @s add tlm_chosen')
        if present(game, 'tag=tlm_chosen'):
            break
    require(present(game, f'tag=tlm_chosen,type=minecraft:{target}'), f'Fairy did not select {target}')
    print('PASS: fresh fairy selected', target)
    game.command('difficulty peaceful', 'Peaceful')
    game.command('tick sprint 10', 'Sprint completed')
    require(not present(game, 'tag=tlm_picker'), 'Previous fairy still present')
    game.command('tag @e[tag=tlm_chosen] remove tlm_chosen', 'Removed tag')


def check_overlay(game, work, tags, initial, clients):
    maid = check_peaceful(game, clients)
    for mob, x in [('cow', 5), ('iron_golem', 11)]:
        game.command(f'summon minecraft:{mob} {x}.5 80 8.5 ' + '{NoAI:1b,PersistenceRequired:1b}', 'Summoned new')
    fairy_target(game, 'iron_golem')
    pack = work / 'server/world/datapacks/tlm_test_members'
    pack.mkdir()
    (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Temporary tag controls',
                                                          'min_format': [107, 1], 'max_format': [107, 1]}}))
    for key, replace, member in [('item/#c:cakes', False, 'minecraft:paper'), (TAMING, True, 'minecraft:stick'),
                                 (STAND, True, 'minecraft:bricks'), (FAIRY, True, 'minecraft:cow'),
                                 (DRAGON, False, TLM + 'danmaku')]:
        kind, tag = key.split('/#')
        namespace, name = tag.split(':')
        path = pack / 'data' / namespace / 'tags' / kind / (name + '.json')
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps({'replace': replace, 'values': [member]}))
    game.command('reload', r'Loaded \d+ advancements')
    changed = snapshot(game, tags)
    require('minecraft:paper' not in initial[TEMPTATION] and TLM + 'danmaku' not in initial[DRAGON]
            and 'minecraft:bricks' not in initial[AVOID], 'Overlay controls already present')
    require(changed[TAMING] == {'minecraft:stick'} and changed[TEMPTATION] == initial[TEMPTATION] | {'minecraft:paper'},
            'Taming replacement leaked into temptation or lost nested cakes')
    require(changed[STAND] == {'minecraft:bricks'} and changed[AVOID] == (initial[AVOID] - initial[STAND]) | {'minecraft:bricks'},
            'Stale nested snack stand membership')
    require(changed[FAIRY] == {'minecraft:cow'} and changed[DRAGON] == initial[DRAGON] | {TLM + 'danmaku'},
            'Entity replacement or damage tag extension did not apply')
    affected = {key for key in tags if changed.get(key) != initial[key]}
    require(affected == {TAMING, TEMPTATION, STAND, AVOID, FAIRY, DRAGON}, f'Unexpected tag changes: {affected}')
    print('PASS: changed exactly six tags:', sorted(affected))
    observe(clients, 'overlay', maid)
    fairy_target(game, 'cow')
    game.command('datapack disable "file/tlm_test_members"', r'Loaded \d+ advancements')
    require(snapshot(game, tags) == initial, 'Tag sets did not recover after removing the temporary pack')
    observe(clients, 'restored', maid)
    fairy_target(game, 'iron_golem')
    require(observed_uuid(game, 'maid') == maid, 'Maid changed during difficulty or tag transitions')
    print('PASS: taming vs temptation, nested stand and cakes, fairy and damage tags changed and restored')
