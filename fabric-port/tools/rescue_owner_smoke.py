"""Two clients, one last elixir charge then a totem, followed by a dedicated-server restart."""
from menu_smoke import OWNER, actions, place
from smoke import (MAID, TestClients, client_session, entity_data, inventory_count, prepare_entity_chunk,
                   prepare_server, require, server, verify)
from storage_transfer import TOMBS, count

ELIXIR = 'touhou_little_maid:ultramarine_orb_elixir'
TOTEM = 'minecraft:totem_of_undying'
FAVOR = '"fabric:attachments"."touhou_little_maid:stats".favorability'
ADVANCE = 'touhou_little_maid:maid_base/use_undead_bauble'


def check(game, uid, tag, expected):
    hp = entity_data(game, 'Health')
    require(hp == expected if expected else float(hp[:-1]) > 0, 'Health after rescue: ' + hp)
    require(entity_data(game, 'UUID') == uid and entity_data(game, 'Owner') == OWNER, 'Identity changed')
    require(entity_data(game, FAVOR) == '42', 'Unexpected death penalty')
    require(game.command(f'execute if data entity {MAID} FavorabilityManagerCounter.Death',
                         'Test passed|Test failed')[0] == 'Test failed', 'Unexpected death cooldown')
    require(not count(game, TOMBS) and not count(game, '@e[type=minecraft:item]'), 'Unexpected grave or item')
    for i, item in enumerate([ELIXIR, TOTEM]):
        slot = entity_data(game, f'MaidBaubleInventory.stacks[{i}]')
        present = tag == 'start' or (tag == 'elixir' and i == 1)
        require((item in slot and 'count: 1' in slot) if present else slot == '{}', 'Unexpected slot: ' + slot)
        require(not inventory_count(game, item), 'Duplicate item')
    for actor in ('TlmTest', 'TlmGuest'):
        done = str(actor == 'TlmTest' and tag != 'start').lower()
        require(count(game, '@a[name=' + actor + ',advancements={' + ADVANCE + '=' + done + '}]') == 1,
                'Wrong advancement: ' + actor)
    print('SAVED', tag, hp, 'favor 42, no cooldown, advancement', tag != 'start', 'guest False')


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'menus-')
    with TestClients() as clients:
        for tag in ['lethal', 'restart']:
            with server(work, cp, tag, port, clients=clients) as game:
                if tag == 'lethal':
                    game.command('forceload add 0 0', 'to be force loaded')
                prepare_entity_chunk(game)
                if tag == 'lethal':
                    game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
                    game.command('summon touhou_little_maid:maid 8.5 80 8.5 {Tags:["tlm_test"],NoAI:1b,'
                                 'PersistenceRequired:1b,Owner:' + OWNER + ',"fabric:attachments":{'
                                 '"touhou_little_maid:stats":{hunger:0,favorability:42,experience:11,'
                                 'struck_by_lightning:0b}}}', 'Summoned new')
                    uid = entity_data(game, 'UUID')
                with client_session(work, artifact, port, game, 'MENU_OWNER') as player, \
                        client_session(work, artifact, port, game, 'MENU_GUEST'):
                    if tag == 'restart':
                        actions(player, 'OPEN', 'SCREEN MAIN 48', 'BAUBLES', 'SCREEN BAUBLE 52',
                                'SLOT 42 0', 'SLOT 43 0', 'ESC', 'CLOSED')
                        check(game, uid, tag, None)
                        continue
                    game.command('clear TlmTest', 'Removed|No items were found')
                    place(game, 'inventory.0', ELIXIR + '[minecraft:damage=5]')
                    place(game, 'inventory.1', TOTEM)
                    actions(player, 'OPEN', 'SCREEN MAIN 48', 'BAUBLES', 'SCREEN BAUBLE 52',
                            'INPUT QUICK_MOVE 0', 'SLOT 42 1 ' + ELIXIR, 'INPUT QUICK_MOVE 1',
                            'SLOT 43 1 ' + TOTEM, 'ESC', 'CLOSED')
                    game.command('tick freeze', 'The game is frozen')
                    check(game, uid, 'start', '20.0f')
                    for stage, hp in [('elixir', '20.0f'), ('totem', '1.0f')]:
                        if stage == 'totem':
                            game.command('tick unfreeze', 'The game is running normally')
                            game.command('tick sprint 35', 'Sprint completed')
                            game.command('tick freeze', 'The game is frozen')
                        game.command(f'damage {MAID} 100 minecraft:player_attack by TlmGuest', 'Applied .* damage')
                        check(game, uid, stage, hp)
    require(clients.sessions == 4, 'Expected four connections')
    print('PASS: two rescues, no penalty, owner-only advancement, empty slots after restart')


if __name__ == '__main__':
    run()
