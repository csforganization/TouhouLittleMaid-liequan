"""Compare Forge additions with live pools and seeded chest contents on an isolated 26.2 server."""

import argparse
import json
import shutil
from collections import Counter
from zipfile import ZipFile

from board_loot import check_draws, check_kept, check_layers
from smoke import GAME, ROOT, build_probe, prepare_server, require, server, verify
from verify_jar import FORGE_ROOT, MOD_ID

CHESTS = 'minecraft:chests/'
MANSION = CHESTS + 'woodland_mansion'
OUTPOST = CHESTS + 'pillager_outpost'
LIBRARY = CHESTS + 'stronghold_library'
CARTOGRAPHER = CHESTS + 'village/village_cartographer'


def baseline():
    data = FORGE_ROOT / 'src/generated/resources/data'
    index = json.loads((data / 'forge/loot_modifiers/global_loot_modifiers.json').read_bytes())
    require(not index['replace'] and len(set(index['entries'])) == len(index['entries']) == 20, 'Review Forge modifiers')
    with ZipFile(GAME / 'minecraft-client.jar') as jar:
        prefix = 'data/minecraft/loot_table/'
        tables = {'minecraft:' + p[len(prefix):-5]: json.loads(jar.read(p)).get('type') for p in jar.namelist()
                  if p.startswith(prefix) and p.endswith('.json')}
    result = {key: [] for key, kind in tables.items() if kind in ('minecraft:chest', 'minecraft:fishing')}
    for name in index['entries']:
        ns, path = name.split(':')
        rule = json.loads((data / ns / 'loot_modifiers' / (path + '.json')).read_bytes())
        require(rule['type'] == MOD_ID + ':addition' and rule['conditions'] == [], f'Review {name}')
        target = rule.get('loot_table_id')
        if target:
            require(tables[target] == rule['loot_table_type'], f'Changed context for {target}')
            result[target].append(rule['loot_table_add'])
        else:
            require(name == MOD_ID + ':chest_power_point' and rule['loot_table_type'] == 'minecraft:chest', name)
            for key in result:
                # Do not infer 1.20.1 treatment of 26.2 trial spawners, pots or dispensers.
                if key.startswith(CHESTS) and tables[key] == rule['loot_table_type']:
                    result[key].append(rule['loot_table_add'])
    return result


def snapshot(game):
    game.send('tlm_test_loot')
    values = []
    for label in ('TLM_POOLS', 'TLM_ROLLS', 'TLM_SIZES'):
        match = game.expect(label + r' (\{.*\})$|Unexpected error|Command failed')
        require(match[1], f'Missing {label}; see {game.log}')
        values.append(json.loads(match[1]))
    return values


def compare(expected, pools, rolls, strict):
    require(pools.keys() == expected.keys(), f'Loaded tables differ: {pools.keys() ^ expected.keys()}')
    require(set(rolls) == {MANSION, OUTPOST, LIBRARY, CARTOGRAPHER}, 'Incomplete chest results')
    issues = []
    for key, additions in sorted(expected.items()):
        wanted = [{'rolls': 1, 'entries': [{'type': 'minecraft:loot_table', 'value': name}]} for name in additions]
        actual = pools[key].copy()
        for pool in wanted:
            if pool in actual:
                actual.remove(pool)
            else:
                issues.append(f'{key}: missing independent pool for {pool["entries"][0]["value"]}')
        if actual:
            issues.append(f'{key}: extra or combined pools {actual}')
    for key, samples in rolls.items():
        require(len(samples) == 128, f'Wrong sample count: {key}')

        def present(field):
            return sum(s[field] > 0 for s in samples)

        together = sum(s['cameras'] and s['orbs'] > 0 for s in samples)
        print(key, 'chests:', len(samples), 'cameras:', present('cameras'), 'cakes:', dict(Counter(s['cakes'] for s in samples)),
              'orbs:', present('orbs'), 'with camera:', together, 'shrines:', present('shrines'),
              'power:', present('power'), 'boards:', present('boards'))
        for i, s in enumerate(samples, 1):
            if key in (MANSION, OUTPOST):
                gift = s['cameras'] == 1 and 45 <= s['damage'] <= 47 and 1 <= s['cakes'] <= 2
            else:
                gift = s['cameras'] == s['cakes'] == 0
            if not (gift and 0 <= s['power'] <= 2 and 0 <= s['orbs'] <= int(key == MANSION)
                    and 0 <= s['shrines'] <= int(key == LIBRARY)):
                issues.append(f'{key}: first unexpected contents at seed {104729*i}: {s}')
                break
        if not 0 < present('power') < len(samples):
            issues.append(f'{key}: missing power-point variation')
        if key == MANSION and not 0 < together < len(samples):
            issues.append(f'{key}: no independent gift and orb outcomes')
        if key == LIBRARY and not 0 < present('shrines') < len(samples):
            issues.append(f'{key}: missing shrine variation')
        if key in (LIBRARY, CARTOGRAPHER) and any(s['boards'] != 1 for s in samples):
            issues.append(f'{key}: expected one board item per chest')
        if key not in (LIBRARY, CARTOGRAPHER) and present('boards'):
            issues.append(f'{key}: unexpected board items')
    for issue in issues:
        print('DIFF:', issue)
    print(f'{len(pools)} vanilla chest/fishing tables inspected; {len(issues)} differences')
    if strict:
        require(not issues, 'Review loot differences')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true', help='fail on remaining differences, including board states')
    args = parser.parse_args()
    expected = baseline()
    require(sum(map(len, expected.values())) == 75, 'Review Forge addition counts')
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'loot-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'LootProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/loot-probe.jar')
    with server(work, cp, 'loot', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        game.command('tick sprint 100', 'Sprint completed')
        game.command('setblock 8 80 8 minecraft:chest', 'Changed the block')
        initial = snapshot(game)
        game.command('reload', r'Loaded \d+ advancements')
        restored = snapshot(game)
        require(initial == restored, f'Pools or sampled contents changed after /reload; see {game.log}')
        print('PASS: identical pool additions and tracked per-seed contents after /reload')
        pools, rolls, sizes = initial
        compare(expected, pools, rolls, args.check)
        if not args.check:
            return
        puzzles = check_draws(artifact, sizes, [rolls[LIBRARY], rolls[CARTOGRAPHER]])
        kept = check_layers(game, work, puzzles, snapshot, initial)
    with server(work, cp, 'loot-restart', port) as game:
        game.command('tick sprint 100', 'Sprint completed')
        check_kept(game, kept)
        require(snapshot(game) == initial, 'Default pools, puzzles or seeded contents changed on restart')
        print('PASS: retained item data and default pools after disabling the extra pack and restarting')


if __name__ == '__main__':
    run()
