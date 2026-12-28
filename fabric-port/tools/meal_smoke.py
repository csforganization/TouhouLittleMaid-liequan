"""Dedicated server: Forge nutrition thresholds, task selection, use remainders and restart."""

from collections import Counter
import math
import shutil

from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify
from utility_smoke import step


def exercise(game, mode):
    result = game.command('tlm_meals_' + mode, r'TLM_MEALS (done|failed)=\w+|Unexpected error|Command failed')
    require(result[1] == 'done', f'{mode} failed: {game.log}')


def honey_boundary(game):
    # A new section may become entity-ticking partway through a sprint. Check the actual
    # entity clock, independently of the remaining use counter, one tick before and at finish.
    elapsed = 0
    for _ in range(6):
        step(game, 39 - elapsed)
        advance = game.command('tlm_meals_progress', r'TLM_PROBE honey elapsed=(\d+) remaining=\d+|TLM_MEALS failed')
        require(advance[1] is not None, f'Invalid honey countdown: {game.log}')
        game.expect('TLM_MEALS done=progress')
        elapsed = int(advance[1])
        if elapsed == 39:
            break
    require(elapsed == 39, f'Honey drinker only advanced {elapsed} ticks')
    step(game, 1)
    exercise(game, 'progress')
    require('TLM_PROBE honey elapsed=40 remaining=0 ' in game.log.read_text(), 'Missed exact honey boundary')
    print('PASS honey in progress after 39 entity ticks, original offhand restored on tick 40')


def inspect(work):
    lines = [line for name in ('meals', 'reload') for line in (work / (name + '.log')).read_text().splitlines()]

    def rows(key):
        return [dict(field.split('=', 1) for field in line.split(key + ' ')[1].split())
                for line in lines if key + ' ' in line]

    failures = Counter()
    meals = rows('TLM_MEAL')
    values = {'minecraft:cooked_beef': (8, .8), 'minecraft:bread': (5, .6)}
    rolls = {'HomeMeal': (0, 5, 6, 10, 11, 14), 'WorkMeal': (0, 10, 11, 20, 21, 99)}
    matrix = {(kind, item, roll) for kind in rolls for item in values for roll in rolls[kind]}
    require(len(meals) == len(matrix) and {(r['kind'], r['item'], int(r['roll'])) for r in meals} == matrix, 'Incomplete draws')
    for row in meals:
        n, modifier = values[row['item']]
        require(int(row['nutrition']) == n and math.isclose(float(row['saturation']), n * modifier * 2), 'Food changed')
        total = n + n * modifier * 2
        roll = int(row['roll'])
        home = row['kind'] == 'HomeMeal'
        base = math.floor(total + .5) // 15
        expected = base + int(roll < total - base * 15) if home else int(roll >= total)
        require(int(row['cooldown']) == (1200 if home else 2400), 'Cooldown changed')
        if int(row['points']) != expected:
            failures[row['kind']] += 1
    inert = rows('TLM_INERT')
    require(len(inert) == 3, 'Missing component negatives')
    for row in inert:
        if row['allowed'] != 'false':
            failures['no_consumable'] += 1
        if row['instant'] != 'false':
            failures['zero_ticks'] += 1
    uses, outcomes = rows('TLM_USING'), rows('TLM_ATE')
    require(len(uses) == 9 and len(outcomes) == 18, 'Missing use or inventory rows')
    items = ('honey_bottle', 'cooked_beef', 'potion', 'cooked_beef', 'mushroom_stew', 'amethyst_shard', 'air', 'air', 'air')
    stocks = ('{minecraft:glass_bottle=1,minecraft:honey_bottle=1}', '{}', '{minecraft:glass_bottle=1}', '{}',
              '{minecraft:bowl=1}', '{minecraft:bread=1}', '{minecraft:bread=1}', '{minecraft:potion=1}', '{minecraft:bread=1}')
    for i, hp in enumerate((8, 8, 8, 12.16, 10.64, 9, 8, 8, 8), 1):
        use, = [r for r in uses if int(r['id']) == i]
        before, after = [r for r in outcomes if int(r['id']) == i]
        require(before.pop('stage') == 'finish' and after.pop('stage') == 'reload', 'Missing restart')
        # MaidMiscManager may heal one whole point per tick. The task's own heal is synchronous.
        for row in before, after:
            gain = float(row.pop('health')) - float(use['health'])
            require(gain >= 0 and math.isclose(gain, round(gain), abs_tol=.0001), 'Unexpected health delta')
        if not (use['item'] == 'minecraft:' + items[i-1] and (int(use['duration']) > 0) == (i < 7)
                and math.isclose(float(use['health']), hp, abs_tol=.0001) and before == after
                and before['restored'] == 'true' and before['hidden'] == '0' and before['busy'] == 'false'
                and before['points'] == use['points'] and before['stock'] == stocks[i-1]
                and int(use['points']) in ((0, 1) if i == 1 else (1, 2) if i == 2 else (0,))):
            failures['task-' + str(i)] += 1
    print('Meals: 24 fixed draws, 6 component checks, 9 task outcomes + restart. Differences:', dict(failures))
    require(not failures, 'Meal outcomes differ from expected values')
    print('PASS: work and picnic favor, healing, low air, registered meal, hand and container balance, restart')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'MealProbe', server_side=True, entrypoint='little_maid_extension')
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/meal-probe.jar')
    with server(work, cp, 'meals', port) as game:
        game.command('forceload add 0 0 15 15', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('difficulty normal', 'difficulty has been set to Normal')
        game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
        game.command('fill 4 80 6 8 82 8 stone', 'Successfully filled')
        game.command('fill 5 80 7 7 81 7 water', 'Successfully filled')
        game.command('tick freeze', 'The game is frozen')
        exercise(game, 'start')
        honey_boundary(game)
        exercise(game, 'finish')
    with server(work, cp, 'reload', port) as game:
        prepare_entity_chunk(game)
        exercise(game, 'reload')
    inspect(work)


if __name__ == '__main__':
    run()
