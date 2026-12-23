"""Drive the real skin and voice menus; verify two lightning thresholds and player attribution."""

from advancement_checks import BOLT, HEALTH, MODEL, SOUND, progression
from smoke import (MAID, TestClients, client_session, entity_data, entity_data_for, prepare_entity_chunk, prepare_server,
                   require, server, verify)
from sound_profile_smoke import VOICE
from switcher_smoke import PROFILE, UID
from switcher_view_smoke import press

ORIGINAL = 'touhou_little_maid:hakurei_reimu'
ALTERNATE = 'touhou_little_maid:hakurei_reimu_2'


def check_pair(game, *earned):
    progression(game, *earned)
    progression(game, player='TlmGuest')


def hear_pair(game, client, observer, pack):
    # The bundled hurt clips have disjoint sample rates. An event ID alone cannot prove which pack played.
    rate = {'touhou_little_maid': 22050, 'littlemaid_peco': 44100}[pack]
    for player in (client, observer):
        press(player, 'WATCH_HURT')
    game.command(f'damage {MAID} 1 minecraft:generic', r'Applied .* damage')
    for player in (client, observer):
        player.expect(f'TLM_SWITCH hurt source 00000000-0000-0000-0000-000000001965 {pack}$', 18)
        player.expect(rf'TLM_HURT audio {pack} bytes=[1-9]\d* rate={rate} playing=true match=true error=0$', 18)
    print('PASS: both clients started a world hurt sound for maid 6501:', pack)


def customize(game, client, observer):
    owner = entity_data_for(game, 'TlmTest', 'UUID')
    game.command('summon touhou_little_maid:maid 8.5 80 8.5 {Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b,'
                 f'Owner:{owner},UUID:{UID},"fabric:attachments":{{"touhou_little_maid:profile":'
                 '{model_id:"' + ORIGINAL + '",sound_pack_id:"touhou_little_maid"}}}', 'Summoned new')
    press(observer, f'SEE_PROFILE {ORIGINAL} touhou_little_maid')
    hear_pair(game, client, observer, 'touhou_little_maid')
    press(client, 'EMPTY_SLOT', 'MAID_OPEN', 'MAID_SKIN')
    check_pair(game)
    press(client, 'APPLY_MODEL')
    press(observer, f'SEE_PROFILE {ALTERNATE} touhou_little_maid')
    require(entity_data(game, PROFILE) == '"' + ALTERNATE + '"', 'Model not changed on the server')
    check_pair(game, MODEL)
    press(client, 'BACK_TO_MAID', 'MAID_SOUND', 'SELECT_SOUND littlemaid_peco')
    press(observer, f'SEE_PROFILE {ALTERNATE} touhou_little_maid')
    check_pair(game, MODEL)
    press(client, 'APPLY_SOUND')
    press(observer, f'SEE_PROFILE {ALTERNATE} littlemaid_peco')
    check_pair(game, MODEL, SOUND)
    print('PASS: changing model, selecting versus applying a sound pack, guest saw both changes but earned neither')


def strike(game, before, x):
    # Use fresh maids: a second strike on the same maid must not add another 20.
    owner = entity_data_for(game, 'TlmTest', 'UUID')
    target = f'@e[type=touhou_little_maid:maid,tag=health_{before},limit=1]'
    position = f'{x}.5 80 8.5'
    game.command(f'summon touhou_little_maid:maid {position} '
                 f'{{Tags:["health_{before}"],NoAI:1b,PersistenceRequired:1b,Owner:{owner}}}', 'Summoned new')
    game.command(f'attribute {target} minecraft:max_health base set {before}', 'The base value for attribute')
    # Changing the maximum alone leaves the original 20 HP, too little for two multi-flash strikes.
    game.command(f'data modify entity {target} Health set value {before}.0f', 'Modified entity data')
    require(entity_data_for(game, target, 'Health') == f'{before}.0f', 'Lightning fixture was not at full health')

    def check(expected):
        value = game.command(f'attribute {target} minecraft:max_health get',
                             r'The value of attribute .+ for entity .+ is (\d+(?:\.\d+)?)$|No entity was found')
        require(value[1] and float(value[1]) == expected, f'Max health {value[1]} != {expected}')

    check(before)
    for _ in range(2):
        game.command('summon minecraft:lightning_bolt ' + position, 'Summoned new')
        game.command('tick sprint 40', 'Sprint completed')
        check(before + 20)
        check_pair(game, MODEL, SOUND, BOLT, *((HEALTH,) if before == 80 else ()))
    print(f'PASS: lightning {before} -> {before+20} once, repeated strike retained health and owner-only progress')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'switcher-')
    with TestClients() as clients:
        with server(work, cp, 'progression', port, clients=clients) as game:
            game.command('forceload add 0 0 31 15', 'to be force loaded')
            prepare_entity_chunk(game)
            game.command('fill 0 79 0 31 79 15 stone', 'Successfully filled')
            with client_session(work, artifact, port, game, 'SWITCHER') as client, \
                    client_session(work, artifact, port, game, 'SWITCHER_GUEST') as observer:
                customize(game, client, observer)
                strike(game, 79, 17)
                strike(game, 80, 25)
                game.command('reload', r'Loaded \d+ advancements')
                check_pair(game, MODEL, SOUND, BOLT, HEALTH)
        with server(work, cp, 'progression-restart', port, clients=clients) as game:
            prepare_entity_chunk(game)
            with client_session(work, artifact, port, game, 'SWITCHER') as client, \
                    client_session(work, artifact, port, game, 'SWITCHER_GUEST') as observer:
                check_pair(game, MODEL, SOUND, BOLT, HEALTH)
                require(entity_data(game, PROFILE) == '"' + ALTERNATE + '"', 'Changed model lost')
                require(entity_data(game, VOICE) == '"littlemaid_peco"', 'Applied voice lost')
                for player in (client, observer):
                    press(player, f'SEE_PROFILE {ALTERNATE} littlemaid_peco')
                hear_pair(game, client, observer, 'littlemaid_peco')
                print('PASS: applied model and voice preserved on the server and both reconnected clients')
        require(clients.sessions == 4 and len(clients.players) == 2, 'Expected one client per identity')
    print('PASS: owner and guest progression distinct after reload and restart')


if __name__ == '__main__':
    run()
