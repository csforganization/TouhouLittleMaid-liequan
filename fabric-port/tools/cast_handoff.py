"""Admission refusal, late removal and callback interruption. No client launch."""
import shutil

from fishing_ai import install_table, pool
from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify
from task_smoke import match


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tasks-')
    directory = work / 'server'
    install_table(directory)
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'CastHandoffProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/handoff-probe.jar')
    with server(work, cp, 'handoff', port) as game:
        game.command('tick freeze', 'The game is frozen')
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 74 0 15 79 15 stone', 'Successfully filled')
        pool(game, 8, False)
        result = game.command('tlm_cast_handoff', 'TLM_HANDOFF (done|failed$)|Unexpected error|Command failed')
        require(result[1] == 'done', str(game.log))
        require(not match(game, 'entity @e[type=touhou_little_maid:fishing_hook]'), 'Abandoned cast')
    print('PASS: refused admission, retry, late cleanup and callback interruptions')


if __name__ == '__main__':
    run()
