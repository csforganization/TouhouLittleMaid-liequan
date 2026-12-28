"""A full backpack, both hands occupied, interacting with the actual crops and loot tables."""
from pack_fixture import run_probe, require
from smoke import prepare_entity_chunk


def before(game):
    game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')
    game.command('forceload add 0 0 95 95', 'to be force loaded')
    prepare_entity_chunk(game, '94 80 94')
    game.command('fill 0 78 0 95 79 95 stone', 'Successfully filled')
    game.command('time set noon', 'Set minecraft:overworld')
    game.command('tick sprint 200', 'Sprint completed')


def check(game, stage):
    game.command('tick sprint 560', 'Sprint completed')
    result = game.command('tlm_field_' + stage, r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])


if __name__ == '__main__':
    run_probe('FarmWorkProbe', 'tlm_field_setup', before=before, actions=lambda g: check(g, 'grow'),
              restart=lambda g: check(g, 'verify'))
