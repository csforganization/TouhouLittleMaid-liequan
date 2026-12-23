"""Toggle the two independent back settings in a live owner menu; observe both clients."""

import hashlib
import re

from menu_smoke import CONFIG, OWNER, actions, setup
from smoke import MAID, TestClients, client_session, entity_data, prepare_server, require, server, verify

MODEL = '"fabric:attachments"."touhou_little_maid:profile".model_id'
BAG = '"fabric:attachments"."touhou_little_maid:backpack".type'
SLOT = 'MaidInventory.stacks[5]'
DEFAULT = 'touhou_little_maid:hakurei_reimu'
GECKO = 'geckolib:winefox'
NO_BAG = ('touhou_little_maid_old:genjii', 'geckolib:sta')
FLAG = 'red_banner'
TOOL = 'diamond_pickaxe'


def slot(game, item):
    value = '{id:"minecraft:' + item + '",count:1}'
    if item == FLAG:
        value = value[:-1] + ',components:{"minecraft:banner_patterns":[{pattern:"minecraft:cross",color:"yellow"}]}}'
    game.command(f'data modify entity {MAID} {SLOT} set value ' + value, 'Modified entity data')


def saved(game, uid, mask, item):
    stack = entity_data(game, SLOT)
    require('minecraft:' + item in stack and 'count: 1' in stack and (item != FLAG or 'yellow' in stack), stack)
    require(entity_data(game, 'UUID') == uid and entity_data(game, 'Owner') == OWNER and
            entity_data(game, CONFIG) == str(485 | mask) + 'L' and
            entity_data(game, BAG) == '"touhou_little_maid:small_backpack"', 'Lost identity/config/bag')


def expected(item, model, mask, status):
    eligible = model not in NO_BAG and status == 'normal'
    bag = bool(eligible and mask & 8)
    back = bool(eligible and mask & 16)
    banner = back and item == FLAG
    weapon = back and item in (TOOL, 'bow', 'trident', 'crossbow', 'shield', 'iron_sword')
    flags = '/'.join(str(v).lower() for v in (bag, banner, weapon, item == 'carved_pumpkin'))
    offset = ('small_backpack' if bag else 'empty') if eligible else 'none'
    kind = 'GECKO' if model.startswith('geckolib:') else 'SIMPLE_BEDROCK'
    return f'{kind} flags={flags} draws={int(bag)}/{2 * banner}/{int(weapon)} offset={offset}'


