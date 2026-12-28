"""Server-side trajectory, power, enchantments, target filters and range."""
from pack_fixture import run_probe


def prepare(game):
    game.command('difficulty normal', 'difficulty has been set to Normal')
    for y in range(100, 132, 8):
        game.command(f'place template touhou_little_maid:altar_south 4 {y} 4', 'Loaded template')


if __name__ == '__main__':
    run_probe('PlayerGoheiProbe', 'tlm_shot', sample=False, before=prepare)
