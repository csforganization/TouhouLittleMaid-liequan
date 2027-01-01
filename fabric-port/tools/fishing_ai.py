"""Two ordinary chair anglers; deterministic loot from the real 26.2 fishing-hook predicate."""
import json
from zipfile import ZipFile

from menu_smoke import OWNER
from smoke import GAME, entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from storage_transfer import count
from task_smoke import enable_test_rewards, favorability, match, tick


def install_table(directory):
    base = directory / 'world/datapacks/tlm_fishing'
    table = base / 'data/minecraft/loot_table/gameplay/fishing.json'
    table.parent.mkdir(parents=True)
    (base / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Fishing predicate controls',
                                                          'min_format': [107, 1], 'max_format': [107, 1]}}))
    with ZipFile(GAME / 'minecraft-client.jar') as jar:
        entries = json.loads(jar.read('data/minecraft/loot_table/gameplay/fishing.json'))['pools'][0]['entries']
    treasure, = [e for e in entries if e['value'] == 'minecraft:gameplay/fishing/treasure']
    pools = []
    for water, item in ((True, 'emerald'), (False, 'cod')):
        condition, = json.loads(json.dumps(treasure['conditions']))
        field = condition['predicate']['minecraft:type_specific/fishing_hook']
        require(field == {'in_open_water': True}, 'Review upstream treasure condition')
        field['in_open_water'] = water
        pools.append({'rolls': 1, 'entries': [{'type': 'minecraft:item', 'name': 'minecraft:' + item,
                                               'conditions': [condition]}]})
    table.write_text(json.dumps({'type': 'minecraft:fishing', 'pools': pools}))


def pool(game, x, blocked):
    # The bobber can dip below the top layer on a bite; leave source water below it too.
    game.command(f'fill {x-2} 75 6 {x+2} 79 10 water', 'Successfully filled')
    if blocked:
        game.command(f'setblock {x+2} 78 10 stone', 'Changed the block')


def spawn(game, x, tag):
    center = f'[I;{x},80,8]'
    maid = ('{id:"touhou_little_maid:maid",Tags:["' + tag + '"],Owner:' + OWNER + ',PersistenceRequired:1b,'
            'MaidSchedulePos:{Work:' + center + ',Idle:' + center + ',Sleep:' + center + ',Configured:1b},'
            '"fabric:attachments":{"touhou_little_maid:config":{boolean_value:510L,pickup_type:"all",sound_freq:1f},'
            '"touhou_little_maid:task":{task_id:"touhou_little_maid:fishing",schedule:"all",restrict_center:' +
            center + ',restrict_radius:12}}}')
    game.command(f'summon touhou_little_maid:chair {x-4}.5 80 8.5 ' + '{Passengers:[' + maid + ']}', 'Summoned new')
    game.command(f'item replace entity @e[tag={tag},limit=1] weapon.mainhand with fishing_rod[minecraft:damage=63]',
                 'Replaced a slot')


def run():
    work, port, cp = prepare_server(verify(), 'tasks-')
    enable_test_rewards(work)
    install_table(work / 'server')
    pairs = [(8, 'open_pool', 'emerald'), (24, 'blocked_pool', 'cod')]
    ids = {}
    for stage in ('anglers', 'restart'):
        with server(work, cp, stage, port) as game:
            game.command('tick freeze', 'The game is frozen')
            if stage == 'anglers':
                game.command('forceload add 0 0 31 15', 'to be force loaded')
            for x, _, _ in pairs:
                prepare_entity_chunk(game, f'{x} 80 8')
            if stage == 'anglers':
                game.command('fill 0 74 0 31 79 15 stone', 'Successfully filled')
                game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')
                for x, tag, _ in pairs:
                    pool(game, x, x == 24)
                    spawn(game, x, tag)
                tick(game, 60)
                for x, tag, _ in pairs:
                    hook = f'@e[type=touhou_little_maid:fishing_hook,x={x}.5,y=79.5,z=8.5,distance=..1.5,limit=1]'
                    require(match(game, 'entity ' + hook), 'No cast at center of ' + tag)
                    require(favorability(game, f'@e[tag={tag},limit=1]') == 0, 'Rewarded before reeling in ' + tag)
                    print('CAST', tag, entity_data_for(game, hook, 'Pos'))
                tick(game, 900)
            require(not match(game, 'entity @e[type=touhou_little_maid:fishing_hook]'), 'Hook left after rod broke')
            for x, tag, item in pairs:
                maid = f'@e[tag={tag},limit=1]'
                uid = entity_data_for(game, maid, 'UUID')
                require(ids.setdefault(tag, uid) == uid and entity_data_for(game, maid, 'Owner') == OWNER, 'Wrong pair')
                require(not match(game, f'data entity {maid} equipment.mainhand'), 'Rod did not break')
                require(favorability(game, maid) == 1, 'Expected exactly one reward for catching a fish')
                item_selector = f'@e[type=item,x={x-4}.5,y=80,z=8.5,distance=..4,limit=1]'
                require(match(game, 'entity ' + item_selector), 'Missing drop at ' + tag)
                stack = entity_data_for(game, item_selector, 'Item')
                require(stack == '{count: 1, id: "minecraft:' + item + '"}', stack)
                print('CATCH', stage, tag, uid, stack)
            require(count(game, '@e[type=item]') == 2, 'Extra drops')
    print('PASS: open vs blocked, one drop each, two last-durability rods, no hooks and stable restart')


if __name__ == '__main__':
    run()
