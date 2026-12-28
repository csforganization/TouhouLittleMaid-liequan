"""Compare the base dedicated task list and live equipment hints with the root Forge definitions."""
import json
import re
import shutil
from zipfile import ZipFile

from smoke import build_probe, entity_data, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import CASES, equip, pack
from verify_jar import FORGE_ROOT, ROOT


def reference(artifact):
    src = FORGE_ROOT / 'src/main'
    folder = src / 'java/com/github/tartaricacid/touhoulittlemaid/entity/task'
    manager = (folder / 'TaskManager.java').read_text()
    names = re.findall(r'^\s*manager\.add\((IDLE_TASK|new Task\w+\(\))\);', manager, re.M)
    require(len(names) == manager.count('manager.add(') == len(set(names)) == 21, 'Review Forge base tasks')
    rows, translations = [], set()
    for name in names:
        kind = 'TaskIdle' if name == 'IDLE_TASK' else name[4:-2]
        source = (folder / (kind + '.java')).read_text()
        uid, = re.findall(r'new ResourceLocation\(TouhouLittleMaid.MOD_ID, "(\w+)"\)', source)
        icon, = re.findall(r'getIcon\(\)\s*\{\s*return (?:new ItemStack\()?((?:InitItems|Items)\.\w+)', source)
        namespace = 'minecraft:' if icon.startswith('Items.') else 'touhou_little_maid:'
        item = icon.split('.')[1].lower()
        if icon == 'Items.GRASS':
            item = 'short_grass'
        summary, = re.findall(r'getMaidActionSummary\(\)\s*\{\s*return "([^"]+)";', source)
        key = 'task.touhou_little_maid.' + uid
        conditions = re.findall(r'Pair.of\("(\w+)"', source)
        translations.update([key, key + '.desc', *(key + '.condition.' + c for c in conditions)])
        rows.append(dict(id='touhou_little_maid:' + uid, icon=namespace + item, name=key,
                         descriptions=[key + '.desc'], summary=summary, conditions=conditions))
    require({row['id'].split(':')[1] for row in rows} <= set(CASES), 'Missing base task in gameplay suite')
    # Preserve the original order for all legacy tasks, then check the independent additions.
    next(row for row in rows if row['id'].endswith(':feed'))['summary'] = (
        'Offer the hungry owner food, tea or alcoholic drinks')
    next(row for row in rows if row['id'].endswith(':grass'))['summary'] = 'Clear grass, flowers and leaf litter'
    next(row for row in rows if row['id'].endswith(':board_games'))['summary'] = (
        'Play Gomoku, chess, Xiangqi or Hanetsuki with the player')
    key = 'task.touhou_little_maid.collect_liquid'
    rows.append(dict(id='touhou_little_maid:collect_liquid', icon='minecraft:water_bucket', name=key,
                     descriptions=[key + '.desc'], summary='Collect fluid sources with empty iron buckets',
                     conditions=['has_bucket']))
    key = 'task.touhou_little_maid.cooking'
    rows.append(dict(id='touhou_little_maid:cooking', icon='touhou_little_maid:scarlet_chef_hat', name=key,
                     descriptions=[key + '.desc'], summary='Cook with nearby kitchenware and available ingredients',
                     conditions=[]))
    with ZipFile(artifact) as jar:
        for locale in ('zh_cn', 'en_us'):
            path = f'assets/touhou_little_maid/lang/{locale}.json'
            baseline = json.loads((src / 'resources' / path).read_bytes())
            actual = json.loads(jar.read(path))
            for key in sorted(translations):
                if key in {'task.touhou_little_maid.' + task + '.desc' for task in ('grass', 'farm', 'feed', 'board_games')}:
                    require(actual[key].strip(), f'{locale}: {key}')
                else:
                    require(baseline[key].strip() and actual[key] == baseline[key], f'{locale}: {key}')
            for row in rows:
                require(actual[row['name']] and all(actual[k] for k in row['descriptions']), row)
    print('Liequan tasks:', len(rows), 'name/description/condition keys per locale:', len(translations))
    return rows


def compare(rows, actual):
    matched = {}
    require(len(actual) == len(rows), 'Unexpected task count')
    for expected, record in zip(rows, actual, strict=True):
        values = record['matches']
        require({k: v for k, v in record.items() if k != 'matches'} == expected, f'{record} != {expected}')
        matched[record['id'].split(':')[1]] = tuple(values)
        require(len(values) == len(expected['conditions']) and all(type(v) is bool for v in values), record)
    return matched


def snapshot(game, rows, label, expected):
    raw = game.command('tlm_test_tasks', r'TLM_CATALOG (.*)')[1]
    result = compare(rows, json.loads(raw))
    for task, values in expected.items():
        require(result[task] == values, f'{label} {task}: {result[task]} != {values}')
    print('CHECK', label, expected)


def run():
    artifact = verify()
    rows = reference(artifact)
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'TaskCatalogProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/catalog-probe.jar')
    loaded = {'crossbow_attack': (True, True)}
    with server(work, cp, 'catalog', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
        game.command('summon touhou_little_maid:maid 8.5 80 8.5 {Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b,'
                     '"fabric:attachments":{"touhou_little_maid:backpack":{type:"touhou_little_maid:small_backpack"}}}',
                     'Summoned new')
        uid = entity_data(game, 'UUID')
        empty = {row['id'].split(':')[1]: tuple(c in ('can_feed', 'has_silk_touch') for c in row['conditions'])
                 for row in rows}
        snapshot(game, rows, 'empty', empty)
        equip(game, 'iron_sword', 'touhou_little_maid:extinguisher')
        snapshot(game, rows, 'melee', {'attack': (True, True), 'feed_animal': (True, True), 'extinguishing': (False,)})
        for task, item in [('extinguishing', 'touhou_little_maid:extinguisher'), ('trident_attack', 'trident'),
                           ('danmaku_attack', 'touhou_little_maid:hakurei_gohei'), ('fishing', 'fishing_rod')]:
            equip(game, item)
            snapshot(game, rows, item, {task: (True,), 'attack': (item in ('trident', 'touhou_little_maid:hakurei_gohei'), False)})
        equip(game, 'shears')
        snapshot(game, rows, 'shears', {'honey': (False, True)})
        pack(game, *['{count:1,id:"minecraft:' + item + '"}' for item in ('glass_bottle', 'torch', 'bucket', 'arrow')])
        snapshot(game, rows, 'stock', {'honey': (True, True), 'torch': (True,), 'milk': (True,)})
        equip(game, 'bow')
        snapshot(game, rows, 'bow', {'ranged_attack': (True, True), 'crossbow_attack': (False, False)})
        equip(game, 'crossbow')
        snapshot(game, rows, 'arrow', loaded)
        pack(game)
        snapshot(game, rows, 'spent', {'crossbow_attack': (True, False), 'honey': (False, False)})
        equip(game, 'crossbow', 'firework_rocket')
        snapshot(game, rows, 'rocket', loaded)
        equip(game, 'crossbow[charged_projectiles=[{id:"minecraft:arrow"}]]')
        snapshot(game, rows, 'charged', loaded)
        game.command('reload', r'Loaded \d+ advancements')
        snapshot(game, rows, 'reload', loaded)
    with server(work, cp, 'catalog-restart', port) as game:
        prepare_entity_chunk(game)
        require(entity_data(game, 'UUID') == uid, 'Maid changed on restart')
        snapshot(game, rows, 'restart', loaded)
    print('PASS: live order, IDs, icons, names, descriptions, summaries, equipment conditions, reload and restart')


if __name__ == '__main__':
    run()
