"""Exercise actual maid use completion, configured returns and full-inventory drops."""
import re
import shutil
import tomllib

from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify

CONFIG = '''[maid]
MaidEatenReturnContainerList = [
 ["minecraft:bread", "minecraft:bowl"], ["minecraft:bread", "minecraft:diamond"],
 ["minecraft:apple", "bad id"], ["minecraft:milk_bucket", "minecraft:diamond"],
 ["minecraft:cooked_beef", "minecraft:flower_pot"], ["minecraft:honey_bottle", "minecraft:diamond"],
 ["minecraft:mushroom_stew", "minecraft:diamond"], ["minecraft:potion", "minecraft:diamond"]
]
'''


def inspect(work):
    config = work / 'server/config/touhoulittlemaid-liequan-common.toml'
    key = 'MaidEatenReturnContainerList'
    require(tomllib.loads(config.read_text())['maid'][key] == tomllib.loads(CONFIG)['maid'][key], 'Config changed')
    expected = ['bowl=1', 'bowl=1,bread=1', 'glass_bottle=1,honey_bottle=1', 'bowl=1', 'glass_bottle=1',
                'glass_bottle=1,potion=1', '', '', 'stone', 'bucket=1']
    differences = {}
    for stage in ('finish', 'restart'):
        text = (work / (stage + '.log')).read_text()
        rows = re.findall('TLM_STOCK ' + stage + r' (\d+) minecraft:(\w+) (\d+) (\d+) \{(.*)\}', text)
        require([int(row[0]) for row in rows] == list(range(1, 11)), 'Incomplete inventory snapshot')
        for i, hand, count, hidden, stock in rows:
            if i != '8':
                require((hand, count, hidden) == ('emerald', '3', '0'), 'Swap failed ' + i)
            elif stage == 'finish':
                require((hand, count, hidden) == ('bread', '2', '3'), 'Interrupted use changed')
            actual = stock.replace('minecraft:', '')
            if i == '9':
                require(re.fullmatch('stone=[1-9][0-9]*', actual), 'Full inventory changed')
            elif actual != expected[int(i)-1]:
                differences[stage, i] = actual
        drops = re.findall('TLM_DROP ' + stage + ' (.*)', text)
        if drops != ['minecraft:flower_pot 1']:
            differences[stage, 'drops'] = drops
        for row in rows:
            print(stage, *row)
        print(stage, 'drops', drops)
    return differences


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    (directory / 'config').mkdir()
    with (directory / 'config/touhoulittlemaid-liequan-common.toml').open('x') as out:
        out.write(CONFIG)
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'RemainderProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/remainder-probe.jar')
    for stage in ('finish', 'restart'):
        with server(work, cp, stage, port) as game:
            if stage == 'finish':
                game.command('forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game)
            if stage == 'finish':
                game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
                game.command('tlm_container_start', 'TLM_CONTAINERS start')
                game.command('tick sprint 64', 'Sprint completed')
            result = game.command('tlm_container_' + stage, 'TLM_CONTAINERS (' + stage + '|failed .*)')
            require(result[1] == stage, result[0])
    diff = inspect(work)
    require(not diff, f'Container differences: {diff}')
    print('PASS: configured, crafting and native containers, interruption, full inventory and restart')


if __name__ == '__main__':
    run()
