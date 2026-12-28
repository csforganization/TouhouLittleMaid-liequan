"""Capture real gohei cooldowns in one Xvfb client. The long interval is local to this disposable server."""
import re

from PIL import Image
from smoke import POWER, client_session, entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify

MOD = 'touhou_little_maid:'
HAKUREI = MOD + 'hakurei_gohei'
SANAE = MOD + 'sanae_gohei'


def pixels(directory):
    def frame(name):
        with Image.open(directory / ('hud_' + name + '.png')) as image:
            require(image.size == (960, 720), f'Unexpected resolution {image.size}')
            return image.convert('RGB')

    # At 2x GUI scale, sample just inside the native sword sprite and the icon's top edge.
    # The concrete wall is deliberately blue, with very little red behind the crosshair.
    def bar(image, y=380):
        return sum(image.getpixel((x, y))[0] >= 100 for x in range(464, 496, 2))

    def icon(image, x, y=682):
        return sum(image.getpixel((i, y)) == (101, 235, 255) for i in range(x, x + 26, 2))

    def check_icons(image, positions):
        widths = [icon(image, x, y) for x, y in positions]
        require(min(widths) > 0 and len(set(widths)) == 1, f'Inconsistent gohei icons {widths}')
        return widths[0]

    prev_bar = prev_icon = 0
    for name in ('early', 'half', 'late'):
        image = frame(name)
        width = bar(image)
        item = check_icons(image, [(250, 682), (308, 682), (348, 682)])
        require(prev_bar < width <= 16 and prev_icon < item <= 13, f'Progress stalled at {name}')
        require(abs(width / 17 - item / 14) < 0.09 and not icon(image, 388), 'Wrong progress or sword decorated')
        prev_bar, prev_icon = width, item
        print(name, 'crosshair', width, 'item', item, 'across three stacks')
    for name in ('ready', 'failed', 'hidden'):
        image = frame(name)
        require(not bar(image) and not any(icon(image, x) for x in (250, 308, 348)), f'Unexpected bar: {name}')
    for name in ('offhand', 'sword', 'third', 'swap_before'):
        image = frame(name)
        check_icons(image, [(250, 682), (348, 682)])
        require(not icon(image, 308), f'Sword marked: {name}')
    require(bar(frame('offhand')) > 0 and bar(frame('sword')) > 0 and bar(frame('sword'), 392) > 0,
            'Missing offhand or separate melee bar')
    require(not bar(frame('third')), 'Crosshair visible in third person')
    for name in ('option_off', 'option_hotbar'):
        require(bar(frame(name)) > 0 and not bar(frame(name), 392), 'Wrong attack indicator offset')
    check_icons(frame('inventory'), [(462, 318), (324, 362), (360, 478)])
    require(bar(frame('swap_after')) > bar(frame('swap_before')) > 0, 'Cooldown reset on hand switch')
    after = check_icons(frame('swap_after'), [(308, 682), (348, 682)])
    require(not bar(frame('empty')) and icon(frame('empty'), 348) > after, 'Unequipped state')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'gohei-hud-')
    config = work / 'server/config'
    config.mkdir()
    (config / 'touhoulittlemaid-liequan-server.toml').write_text('PlayerGoheiIntervalTicks = 100\n')
    with server(work, cp, 'shots', port) as game:
        game.command('forceload add 0 0 31 31', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 31 79 31 stone', 'Successfully filled')
        game.command('fill 0 80 16 25 91 16 minecraft:blue_concrete', 'Successfully filled')
        game.command('time set noon', 'time marker minecraft:noon')
        with client_session(work, artifact, port, game, 'Hud', probe='CorrectionProbe') as client:
            def act(*commands):
                for cmd in commands:
                    client.send(cmd)
                    client.expect('TLM_DEBUG done ' + re.escape(cmd) + '$', 18)

            def place(slot, item):
                game.command('item replace entity TlmTest ' + slot + ' with ' + item, 'Replaced a slot')

            game.command('tp TlmTest 8.5 80 4.5 0 0', 'Teleported')
            place('weapon.mainhand', HAKUREI)
            place('weapon.offhand', SANAE + '[minecraft:enchantments={"minecraft:quick_charge":2}]')
            place('hotbar.1', SANAE)
            place('hotbar.2', 'minecraft:iron_sword')
            place('inventory.0', HAKUREI)
            game.command('tlm power set TlmTest 0', 'power point has changed')
            act('HUD', 'USE MAIN_HAND', 'SNAP hud_failed 0')
            game.command('tlm power set TlmTest 1', 'power point has changed')
            act('USE MAIN_HAND', 'SNAP hud_early 0.22', 'SNAP hud_half 0.50', 'SNAP hud_late 0.78',
                'READY', 'SNAP hud_ready 0')
            require(entity_data_for(game, 'TlmTest', POWER) == '0.9f', 'Main-hand debit')
            place('weapon.mainhand', 'minecraft:iron_sword')
            act('READY', 'USE OFF_HAND', 'SNAP hud_offhand 0.22', 'MELEE', 'SNAP hud_sword 0.25',
                'INVENTORY', 'SNAP hud_inventory 0.45', 'CLOSE', 'HIDE', 'SNAP hud_hidden 0.55',
                'HIDE', 'CAMERA THIRD_PERSON_BACK', 'SNAP hud_third 0.68', 'CAMERA FIRST_PERSON', 'READY')
            require(entity_data_for(game, 'TlmTest', POWER) == '0.8f', 'Offhand debit')
            act('INDICATOR OFF', 'USE OFF_HAND', 'SNAP hud_swap_before 0.18')
            place('weapon.offhand', 'minecraft:air')
            place('weapon.mainhand', HAKUREI)
            act('SNAP hud_swap_after 0.46', 'MELEE', 'SNAP hud_option_off 0.48',
                'INDICATOR HOTBAR', 'MELEE', 'SNAP hud_option_hotbar 0.55')
            place('weapon.mainhand', 'minecraft:air')
            act('SNAP hud_empty 0.75', 'READY')
            game.command('tp TlmTest 28.5 80 4.5 0 0', 'Teleported')
            act('SPRINT')
    pixels(work / 'hud/screenshots')
    print('PASS gohei HUD, inventory, both hands, sword, no power, camera, F1 and switching stacks')


if __name__ == '__main__':
    run()
