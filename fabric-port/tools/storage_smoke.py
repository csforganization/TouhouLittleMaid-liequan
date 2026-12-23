"""Exercise reversible storage and resurrection against the universal JAR on a new temporary server."""

from advancement_checks import SHRINE as SHRINE_PROGRESS, progression
from smoke import (EXPERIENCE, HAND, MAID, MAID_COUNT, TOMB, TestClients, client_session, entity_data, entity_data_for,
                   inventory_count, prepare_entity_chunk, prepare_server, require, server, verify)
from sound_profile_smoke import VOICE, profile_tag

SHRINE = '8 80 8'
FILM = 'StorageItem.stacks[0]'
INFO = 'components."touhou_little_maid:maid_info"'
PACK = 'touhou_little_maid'


def conflict(game, uid):
    game.command('summon minecraft:armor_stand 12 80 12 {Tags:["tlm_conflict"],UUID:' + uid + '}', 'Summoned new')
    require(entity_data_for(game, '@e[type=minecraft:armor_stand,tag=tlm_conflict,limit=1]', 'UUID') == uid,
            'The conflict fixture did not reserve the stored UUID')


def retry(game):
    game.command('kill @e[type=minecraft:armor_stand,tag=tlm_conflict]', 'Killed')
    game.command('tick sprint 30', 'Sprint completed')


def identity(game, uid, owner, xp):
    count = game.command('execute if entity @e[type=touhou_little_maid:maid]', r'Test passed. Count: (\d+)|Test failed')[1]
    require(count == '1' and entity_data(game, 'UUID') == uid and entity_data(game, 'Owner') == owner,
            'Wrong number, UUID or owner after release')
    require(entity_data(game, EXPERIENCE) == str(xp), 'Wrong XP after release')
    require(entity_data(game, VOICE) == f'"{PACK}"', 'Wrong voice after release')
    require(entity_data_for(game, 'TlmTest', MAID_COUNT) == '1', 'Restoration changed maid count')
    if xp:
        require(entity_data(game, 'MaidInventory.stacks[{id:"minecraft:diamond"}].count') == '3', 'Lost diamonds')
    else:
        require('minecraft:diamond' not in entity_data(game, 'MaidInventory'), 'Film duplicated grave contents')
        require(inventory_count(game, 'minecraft:diamond') == 3, 'Diamonds missing after resurrection')


def shrine_film(game, expected_voice=PACK):
    data = game.command(f'data get block {SHRINE} {FILM}', r'has the following block data: (.*)|Found no elements.*')[1]
    require(data and 'touhou_little_maid:film' in data and 'MaidInventory' not in data and 'experience: 0' in data,
            'Shrine did not preserve a sanitized film')
    voice = game.command(f'data get block {SHRINE} {FILM}.{INFO}.{VOICE}', r'has the following block data: (.*)')[1]
    require(voice == f'"{expected_voice}"', f'Shrine voice: expected {expected_voice}, got {voice}')
    return game.command(f'data get block {SHRINE} {FILM}.{INFO}.UUID', r'has the following block data: (.*)')[1]


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'storage-')
    # Model inventory saved under an older, less restrictive config. Only create a new fixture file.
    config = work / 'server/config'
    config.mkdir()
    with (config / 'touhoulittlemaid-liequan-common.toml').open('x') as settings:
        settings.write('[maid]\nMaidBackpackBlackList = ["minecraft:diamond"]\n')
    with TestClients() as clients:
        capture_and_revive(work, port, cp, artifact, clients)
        require(clients.sessions == 2 and set(clients.players) == {'TlmTest'}, 'Expected one reconnecting client')
    print('PASS: blacklisted inventory recovered, film persisted, conflict free of charge, revival persisted exactly once')


