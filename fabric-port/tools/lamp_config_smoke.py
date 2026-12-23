"""A remote server's lamp settings, not the client's defaults, must govern both displays."""

from beacon_smoke import place, state
from jade_smoke import JADE, view
from smoke import client_session, prepare_entity_chunk, prepare_server, require, server, verify
from utility_smoke import step


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'compat-', JADE)
    cfg = work / 'server/config/touhoulittlemaid-liequan-common.toml'
    cfg.parent.mkdir()
    cfg.write_text('[misc]\nShrineLampEffectCost = 112.5\nShrineLampMaxStorage = 10.0\n')
    with server(work, cp, 'setup', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
        game.command('tick freeze', 'The game is frozen')
        place(game, 3, 5.25, 0)
        step(game, 160)
        require(state(game, 3) == (5.0, 0, 0), 'Server did not charge exactly 2 times 0.125')
        game.command('data merge block 3 81 8 {PotionIndex:-1}', 'Modified block data')
    with server(work, cp, 'view', port) as game:
        prepare_entity_chunk(game)
        require(state(game, 3) == (5.0, -1, 0), 'Lost balance')
        with client_session(work, artifact, port, game, 'CHECKS', extras=JADE, probe='JadeProbe') as client:
            off = view(game, client, 'joined', '3.5 80 11.5 180 0', '3,81,8')
            require('存储P点：5.00' in off and '消耗P点：0.00/小时' in off, off)
            game.command('tick freeze', 'The game is frozen')
            game.command('data merge block 3 81 8 {PotionIndex:0}', 'Modified block data')
            on = view(game, client, 'active', None, '3,81,8')
            client.send('open')
            gui = client.expect(r'TLM_JADE gui cost=([.\d]+) capacity=([.\d]+) stored=([.\d]+)')
            require((client.cwd / 'screenshots/config.png').is_file(), 'No lamp screen')
            require(state(game, 3) == (5.0, 0, 0), 'Changed while frozen')
        game.expect('TlmTest left the game')
    require('消耗P点：112.50/小时' in on and tuple(map(float, gui.groups())) == (112.5, 10.0, 5.0),
            f'Expected 112.50/h, 10 max, 5 stored: {on} / {gui[0]}')
    print('PASS: remote cost and capacity in Jade and lamp screen')


if __name__ == '__main__':
    run()
