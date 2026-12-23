"""Five paired trident shots with and without a stop during flight, then a second restart for expiry."""
import fcntl
import hashlib
import json
import shutil

from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify
from task_target_smoke import GUEST, OWNER, mob, setup, uid
from utility_smoke import step

# Per group: ordinary, loyalty alone, both, resistant target type, last durability.
CASES = [('elder_guardian', 0, 0, 11), ('elder_guardian', 3, 0, 21),
         ('elder_guardian', 3, 5, 31), ('cow', 3, 5, 41), ('elder_guardian', 3, 5, 249)]


def original(i):
    _, loyalty, impaling, damage = CASES[i % 5]
    ench = {'minecraft:' + k: n for k, n in [('loyalty', loyalty), ('impaling', impaling)] if n}
    parts = {'minecraft:damage': damage, 'minecraft:custom_data': {'trial': i, 'payload': {'sample': 'trident'}}}
    if ench:
        parts['minecraft:enchantments'] = ench
    return {'id': 'minecraft:trident', 'count': 1, 'components': parts}


def fire(game, group):
    for lane, (target, *_) in enumerate(CASES):
        i = group * 5 + lane
        z = 1.5 + 16 * group + 3 * lane
        gear = {'mainhand': original(i), 'offhand': {'id': 'minecraft:emerald', 'count': i + 1}}
        mob(game, 'touhou_little_maid:maid', 18000+i, 1.5, z,
            f'Tags:["flight"],Owner:{GUEST if group else OWNER},equipment:' + json.dumps(gear))
        mob(game, target, 18010+i, 11.5, z)
        game.command(f'attribute {uid(18010+i)} minecraft:max_health base set 100', 'The base value for attribute')
        game.command(f'data merge entity {uid(18010+i)} {{Health:100f}}', 'Modified entity data')
    result = game.command(f'tlm_trident_{group}', f'TLM_TRIDENT done {group}|An unexpected error occurred|Command failed')
    require(result[0].endswith(str(group)), 'Launch failed')


def observe(game, label, groups):
    key = 'flight:sample ' + label
    game.send(f'data modify storage {key} set value {{}}')
    for i in range(groups*5):
        for prefix, num in [('m', 18000+i), ('v', 18010+i)]:
            game.send(f'data modify storage {key}.{prefix}{i} set from entity {uid(num)}')
        if label != 'expired':
            game.send(f'data modify storage {key}.p{i} set from entity @e[type=trident,nbt={{Owner:[I;0,0,0,{18000+i}]}},limit=1]')
    for kind in ['item', 'trident']:
        result = game.command('execute if entity @e[type=' + kind + ']', 'Test passed.*|Test failed')
        print('OBSERVE', label, kind, result[0])


def fork_difficulty(folder):
    # Snapshot the newly generated stopped test world only, before either branch advances.
    world = folder / 'world'
    copy = folder / 'peaceful'
    with (world / 'session.lock').open('rb') as lock:
        fcntl.lockf(lock, fcntl.LOCK_SH | fcntl.LOCK_NB)
        require(world.resolve() == world and not copy.exists() and not any(p.is_symlink() for p in world.rglob('*')), 'world path')
        shutil.copytree(world, copy, ignore=shutil.ignore_patterns('session.lock'))
        for p in sorted(copy.rglob('*')):
            if p.is_file():
                rel = p.relative_to(copy)
                require(p.read_bytes() == (world / rel).read_bytes(), 'World fork mismatch')
                print('MATCHED', rel, hashlib.sha256(p.read_bytes()).hexdigest())


def run(stopped):
    jar = verify()
    root, port, cp = prepare_server(jar, 'tasks-')
    folder = root / 'server'
    api, = (folder / 'mods').glob('fabric-api-*.jar')
    build_probe(folder, cp, api, jar, 'TridentFlightProbe', server_side=True)
    shutil.copyfile(folder / 'probe.jar', folder / 'mods/trident-probe.jar')
    for phase in ['flight', 'peaceful', 'landed', 'expiry']:
        if phase in ('peaceful', 'landed'):
            props = folder / 'server.properties'
            text = props.read_text()
            if phase == 'peaceful':
                fork_difficulty(folder)
                require('difficulty=peaceful\n' in text and 'level-name=world\n' in text, 'Unexpected test config')
                props.write_text(text.replace('level-name=world\n', 'level-name=peaceful\n'))
            else:
                require('level-name=peaceful\n' in text, 'Control world changed')
                props.write_text(text.replace('level-name=peaceful\n', 'level-name=world\n').replace('difficulty=peaceful\n', 'difficulty=normal\n'))
        with server(root, cp, phase, port) as game:
            if phase == 'flight':
                setup(game)
                game.command('forceload add 0 16', 'to be force loaded')
                prepare_entity_chunk(game, '8 80 24')
                game.command('fill 0 79 16 15 79 31 stone', 'Successfully filled')
                game.command('fill 14 80 0 14 84 31 stone', 'Successfully filled')
            else:
                prepare_entity_chunk(game, '8 80 24')
            game.command('tick freeze', 'The game is frozen')
            game.command('tick rate 100', 'Set the target tick rate to 100')
            if phase == 'flight':
                fire(game, 0)
                step(game, 2)
                observe(game, 'control', 1)
                step(game, 30)
                fire(game, 1)
                step(game, 2)
                observe(game, 'flight', 2)
            elif phase in ('peaceful', 'landed'):
                observe(game, phase, 2)
            else:
                observe(game, 'reloaded', 2)
                game.command('tick sprint 1250', 'Sprint completed')
                observe(game, 'expired', 2)
        stopped(root, phase)
