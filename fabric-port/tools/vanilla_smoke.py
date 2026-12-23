"""Exercise all four cosmetic toggles on one private client. No writes to a user instance."""
import tomllib

from compat_smoke import CLOTH, MENU
from smoke import client_session, entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify


def settings(directory):
    config = directory / 'config/touhoulittlemaid-liequan-common.toml'
    options = tomllib.loads(config.read_text())['vanilla']
    keys = ('ReplaceSlimeModel', 'ReplaceXPTexture', 'ReplaceTotemTexture', 'ReplaceXPBottleTexture')
    require(set(keys) == options.keys(), f'Unexpected settings: {options}')
    return ''.join(str(int(options[key])) for key in keys)


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'compat-')
    with server(work, cp, 'cosmetics', port) as game:
        require(settings(game.cwd) == '1111', 'Wrong server defaults')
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
            for mask in ('1111', '0000', '1010', '1010', '0101', '1111'):
                client.expect('TLM_VANILLA mask=' + mask + ' .*', 120)
                require(settings(client.cwd) == mask and settings(game.cwd) == '1111', 'Config not saved locally')
            client.expect('TLM_TEST vanilla verified')
            for name in ('on', 'settings', 'off', 'mixed', 'reloaded', 'inverse', 'reset'):
                require((client.cwd / 'screenshots' / (name + '.png')).is_file(), name)
            for slot, key in enumerate(('totem_of_undying', 'experience_bottle'), 1):
                require(entity_data_for(game, 'TlmTest', f'Inventory[{{Slot:{slot}b}}].id') == f'"minecraft:{key}"', key)
    print('PASS: 4 local toggles, 6 live views, two cube sizes, two orb icons, item models and reload')


if __name__ == '__main__':
    run()
