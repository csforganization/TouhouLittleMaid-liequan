"""Check pinyin and literal searches with the real client mod, against a server without it."""
import argparse
import hashlib
import json
import os
from pathlib import Path
from zipfile import ZipFile

from compat_smoke import CLOTH, COMMON
from menu_smoke import OWNER, setup
from pack_fixture import stage_pack
from settings_screen import act
from smoke import client_session, prepare_server, require, server, verify


def client_mod():
    records = json.loads(Path(os.environ['TLM_CFS_MANIFEST']).read_text())['mods']['client']
    entry, = (record for record in records if record['id'] == 'jecharacters')
    directory = Path(os.environ['TLM_SAMPLE_CLIENT_MODS']).resolve()
    source = (directory / entry['filename']).resolve(strict=True)
    require(source.parent == directory and source.suffix == '.jar', 'Invalid client mod path')
    require(hashlib.sha256(source.read_bytes()).hexdigest() == entry['sha256'], 'Client mod checksum mismatch')
    with ZipFile(source) as archive:
        mod = json.loads(archive.read('fabric.mod.json'))
        require(mod['id'] == 'jecharacters' and mod['environment'] == 'client', 'Expected client-only JECh')
        print('Verified client-only JECh', mod['version'], entry['sha256'])
    return source


def more_maids(game):
    for n in range(32):
        owner = OWNER if n < 28 else '[I;0,0,0,901]'
        name = ('樱花' if n < 29 else '梅花') + str(n)
        # Same owner and names, distinct tiles so the server's cramming rule cannot kill a selection.
        x, z = 1 + n % 8, 1 + n // 8
        game.command(f'summon touhou_little_maid:maid {x} 80 {z} {{Owner:{owner},UUID:[I;0,0,0,{n + 300}],'
                     f'CustomName:"{name}",NoAI:1b,PersistenceRequired:1b}}', 'Summoned new')


