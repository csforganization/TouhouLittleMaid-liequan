"""Survival control for the JEI same-key test, using one client and seven traceable items."""
import json
from zipfile import ZipFile

from altar_smoke import (POSTS, POWER, TestClients, client_session, collect, entity_data_for, paid,
                         platform_drops, posts, prepare_entity_chunk, prepare_server, request, require,
                         server, set_power, verify)

MATERIALS = {'old': 'clock', 'first': 'sponge', 'stale': 'clock', 'second': 'sponge',
             'current': 'compass', 'disabled': 'compass', 'last': 'sponge'}
FURNACE = 'touhou_little_maid:furnace_backpack'
TANK = 'touhou_little_maid:tank_backpack'


def change(game, client, path, artifact, phase):
    if phase == 'absent':
        game.command('datapack disable "file/tlm_probe"', r'Loaded \d+ advancements')
    else:
        name = {'clock': 'furnace_backpack', 'compass': 'tank_backpack'}[phase]
        with ZipFile(artifact) as jar:
            recipe = json.loads(jar.read(f'data/touhou_little_maid/recipe/altar_recipe/{name}.json'))
        recipe['ingredients'] = ['minecraft:sponge', 'minecraft:' + phase]
        path.write_text(json.dumps(recipe))
        print('RECIPE', phase, path.read_text())
        game.command('reload', r'Loaded \d+ advancements')
    request(game, client, 'OFFERING ' + phase)


def select(game, client, slot):
    require(0 <= slot <= 8, 'Material outside hotbar')
    request(game, client, f'SELECT {slot}')
    for _ in range(80):
        if entity_data_for(game, 'TlmTest', 'SelectedItemSlot') == str(slot):
            return
    raise ValueError(f'Slot {slot} not selected on server')


def use(game, client, column, marker=None):
    if marker is None:
        select(game, client, 8)
        item = 'air'
    else:
        # Always select the actual surviving stack, never replace a returned item with a copy.
        pattern = 'Inventory[{components:{"minecraft:custom_data":{offering:"' + marker + '"}}}].Slot'
        select(game, client, int(entity_data_for(game, 'TlmTest', pattern).removesuffix('b')))
        item = MATERIALS[marker]
    request(game, client, f'POST {column} minecraft:{item}')


def frame(game, label, balance, **occupied):
    posts(game, [None if str(i) not in occupied else 'minecraft:' + MATERIALS[occupied[str(i)]] for i in range(6)])
    require(entity_data_for(game, 'TlmTest', POWER) == f'{balance}f', f'Wrong balance: {label}')
    require(platform_drops(game) == 0, f'Drop at {label}')
    key = 'offer:sample ' + label
    game.send(f'data modify storage {key} set value {{}}')
    for name, field in [('items', 'Inventory'), ('power', POWER), ('who', 'UUID')]:
        game.send(f'data modify storage {key}.{name} set from entity TlmTest {field}')
    for i, pos in enumerate(POSTS):
        game.send(f'data modify storage {key}.post{i} set from block {pos} StorageItem.stacks[0]')
    game.command(f'data get storage {key}.post5', 'has the following contents:')
    print('FRAME', label, balance, occupied)


def first(game, client, work, artifact):
    request(game, client, 'OFFERING absent')
    game.send('clear TlmTest')
    game.command('item replace entity TlmTest weapon.mainhand with touhou_little_maid:hakurei_gohei', 'Replaced a slot')
    request(game, client, 'POST -1 touhou_little_maid:hakurei_gohei')
    posts(game)
    game.send('clear TlmTest')
    for i, (marker, item) in enumerate(MATERIALS.items()):
        stack = f'minecraft:{item}[minecraft:custom_data={{offering:"{marker}"}}]'
        game.command(f'item replace entity TlmTest hotbar.{i} with {stack}', 'Replaced a slot')
    set_power(game, client, 0.4)
    frame(game, 'seed', 0.4)
    use(game, client, 1, 'old')
    use(game, client, 0, 'first')
    pair = {'0': 'first', '1': 'old'}
    frame(game, 'absent', 0.4, **pair)
    pack = work / 'server/world/datapacks/tlm_probe'
    path = pack / 'data/tlm_test/recipe/reload_only.json'
    path.parent.mkdir(parents=True)
    (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Same recipe ID, survival',
                                                           'min_format': [107, 1], 'max_format': [107, 1]}}))
    change(game, client, path, artifact, 'clock')
    frame(game, 'enabled', 0.4, **pair)
    use(game, client, 1)
    frame(game, 'recovered', 0.4, **{'0': 'first'})
    use(game, client, 1, 'old')
    paid(game, client, 0.2)
    collect(game, FURNACE)
    frame(game, 'furnace', 0.2)
    use(game, client, 1, 'stale')
    frame(game, 'pending', 0.2, **{'1': 'stale'})
    change(game, client, path, artifact, 'compass')
    frame(game, 'replaced', 0.2, **{'1': 'stale'})
    use(game, client, 0, 'second')
    frame(game, 'rejected', 0.2, **{'0': 'second', '1': 'stale'})


def second(game, client, work, artifact):
    request(game, client, 'OFFERING compass')
    frame(game, 'restart', 0.2, **{'0': 'second', '1': 'stale'})
    use(game, client, 1)
    frame(game, 'returned', 0.2, **{'0': 'second'})
    set_power(game, client, 0.19)
    use(game, client, 5, 'current')
    frame(game, 'underpaid', 0.19, **{'0': 'second', '5': 'current'})
    use(game, client, 5)
    frame(game, 'retry', 0.19, **{'0': 'second'})
    set_power(game, client, 0.2)
    use(game, client, 5, 'current')
    paid(game, client)
    collect(game, TANK)
    frame(game, 'tank', 0.0)
    set_power(game, client, 0.2)
    use(game, client, 3, 'disabled')
    frame(game, 'before_disable', 0.2, **{'3': 'disabled'})
    change(game, client, None, artifact, 'absent')
    use(game, client, 5, 'last')
    frame(game, 'disabled', 0.2, **{'3': 'disabled', '5': 'last'})
    use(game, client, 5)
    use(game, client, 3)
    frame(game, 'withdrawn', 0.2)


def run(stopped=lambda work, stage: None):
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'altar-')
    with TestClients() as clients:
        for stage in ('replace', 'disable', 'restore'):
            with server(work, cp, stage, port, clients=clients) as game:
                if stage == 'replace':
                    game.command('forceload add 0 0', 'to be force loaded')
                prepare_entity_chunk(game)
                if stage == 'replace':
                    game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
                    game.command('place template touhou_little_maid:altar_south 4 80 4', 'Loaded template')
                with client_session(work, artifact, port, game, 'ALTAR') as client:
                    game.command('tp TlmTest 8 80 8 180 0', 'Teleported')
                    game.command('execute if entity @a[name=TlmTest,gamemode=survival]', 'Test passed')
                    if stage == 'restore':
                        request(game, client, 'OFFERING absent')
                        frame(game, 'final', 0.2)
                    else:
                        (first if stage == 'replace' else second)(game, client, work, artifact)
            stopped(work, stage)
    require(clients.sessions == 3 and len(clients.players) == 1, 'Expected one reused client')
    print('PASS: same recipe ID, survival clicks, stale inputs rejected, underpayment, withdrawals and two restarts')


if __name__ == '__main__':
    run()
