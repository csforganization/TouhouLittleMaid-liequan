"""Exercise F3 ballistic correction with one private-display client and a real dedicated server."""
import argparse
import re

from PIL import Image
from maid_correction import guide, install
from smoke import POWER, client_session, entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from utility_smoke import step


def pixels(directory):
    with Image.open(directory / 'correction_view.png') as image:
        lower = image.convert('RGB').crop((475, 460, 485, 650))
        require(not any(r > 225 and 135 < g < 210 and b < 100 for _, (r, g, b) in lower.getcolors(1900)),
                'Trajectory extends down to the hotbar')
    for frame in ('ordinary', 'correction', 'correction_off', 'correction_hidden', 'correction_turn', 'correction_maid',
                  'correction_maid_plain', 'correction_maid_bare', 'correction_maid_other', 'correction_maid_swapped'):
        with Image.open(directory / (frame + '.png')) as image:
            require(image.size == (960, 720), 'Unexpected frame size')
            area = image.convert('RGB').crop((0, 210, 865, 660))
            orange = [(x, y) for y in range(area.height) for x in range(area.width)
                      if (rgb := area.getpixel((x, y)))[0] > 225 and 135 < rgb[1] < 210 and rgb[2] < 100]
            cyan = sum(n for n, (r, g, b) in area.getcolors(area.width * area.height)
                       if g > 175 and b > 190 and r < 110)
            print(frame, 'trail pixels', len(orange), 'cone pixels', cyan)
            if frame in ('correction', 'correction_turn', 'correction_maid'):
                require(len(orange) > 160 and cyan > 450, 'Missing trail or cone in ' + frame)
                if frame == 'correction_turn':
                    require(max(y for x, y in orange) - min(y for x, y in orange) > 10, 'Turn not visible')
            elif frame.startswith('correction_maid_'):
                # A single colored projectile sprite may be orange/cyan. A trajectory spans many columns.
                require(len({x for x, _ in orange}) < 45 and cyan < 420, 'Stray maid overlay in ' + frame)
            else:
                require(len(orange) < 10 and cyan < 15, 'Stray trail or cone in ' + frame)


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--default-spread', action='store_true', help='Check the default off-axis launch as well as the cone')
    spread = parser.parse_args().default_spread
    straight = 'TRAIL spread' if spread else 'TRAIL straight'
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'correction-')
    if not spread:
        config = work / 'server/config'
        config.mkdir()
        (config / 'touhoulittlemaid-liequan-server.toml').write_text('PlayerGoheiSpreadDegrees = 0.0\n')
    install(work / 'server', cp, artifact)
    with server(work, cp, 'guided', port) as game:
        game.command('forceload add 0 0 31 47', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 31 79 47 stone', 'Successfully filled')
        game.command('fill 24 86 10 25 86 12 minecraft:stone', 'Successfully filled')
        game.command('fill 8 84 2 9 84 3 minecraft:stone', 'Successfully filled')
        game.command('fill 27 85 12 28 85 14 minecraft:stone', 'Successfully filled')
        game.command('time set midnight', 'time marker minecraft:midnight')
        with client_session(work, artifact, port, game, 'F3', probe='CorrectionProbe') as client:
            def act(*commands):
                for cmd in commands:
                    client.send(cmd)
                    client.expect('TLM_DEBUG done ' + re.escape(cmd) + '$', 20)

            def confirm_shots(count):
                # FIRE only confirms a client send. Wait for the frozen server to receive the full volley.
                for _ in range(20):
                    result = game.command('execute if entity @e[type=touhou_little_maid:danmaku]',
                                          r'Test passed\. Count: (\d+)|Test failed')
                    if result[1] is not None:
                        break
                require(result[1] == str(count), f'Expected {count} projectiles, got {result[0]}')

            game.command('tlm power set TlmTest 1', 'power point has changed')
            game.command('tick freeze', 'The game is frozen')
            for level in (0, 1, 2, 3, 4):
                pitch = -90 if level == 3 else 0
                key = 'sanae' if level in (1, 2) else 'hakurei'
                game.command(f'tp TlmTest 8.5 85 2.5 0 {pitch}', 'Teleported')
                enchant = '[minecraft:enchantments={"touhou_little_maid:trajectory_correction":%d}]' % level if level else ''
                game.command('item replace entity TlmTest weapon.mainhand with touhou_little_maid:' + key + '_gohei' + enchant,
                             'Replaced a slot')
                act('F3 true', f'FIRE {level} {pitch}')
                confirm_shots(1)
                if level == 4:
                    # Client cooldown ticks keep moving while the server advances the projectile.
                    client.send('SNAP hud_debug 0.15')
                step(game, 4)
                if level == 4:
                    client.expect(r'TLM_DEBUG done SNAP hud_debug 0\.15$', 15)
                    act('CONE 4 true full', 'SNAP correction_view')
                game.command('tp TlmTest 24.5 87 11.5 87 -2', 'Teleported')
                if level == 0:
                    act('CONE 0 false', 'TRAIL empty', 'SNAP ordinary')
                elif level == 4:
                    game.command('item replace entity TlmTest weapon.mainhand with minecraft:air', 'Replaced a slot')
                    act('CONE 4 true full', straight, 'SNAP correction', 'F3 false', 'CONE 4 false',
                        'TRAIL empty', 'SNAP correction_off', 'F3 true', 'TRAIL empty')
                    step(game, 13)
                    act('CONE 4 true end', 'TRAIL resume', 'HIDE', 'CONE 4 false', 'TRAIL empty',
                        'SNAP correction_hidden', 'HIDE', 'TRAIL empty', 'TRAIL stress')
                else:
                    act(f'CONE {level} true ' + ('vertical' if pitch else 'full'), straight)
                step(game, 26)
                require(game.command('execute if entity @e[type=touhou_little_maid:danmaku]', 'Test failed|Test passed')[0]
                        == 'Test failed', 'Lingering bullet')
            require(entity_data_for(game, 'TlmTest', POWER) == '0.5f', 'Wrong debit for five shots')
            act('TRAIL expired')
            game.command('fill 24 86 10 25 86 12 air', 'Successfully filled')
            game.command('fill 0 79 15 18 79 32 air', 'Successfully filled')
            game.command('time set 23150', 'Set minecraft:overworld to .* tick')
            game.command('difficulty normal', 'difficulty has been set')
            game.command('summon creeper 8.5 84 13.75 {Tags:["aim"],NoAI:1b,NoGravity:1b,PersistenceRequired:1b}',
                         'Summoned new')
            game.command('tp TlmTest 8.5 85 2.5 0 0', 'Teleported')
            guided = 'touhou_little_maid:hakurei_gohei[minecraft:enchantments={"touhou_little_maid:trajectory_correction":4}]'
            game.command('item replace entity TlmTest weapon.mainhand with ' + guided, 'Replaced a slot')
            act('FIRE 4 0')
            confirm_shots(1)
            step(game, 6)
            game.command('tp TlmTest 27.5 86 13.5 89 4', 'Teleported')
            game.command('item replace entity TlmTest weapon.mainhand with minecraft:air', 'Replaced a slot')
            game.command('fill 8 84 2 9 84 3 air', 'Successfully filled')
            act('CONE 4 true full', 'TRAIL turn', 'SNAP correction_turn')
            step(game, 4)
            act('TRAIL fading', 'TRAIL expired')
            health = entity_data_for(game, '@e[tag=aim,limit=1]', 'Health')
            require(float(health.removesuffix('f')) < 20, 'Guided shot missed ' + health)
            require(entity_data_for(game, 'TlmTest', POWER) == '0.4f', 'Guided shot cost')
            game.command('kill @e[tag=aim]', 'Killed|No entity was found')
            for mode in ('plain', 'bare', 'other', 'visual', 'swapped'):
                guide(game, mode)
                confirm_shots(1)
                step(game, 9)
                if mode != 'visual':
                    act('CONE 0 false', 'TRAIL empty', 'SNAP correction_maid_' + mode)
                else:
                    act('CONE 4 true maid', 'TRAIL turn', 'SNAP correction_maid', 'F3 false', 'CONE 4 false',
                        'TRAIL empty', 'F3 true', 'CONE 4 true maid')
                guide(game, 'release')
                step(game, 2)
                act('TRAIL expired')
            require(entity_data_for(game, 'TlmTest', POWER) == '0.4f', 'A maid shot spent player power')
            game.command('difficulty peaceful', 'difficulty has been set')
            game.command('fill 8 84 2 9 84 3 stone', 'Successfully filled')
            game.command('tp TlmTest 8.5 85 2.5 0 0', 'Teleported')
            multi = ('touhou_little_maid:hakurei_gohei[minecraft:enchantments='
                     '{"touhou_little_maid:trajectory_correction":4,"minecraft:multishot":1}]')
            game.command('item replace entity TlmTest weapon.mainhand with ' + multi, 'Replaced a slot')
            act('F3 false', 'FIRE 4 0')
            confirm_shots(3)
            step(game, 3)
            act('F3 true', 'TRAIL empty')
            step(game, 5)
            # Look down across the three bullets so the side trajectories do not overlap on screen.
            game.command('setblock 25 98 15 stone', 'Changed the block')
            game.command('tp TlmTest 25.5 99 15.5 84 40', 'Teleported')
            game.command('item replace entity TlmTest weapon.mainhand with minecraft:air', 'Replaced a slot')
            act('VOLLEY', 'SNAP correction_volley')
            require(entity_data_for(game, 'TlmTest', POWER) == '0.3f', 'Multishot cost')
            game.command('execute in minecraft:the_nether run tp TlmTest 8 100 8', 'Teleported')
            game.command('tick unfreeze', 'The game is running normally')
            act('NETHER', 'F3 false')
    pixels(work / 'f3/screenshots')
    for line in (work / 'f3.log').read_text().splitlines():
        if re.search(r'TLM_DEBUG (level=|trail=|stress |volley )', line):
            print(line.split('TLM_DEBUG ', 1)[1])
    print('PASS real F3 on/off, both gohei, levels I-IV, ordinary, switched hand, vertical, range clipping,'
          ' trails, turn, hit, F1, same maid off/bare/quick/IV/swapped, fade, budgets, multishot, dimension change')


if __name__ == '__main__':
    run()
