"""Exercise the cook’s actual equipment in carriers, a gravestone and a full saved backpack."""
from pack_fixture import require, run_probe


def resume(game):
    result = game.command('tlm_grip_restart', r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])


if __name__ == '__main__':
    run_probe('WorkGripProbe', 'tlm_grip_begin', sample=False, restart=resume)
    print('PASS actual main hand, interrupted switch, full slots, photo, smart slab, tombstone, film and restart')
