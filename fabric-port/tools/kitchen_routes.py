"""Cook on opposite sides of a kitchen, handle obstructions and shortages, and actually mill an intermediate."""
from pack_fixture import require, run_probe


def rooms(game):
    game.command('forceload add 0 0 63 63', 'to be force loaded')
    game.command('tick sprint 80', 'Sprint completed')
    game.command('fill 0 79 0 63 79 63 minecraft:stone', 'Successfully filled')


def exercise(game):
    for ticks, step in [(70, 'supply'), (320, 'trace'), (850, 'check')]:
        game.command(f'tick sprint {ticks}', 'Sprint completed')
        require(game.command('tlm_route_' + step, r'TLM_PROBE (PASS|FAIL).*')[1] == 'PASS', 'route ' + step)
    print('PASS two remote stations, unreachable station, resupply, shared bowls and cutting/milling/cooking, smoker, stove, campfire, furnace and table')


if __name__ == '__main__':
    run_probe('KitchenRouteProbe', 'tlm_route_start', before=rooms, actions=exercise)
