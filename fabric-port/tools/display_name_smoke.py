"""Check live registry keys in each bundled locale and simplified Chinese in client chat."""
import argparse
from collections import Counter
import json
import re
import shutil
from zipfile import ZipFile

from compare_recipes import BED_COLORS
from verify_jar import LOCALES
from smoke import (TestClients, build_probe, client_session, prepare_entity_chunk, prepare_server,
                   require, server, verify)


def snapshot(game):
    keys = json.loads(game.command('tlm_test_names', r'TLM_KEYS (\{.*\})')[1])
    counts = Counter(name.split('/')[0] for name in keys)
    require(counts == {'attribute': 8, 'block': 22, 'item': 79, 'entity': 12}, str(counts))
    return keys


def labels(artifact, keys, inspect):
    with ZipFile(artifact) as jar:
        def lang(name):
            return json.loads(jar.read(f'assets/touhou_little_maid/lang/{name}.json'))
        translations = {name: lang(name) for name in LOCALES}
    for name, values in translations.items():
        missing = {n: k for n, k in keys.items() if not values.get(k, '').strip()}
        print(name, 'unmapped:', missing)
        require(inspect or not missing, f'{name} missing labels: {missing}')
    if not inspect:
        for values in translations.values():
            beds = set()
            for color in BED_COLORS:
                suffix = color + '_maid_bed'
                label = values[keys['block/' + suffix]]
                require(label == values[keys['item/' + suffix]] and label.strip(), suffix)
                beds.add(label)
            require(len(beds) == len(BED_COLORS), 'Indistinguishable bed colors')
            require(values[keys['item/garage_kit']] == values[keys['block/garage_kit']], 'Default kit name')
            for n, k in keys.items():
                if n.startswith('attribute/') or n == 'entity/fishing_hook':
                    require(values[k].strip() and values[k] != k, n)
    return translations


def run(*, client=True, inspect=False):
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'registries-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'DisplayNameProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/display-name-probe.jar')
    with TestClients() as pool, server(work, cp, 'names', port, clients=pool) as game:
        keys = snapshot(game)
        translations = labels(artifact, keys, inspect)
        game.command('reload', r'Loaded \d+ advancements')
        require(snapshot(game) == keys, 'Name components changed on reload')
        if client:
            game.command('forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game)
            game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
            with client_session(work, artifact, port, game, 'ADMIN') as player:
                previous = player.log.stat().st_size
                require(snapshot(game) == keys, 'Name components changed on join')
                player.expect('TLM_NAMES_END 121', 30)
                with player.log.open('rb') as log:
                    log.seek(previous)
                    seen = re.findall(r'\[CHAT\] TLM_NAME ([^=]+)=(.*)$', log.read().decode(), re.M)
                require(len(seen) == len(keys) and dict(seen).keys() == keys.keys(), f'Client names: {len(seen)}')
                zh, en = translations['zh_cn'], translations['en_us']
                expected = {n: zh.get(k, en.get(k, k.removeprefix('literal:'))) for n, k in keys.items()}
                delta = [(n, value, expected[n]) for n, value in seen if value != expected[n]]
                print('Client vs primary language tables:', delta)
                print('Client unresolved:', [(n, value) for n, value in seen if value == keys[n]])
                if not inspect:
                    require(not delta and all(value.strip() and value != keys[n] for n, value in seen), 'Raw names')
                    for locale, table in translations.items():
                        player.send(f'NAMES {locale} ' + json.dumps(list(keys.values())))
                        actual = json.loads(player.expect(rf'TLM_LOCALE {locale} (\[.*\])$')[1])
                        require(actual == [table[k] for k in keys.values()], f'{locale}: client name mismatch')
                        print(f'PASS: {locale} {len(actual)} client names without language fallback')
    print('OBSERVED' if inspect else 'PASS:', len(keys), 'actual names before and after /reload, client:', client)


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('--inspect', action='store_true')
    parser.add_argument('--client', action='store_true')
    run(**vars(parser.parse_args()))
