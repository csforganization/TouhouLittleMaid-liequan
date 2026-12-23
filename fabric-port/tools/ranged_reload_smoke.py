"""Save arrows in flight, then let the dedicated server resolve their hits after restart. No probe mod."""
from smoke import entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify
from task_target_smoke import OWNER, GUEST, mob, setup, uid
from utility_smoke import step

MAID = 'touhou_little_maid:maid'
# Shooter, first victim, second victim. Null owners are not a match. Ignore rules are not global invulnerability.
LANES = [
    ('same', OWNER, MAID, OWNER, 'cow'),
    ('different', OWNER, MAID, GUEST, 'cow'),
    ('unowned', None, MAID, None, 'cow'),
    ('ignored', OWNER, 'sheep', None, 'cow'),
    ('vanilla', None, 'sheep', None, 'cow'),
    ('both', OWNER, 'sheep', None, MAID),
    ('wolf', OWNER, 'wolf', OWNER, 'cow'),
]


def hp(game, key):
    return float(entity_data_for(game, uid(key), 'Health').rstrip('f'))


def run():
    work, port, cp = prepare_server(verify(), 'tasks-')
    config = work / 'server/config'
    config.mkdir()
    with (config / 'touhoulittlemaid-liequan-common.toml').open('x') as f:
        f.write('[maid]\nMaidRangedAttackIgnore = ["minecraft:sheep"]\n')
    before = {}
    with server(work, cp, 'launch', port) as game:
        setup(game)
        game.command('tick freeze', 'The game is frozen')
        game.command('fill 13 80 0 13 82 15 stone', 'Successfully filled')
        for i, (lane, owner, first, ally, last) in enumerate(LANES):
            z = 1.5 + 2 * i
            mob(game, 'cow' if lane == 'vanilla' else MAID, 9510+i, 1, z, 'Owner:' + owner if owner else '')
            mob(game, first, 9520+i, 6, z, 'Owner:' + ally if ally else '')
            mob(game, last, 9530+i, 10, z, 'Owner:' + OWNER if last == MAID else '')
            # Integer X would center the summon at 2.5 rather than 2.0.
            game.command(f'summon arrow 2.0 80.55 {z} {{Owner:[I;0,0,0,{9510+i}],UUID:[I;0,0,0,{9540+i}],'
                         'Motion:[2.5d,0d,0d],NoGravity:1b,damage:1.0d}', 'Summoned new')
            require(entity_data_for(game, uid(9540+i), 'Pos') == f'[2.0d, 80.55d, {z}d]', lane)
        step(game, 1)
        for i, (lane, *_) in enumerate(LANES):
            arrow = uid(9540+i)
            require(entity_data_for(game, arrow, 'Owner') == f'[I; 0, 0, 0, {9510+i}]', lane)
            pos = entity_data_for(game, arrow, 'Pos')
            require(pos.startswith('[4.5d,'), pos)
            before[lane] = hp(game, 9520+i), hp(game, 9530+i)
            print('SAVED', lane, pos, *before[lane])
    lost = {}
    with server(work, cp, 'reloaded', port) as game:
        prepare_entity_chunk(game)
        game.command('tick freeze', 'The game is frozen')
        for i, (lane, *_) in enumerate(LANES):
            first, last = before[lane]
            lost[lane] = first - hp(game, 9520+i), last - hp(game, 9530+i)
            print('IMPACT', lane, *lost[lane])
        arrow = uid(9545)
        embedded = entity_data_for(game, arrow, 'inGround'), entity_data_for(game, arrow, 'Pos')
        print('WALL', *embedded)
    for lane, (front, back) in lost.items():
        require((front > 0) == (lane in ('different', 'unowned', 'vanilla')) and
                (back > 0) == (lane in ('same', 'ignored', 'wolf')), str(lost))
    require(embedded[0] == '1b' and 12.8 < float(embedded[1].split(',')[0][1:-1]) <= 13, str(embedded))
    print('PASS: seven in-flight arrows across restart; first, last and wall hits')


if __name__ == '__main__':
    run()
