"""Natural idle AI using the single-seat furniture that shares the boards' seat lookup."""
from menu_smoke import OWNER
from path_multi_smoke import GUEST
from smoke import entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import match, tick

FURNITURE = {3: 'computer', 8: 'keyboard', 13: 'bookshelf'}


def spawn(game, x, z):
    center = f'[I;{x},80,{z}]'
    data = [f'Tags:["joy{x}_{z}"],UUID:[I;0,0,0,{12000+100*z+x}]', 'Owner:' + (OWNER if z == 3 else GUEST),
            'OnGround:1b,Brain:{memories:{}}',
            'MaidSchedulePos:{Work:' + center + ',Idle:' + center + ',Sleep:' + center + ',Configured:1b}',
            '"fabric:attachments":{"touhou_little_maid:config":{boolean_value:511L,pickup_type:"all",sound_freq:1f},'
            '"touhou_little_maid:task":{task_id:"touhou_little_maid:idle",schedule:"day",restrict_center:' +
            center + ',restrict_radius:3}}']
    game.command(f'summon touhou_little_maid:maid {x}.5 80 {z+1}.7 ' + '{' + ','.join(data) + '}', 'Summoned new')


def occupant(game, x, z):
    seat = game.command(f'data get block {x} 80 {z} SitId', r'has the following block data: (.*)')[1]
    maid = f'@e[tag=joy{x}_{z},limit=1]'
    game.send(f'execute as {maid} on vehicle run tag @s add sit{x}_{z}')
    mount = f'@e[type=touhou_little_maid:sit,tag=sit{x}_{z},limit=1]'
    require(match(game, f'entity {mount}'), f'No ride for {x},{z}')
    require(seat == entity_data_for(game, mount, 'UUID'), f'Wrong passenger for {x},{z}')
    game.command(f'tag {mount} remove sit{x}_{z}', 'Removed tag')
    require(entity_data_for(game, maid, 'Owner') == (OWNER if z == 3 else GUEST), 'Wrong owner')
    return seat


def run():
    work, port, cp = prepare_server(verify(), 'tasks-')
    with server(work, cp, 'joy', port) as game:
        game.command('tick freeze', 'The game is frozen')
        game.command('forceload add 8 8', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
        game.command('time set 12100', 'Set minecraft:overworld to .* tick')
        for x, kind in FURNITURE.items():
            game.command(f'setblock {x} 80 3 touhou_little_maid:{kind}', 'Changed the block')
            spawn(game, x, 3)
        tick(game, 180)
        ids = {(x, 3): occupant(game, x, 3) for x in FURNITURE}
        # Exercise the dense-chunk palette filter and a newly added candidate after the first lookup.
        game.command('fill 0 78 0 15 78 15 barrel', 'Successfully filled')
        game.command('clone 3 80 3 13 80 3 3 80 10 masked', 'Successfully cloned 3 block')
        for x in FURNITURE:
            spawn(game, x, 10)
        tick(game, 180)
        ids.update({(x, 10): occupant(game, x, 10) for x in FURNITURE})
        require(len(set(ids.values())) == 6, 'Repeated seat')
    with server(work, cp, 'joy-reload', port) as game:
        game.command('tick freeze', 'The game is frozen')
        prepare_entity_chunk(game)
        for pos, seat in ids.items():
            require(occupant(game, *pos) == seat, f'Seat changed on reload: {pos}')
    print('PASS: natural idle AI, six independent computer/keyboard/bookshelf rides across restart')


if __name__ == '__main__':
    run()
