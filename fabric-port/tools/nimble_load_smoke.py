"""Observe free landing. Separate each initial hit and enforce exact saved health at entity load."""
from nimble_break_smoke import check, exhaust, health_trace, observed_server, setup, shoot
from smoke import entity_data, prepare_entity_chunk, require, server
from utility_smoke import step


def inspect(work):
    return health_trace(work, 'reload', 18)


def run():
    work, port, cp = observed_server()
    with server(work, cp, 'ready', port) as game:
        setup(game)
    with server(work, cp, 'impact', port) as game:
        exhaust(game)
        shoot(game, 'arrow')
        step(game, 2)
        require(entity_data(game, 'Health') == '18.0f', 'Post-break arrow')
        check(game, None)
    with server(work, cp, 'reload', port) as game:
        prepare_entity_chunk(game)
        game.command('tick sprint 2400', 'Sprint completed')
        game.command('tick freeze', 'The game is frozen')
        check(game, None)
        require(entity_data(game, 'UUID') == '[I; 0, 0, 0, 6511]', 'Wrong maid')
        final = float(entity_data(game, 'Health').rstrip('f'))
    require(inspect(work) == final, 'Final health mismatch')
    print('PASS: loaded wind charge, two free dodges, post-break hit and pre-tick reload at 18')


if __name__ == '__main__':
    run()
