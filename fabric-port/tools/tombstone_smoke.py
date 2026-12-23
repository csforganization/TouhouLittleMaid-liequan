"""Verify death handoff, event cancellation and an occupied grave UUID on a disposable dedicated server."""

import json
import shutil
import subprocess

from backup_smoke import EQUIPMENT, INVENTORY, check_markers, identifier, set_inventory
from smoke import (MAID, ROOT, build_probe, check_test_space, entity_data_for, prepare_entity_chunk, prepare_server,
                   require, server, verify)
from storage_transfer import FILM_ITEM, MAIDS, TOMBS, count


def position(n):
    row, column = divmod(n - 1, 8)
    return 2 * column + 1, 80, 8 + 2 * row


def fixture(game, n, tag):
    maid, owner = (f'[I; 0, 0, 0, {base + n}]' for base in (4200, 4100))
    x, y, z = position(n)
    game.command(f'summon touhou_little_maid:maid {x}.5 {y} {z}.5 '
                 f'{{Tags:["tlm_test","tlm_tomb_probe","{tag}"],NoAI:1b,PersistenceRequired:1b,'
                 f'UUID:{maid},Owner:{owner}}}', 'Summoned new')
    set_inventory(game)
    data = game.command(f'data get entity {MAID}', r'has the following entity data: (.*)')[1]
    check_markers(data)
    require(f'UUID: {maid}' in data and f'Owner: {owner}' in data, 'Wrong maid or owner')
    game.command(f'tag {MAID} remove tlm_test', 'Removed tag')
    return maid, owner


def owned_grave(owner):
    return '@e[type=touhou_little_maid:tombstone,nbt={OwnerId:' + owner + '}]'


def loot(conflict):
    stacks = [*INVENTORY.values(), *EQUIPMENT.values(), (FILM_ITEM, 1)]
    if conflict:
        stacks.append(('minecraft:gold_ingot', 9))
    return stacks


def inspect_grave(game, subject, conflict, problems):
    maid, owner = subject
    target = owned_grave(owner)
    total = count(game, target)
    if total != 1:
        problems.append(f'{maid} has {total} tombs')
        return None
    target = target[:-1] + ',limit=1]'
    grave = entity_data_for(game, target, 'UUID')
    path = 'TombstoneItems.stacks'
    data = entity_data_for(game, target, path)
    require('MaidTombstoneHandled' not in data, 'Death marker leaked into film')
    film = path + '[{id:"' + FILM_ITEM + '"}].components."touhou_little_maid:maid_info".'
    require(grave != maid and entity_data_for(game, target, film + 'UUID') == maid
            and entity_data_for(game, target, film + 'Owner') == owner, 'Wrong film or grave identity')
    missing = []
    for item, amount in loot(conflict):
        key = path + '[{id:"' + item + '"}].count'
        if data.count(f'id: "{item}"') != 1 or entity_data_for(game, target, key) != str(amount):
            missing.append(item)
    print('GRAVE', identifier(maid), 'tomb=', identifier(grave), 'bad stacks=', missing)
    if missing:
        problems.append(f'{maid} missing or duplicated: {missing}')
    return grave


