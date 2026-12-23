"""Check explicit profile data in serialized entity NBT, including both choices of the random initial voice."""

import re

from smoke import entity_data_for, prepare_entity_chunk, prepare_server, require, server, verify

PROFILE = '"fabric:attachments"."touhou_little_maid:profile"'
VOICE = PROFILE + '.sound_pack_id'
MODEL = 'touhou_little_maid:hakurei_reimu_2'
PACKS = ('touhou_little_maid', 'littlemaid_peco', 'custom-test', None, '')


def profile_tag(pack):
    field = '' if pack is None else f',sound_pack_id:"{pack}"'
    return '"touhou_little_maid:profile":{model_id:"' + MODEL + '"' + field + '}'


def spawn(game):
    for i, pack in enumerate(PACKS):
        game.command(f'summon touhou_little_maid:maid {3 + 3 * i}.5 80 8.5 '
                     f'{{Tags:["voice_{i}"],NoAI:1b,PersistenceRequired:1b,UUID:[I;0,0,0,{8201+i}],'
                     '"fabric:attachments":{' + profile_tag(pack) + '}}',
                     'Summoned new')


def snapshot(game):
    packs = []
    for i in range(len(PACKS)):
        target = f'@e[type=touhou_little_maid:maid,tag=voice_{i},limit=1]'
        require(entity_data_for(game, target, 'UUID') == f'[I; 0, 0, 0, {8201+i}]', 'Identity changed')
        raw = entity_data_for(game, target, PROFILE)
        require(f'model_id: "{MODEL}"' in raw, 'Lost profile/model')
        field = re.search(r'sound_pack_id: "([^"]*)"', raw)
        packs.append(field[1] if field else None)
    print('SERIALIZED profiles:', packs)
    return packs


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'models-')
    with server(work, cp, 'profile', port) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
        print('INPUT profiles:', PACKS)
        spawn(game)
        before = snapshot(game)
    with server(work, cp, 'profile-restart', port) as game:
        prepare_entity_chunk(game)
        after = snapshot(game)
    for actual, expected in zip(before, PACKS, strict=True):
        require(actual in PACKS[:2] if expected is None else actual == expected,
                f'Missing or changed voice in serialized profile: {expected!r} -> {actual!r}')
    require(before == after, 'Restart changed a sound pack')
    print('PASS: both built-ins, custom and empty IDs, and a legacy model-only profile were explicit and stable')


if __name__ == '__main__':
    run()
