"""Exercise live edits and recall of unloaded and stored maids through real save boundaries."""
import argparse
import shutil

from pack_fixture import stage_work_mods
from smoke import build_probe, prepare_entity_chunk, prepare_server, require, server, verify


def probe(game, name):
    match = game.command('tlm_archive_' + name, 'TLM_PROBE (PASS|FAIL).*')
    require(match[1] == 'PASS', match[0])


def run(*, lithium=False):
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'archive-')
    directory = work / 'server'
    stage_work_mods(directory / 'mods', sample=False, lithium=lithium)
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'MaidArchiveProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/archive.jar')
    with server(work, cp, 'online', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        probe(game, 'online')
        game.command('forceload add 2050 2050', 'to be force loaded')
        prepare_entity_chunk(game, pos='2050 80 2050')
        game.command('summon touhou_little_maid:maid 2050 80 2050 {NoAI:1b,NoGravity:1b,PersistenceRequired:1b,'
                     'UUID:[I;0,0,0,82124],Owner:[I;0,0,0,82123],'
                     'MaidInventory:{stacks:[{id:"minecraft:diamond",count:13}]}}', 'Summoned new')
        for uid in (82125, 82126):
            game.command('summon touhou_little_maid:maid 2050 80 2050 {NoAI:1b,NoGravity:1b,PersistenceRequired:1b,'
                         'UUID:[I;0,0,0,' + str(uid) + '],Owner:[I;0,0,0,82123],'
                         'MaidInventory:{stacks:[{id:"minecraft:diamond",count:14}]}}', 'Summoned new')
        game.command('kill @e[type=touhou_little_maid:maid,nbt={UUID:[I;0,0,0,82126]}]', 'Killed')
        game.command('tick sprint 60', 'Sprint completed')
        game.command('forceload remove 2050 2050', 'Unmarked chunk')
        game.command('tick sprint 500', 'Sprint completed')
    with server(work, cp, 'offline', port) as game:
        prepare_entity_chunk(game)
        probe(game, 'offline')
        game.command('forceload add 2050 2050', 'to be force loaded')
        prepare_entity_chunk(game, pos='2050 80 2050')
        probe(game, 'verify')
    with server(work, cp, 'check', port) as game:
        prepare_entity_chunk(game)
        probe(game, 'verify')
    print('PASS archive edits, policies, concurrent recall, offline claims, purge, old items, same-name and unloaded graves, generation persistence')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--lithium', action='store_true')
    run(lithium=parser.parse_args().lithium)