def run(control=False):
    jar = verify()
    digest = hashlib.sha256(jar.read_bytes()).hexdigest()
    work, port, cp = prepare_server(jar, 'menus-')
    mismatch, rows = [], []
    with TestClients() as pool:
        with server(work, cp, 'initial', port, clients=pool) as game:
            uid = setup(game)
            game.command('data merge entity ' + MAID + ' {Rotation:[180f,0f],"fabric:attachments":{'
                         '"touhou_little_maid:backpack":{type:"touhou_little_maid:small_backpack"},'
                         '"touhou_little_maid:profile":{model_id:"' + DEFAULT + '",sound_pack_id:"touhou_little_maid"}}}',
                         'Modified entity data')
            slot(game, FLAG)
            saved(game, uid, 24, FLAG)
            with client_session(work, jar, port, game, 'MENU_OWNER') as owner, \
                    client_session(work, jar, port, game, 'MENU_GUEST') as guest:
                for player in ('TlmTest', 'TlmGuest'):
                    game.command('clear ' + player, 'Removed|No items were found')
                game.command('tp TlmTest 10.5 80 8.5 90 12', 'Teleported')
                game.command('tp TlmGuest 7 80 11.3 -152 4', 'Teleported')

                def view(label, item, mask, model=DEFAULT, status='normal', shot=False):
                    saved(game, uid, mask, item)
                    key = f'{label} {item} {model} {mask} {status}'
                    for client in (owner, guest):
                        client.send('BACK_VIEW ' + key)
                    values = []
                    for client in (owner, guest):
                        values.append(client.expect('TLM_BACK ' + re.escape(key) + r' (.*)$')[1])
                        client.expect('TLM_MENU done BACK_VIEW ' + re.escape(key) + '$')
                    require(values[0] == values[1], (key, values))
                    if shot:
                        actions(guest, 'SHOT BACK_' + label)
                    rows.append(label)
                    if values[0] != expected(item, model, mask, status):
                        mismatch.append(label)

                def toggle(key='back_item', shot=False):
                    actions(owner, 'OPEN small_backpack', 'BACK_TAB', 'SCREEN CONFIG 36', 'BACK_TOGGLE ' + key)
                    if shot:
                        actions(owner, 'SHOT CONFIG')
                    actions(owner, 'ESC', 'CLOSED')

                def model(name):
                    game.command(f'data modify entity {MAID} {MODEL} set value "{name}"', 'Modified entity data')

                view('flag', FLAG, 24, shot=True)
                toggle(shot=True)
                view('flagOff', FLAG, 8, shot=True)
                slot(game, TOOL)
                view('toolOff', TOOL, 8, shot=True)
                slot(game, 'carved_pumpkin')
                view('head', 'carved_pumpkin', 8, shot=True)
                slot(game, TOOL)
                toggle()
                view('tool', TOOL, 24, shot=True)
                toggle('backpack')
                actions(guest, 'GUEST', 'DENIED')
                view('toolOnly', TOOL, 16, shot=True)
                if not control:
                    toggle()
                    view('bothOff', TOOL, 0, shot=True)
                    toggle()
                for name in ('bow', 'crossbow', 'trident', 'shield', 'iron_sword', 'stick'):
                    slot(game, name)
                    view(name, name, 16, shot=name == 'bow' or (not control and name == 'shield'))
                slot(game, FLAG)
                view('flagOnly', FLAG, 16, shot=True)
                toggle('backpack')
                game.command(f'effect give {MAID} minecraft:invisibility infinite 0 true', 'Applied effect')
                view('invisible', FLAG, 24, status='invisible')
                game.command(f'effect clear {MAID} minecraft:invisibility', 'Removed effect')
                for i, name in enumerate(NO_BAG):
                    model(name)
                    view('modelOff' + str(i), FLAG, 24, name)
                    if not control:
                        slot(game, TOOL)
                        view('modelToolOff' + str(i), TOOL, 24, name)
                        slot(game, FLAG)
                model(GECKO)
                view('geo', FLAG, 24, GECKO, shot=True)
                toggle()
                view('geoOff', FLAG, 8, GECKO, shot=True)
                slot(game, TOOL)
                view('geoToolOff', TOOL, 8, GECKO)
                toggle()
                view('geoTool', TOOL, 24, GECKO)
                if not control:
                    for client in (owner, guest):
                        client.send('BACK_RELOAD')
                    for client in (owner, guest):
                        client.expect('TLM_MENU done BACK_RELOAD$', 100)
                    view('reload', TOOL, 24, GECKO)
                model(DEFAULT)
                slot(game, FLAG)
                toggle()
                view('final', FLAG, 8)
        if not control:
            with server(work, cp, 'reloaded', port, clients=pool) as game:
                game.command('tick sprint 100', 'Sprint completed')
                saved(game, uid, 8, FLAG)
                with client_session(work, jar, port, game, 'MENU_OWNER') as owner, \
                        client_session(work, jar, port, game, 'MENU_GUEST') as guest:
                    view('persist', FLAG, 8)
                    toggle()
                    view('restored', FLAG, 24)
                    for z, part in ((9, 'foot'), (8, 'head')):
                        game.command(f'setblock 8 80 {z} touhou_little_maid:pink_maid_bed[part={part},facing=north] strict',
                                     'Changed the block')
                    game.command('data merge entity ' + MAID + ' {sleeping_pos:[I;8,80,8]}', 'Modified entity data')
                    require(entity_data(game, 'sleeping_pos') == '[I; 8, 80, 8]', 'Missing bed position')
                    view('sleep', FLAG, 24, status='sleep')
    print('BACK cases', len(rows), 'differences', mismatch)
    if control:
        require(digest.startswith('31b621f3') and {'flagOff', 'toolOff', 'bow', 'geoOff'} <= set(mismatch), mismatch)
        print('CONTROL reproduced', digest)
    else:
        require(not mismatch, mismatch)
        print('PASS: both clients, independent settings, guest denial, reload and restart', digest)


if __name__ == '__main__':
    run()