def check_save(work, cases, deliveries, graves, conflicts, *, dying=None):
    check_test_space()
    expected = []
    for subject, grave in zip(deliveries, graves, strict=True):
        require(grave is not None, f'Missing grave for {subject}')
        expected.append(dict(maid=identifier(subject[0]), owner=identifier(subject[1]), grave=identifier(grave),
                             pos=position(cases.index(subject) + 1), items=dict(loot(subject in conflicts)),
                             dying=subject == dying))
    subprocess.run(['java', '-Xmx256m', '-XX:-UsePerfData', f'-Djava.io.tmpdir={work}', '-cp', '*',
                    str(ROOT / 'tools/CheckTombIndex.java'), json.dumps(expected)], cwd=work, check=True, timeout=45)


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'tombstone-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'TombstoneSpawnProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/tombstone-probe.jar')
    problems = []
    with server(work, cp, 'death', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
        tags = ['tlm_plain', 'tlm_cancel', 'tlm_conflict', 'tlm_conflict', 'tlm_discard', 'tlm_preplaced',
                'tlm_reenter', 'tlm_film_reenter', 'tlm_custom', 'tlm_hidden']
        cases = [fixture(game, i, tag) for i, tag in enumerate(tags, 1)]
        control, canceled, live, restart, discarded, preplaced, reentrant, film, custom, hidden = cases
        deliveries = (control, live, preplaced, reentrant, film, custom, hidden, restart)
        conflicts = (live, restart, hidden)
        game.command('tick freeze', 'The game is frozen')
        for maid, _ in (control, canceled, live, discarded, preplaced, reentrant, film, custom, hidden):
            game.command('kill ' + identifier(maid), 'Killed')
        totals = {tag: count(game, owned_grave(owner)) for tag, (maid, owner) in zip(tags, cases) if maid != restart[0]}
        expected = {tag: int(tag not in ('tlm_cancel', 'tlm_discard')) for tag in totals}
        require(count(game, TOMBS) == 7 and totals == expected, f'Wrong grave count before end of death animation: {totals}')
        game.command('tick unfreeze', 'The game is running normally')
        game.command('tick sprint 30', 'Sprint completed')
        require(count(game, MAIDS) == 1 and count(game, '@e[type=minecraft:item]') == 0, 'Bad death or loose item')
        graves = [inspect_grave(game, subject, subject in conflicts, problems) for subject in deliveries[:-1]]
        ids = dict(zip(deliveries[:-1], graves))
        require(ids[preplaced] == '[I; 0, 0, 0, 5100]' and ids[custom] == '[I; 0, 0, 0, 5101]'
                and ids[hidden] != '[I; 0, 0, 0, 5102]', 'Reassigned a valid UUID or kept an occupied one')
        require(count(game, TOMBS) == sum(g is not None for g in graves), 'Canceled or duplicate tomb')
        game.command('tick freeze', 'The game is frozen')
        game.command('kill ' + identifier(restart[0]), 'Killed')
        graves.append(inspect_grave(game, restart, True, problems))
    check_save(work, cases, deliveries, graves, conflicts, dying=restart)
    with server(work, cp, 'restart', port) as game:
        prepare_entity_chunk(game)
        game.command('tick sprint 30', 'Sprint completed')
        require(count(game, MAIDS) == count(game, '@e[type=minecraft:item]') == 0, 'Maid or loose item after restart')
        restored = [inspect_grave(game, subject, subject in conflicts, problems) for subject in deliveries]
        require(restored == graves and count(game, TOMBS) == sum(g is not None for g in restored),
                'Changed, canceled or duplicate grave on restart')
    check_save(work, cases, deliveries, restored, conflicts)
    logs = (work / 'death.log').read_text() + (work / 'restart.log').read_text()
    require(logs.count('TLM_FILM_REMOVE maid=' + identifier(film[0])) == 1, 'Missing film event reentry')
    require(logs.count('TLM_HIDDEN_ID ') == 1, 'Missing hidden UUID collision')
    for maid, _ in cases:
        events = [s.split('TLM_TOMB_EVENT ')[1] for s in logs.splitlines()
                  if 'TLM_TOMB_EVENT maid=' + identifier(maid) in s]
        print('EVENTS', events)
        if len(events) != 1 or 'filled=8 ' not in events[0]:
            problems.append(f'{maid} expected one filled event, got {len(events)}')
    require(logs.count(' conflict=true canceled=false') == 2 and logs.count(' conflict=false canceled=true') == 1,
            'Collision or cancellation input not exercised')
    require(not problems, '; '.join(problems))
    require('Could not place tombstone' not in logs and 'UUID of added entity already exists: EntityTombstone' not in logs,
            'Duplicate admission or unresolved delivery failure')
    print('PASS: normal, canceled, discarded, preplaced, custom and two reentrant controls; '
          'two visible and one hidden UUID collisions; exact loot, film and index across restart')


if __name__ == '__main__':
    run()
