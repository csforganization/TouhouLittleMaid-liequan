"""Exercise real 26.2 mitigation, both shooters, enchantments, absorption, immunity and maid baubles."""
from pack_fixture import run_probe


def prepare(game):
    game.command('difficulty normal', 'difficulty has been set to Normal')


if __name__ == '__main__':
    run_probe('GoheiDamageProbe', 'tlm_gohei_damage', sample=False, before=prepare)
