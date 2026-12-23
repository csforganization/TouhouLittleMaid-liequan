"""Named fairy eggs: compare actual child attributes to a normally initialized parent."""
import re
import shutil

from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify


def inspect(work, *, baseline=False):
    first = (work / 'spawn.log').read_text()
    uses = re.findall(r'TLM_EGG (\d+) (\w+) (\w+) (\d+)', first)
    expected = [(str(i), 'OFF_HAND' if i % 2 else 'MAIN_HAND', str(i != 0).lower(),
                 '1' if 1 <= i <= 8 else '2') for i in range(17)]
    require(uses == expected, f'Wrong egg use: {uses}')
    rows = sorted(re.findall(r'TLM_CHILD (.+)', first))
    require(len(rows) == 17 and rows == sorted(re.findall(r'TLM_CHILD (.+)', (work / 'reload.log').read_text())),
            'Changed on reload')
    names, variants, bonuses = set(), set(), []
    for row in rows:
        uid, name, variant, baby, height, speed, bonus = row.split()
        names.add(name)
        if name == 'Parent':
            require((baby, height, bonus) == ('false', '1.5', '1'), row)
        else:
            require(baby == 'true' and height == '1.125' and abs(float(speed) - .48) < 1e-5, row)
            variants.add(int(variant))
            bonuses.append(int(bonus))
    require(names == {'Parent'} | {f'Egg{i}' for i in range(1, 17)}, f'Wrong names: {names}')
    print('Fairy eggs:', sorted(variants), 'initialized:', sum(bonuses), '/ 16; parent initialized; reload identical')
    if baseline:
        require(variants == {0} and bonuses == [0] * 16, 'Did not reproduce missing initialization')
    else:
        require(len(variants) > 1 and variants <= set(range(18)) and bonuses == [1] * 16, 'Missing initialization')


def normal_difficulty(directory):
    # Mob loading is gated before the console can change the difficulty after restart.
    props = directory / 'server.properties'
    settings = props.read_text()
    require(settings.count('difficulty=peaceful') == 1, 'Unexpected test difficulty')
    props.write_text(settings.replace('difficulty=peaceful', 'difficulty=normal'))


def run(*, baseline=False):
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    normal_difficulty(directory)
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'FairyEggProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/fairy-probe.jar')
    for stage in ('spawn', 'reload'):
        with server(work, cp, stage, port) as game:
            if stage == 'spawn':
                game.command('forceload add 0 0', 'to be force loaded')
            prepare_entity_chunk(game)
            if stage == 'spawn':
                game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
            game.command('tlm_fairy_' + stage, 'TLM_FAIRY ' + stage)
    inspect(work, baseline=baseline)
    print('CONTROL: missing initialization' if baseline else 'PASS: offspring, hands, names, consumption and reload')


if __name__ == '__main__':
    run()
