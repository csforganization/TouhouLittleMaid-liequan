"""Selective datapack overrides, one real reload per change; no network client required."""
import gzip
import json
import shutil
import struct
from zipfile import ZipFile

from smoke import build_probe, prepare_server, prepare_entity_chunk, require, server, verify
from task_smoke import match, place

MOD = 'touhou_little_maid:'
SOUTH = 'data/touhou_little_maid/structure/altar_south.nbt'
BAD = ('missing', 'no_palette', 'empty', 'single', 'no_core', 'short_base', 'short_posts', 'duplicate', 'barrel', 'air')
CASES = ('original', *BAD, 'custom', 'east', 'west', 'north', 'restored', 'outside')
BAD += ('outside',)


def make_template(data, case):
    # Split the bundled, known two-state layout into intact NBT list elements. Preserve version and palette.
    head, tail = gzip.decompress(data).split(b'\x09\0\x06blocks\x0a')
    body, rest = tail[4:].split(b'\x08\0\x06author')
    count, = struct.unpack('>i', tail[:4])
    size, extra = divmod(len(body), count)
    require(count == 38 and not extra, 'Unexpected template layout')
    rows = [body[i:i+size] for i in range(0, len(body), size)]
    coords = [struct.unpack_from('>iii', row, 11) for row in rows]
    require(coords[9] == (4, 3, 0) and coords[-1] == (5, 2, 7), 'Unexpected south positions')
    if case == 'no_palette':
        return gzip.compress(head + b'\x09\0\x08palettes\x09\0\0\0\0\x03\0\x0bDataVersion' + struct.pack('>i', 4903) + b'\0', mtime=0)
    if case == 'empty':
        rows = []
    elif case == 'single':
        rows = [rows[9]]
    elif case == 'duplicate':
        rows.append(rows[-1])
    elif case == 'outside':
        i = coords.index((6, 5, 0))
        rows[i] = rows[i][:11] + struct.pack('>i', 9) + rows[i][15:]
    else:
        pos = {'no_core': (4, 3, 0), 'short_base': (5, 0, 7), 'short_posts': (5, 2, 7), 'custom': (6, 5, 0)}[case]
        del rows[coords.index(pos)]
    data = head + b'\x09\0\x06blocks\x0a' + struct.pack('>i', len(rows)) + b''.join(rows) + b'\x08\0\x06author' + rest
    return gzip.compress(data, mtime=0)


def overlay(work, data, case):
    root = work / 'server/world/datapacks' / case
    root.mkdir()
    meta = {'pack': {'description': case, 'min_format': [107, 1], 'max_format': [107, 1]}}
    if case == 'missing':
        meta['filter'] = {'block': [{'namespace': 'touhou_little_maid', 'path': r'structure/altar_south\.nbt'}]}
    elif case in ('barrel', 'air'):
        file = root / 'data/touhou_little_maid/tags/block/altar_pillar.json'
        file.parent.mkdir(parents=True)
        file.write_text(json.dumps({'values': ['minecraft:' + case]}))
    else:
        file = root / SOUTH
        file.parent.mkdir(parents=True)
        file.write_bytes(make_template(data, case))
    (root / 'pack.mcmeta').write_text(json.dumps(meta))


def run():
    artifact = verify()
    with ZipFile(artifact) as jar:
        data = jar.read(SOUTH)
    for key in BAD + ('custom',):
        if key not in ('missing', 'barrel', 'air'):
            make_template(data, key)
    work, port, cp = prepare_server(artifact, 'altar-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    build_probe(directory, cp, api, artifact, 'AltarTemplateProbe', server_side=True)
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/template-probe.jar')
    wrong = []
    with server(work, cp, 'templates', port) as game:
        game.command('forceload add 8 8', 'to be force loaded')
        prepare_entity_chunk(game)
        def barrel_present():
            y = 80 + 8*CASES.index('barrel')
            return match(game, f'block 4 {y} 6 barrel'+'{Items:[{id:"minecraft:diamond",count:3}]}')

        for j, case in enumerate(CASES):
            y = 80 + j*8
            d = case if case in ('east', 'west', 'north') else 'south'
            game.command(f'place template {MOD}altar_{d} 4 {y} 4', 'Loaded template')
        # An extra complete north altar to test while the south file is filtered out.
        game.command(f'place template {MOD}altar_north 4 216 4', 'Loaded template')

        def click(case, y, x, z, n, previous=None):
            line = game.command(f'execute positioned {x} {y+3} {z} run tlm_template_test',
                                rf'TLM_TEMPLATE y={y+3} source=(\w+) after=(\w+) result=(\w+) stat=(\d+) writes=(\d+) altars=(\d+) centers=(\d+) posts=(\d+)')
            src = {'missing':'missing', 'other':'missing', 'no_palette':'no_palette', 'empty':'blocks_0',
                   'single':'blocks_1', 'short_base':'blocks_37', 'short_posts':'blocks_37', 'no_core':'blocks_37',
                   'duplicate':'blocks_39', 'custom':'blocks_37'}.get(case, 'blocks_38')
            # The first click itself can change the template repository. Measure that as a failure,
            # then use its observed post-state for the adjacent valid orientation, without reloading.
            require(line[1] == (previous or src), f'Inactive override: {case} {line[0]}')
            expected = (src, 'Success', 1, n, n, 1, 6) if n else (src, 'Pass', 0, 0, 0, 0, 0)
            ok = (line[2], line[3], *map(int, line.groups()[3:])) == expected
            print('TRIAL', case, 'ok' if ok else 'mismatch')
            if not ok:
                wrong.append(case)
            return line[2]

        for j, case in enumerate(CASES):
            y = 80 + j*8
            active = case in BAD or case == 'custom'
            if active:
                overlay(work, data, case)
                game.command('reload', r'Loaded \d+ advancements')
            if case in ('barrel', 'air'):
                material = 'barrel{Items:[{Slot:0b,id:"minecraft:diamond",count:3}]}' if case == 'barrel' else 'air'
                game.command(f'setblock 4 {y} 6 {material}', 'Changed the block')
                require(match(game, f'block 4 {y} 6 #{MOD}altar_pillar'), 'Pillar tag not active')
            if case == 'barrel':
                require(barrel_present(), 'Missing diamonds before click')
            if case == 'outside':
                place(game, f'13 {y+5} 4', 'red_wool')
            if case == 'restored':
                place(game, f'4 {y} 6', 'birch_log')
                place(game, f'7 {y+3} 4', 'red_concrete')
            x, z = {'no_core': (7, 4), 'east': (4, 8), 'west': (11, 8), 'north': (7, 11), 'restored': (7, 4)}.get(case, (8, 4))
            after = click(case, y, x, z, 0 if case in BAD else 37 if case == 'custom' else 38)
            if case == 'barrel':
                print('BARREL retained', barrel_present())
            if case == 'missing':
                click('other', 216, 7, 11, 38, after)
            if active:
                game.command(f'datapack disable "file/{case}"', r'Loaded \d+ advancements')
    with server(work, cp, 'restart', port) as game:
        prepare_entity_chunk(game)
        require(match(game, 'block 8 203 4 '+MOD+'altar{IsRender:1b}'), 'Restored altar not saved')
        game.command(f'place template {MOD}altar_south 4 232 4', 'Loaded template')
        click('restart', 232, 8, 4, 38)
        if not barrel_present():
            wrong.append('inventory')
    require(not wrong, f'Invalid altar handling: {wrong}')
    print('PASS: 11 invalid cases, alternate orientation, custom layout, default reload and restart')


if __name__ == '__main__':
    run()
