"""Verify the bounded chess history on actual block entities across a dedicated-server restart."""

import json
import shutil

from smoke import build_probe, prepare_server, require, server, verify


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'board-history-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'BoardHistoryProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/history-probe.jar')
    for stage in ('prepare', 'resume'):
        with server(work, cp, stage, port) as game:
            if stage == 'prepare':
                game.command('forceload add 8 8', 'to be force loaded')
            game.command('tick sprint 100', 'Sprint completed')
            if stage == 'prepare':
                for x, kind, fen in [(4, 'wchess', 'n6k/8/8/8/8/8/8/N6K w - -'),
                                     (8, 'cchess', 'n4k3/9/9/9/9/9/9/9/9/3K4N w'),
                                     (12, 'wchess', 'k7/8/2K5/1Q6/8/8/8/8 w - -')]:
                    for z in (4, 8, 12) if x != 12 else (4, 8):
                        tag = '' if z == 12 else '{ChessData:' + json.dumps(fen) + '}'
                        game.command(f'setblock {x} 80 {z} touhou_little_maid:{kind}' + tag, 'Changed the block')
            game.send('tlm_history_' + stage)
            for _ in range(5):
                result = game.expect(r'TLM_BOARD_HISTORY .*|TLM_HISTORY FAIL .*|Unexpected error|Command failed')
                require(result[0].startswith('TLM_BOARD_HISTORY '), f'{result[0]}; inspect {game.log}')
            game.expect('TLM_HISTORY PASS ' + stage)
    print('PASS: two repetitions, two move limits, Qb6/Qb7, history omission, old/malformed data, pawn and capture')


if __name__ == '__main__':
    run()
