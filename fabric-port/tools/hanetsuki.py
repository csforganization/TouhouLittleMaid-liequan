"""Use New Year's Delight's real serve, hit, landing and item drop on a disposable server."""
import argparse
from pack_fixture import run_probe, require
from compat_smoke import COMMON


def arena(game):
    game.command('forceload add -16 -16 47 31', 'to be force loaded')
    game.command('tick sprint 100', 'Sprint completed')
    game.command('fill -16 79 -16 47 79 31 minecraft:stone', 'Successfully filled')


def play(game):
    for count, command in ((65, 'enable'), (1250, 'check'), (60, 'serve'), (45, 'receive'), (140, 'resume'),
                           (5150, 'courts'), (4600, 'terrain'), (285, 'fair')):
        game.command(f'tick sprint {count}', 'Sprint completed')
        require(game.command('tlm_hane_' + command, r'TLM_PROBE (PASS|FAIL).*')[1] == 'PASS', 'Hanetsuki ' + command)


def speed(game):
    game.command('tick sprint 285', 'Sprint completed')
    check = game.command('tlm_hane_fair', r'TLM_PROBE (PASS|FAIL).*')
    require(check[1] == 'PASS', check[0])


def slopes(game):
    game.send('tick sprint 23200')
    game.expect('Sprint completed', timeout=180)
    result = game.command('tlm_hane_terrain', r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument('--speed', action='store_true', help='Measure duel, solo pickup, and task changes')
    mode.add_argument('--slopes', action='store_true', help='Play 32 consecutive seeded uphill rallies')
    parser.add_argument('--minimal', action='store_true', help='Only use the baseline food mod and the local game addon')
    options = parser.parse_args()
    command, actions = ('speed', speed) if options.speed else ('slopes', slopes) if options.slopes else ('start', play)
    run_probe('HanetsukiProbe', 'tlm_hane_' + command, before=arena, actions=actions, sample=not options.minimal,
              dependencies=COMMON[:1] if options.minimal else (),
              optional=('新年乐事.jar',) if options.minimal else ())
