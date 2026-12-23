"""Isolated real gallery input. Run first in a shared client batch for the two read-only mixins."""
from PIL import Image, ImageChops

from shared_block_smoke import switcher
from smoke import (TestClients, build_probe, client_runtime, client_session, entity_data, entity_data_for,
                   fabric, prepare_entity_chunk, prepare_server, require, server, verify)
from switcher_smoke import POS, PROFILE, UID
from switcher_view_smoke import OWNER, close, press, rows, single


def pictures(path):
    def grid(name):
        with Image.open(path / (name + '.png')) as im:
            require(im.size == (960, 720), 'Wrong viewport')
            return im.convert('RGB').crop((360, 234, 800, 530))

    def compare(a, b):
        diff = ImageChops.difference(grid(a), grid(b)).convert('L')
        value = sum(diff.histogram()[20:])
        print('ICON pixels', a, b, value, flush=True)
        return value

    for label in ('maid', 'scroll', 'reset', 'switch', 'chair'):
        require(compare(label, label + '-again') == 0, 'Unstable cached cells: ' + label)
    require(compare('maid', 'scroll') > 5000, 'Scroll did not change the visible page')
    for a, b in [('live', 'maid'), ('maid', 'reset'), ('reset', 'switch'), ('chair', 'uncached')]:
        require(compare(a, b) < 5000, 'Live and cached thumbnails differ too much')


def run():
    jar = verify()
    work, port, cp = prepare_server(jar, 'switcher-')
    api, = (work / 'server/mods').glob('fabric-api-*.jar')
    build_probe(work, [*fabric('client'), *client_runtime()[1]], api, jar,
                extra_mixins=('IconRenderProbeMixin', 'IconHitProbeMixin'))
    with TestClients() as clients, server(work, cp, 'icons', port, clients=clients) as game:
        game.command('forceload add 0 0 31 15', 'to be force loaded')
        prepare_entity_chunk(game, POS)
        game.command('fill 0 79 0 31 79 15 stone', 'Successfully filled')
        switcher(game, 'Seed')
        with client_session(work, jar, port, game, 'SWITCHER') as client:
            game.command('tp TlmTest ' + OWNER, 'Teleported')
            press(client, 'EMPTY_SLOT')
            owner = entity_data_for(game, 'TlmTest', 'UUID')
            game.command('summon touhou_little_maid:maid 13.5 80 6.5 '
                         f'{{Tags:["tlm_test"],NoAI:1b,PersistenceRequired:1b,Owner:{owner},UUID:{UID}}}', 'Summoned new')
            initial = entity_data(game, PROFILE)
            config = client.cwd / 'config/touhoulittlemaid-liequan-common.toml'

            def capture(label, screen, enabled):
                client.send('ICONS ' + label)
                row = client.expect('TLM_ICONS ' + label + r' (\w+) (true|false) (\d+) (\d+) (\d+) (\d+) (\d+) (.+)$', 35)
                require(row[1] == screen and row[2] == enabled and f'EnableModelIconCache = {enabled}' in config.read_text(),
                        'Picker / checkbox / saved config mismatch: ' + label)
                return tuple(map(int, row.group(3, 4, 5, 6, 7)))

            def pair(label, screen='MaidModelGui', enabled='true'):
                a = capture(label, screen, enabled)
                b = capture(label + '-again', screen, enabled)
                gen, live, baked, hits, preview = [y - x for x, y in zip(a, b)]
                print('ICON delta', label, gen, live, baked, hits, preview, flush=True)
                require(gen == baked == 0 and preview > 0, 'Unexpected texture generation / frozen preview')
                require((live == 0 and hits > 0) if enabled == 'true' else (live > 0 and hits == 0), 'Not using selected mode')
                return b

            press(client, 'MAID_OPEN', 'MAID_SKIN')
            off = pair('live', enabled='false')
            press(client, 'ICON_CLICK')
            active = pair('maid')
            press(client, 'ICON_SCROLL -1')
            down = pair('scroll')
            press(client, 'ICON_SCROLL 1')
            up = pair('reset')
            require([b[2] - a[2] for a, b in [(off, active), (active, down), (down, up)]] == [55]*3, 'Not one bake per visible cell')
            for lang in ['ja_jp', 'en_us', 'zh_tw', 'zh_cn']:
                client.send('TASK_LANGUAGE ' + lang)
                client.expect('TLM_SWITCH input TASK_LANGUAGE ' + lang + '$', 90)
                newer = pair(lang)
                require(newer[0] > up[0] and newer[2] >= up[2]+55, 'Reload did not refresh thumbnails')
                up = newer
            press(client, 'BACK_TO_MAID', 'MAID_CLOSE', 'CLOSED', 'OPEN', 'ROW 0', 'NAME Draft', 'SKIN')
            pair('switch', 'ModelSwitcherModelGui')
            client.send('PICK')
            selected = client.expect(r'TLM_SWITCH model (\S+)$', 15)[1]
            client.expect('TLM_SWITCH input PICK$', 15)
            require(single(game) == 'Seed', 'Preview committed the draft')
            close(client)
            require(rows(game) == [('Draft', 'north', selected)], 'Normal close failed to save the picked model')
            game.command('summon touhou_little_maid:chair 17.5 80 6.5 {UUID:[I; 0, 0, 0, 6503]}', 'Summoned new')
            press(client, 'CHAIR_OPEN')
            pair('chair', 'ChairModelGui')
            press(client, 'ICON_KEY')
            pair('uncached', 'ChairModelGui', 'false')
            press(client, 'ICON_CLICK', 'CHAIR_CLOSE', 'CLOSED')
            require(entity_data(game, PROFILE) == initial, 'Changed maid while previewing')
            pictures(client.cwd / 'screenshots')
    require('EnableModelIconCache = true' in config.read_text() and 'EnableModelIconCache = false' in
            (work / 'server/config/touhoulittlemaid-liequan-common.toml').read_text(), 'Settings leaked or lost')
    print('PASS: three pickers, draws vs hits, scroll, four reloads, local config and live preview')


if __name__ == '__main__':
    run()
