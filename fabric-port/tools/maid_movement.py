"""Check actual navigation, collection and home-mode gaze over multiple AI cycles."""
from pack_fixture import run_probe, require


def steps(game):
    for ticks, stage in ((280, 'check'), (180, 'follow')):
        game.command(f'tick sprint {ticks}', 'Sprint completed')
        require(game.command('tlm_move_' + stage, r'TLM_PROBE (PASS|FAIL).*')[1] == 'PASS', 'Movement ' + stage)


if __name__ == '__main__':
    run_probe('MaidMovementProbe', 'tlm_move_start', sample=False, actions=steps)
