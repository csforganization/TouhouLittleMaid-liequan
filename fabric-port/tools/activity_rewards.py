"""Exercise action-based work and play rewards, P pickup, waiting and old saves."""
from pack_fixture import require, run_probe


def before(game):
    # Zombie creation for the attack task is disabled on the fixture's default peaceful difficulty.
    game.command('difficulty normal', 'difficulty has been set to Normal')


def wait_with_task(game):
    game.command('data merge entity @e[type=touhou_little_maid:maid,limit=1] '
                 '{FavorabilityManagerCounter:{WorkMeal:72000}}', 'Modified entity data')
    game.command('tick sprint 1200', 'Sprint completed')


def restart(game):
    result = game.command('tlm_activity_restart', r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])


if __name__ == '__main__':
    run_probe('ActivityRewardProbe', 'tlm_activity_start', sample=False, before=before, actions=wait_with_task, restart=restart)
    print('PASS shared action cooldown, expiry, idle task, combat, play, odds, P pickup, mending, favor levels and restart')
