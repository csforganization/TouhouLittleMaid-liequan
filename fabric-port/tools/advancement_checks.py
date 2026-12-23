"""Read-only checks of the eight restored progression nodes for named online players."""

from smoke import require

SPAWN = 'base/spawn_maid'
TAME = 'base/tamed_maid'
MODEL = 'base/change_maid_model'
SOUND = 'base/change_maid_sound'
BOLT = 'challenge/lightning_bolt'
HEALTH = 'challenge/maid_100_healthy'
ALTAR = 'maid_base/reborn_maid'
SHRINE = 'maid_base/shrine_reborn_maid'
NODES = (SPAWN, TAME, MODEL, SOUND, BOLT, HEALTH, ALTAR, SHRINE)


def progression(game, *earned, player='TlmTest'):
    require(set(earned) <= set(NODES), 'Unknown advancement')
    tests = ','.join('touhou_little_maid:' + node + '=' + str(node in earned).lower() for node in NODES)
    result = game.command(f'execute if entity @a[name={player},advancements={{{tests}}}]',
                          r'Test passed. Count: (\d+)|Test failed|Incorrect argument')
    require(result[1] == '1', f'{player} expected exactly {earned} within the eight restored nodes')
    print(f'PROGRESSION {player} {list(earned)}', flush=True)