def capture_and_revive(work, port, cp, artifact, clients):
    with server(work, cp, 'capture', port, clients=clients) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
        game.command('gamerule minecraft:natural_health_regeneration false', 'natural_health_regeneration is now set to: false')
        with client_session(work, artifact, port, game, 'STORE') as client:
            owner = entity_data_for(game, 'TlmTest', 'UUID')
            game.send('clear TlmTest')
            game.send('tlm maid_num set TlmTest 1')
            game.command('summon touhou_little_maid:maid 8.5 80 8.5 {Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b,Owner:'
                         + owner + ',"fabric:attachments":{' + profile_tag(PACK) + '}}', 'Summoned new')
            game.send(f'tlm maid {MAID} xp 17')
            game.command(f'data modify entity {MAID} MaidInventory.stacks[0] set value '
                         '{id:"minecraft:diamond",count:3}', 'Modified entity data')
            uid = entity_data(game, 'UUID')
            game.command(HAND + 'touhou_little_maid:smart_slab_empty', 'Replaced a slot')
            client.expect('TLM_TEST captured')
            require(entity_data_for(game, 'TlmTest', 'SelectedItem.' + INFO + '.UUID') == uid, 'Wrong slab UUID')
            require(entity_data_for(game, 'TlmTest', f'SelectedItem.{INFO}.{VOICE}') == f'"{PACK}"', 'Wrong slab voice')
            # SlabClickEvent starts a 20-tick server cooldown. The client can finish its countdown first;
            # vanilla silently ignores useOn during the server cooldown, before any UUID check can run.
            game.command('tick sprint 25', 'Sprint completed')
            conflict(game, uid)
            client.command('CHECK_REFUSAL', 'TLM_TEST slab retained')
            require(inventory_count(game, 'touhou_little_maid:smart_slab_has_maid') == 1, 'Failed spawn consumed slab')
            retry(game)
            client.command('RETRY', 'TLM_TEST slab restored')
            identity(game, uid, owner, 17)
            game.command(HAND + 'touhou_little_maid:camera', 'Replaced a slot')
            client.expect('TLM_TEST photographed')
            conflict(game, uid)
            client.command('PLACE_PHOTO', 'TLM_TEST photo retained')
            require(inventory_count(game, 'touhou_little_maid:photo') == 1, 'Failed spawn consumed photo')
            require(entity_data_for(game, 'TlmTest', 'SelectedItem.' + INFO + '.UUID') == uid, 'Wrong photo UUID')
            require(entity_data_for(game, 'TlmTest', f'SelectedItem.{INFO}.{VOICE}') == f'"{PACK}"', 'Wrong photo voice')
            retry(game)
            client.command('PHOTO_RETRY', 'TLM_TEST photo restored')
            identity(game, uid, owner, 17)
            require(inventory_count(game, 'touhou_little_maid:photo') == 0, 'Photo left after release')
            print('PASS: slab and photo refusal and retry, UUID, owner, inventory, XP and count')
            game.command(f'kill {MAID}', 'Killed')
            game.command('tick sprint 50', 'Sprint completed')
            require(entity_data_for(game, TOMB, 'TombstoneItems.stacks[{id:"minecraft:diamond"}].count') == '3',
                    'Missing grave diamonds')
            game.command(f'setblock {SHRINE} touhou_little_maid:shrine', 'Changed the block')
            client.command('TOMB', 'TLM_TEST film stored')
            require(shrine_film(game) == uid, 'Wrong maid in shrine')
            require(inventory_count(game, 'minecraft:diamond') == 3, 'Lost grave diamonds')
            progression(game)
    with server(work, cp, 'revival', port, clients=clients) as game:
        prepare_entity_chunk(game)
        require(shrine_film(game) == uid, 'Film changed on restart')
        with client_session(work, artifact, port, game, 'REVIVE') as client:
            conflict(game, uid)
            client.command('REVIVE', 'TLM_TEST film retained')
            require(shrine_film(game) == uid, 'Failed spawn consumed film')
            require(entity_data_for(game, 'TlmTest', 'Health') == '20.0f', 'Failed spawn consumed health')
            progression(game)
            retry(game)
            client.command('RECOVERED', 'TLM_TEST film restored')
            identity(game, uid, owner, 0)
            progression(game, SHRINE_PROGRESS)
            require(entity_data_for(game, 'TlmTest', 'Health') == '0.25f', 'Incorrect resurrection health cost')
            require(inventory_count(game, 'touhou_little_maid:film') == 0, 'Unexpected film in inventory')
    with server(work, cp, 'revived-restart', port) as game:
        prepare_entity_chunk(game)
        require(entity_data(game, 'UUID') == uid and entity_data(game, 'Owner') == owner, 'Lost restored maid')
        require(entity_data(game, VOICE) == f'"{PACK}"', 'Restored voice lost on restart')
        print('PASS: voice retained through slab, photo, shrine film, refused release, revival and restart')
        require(game.command(f'data get block {SHRINE} {FILM}', r'has the following block data: (.*)')[1] == '{}',
                'Consumed film returned to shrine on restart')
        require(game.command(f'execute if entity {TOMB}', 'Test passed|Test failed')[0] == 'Test failed',
                'Recovered tombstone returned on restart')


if __name__ == '__main__':
    run()
