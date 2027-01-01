"""Regression for missing mod IDs, malformed components and merged experience orbs."""
import json
import shutil

from smoke import (MAID, build_probe, entity_data, prepare_entity_chunk, prepare_server, require, server, verify)


def inspect(game):
    for key, size, retained in (('MaidInventory', 36, 4), ('MaidBaubleInventory', 30, 2),
                                 ('MaidTaskInventory', 9, 3), ('MaidHideInventory', 1, None)):
        entries = entity_data(game, key + '.stacks')
        require('gone_mod' not in entries and entries.count('id: ') == (0 if retained is None else 1), entries)
        require(entity_data(game, key + f'.stacks[{size-1}]') == '{}', 'Wrong capacity for ' + key)
        if retained is not None:
            item = 'mute_bauble' if key == 'MaidBaubleInventory' else 'diamond'
            require(item in entity_data(game, key + f'.stacks[{retained}]'), 'Shifted stack ' + key)
    jobs = entity_data(game, 'CookingJobs')
    require(jobs.count('recipe: ') == 1 and jobs.count('minecraft:test_ok') == 2 and 'invalid' not in jobs
            and 'gone_mod' not in jobs and jobs.count('diamond') == 2, jobs)
    slots = entity_data(game, 'MaidBackpackState.furnace.Items')
    require(slots.count('id: ') == 1 and 'Slot: 2' in slots and 'gold_ingot' in slots, slots)


def run():
    artifact = verify()
    root, port, cp = prepare_server(artifact, 'recovery-')
    directory = root / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'InventoryRecoveryProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/recovery.jar')
    with server(root, cp, 'recover', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        repair = game.command('tlm_repair', 'TLM_REPAIR (passed|failed.*)|An unexpected error occurred')
        require(repair[1] == 'passed', repair[0])
        missing = {'id': 'gone_mod:missing', 'count': 1}
        bad = {'id': 'minecraft:iron_sword', 'components': {'minecraft:damage': 'invalid'}}
        lost = {'id': 'minecraft:coal', 'components': {'gone_mod:old': 1}}
        diamond = {'id': 'minecraft:diamond', 'count': 5}
        job = {'slot': 0, 'dimension': 'minecraft:overworld', 'pos': [8, 80, 9], 'recipe': 'minecraft:test_ok',
               'plan': [{'id': 'minecraft:diamond'}], 'reserve': [missing, bad, {'id': 'minecraft:diamond'}]}
        data = {'Tags': ['tlm_test'], 'NoAI': True, 'PersistenceRequired': True, 'NoGravity': True,
                'CookingJobs': [dict(job, slot=1, plan=[missing]), dict(job, slot=2, plan=[bad]),
                                dict(job, slot=3, added=42), dict(job, slot=4, recipe=' Bad:id'),
                                dict(job, slot=5, recipe=''), job],
                'MaidInventory': {'stacks': [missing, {}, bad, lost, diamond]},
                'MaidBaubleInventory': {'stacks': [bad, missing, {'id': 'touhou_little_maid:mute_bauble'}]},
                'MaidTaskInventory': {'stacks': [missing, bad, {}, diamond] + [{}] * 5 + [diamond]},
                'MaidHideInventory': {'stacks': [lost]},
                'fabric:attachments': {'touhou_little_maid:backpack': {'type': 'touhou_little_maid:furnace_backpack'}},
                'MaidBackpackState': {'furnace': {'Items': [dict(missing, Slot=0), dict(bad, Slot=1),
                                                          {'id': 'minecraft:gold_ingot', 'Slot': 2},
                                                          dict(diamond, Slot=55)]}}}
        game.command('summon touhou_little_maid:maid 8 80 8 ' + json.dumps(data), 'Summoned new')
        inspect(game)
        uuid = entity_data(game, 'UUID')
    with server(root, cp, 'restart', port) as game:
        prepare_entity_chunk(game)
        require(entity_data(game, 'UUID') == uuid, 'Maid changed on restart')
        inspect(game)
        game.command('data merge entity ' + MAID + ' {MaidInventory:{stacks:[]},MaidBaubleInventory:{stacks:[]}}',
                     'Modified entity data')
        for key in ('MaidInventory', 'MaidBaubleInventory'):
            require('id:' not in entity_data(game, key + '.stacks'), 'Retained deleted item')
    print('PASS inventory: per-slot recovery, fixed sizes, utility inventory, cooking jobs, restart, XP, P, random single-item mending, active hands, work grip and broken bauble')


if __name__ == '__main__':
    run()
