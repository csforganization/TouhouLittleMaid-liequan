"""Old enabled settings, original rendering and user resource packs on one isolated client."""
import json
import tomllib

from compat_smoke import CLOTH, MENU
from smoke import client_session, entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify


CONFIG = 'config/touhoulittlemaid-liequan-common.toml'


def settings(directory, compass):
    options = tomllib.loads((directory / CONFIG).read_text())
    require('vanilla' not in options and options['render']['EnableCompassTip'] is compass,
            'Removed category retained or unrelated render settings changed')


def old_client(directory, defaults):
    config = directory / CONFIG
    config.parent.mkdir(parents=True)
    old = defaults.replace('EnableCompassTip = true', 'EnableCompassTip = false')
    require(defaults != old, 'Missing control setting')
    config.write_text(old + '\n[vanilla]\nReplaceSlimeModel = true\nReplaceXPTexture = true\n'
                      'ReplaceTotemTexture = true\nReplaceXPBottleTexture = true\n')
    root = directory / 'resourcepacks/vanilla-control'
    items = root / 'assets/minecraft/items'
    items.mkdir(parents=True)
    (root / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'control', 'min_format': 88, 'max_format': 88}}))
    for original, control in [('totem_of_undying', 'emerald'), ('experience_bottle', 'gold_ingot')]:
        (items / (original + '.json')).write_text(json.dumps({
            'model': {'type': 'minecraft:model', 'model': 'minecraft:item/' + control}}))


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'compat-')
    with server(work, cp, 'cosmetics', port) as game:
        settings(game.cwd, True)
        old_client(work / 'vanilla', (game.cwd / CONFIG).read_text())
        game.command('difficulty normal', 'difficulty has been set to Normal')
        game.send('time set noon')
        game.send('forceload add 8 8')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 minecraft:smooth_stone', 'Successfully filled')
        game.command('tick freeze', 'The game is frozen')
        for kind, pos, data in [('slime', '6.8 80 6.5', 'Size:1'), ('magma_cube', '10.2 80 6.5', 'Size:2'),
                                ('experience_orb', '8.1 81.2 8', 'Value:1'), ('experience_orb', '8.9 81.2 8', 'Value:2477')]:
            game.command(f'summon minecraft:{kind} {pos} ' + '{NoAI:1b,NoGravity:1b,PersistenceRequired:1b,' + data + '}', 'Summoned new')
        with client_session(work, artifact, port, game, 'VANILLA', extras=(CLOTH, MENU), probe='VanillaProbe') as client:
            game.command('tp TlmTest 8.5 80 12 180 8', 'Teleported')
            for slot, key in enumerate(('totem_of_undying', 'experience_bottle'), 1):
                game.command(f'item replace entity TlmTest hotbar.{slot} with minecraft:{key}', 'Replaced')
            client.expect('TLM_TEST vanilla verified', 120)
            settings(client.cwd, False)
            settings(game.cwd, True)
            for name in ('original', 'settings', 'pack', 'reloaded'):
                require((client.cwd / 'screenshots' / (name + '.png')).is_file(), name)
            for slot, key in enumerate(('totem_of_undying', 'experience_bottle'), 1):
                require(entity_data_for(game, 'TlmTest', f'Inventory[{{Slot:{slot}b}}].id') == f'"minecraft:{key}"', key)
    print('PASS: old toggles removed, compass setting kept, two original cube models and orb icons, '
          'unmodified components, GUI, hand and ground model overrides and pack removal')


if __name__ == '__main__':
    run()
