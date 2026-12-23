"""26.2 shrine lamps: effect cadence, automatic P debit, absorption and clean-chunk restart."""

import re
import struct
import zlib

from smoke import entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from utility_smoke import step

LAMP = 'touhou_little_maid:maid_beacon'
ORB = 'touhou_little_maid:power_point'
POSITIONS = (8, 24, 40, 56)


def place(game, x, power, effect):
    game.command(f'setblock {x} 80 8 {LAMP}[position=down] strict', 'Changed the block')
    game.command(f'setblock {x} 81 8 {LAMP}[position=up_n_s]'
                 f'{{StoragePower:{power}f,PotionIndex:{effect},OverflowDelete:0b}}', 'Changed the block')


def state(game, x):
    result = game.command(f'data get block {x} 81 8',
                          r'has the following block data: (.*)|The target block is not a block entity')
    require(result[1] and f'id: "{LAMP}"' in result[1], f'Wrong lamp at {x}: {result[0]}')
    fields = re.findall(r'\b(StoragePower|PotionIndex|OverflowDelete): ([-\d.]+)[fb]?\b', result[1])
    data = dict(fields)
    require(len(fields) == len(data) == 3, f'Wrong lamp fields: {result[1]}')
    return float(data['StoragePower']), int(data['PotionIndex']), int(data['OverflowDelete'])


def balances(game, stage):
    rows = [state(game, x) for x in POSITIONS]
    print(stage, dict(zip(POSITIONS, rows)), flush=True)
    return rows


def speed_boost(game):
    for x in (8, 24):
        target = f'@e[tag=lamp{x},limit=1]'
        amp = entity_data_for(game, target, 'active_effects[{id:"minecraft:speed"}].amplifier')
        require(amp in ('1', '1b'), f'No speed II at {x}: {amp}')


def no_orbs(game):
    result = game.command(f'execute if entity @e[type={ORB}]', 'Test passed|Test failed')
    require(result[0] == 'Test failed', 'Unexpected remaining P point')


def saved_power(work):
    # One lamp per stopped fixture chunk. Require exactly one NBT float named StoragePower.
    path = work / 'server/world/dimensions/minecraft/overworld/region/r.0.0.mca'
    values = []
    with path.open('rb') as region:
        for x in POSITIONS:
            region.seek(4 * (x >> 4))
            loc = int.from_bytes(region.read(4), 'big')
            require(loc >> 8 >= 2, f'Missing chunk at {x}')
            region.seek((loc >> 8) * 4096)
            size = int.from_bytes(region.read(4), 'big')
            require(1 < size <= (loc & 255) * 4096 - 4 and region.read(1) == b'\x02', 'Expected local deflate')
            raw = zlib.decompress(region.read(size - 1))
            key = b'\x05\x00\x0cStoragePower'
            require(raw.count(key) == 1 and LAMP.encode() in raw, f'Ambiguous lamp data at {x}')
            values.append(struct.unpack_from('>f', raw, raw.index(key) + len(key))[0])
    print('Stopped region P:', values, flush=True)
    return values


def run():
    work, port, cp = prepare_server(verify(), 'beacon-')
    config = work / 'server/config/touhoulittlemaid-liequan-common.toml'
    config.parent.mkdir()
    # 112.5 / 900 = 0.125 P exactly; no decimal-rounding tolerance for a missed charge.
    config.write_text('[misc]\nShrineLampEffectCost = 112.5\nShrineLampMaxStorage = 100.0\n')
    with server(work, cp, 'before', port) as game:
        game.command('forceload add 0 0 63 15', 'to be force loaded')
        for x in POSITIONS:
            prepare_entity_chunk(game, f'{x} 80 8')
        game.command('gamerule minecraft:random_tick_speed 0', 'random_tick_speed is now set to: 0')
        game.command('fill 0 79 0 63 79 15 stone', 'Successfully filled')
        game.command('tick freeze', 'The game is frozen')
        game.command('tick rate 100', 'Set the target tick rate to 100')
        # Position 56's old 79-tick schedule would fire at 1, 80 and 159. A true 80-tick
        # interval must charge exactly twice in 160 ticks, regardless of initial phase.
        now = int(game.command('time query gametime', r'The game time is (\d+) tick')[1])
        delay = -(now + (81 + 8 * 31) * 31 + 56 + 1) % 79
        if delay:
            step(game, delay)
        for x in (8, 24):
            place(game, x, 0.3125, 0)
            game.command(f'summon touhou_little_maid:maid {x - 2}.5 80 8.5 '
                         f'{{NoAI:1b,PersistenceRequired:1b,Tags:["lamp{x}"]}}', 'Summoned new')
        place(game, 40, 99.75, -1)
        place(game, 56, 2.0, 1)
        initial = [(0.3125, 0, 0)] * 2 + [(99.75, -1, 0), (2.0, 1, 0)]
        require(balances(game, 'Seeded') == initial, 'Invalid starting state')
        game.command('save-all flush', 'Saved the game')
        game.command(f'summon {ORB} 42.5 80 8.5 {{Health:5s,Value:25s}}', 'Summoned new')
        step(game, 80)
        require(state(game, 40) == (100.0, -1, 0), 'Did not fill to the cap')
        no_orbs(game)
        game.command(f'summon {ORB} 42.5 80 8.5 {{Health:5s,Value:50s,Tags:["overflow"]}}', 'Summoned new')
        step(game, 80)
        live = balances(game, 'After 160 ticks')
        require(live[:3] == [(0.0625, 0, 0)] * 2 + [(100.0, -1, 0)], 'Unexpected P, effect or overflow flag')
        require(entity_data_for(game, '@e[tag=overflow,limit=1]', 'Value') == '50s', 'Lost excess P')
        speed_boost(game)
        # Only the second matching lamp's chunk gets an unrelated write after the baseline save.
        game.command('setblock 25 80 10 minecraft:stone', 'Changed the block')
        game.command('data merge block 40 81 8 {OverflowDelete:1b}', 'Modified block data')
        step(game, 80)
        no_orbs(game)
        final = balances(game, 'After 240 ticks')
        require(final[:3] == [(0.0625, 0, 0)] * 2 + [(100.0, -1, 1)], 'Overdraw or incorrect overflow handling')
        game.command('tick rate 20', 'Set the target tick rate to 20')

    disk = saved_power(work)
    # A stale balance could be silently debited again while the chunks load. Disable cost only on restart.
    updated, count = re.subn(r'(?m)^(\s*ShrineLampEffectCost = )112\.5$', r'\g<1>0.0', config.read_text())
    require(count == 1, 'Missing test cost')
    config.write_text(updated)
    with server(work, cp, 'after', port) as game:
        for x in POSITIONS:
            prepare_entity_chunk(game, f'{x} 80 8')
        restored = balances(game, 'Restart with zero cost')
        speed_boost(game)
    require(saved_power(work) == disk == [row[0] for row in restored], 'Stopped and restored P disagree')
    require(restored == final, f'Automatic debit reverted: {final} -> {restored}')
    require(live[3] == (1.75, 1, 0) and final[3] == (1.625, 1, 0), 'Expected one charge per 80 ticks')
    print('PASS: automatic P debit, control write, speed II, capacity, overflow, stopped chunks and zero-cost restart')


if __name__ == '__main__':
    run()
