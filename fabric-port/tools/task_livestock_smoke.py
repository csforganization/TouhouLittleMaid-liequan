"""Exercise the legal automatic/ordered culling path with a real sword and food, then drop below threshold."""
import shutil

from smoke import build_probe, prepare_server, require, server, verify
from task_target_smoke import call, maid, mob, setup, step, uid


def exercise(game):
    setup(game)
    game.command('tick freeze', 'The game is frozen')
    game.command('fill 3 79 3 13 84 13 glass hollow', 'Successfully filled')
    maid(game, 9305, 7.5, 7.5)
    # The only eligible adult is 9501. Other animals count towards the herd but must be skipped.
    mob(game, 'cow', 9501, 9, 7.5)
    game.command(f'attribute {uid(9501)} minecraft:max_health base set 500', 'The base value for attribute')
    game.command(f'data merge entity {uid(9501)} {{Health:500f}}', 'Modified entity data')
    for key, kind, x, z, nbt in [(9502, 'cow', 6, 5, ',CustomName:"MaidNoAttack-test"'),
                                (9503, 'cow', 5, 9, ',Age:-24000'), (9504, 'sheep', 10, 10, ''),
                                (9505, 'pig', 6, 11, ''), (9506, 'chicken', 10, 5, '')]:
        mob(game, kind, key, x, z, 'Tags:["other"]' + nbt)
    for index, food in enumerate(['wheat', 'carrot']):
        game.command(f'data modify entity {uid(9305)} MaidInventory.stacks[{index}] set value '
                     + f'{{count:12,id:"minecraft:{food}"}}', 'Modified entity data')
    step(game, 40)
    def query(task='inspect', key=9501):
        return call(game, 9305, task, key)
    denied = [query('feed_animal', n) for n in range(9502, 9507)]
    step(game, 60)
    auto = query()['after']
    protected = [query('inspect', n)['after'] for n in range(9502, 9507)]

    def change(name, count, love='false'):
        result = game.command('tlm_test_pasture ' + name, r'TLM_METRIC pasture .*|An unexpected error occurred')
        require(result[0].startswith(f'TLM_METRIC pasture {name} wheat=') and result[0].endswith(f' love={love}'), result[0])
        if count is not None:
            require(f'wheat={count} ' in result[0], result[0])

    change('box', 0)
    step(game, 1)
    released = query()['after']
    require(released['lock'] == '-' and released['hp'] == auto['hp'] and released['wear'] == auto['wear'], released)
    step(game, 5)
    change('star', 12)
    step(game, 4)
    reacquired = query()['after']
    require(reacquired['lock'] == uid(9501), reacquired)
    ordered = query('feed_animal')
    step(game, 40)
    extra = query()['after']
    change('more', 12)
    step(game, 1)
    protected_again = query()['after']
    require(protected_again['lock'] == '-' and protected_again['hp'] == extra['hp'], protected_again)
    step(game, 160)
    # Animals protected from attacks may still eat wheat. The probe counts each one in love.
    change('reset', None, 'true')
    game.command('kill @e[tag=other]', 'Killed')
    step(game, 40)
    below = query('feed_animal')
    step(game, 40)
    end = query()['after']
    return denied, auto, protected, ordered, extra, below, end


def validate(denied, auto, protected, ordered, extra, below, end):
    for row, later in zip(denied, protected, strict=True):
        state = row['after']
        require('excluded by attack rules' in row['reply'] and state['hurt'] == state['lock'] == '-'
                and state['hp'] == later['hp'], row)
    require(auto['wear'] > 0 and auto['hp'] < 500 and auto['lock'] == uid(9501) and auto['hurt'] == '-', auto)
    require('successfully set to' in ordered['reply'] and extra['lock'] == extra['hurt'] == uid(9501)
            and auto['wear'] < extra['wear'] and auto['hp'] > extra['hp'], ordered)
    stopped = below['after']
    require('excluded by attack rules' in below['reply'] and below['before'] == stopped and
            stopped['lock'] == end['lock'] == '-' and stopped['wear'] == end['wear'] and stopped['hp'] == end['hp'], below)


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    (directory / 'config').mkdir()
    with (directory / 'config/touhoulittlemaid-liequan-common.toml').open('x') as out:
        out.write('[maid]\nFeedAnimalMaxNumber = 6\nMaidAttackIgnore = ["minecraft:sheep"]\n')
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'TaskTargetProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/target-probe.jar')
    with server(work, cp, 'herd', port) as game:
        evidence = exercise(game)
    validate(*evidence)
    print('PASS automatic and explicit livestock, five exclusions, release in one tick, star supply in four, live herd limit and feeding')


if __name__ == '__main__':
    run()
