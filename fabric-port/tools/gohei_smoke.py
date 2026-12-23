"""Check both gohei and the vanilla crossbow on an isolated, packaged Fabric server."""

import shutil

from smoke import build_probe, prepare_server, require, server, verify


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'gohei-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'GoheiProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/gohei-probe.jar')
    with server(work, cp, 'gohei', port) as game:
        game.command('forceload add 8 8', 'to be force loaded')
        game.command('tick sprint 40', 'Sprint completed')
        # A single-layer 'outline' also fills the centre, blocking the power transmitters.
        game.command('fill 6 80 6 10 80 10 bookshelf', 'Successfully filled 25 block')
        game.command('fill 7 80 7 9 80 9 air', 'Successfully filled 9 block')
        game.command('setblock 8 80 6 air', 'Changed the block')
        game.command('setblock 8 80 8 enchanting_table', 'Changed the block')
        for stage in ('startup', 'reload'):
            if stage == 'reload':
                game.command('reload', r'Loaded \d+ advancements')
            game.send('tlm_test_gohei')
            items = ('touhou_little_maid:hakurei_gohei', 'touhou_little_maid:sanae_gohei', 'minecraft:crossbow')
            for item in items:
                game.expect(f'TLM_GOHEI {item} .*')
            for item in items:
                for prefix in ('TLM_ANVIL', 'TLM_TABLE'):
                    game.expect(f'{prefix} {item} .*')
            result = game.expect(r'TLM_GOHEI result=(true|false) .*')
            require(result[1] == 'true', f'{stage}: unexpected enchantment pool or cost; see {game.log}')
    print('PASS: both gohei and vanilla crossbow costs, candidates, seeded selections and book merges before/after reload')


if __name__ == '__main__':
    run()
