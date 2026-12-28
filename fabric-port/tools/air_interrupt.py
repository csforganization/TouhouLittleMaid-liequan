"""Check real low-air AI, including cancelled use with and without a potion left."""
import re
import shutil
from collections import namedtuple

from menu_smoke import OWNER
from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import tick

Row = namedtuple('Row', 'stage id age air wet using drinking remaining effect seeking target z main off hidden health')


def sample(game, step):
    require(game.command('tlm_air_' + step, r'TLM_AIR_DONE (\w+)|[Uu]nexpected error|Command failed')[1] == step, step)


def inspect(work):
    raw = '\n'.join((work / f'{stage}.log').read_text() for stage in ('air', 'reload'))
    rows = [Row(*s.split()) for s in re.findall(r'TLM_AIR (.*)', raw)]
    require(len(rows) == 42, 'Incomplete air samples')
    navigation = re.findall(r'TLM_AIR_NAV (.*)', raw)
    expected = [f'retry {i} inWater=true groundNav=false swimming=true' for i in (4, 5, 6)]
    expected.extend(f'safe {i} inWater=false groundNav=true swimming=false' for i in (4, 5, 6))
    require(navigation == expected, 'Unexpected route during rescue or after landing: ' + str(navigation))
    idle = re.findall(r'TLM_IDLE_NAV (.*)', raw)
    require(len(idle) == 2 and re.fullmatch(r'low inWater=true ground=(true|false) groundNav=false idle=true', idle[0])
            and idle[1] == 'start inWater=false ground=true groundNav=true idle=true', 'Drained pool: ' + str(idle))
    print('PASS: idle navigation after draining pool', *idle)
    resumed = re.findall(r'TLM_AIR_RESUME (.*)', raw)
    require(resumed == [f'{i} seeking=false safe=true groundNav=true' for i in (4, 5, 6)], 'Stuck after rescue: ' + str(resumed))
    print('PASS: stopped seeking air and resumed ground navigation before restart')
    failures = []
    for i in range(1, 7):
        history = [r for r in rows if r.id == str(i)]
        require([r.stage for r in history] == 'low start interrupt retry finish safe reload'.split(), str(history))
        low, start, cut, retry, finish, safe, reload = history
        print('AIR', i, 'age/air/use/flag/seek/target/z/effect/hidden',
              *['/'.join((r.age, r.air, r.using, r.drinking, r.seeking, r.target, r.z, r.effect, r.hidden)) for r in history])
        require(low.wet == 'true' and low.air == '98' and low.using == 'false', str(low))
        if i != 5:
            require(start.using == start.drinking == 'true' and 0 < int(start.remaining) < 32, str(start))
        if i in (1, 2) and (cut.using != 'false' or cut.drinking != 'false' or retry.using != 'true'
                            or retry.drinking != 'true' or int(retry.remaining) <= 0):
            failures.append(('cancel', i))
        if i in (1, 2, 3):
            if any(r.effect != 'true' or r.hidden != '0' or r.off != 'minecraft:emerald' for r in (finish, safe, reload)):
                failures.append(('drink', i))
        else:
            if retry.drinking != 'false' or retry.seeking != 'true' or int(retry.target) < 9:
                failures.append(('seek', i))
            if safe.wet != 'false' or int(safe.air) <= int(start.air) or safe.effect != 'false':
                failures.append(('escape', i))
        if any(r.using != 'false' or r.drinking != 'false' or r.health != '20.0' for r in (finish, safe, reload)):
            failures.append(('stuck or injured', i))
    require(not failures, str(failures))
    print('PASS: low air, stop, release, replace, remove, uninterrupted use, dry refuge, restart')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'AirInterruptProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/air-probe.jar')
    with server(work, cp, 'air', port) as game:
        game.command('tick freeze', 'The game is frozen')
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 82 15 stone', 'Successfully filled')
        for i in range(1, 8):
            x = 2 * i
            game.command(f'fill {x} 80 3 {x} 81 8 water', 'Successfully filled')
            game.command(f'fill {x} 80 10 {x} 81 13 air', 'Successfully filled')
            game.command(f'fill {x} 80 9 {x} 81 9 oak_wall_sign[facing=east]', 'Successfully filled')
            data = f'UUID:[I;0,0,0,{9800+i}],Tags:["air_fixture"],Owner:{OWNER},PersistenceRequired:1b'
            game.command(f'summon touhou_little_maid:maid {x}.5 80 4.5 ' + '{' + data + '}', 'Summoned new')
        tick(game, 3)
        sample(game, 'low')
        game.command('fill 14 80 3 14 81 8 air replace water', 'Successfully filled')
        tick(game, 6)
        sample(game, 'start')
        sample(game, 'interrupt')
        tick(game, 5)
        sample(game, 'retry')
        tick(game, 40)
        sample(game, 'finish')
        tick(game, 37)
        sample(game, 'safe')
        tick(game, 33)
        sample(game, 'resume')
    with server(work, cp, 'reload', port) as game:
        prepare_entity_chunk(game)
        sample(game, 'reload')
    inspect(work)


if __name__ == '__main__':
    run()
