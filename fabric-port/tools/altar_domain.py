"""Test the server recipe manager, serialization and real altar transaction, without a network client."""
import json
import re
import shutil
from zipfile import ZipFile

from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify

CASES = {
    'empty': ([], 0), 'price': (['clock'], -1.5), 'free': (['compass'], 0),
    'one': (['sugar'], 0.5), 'six': (['sponge'] * 6, 0.25), 'overflow': (['feather'], 1e99),
    'seven': (['string'] * 7, 0.25), 'costly': (['paper'], 6),
    'all': (['sea_pickle'], 'max'), 'mistyped': (['snowball'], 'maximum'), 'reserved': (['stick'], -1),
}


def write(folder, template, name, materials, cost):
    recipe = dict(template, ingredients=['minecraft:' + k for k in materials], power=cost)
    (folder / (name + '.json')).write_text(json.dumps(recipe))
    print('FIXTURE', name, materials, cost)


def trial(game, i):
    y = 80 + i * 10
    game.command(f'place template touhou_little_maid:altar_south 4 {y} 4', 'Loaded template')
    game.send(f'execute positioned 8 {y} 8 run tlm_domain')
    custom = {}
    while True:
        match = game.expect(r'TLM_CUSTOM (\w+) (\d+) (\S+)|TLM_BASE (\d+)|Unexpected error|An unexpected error')
        if match[1] is None:
            require(match[4] == '54', 'Missing builtin recipe or probe failed')
            break
        custom[match[1]] = (int(match[2]), float(match[3]))
    line = game.expect(r'TLM_DOMAIN (\d+) power=(\S+) stored=(\d+) returned=(\d+) result=\[(.*)\]|Unexpected error|An unexpected error')
    require(line[1] == str(i), 'Wrong altar index or probe failed')
    return custom, (float(line[2]), int(line[3]), int(line[4]), line[5])


def validate(rows):
    result = 'touhou_little_maid:furnace_backpack*1'
    valid = {k: (len(v), 5 if p == 'max' else p) for k, (v, p) in CASES.items()
             if 1 <= len(v) <= 6 and (p == 'max' or isinstance(p, (float, int)) and 0 <= p <= 3.4028235e38)}
    expected = [(4.5, 0, 1, ''), (4.5, 1, 0, ''), (4.5, 0, 0, result), (4, 0, 0, result),
                (4.25, 0, 0, result), (4.5, 1, 0, ''), (4.5, 6, 0, ''), (4, 0, 0, result),
                (4.5, 1, 0, ''), (4.3, 0, 0, result),
                (0, 0, 0, result), (3, 0, 0, result), (2.5, 1, 0, ''), (0, 0, 0, result),
                (5, 1, 0, ''), (8, 1, 0, ''), (0, 0, 0, result)]
    errors = []
    for i, ((entries, actual), want) in enumerate(zip(rows, expected, strict=True)):
        keys = valid if i < 7 else {} if i in (8, 9, 15) else valid | {'price': (1, 0.5)}
        if entries != keys or actual != want:
            errors.append((i, sorted(entries.items() ^ keys.items()), actual, want))
    require(not errors, f'Altar domain mismatch: {errors}')
    print('PASS: rejected empty, seven, negative and overflowing recipes; free, paid, six, reload, removal and built-in OK')


def run():
    artifact = verify()
    with ZipFile(artifact) as z:
        template = json.loads(z.read('data/touhou_little_maid/recipe/altar_recipe/furnace_backpack.json'))
    root, port, cp = prepare_server(artifact, 'altar-')
    directory = root / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'AltarDomainProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/domain-probe.jar')
    with server(root, cp, 'domain', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        pack = directory / 'world/datapacks/domain'
        folder = pack / 'data/domain/recipe'
        folder.mkdir(parents=True)
        (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Altar domain',
                                                               'min_format': [107, 1], 'max_format': [107, 1]}}))
        for name, (items, cost) in CASES.items():
            write(folder, template, name, items, cost)
        game.command('reload', r'Loaded \d+ advancements')
        rows = [trial(game, i) for i in range(7)]
        write(folder, template, 'price', ['clock'], 0.5)
        game.command('reload', r'Loaded \d+ advancements')
        rows.append(trial(game, 7))
        # Same id, ingredients and displayed default price. Only the payment rule changes.
        dynamic = [trial(game, 10)]
        write(folder, template, 'all', ['sea_pickle'], 5)
        game.command('reload', r'Loaded \d+ advancements')
        dynamic.extend(trial(game, i) for i in (11, 12))
        write(folder, template, 'all', ['sea_pickle'], 'max')
        game.command('reload', r'Loaded \d+ advancements')
        dynamic.extend(trial(game, i) for i in (13, 14))
        full_again = trial(game, 16)
        game.command('datapack disable "file/domain"', r'Loaded \d+ advancements')
        rows.extend(trial(game, i) for i in (8, 9))
        rows.extend(dynamic)
        rows.extend((trial(game, 15), full_again))
    validate(rows)
    print('PASS: same altar recipe max -> 5 -> max -> removed, actual 2.5 and 8 P limits')


if __name__ == '__main__':
    run()
