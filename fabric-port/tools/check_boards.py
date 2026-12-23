"""Check packaged puzzles, item models, translations and the exact Forge loot entry list."""

import json
import os
import subprocess
from zipfile import ZipFile

from smoke import ROOT, client_runtime, require, verify
from verify_jar import FORGE_ROOT, LOCALES, MOD_ID


def run():
    artifact = verify()
    src = FORGE_ROOT / 'src'
    assets = f'assets/{MOD_ID}'
    old = src / 'main/resources' / assets
    with ZipFile(artifact) as jar:
        for item, game in [('gomoku', 'gomoku'), ('cchess', 'xiangqi'), ('wchess', 'chess')]:
            name = item + '_board_state'
            model = f'models/item/{name}.json'
            require(jar.read(f'{assets}/{model}') == (src / 'generated/resources' / assets / model).read_bytes(), name)
            for png in (f'textures/item/{name}.png', f'textures/gui/{game}.png'):
                require(jar.read(f'{assets}/{png}') == (old / png).read_bytes(), png)
            require(json.loads(jar.read(f'{assets}/items/{name}.json')) == {
                'model': {'type': 'minecraft:model', 'model': f'{MOD_ID}:item/{name}'}}, name)
        translated = 0
        for locale in LOCALES:
            path = f'lang/{locale}.json'
            expected = json.loads((old / path).read_bytes())
            actual = json.loads(jar.read(f'{assets}/{path}'))
            for key, value in expected.items():
                if 'board_state' in key and value:
                    require(value == actual.get(key), f'{locale}: {key}')
                    translated += 1
            board_keys = {key for key in actual if 'board_state' in key}
            require(len(board_keys) == 15 and all(actual[k].strip() for k in board_keys),
                    f'{locale}: incomplete board names or hints')
            require(actual.get(f'tooltips.{MOD_ID}.board_state.invalid'), f'{locale}: missing invalid item hint')
        require(translated == 42, f'Review upstream translations: {translated}')
        path = 'chest/random_board_state'
        expected = json.loads((src / f'generated/resources/data/{MOD_ID}/loot_tables/{path}.json').read_bytes())
        require(expected.pop('random_sequence') == f'{MOD_ID}:{path}' and expected['pools'][0].pop('bonus_rolls') == 0,
                'Review Forge random sequence and bonus rolls')
        require(json.loads(jar.read(f'data/{MOD_ID}/loot_table/{path}.json')) == expected, 'Loot table differs')
        print(f'PASS: 3 models, 6 textures, {translated} translated entries, random_board_state table')
    _, libs = client_runtime()
    subprocess.run(['java', '-ea', '-classpath', os.pathsep.join(map(str, [artifact, *libs])),
                    str(ROOT / 'tools/CheckBoardPositions.java')], cwd=FORGE_ROOT, check=True)


if __name__ == '__main__':
    run()
