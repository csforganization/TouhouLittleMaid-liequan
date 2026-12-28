"""Real hat jobs with every ingredient, tool, fuel and serving vessel inside a first-layer carrier."""
from pack_fixture import run_probe, require


def before_restart(game):
    game.command('tick sprint 100', 'Sprint completed')
    game.command('tlm_pantry_inspect', 'TLM_PROBE PASS')
    require('TLM_PROBE overlap' in game.log.read_text(), 'No work during stir-frying')


def finish(game):
    game.command('tick sprint 2250', 'Sprint completed')
    require(game.command('tlm_pantry_finish', r'TLM_PROBE (PASS|FAIL).*')[1] == 'PASS', 'Pantry stalled')


if __name__ == '__main__':
    run_probe('PantryProbe', 'tlm_pantry_setup', actions=before_restart, restart=finish)
