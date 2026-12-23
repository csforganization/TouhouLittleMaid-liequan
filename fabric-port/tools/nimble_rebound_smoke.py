"""Sample the first hit separately from the reflected projectile; compare two controlled landing sites."""
from nimble_break_smoke import ARROW, ONE, ORIGIN, check, deflect, health_trace, observed_server, setup, shoot, wear
from smoke import MAID, entity_data, entity_data_for, prepare_entity_chunk, require, server
from storage_transfer import count
from utility_smoke import step


def run():
    work, port, cp = observed_server()
    with server(work, cp, 'ready', port) as game:
        setup(game)
    with server(work, cp, 'impact', port) as game:
        prepare_entity_chunk(game)
        game.command('tick freeze', 'The game is frozen')
        check(game, None)
        require(entity_data(game, 'Health') == '20.0f' and entity_data(game, 'Pos') != '[8.5d, 80.0d, 8.5d]', 'Wind charge')
        game.command(f'tp {MAID} {ORIGIN}', 'Teleported')
        wear(game, 62)
        for name, damage in [('wear', 63), ('off_path', None), ('on_path', None)]:
            if name == 'on_path':
                wear(game, 63)
            uid, vz = deflect(game)
            check(game, damage)
            print('REVERSED', name, uid, vz, entity_data_for(game, ONE, 'Pos'), 'landing', entity_data(game, 'Pos'))
            # The failed free-landing case ended at this position. Only X differs in the off-path control.
            x = 8.175094479917561 if name == 'on_path' else 10.175094479917561
            game.command(f'tp {MAID} {x} 80 6.559299297702809', 'Teleported')
            step(game, 23)
            check(game, damage)
            hp = entity_data(game, 'Health')
            n = count(game, ARROW)
            print('RETURN', name, hp, n, entity_data(game, 'Motion'))
            if name == 'on_path':
                # A one-point heal can follow the one-point hit before this sample. Verify both below.
                require(n == 0 and hp in ('19.0f', '20.0f'), 'Expected return hit')
            else:
                require((hp, n) == ('20.0f', 1), 'Unexpected return hit')
            if n:
                require(entity_data_for(game, ONE, 'UUID') == uid, 'Unexpected arrow')
                game.command('kill ' + ARROW, 'Killed')
            game.command(f'tp {MAID} {ORIGIN}', 'Teleported')
        shoot(game, 'arrow')
        step(game, 2)
        check(game, None)
        saved = float(entity_data(game, 'Health').rstrip('f'))
        require(not count(game, ARROW), 'Unprotected arrow did not hit')
    require(health_trace(work, 'impact', 20, (1, 2)) == saved, 'Return hit or next hit lost')
    with server(work, cp, 'reload', port) as game:
        prepare_entity_chunk(game)
        game.command('tick freeze', 'The game is frozen')
        check(game, None)
        require(entity_data(game, 'UUID') == '[I; 0, 0, 0, 6511]', 'Reload')
        final = float(entity_data(game, 'Health').rstrip('f'))
    require(health_trace(work, 'reload', saved) == final, 'Reload health mismatch')
    print('PASS: wind charge, three first hits canceled, return -1, next hit -2, saved and reloaded', saved)


if __name__ == '__main__':
    run()