def model_screens(client, plain):
    enabled = str(not plain).lower()
    act(client, 'OPEN empty', 'SKINS', 'MODEL_TAB', 'MODEL_SEARCH 灵梦 hakurei_reimu true',
        'MODEL_SEARCH touhou_little_maid:hakurei_reimu hakurei_reimu true',
        'MODEL_SEARCH bolilingmeng hakurei_reimu ' + enabled, 'MODEL_SEARCH BLLM hakurei_reimu ' + enabled)
    if not plain:
        act(client, 'SNAP maid_model', 'SCALE 3', 'VISIBLE_BOUNDS 320 240',
            'MODEL_SEARCH bolilingmeng hakurei_reimu true', 'SNAP maid_small',
            'MODEL_SEARCH nomatchingname hakurei_reimu false', 'SNAP maid_none', 'SCALE 2')
    act(client, 'CLOSE', 'CHAIRS', 'MODEL_TAB', 'MODEL_SEARCH 沙滩椅 beach_chair true',
        'MODEL_SEARCH shatanyi beach_chair ' + enabled)
    if not plain:
        act(client, 'SNAP chair_model', 'SCALE 3', 'VISIBLE_BOUNDS 320 240', 'MODEL_SEARCH sty beach_chair true',
            'SNAP chair_small', 'SCALE 2')
    act(client, 'CLOSE', 'PACKS', 'PACK_SEARCH 幻想茶会 幻想茶会', 'PACK_SEARCH ExAmPlE Example',
        'PACK_SEARCH 神社 幻想茶会', 'PACK_SEARCH 铃兰 红魔馆', 'PACK_SEARCH huanxiangchahui ' + ('none' if plain else '幻想茶会'))
    if not plain:
        act(client, 'PACK_SEARCH hmg 红魔馆', 'PACK_SEARCH shenshe 幻想茶会', 'PACK_SEARCH linglan 红魔馆', 'SNAP packs',
            'SCALE 3', 'LAYOUT 320 240', 'PACK_SEARCH huanxiangchahui 幻想茶会', 'SNAP packs_small',
            'PACK_SEARCH xxyyzzaa none', 'SNAP packs_none', 'SCALE 2')
    act(client, 'CLOSE', 'RESTORE_PACKS')


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--plain', action='store_true', help='Same screens with the mod omitted')
    parser.add_argument('--jei', action='store_true', help='Include the pack JEI build on both sides')
    args = parser.parse_args()
    artifact = verify()
    optional = [] if args.plain else [client_mod()]
    common = tuple(file for file in COMMON if args.jei and file.name.startswith('jei-'))
    work, port, cp = prepare_server(artifact, 'pinyin-', common)
    pack = stage_pack(work / 'server/mods')
    with server(work, cp, 'pinyin-server', port) as game:
        setup(game)
        with client_session(work, artifact, port, game, 'PINYIN', extras=(*pack, CLOTH, *common, *optional), probe='SettingsProbe') as client:
            game.command('clear TlmTest', 'Removed|No items were found')
            game.command('op TlmTest', 'Made TlmTest a server operator')
            game.command('summon touhou_little_maid:chair 10.5 80 8.5 {NoAI:1b,PersistenceRequired:1b}', 'Summoned new')
            act(client, 'TREE op', 'PINYIN ' + str(not args.plain).lower())
            model_screens(client, args.plain)
            act(client, 'ADMIN', 'QUERY 快速装填', 'SHOWN quick_charge',
                'QUERY QuickCharge', 'SHOWN quick_charge')
            if not args.plain:
                act(client, 'QUERY kuaisuzhuangtian', 'SHOWN quick_charge', 'SNAP op_full',
                    'TYPE_QUERY KSZT', 'SHOWN quick_charge', 'QUERY suijisanbu', 'SHOWN gohei_spread',
                    'QUERY yqgpdz', 'SHOWN hanetsuki_fair', 'SNAP op_initials')
            act(client, 'CLOSE')
            game.command('item replace entity TlmTest weapon.mainhand with touhou_little_maid:scarlet_chef_hat', 'Replaced')
            act(client, 'HAT', 'GRID 40', 'SEARCH 蜜汁火腿', 'GRID 1 蜜汁火腿',
                'SEARCH 火腿 蜂蜜', 'GRID 1 蜜汁火腿', 'SEARCH farmersdelight:cooking/cooked_rice', 'GRID 1 farmersdelight:cooking/cooked_rice')
            if not args.plain:
                act(client, 'SEARCH mizhiHUOTUI', 'GRID 1 蜜汁火腿', 'SNAP chef_full',
                    'SEARCH fmp huoTUI', 'GRID 1 蜜汁火腿', 'SNAP chef_terms',
                    'TYPE_QUERY mzht', 'GRID 1 蜜汁火腿', 'SNAP chef_initials', 'SEARCH chaoGuo', 'GRID 10',
                    'SEARCH dianhongcha', 'GRID 1 滇红茶', 'SNAP chef_tea', 'SEARCH fengmiping', 'GRID 1 蜜汁火腿')
            act(client, 'CLOSE')
            game.command('clear TlmTest', 'Removed')
            act(client, 'ADMIN', 'PRESS owners', 'BROWSE 0 1 0 0 -1 0',
                'FIND 灵梦', 'BROWSE 0 1 0 -1 -1 -1', 'HIT 博丽灵梦', 'BROWSE 0 1 0 0 -1 0')
            if not args.plain:
                act(client, 'FIND bolilingmeng', 'BROWSE 0 1 0 -1 -1 -1', 'HIT 博丽灵梦',
                    'BROWSE 0 1 0 0 -1 0', 'SNAP browser_full', 'FIND BLLM', 'BROWSE 0 1 0 -1 -1 -1')
            else:
                act(client, 'FIND bolilingmeng', 'BROWSE 0 0 0 -1 -1 -1')
            act(client, 'CLOSE', 'CHECK hats 3', 'CLOSE')
            more_maids(game)
            act(client, 'ADMIN', 'PRESS owners', 'BROWSE 0 33 0 0 -1 0', 'NAMES none', 'FIND 樱花',
                'FILTERED 樱花 29', 'NAMES none', 'FIND 00000000-0000-0000-0000-000000000147',
                'FILTERED 00000000-0000-0000-0000-000000000147 1 樱花27', 'NAMES none')
            if args.plain:
                act(client, 'FIND yinghua', 'FILTERED yinghua 0', 'NAMES none', 'CLOSE', 'CHECK hats 3', 'CLOSE')
            else:
                act(client, 'FIND yinghua', 'FILTERED yinghua 29', 'NAMES new', 'SNAP browser_custom',
                    'BOOKMARK', 'HIT 女仆', 'FILTERED yinghua 29', 'LOCAL', 'NAMES same',
                    'ROLL left -1', 'BROWSE 0 29 6 -1 -1 -1', 'NAMES same', 'FIND YH27', 'FILTERED YH27 1 樱花27',
                    'NAMES same', 'HIT 樱花27', 'BROWSE 0 1 0 0 -1 0', 'HIT 刷新', 'NAMES new', 'FILTERED YH27 1 樱花27',
                    'FIND meihua', 'FILTERED meihua 3 梅花30', 'NAMES same', 'HIT 主人',
                    'BROWSE 1 2 0 -1 -1 -1', 'NAMES none', 'FIND TlmTest', 'FILTERED TlmTest 1 TlmTest',
                    'HIT 查看名下女仆', 'BROWSE 2 29 0 0 -1 0', 'NAMES none', 'FIND yh', 'FILTERED yh 28',
                    'NAMES new', 'HIT < TlmTest', 'BROWSE 1 2 0 -1 -1 -1', 'HIT 女仆',
                    'BROWSE 0 33 0 -1 -1 -1', 'NAMES none')
                game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
                act(client, 'TREE user', 'FIND yh')
                client.expect('TLM_SETTINGS msg panel.touhou_little_maid.expired')
        require('jecharacters' not in (work / 'pinyin-server.log').read_text().lower(), 'Unexpected server mod')
    print('PASS server without JECh, literal Chinese, IDs, OP fields, recipe grid, model grid, pack title, author, chair and multi-page custom names, JECh', not args.plain, 'JEI', args.jei)


if __name__ == '__main__':
    run()
