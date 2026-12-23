"""Board component assertions for the isolated loot test. No game or user data is installed."""

from collections import Counter
import json
from zipfile import ZipFile

from verify_jar import MOD_ID, require

GAMES = {'gomoku': 'gomoku', 'cchess': 'xiangqi', 'wchess': 'chess'}
GOMOKU = f'{MOD_ID}:gomoku_board_state'


def puzzles_in(artifact):
    with ZipFile(artifact) as jar:
        return {item: json.loads(jar.read(f'data/{MOD_ID}/board_states/{game}.json')) for item, game in GAMES.items()}


def check_draws(artifact, sizes, sources):
    puzzles = puzzles_in(artifact)
    require(sizes == {name.upper(): 5 for name in GAMES.values()}, f'Unexpected data stack: {sizes}')
    expected = {(f'{MOD_ID}:{item}_board_state', row['data']): row['display']
                for item, rows in puzzles.items() for row in rows}
    require(len(expected) == 15, 'Expected 15 distinct packaged puzzles')
    for source, rolls in zip(('library', 'cartographer'), sources, strict=True):
        seen = Counter()
        for sample in rolls:
            board = sample['board']
            key = board['id'], board['state']['data']
            require(key in expected and board['state']['display'] == expected[key], f'Wrong component: {board}')
            seen[key] += 1
        require(seen.keys() == expected.keys(), f'Missing puzzles in {source}: {expected.keys() - seen.keys()}')
        print(f'PASS: {source}: {sum(seen.values())} valid items, all {len(seen)} puzzles with exact metadata;',
              dict(Counter(s['board']['id'] for s in rolls)))
    return puzzles


def install_pack(work, puzzles):
    pack = work / 'server/world/datapacks/tlm_boards'
    data = pack / 'data' / MOD_ID
    tables = data / 'loot_table/test'
    tables.mkdir(parents=True)
    (data / 'board_states').mkdir()
    (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Temporary puzzles',
                                                          'min_format': [107, 1], 'max_format': [107, 1]}}))
    rows = []
    for i, (tag, weight) in enumerate([('positive', 1), ('zero', -5), ('zero', 0),
                                       ('large', 2**31 - 1), ('large', 2**31 - 1)]):
        tags = [tag, 'positive'] if tag == 'zero' else [tag]
        rows.append({'data': puzzles['gomoku'][i]['data'], 'display': {'author': '临时棋谱', 'description': f'case{i}'},
                     'weight': weight, 'tags': tags})
    invalid = [{**rows[0], 'data': 'not-a-puzzle'}, {**rows[0], 'data': puzzles['wchess'][0]['data']},
               {**rows[0], 'display': {'author': 'x' * 257}}]
    (data / 'board_states/gomoku.json').write_text(json.dumps(rows + invalid))
    for key, tags in [('positive', ['missing', 'positive']), ('zero', ['zero']), ('large', ['large']),
                      ('empty', []), ('absent', ['absent'])]:
        function = {'function': f'{MOD_ID}:board_state_randomly', 'tags': tags}
        item = {'type': 'minecraft:item', 'name': GOMOKU, 'functions': [function]}
        table = {'type': 'minecraft:chest', 'pools': [{'rolls': 1, 'entries': [item]}]}
        (tables / f'{key}.json').write_text(json.dumps(table))
    return [{'id': GOMOKU, 'state': {'data': row['data'], 'display': row['display']}} for row in rows]


def draw(game, command):
    result = game.command(f'tlm_test_{command}', rf'TLM_{command.upper()} (\{{.*\}})$|Unexpected error|Command failed')
    require(result[1], f'No {command} result; see {game.log}')
    return json.loads(result[1])


def check_kept(game, expected):
    require(draw(game, 'kept') == expected, 'Earlier draw mutated or lost its custom component')


def check_layers(game, work, puzzles, snapshot, initial):
    game.command('setblock 10 80 8 minecraft:chest', 'Changed the block')
    choices = install_pack(work, puzzles)
    game.command('reload', r'Loaded \d+ advancements')
    added = snapshot(game)
    require(added[:2] == initial[:2] and added[2] == {**initial[2], 'GOMOKU': 10},
            f'Custom tags affected library draws or incorrect layer sizes: {added[2]}')
    draws = draw(game, 'layers')
    allowed = {'positive': choices[:1], 'zero': choices[1:3], 'large': choices[3:],
               'empty': [{'id': GOMOKU}], 'absent': [{'id': GOMOKU}]}
    require(draws.keys() == allowed.keys(), 'Incomplete layer samples')
    for key, options in allowed.items():
        counts = [draws[key].count(value) for value in options]
        require(sum(counts) == len(draws[key]) == 64 and min(counts) > 0, f'Unexpected {key} results: {counts}')
        print('PASS: board draw', key, counts)
    check_kept(game, choices[0])
    game.command('reload', r'Loaded \d+ advancements')
    require(snapshot(game) == added and draw(game, 'layers') == draws, 'Reload changed or duplicated a layer')
    game.command('datapack disable "file/tlm_boards"', r'Loaded \d+ advancements')
    require(snapshot(game) == initial, 'Stale entries after removing the extra layer')
    check_kept(game, choices[0])
    print('PASS: 5+5 valid gomoku entries, 3 invalid skipped, stable repeated reload and removal, item unchanged')
    return choices[0]
