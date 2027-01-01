"""Run real maid schedules, kitchen block ticks and hat bindings in an isolated server."""
from pack_fixture import run_probe, require


def interrupt(game):
    # A fixed tick count can fill the bags before AI starts. Both ingredients must already
    # be in their respective stations, so serving cannot borrow the newly emptied slots.
    for ticks in (47, 10, 10, 10, 10, 10, 10, 10, 10, 10):
        game.command(f'tick sprint {ticks}', 'Sprint completed')
        if game.command('tlm_cook_ready', r'TLM_PROBE cooking inputs ([0-2])')[1] == '2':
            break
    else:
        game.command('tlm_cook_status', 'TLM_PROBE PASS')
        raise AssertionError('Tea bag or rice did not enter the bound station')
    require(game.command('tlm_cook_packed', r'TLM_PROBE (PASS|FAIL).*')[1] == 'PASS', 'Full setup')
    game.command('tlm_cook_status', 'TLM_PROBE PASS')


def finish(game):
    game.command('tick sprint 1280', 'Sprint completed')
    game.command('tlm_cook_status', 'TLM_PROBE PASS')
    for ticks in (1, 3, 7, 13, 17, 30):
        require(game.command('tlm_cook_hold', r'TLM_PROBE (PASS|FAIL).*')[1] == 'PASS', 'Full warning or vessels changed')
        game.command(f'tick sprint {ticks}', 'Sprint completed')
    require(game.command('tlm_cook_unpack', r'TLM_PROBE (PASS|FAIL).*')[1] == 'PASS', 'Full recovery')
    for ticks in (160, 1500, 1800):
        game.command(f'tick sprint {ticks}', 'Sprint completed')
        game.command('tlm_cook_status', 'TLM_PROBE PASS')
    require(game.command('tlm_cook_check', r'TLM_PROBE (PASS|FAIL).*')[1] == 'PASS', 'Cooking failed')


if __name__ == '__main__':
    run_probe('CookingProbe', 'tlm_cook_start', actions=interrupt, restart=finish)
