"""Check the packaged /tlm commands using synthetic data and a loopback dedicated server."""

import argparse
import json
import re
from contextlib import contextmanager

from admin_smoke import (FIRST, LOADED, SECOND, check_packs, console, debug, local, owner, passed,
                         prepare_admin, reload_as_op, request, result, state)
from smoke import (CHAT_TOKENS, EXPERIENCE, MAID_COUNT, POWER, TestClients, client_session, entity_data_for,
                   require, server, verify)

COUNTERS = ('power', 'maid_num', 'ai_chat tokens')
KEYS = ('power', 'maid_num', 'chat_tokens')
PLAYERS = ('TlmTest', 'TlmGuest')
FINAL = ((1.25, 3, 9), (4.5, 6, 11))
CMD = 'commands.touhou_little_maid.'
BACKUP = 'message.touhou_little_maid.maid_backup.'
MISSING = 'aaaaaaaa-0000-4000-8000-000000000001'


def write_skill(folder, source, name='tlm-lab'):
    refs = folder / 'references'
    refs.mkdir(parents=True, exist_ok=True)
    (refs / 'en_us.md').write_text('ref-' + source)
    (folder / 'skill.md').write_text(f'---\nname: {name}\ndescription: {source}\n---\nbody-{source}\n')


def observe_skill(game, stage, expected, failures):
    output = game.command('tlm_test_skill', 'TLM_SKILL (.+)')[1]
    wanted = ('list=- summary=true selected=- reference=- reply=-' if expected == '-' else
              f'list={expected} summary=true selected={expected} reference=ref-{expected} reply=body-{expected}')
    if output != wanted:
        failures.append(f'{stage}: expected {wanted}, saw {output}')
    if expected != '-':
        description = game.command('tlm ai_chat skill', r'tlm-lab.*?(Pack|Local|Edited)\b')[1]
        require(description == expected, f'{stage}: /tlm ai_chat skill showed {description}')
    print('Skill phase:', stage, 'expected', expected, flush=True)


def check_skills(game):
    failures = []
    local = game.cwd / 'config/touhoulittlemaid-liequan/skills/fixture'
    pack = game.cwd / 'world/datapacks/tlm_skills'
    observe_skill(game, 'missing', '-', failures)
    pack.mkdir()
    (pack / 'pack.mcmeta').write_text(json.dumps({'pack': {'description': 'Offline skill fixture',
                                                         'min_format': [107, 1], 'max_format': [107, 1]}}))
    write_skill(pack / 'data/touhou_little_maid/skills/example', 'Pack')
    game.command('reload', r'Loaded \d+ advancements')
    observe_skill(game, 'pack only', 'Pack', failures)
    write_skill(local, 'Local')
    result(game, 'tlm ai_chat reload', 1)
    observe_skill(game, 'same name, different paths', 'Local', failures)
    game.command('reload', r'Loaded \d+ advancements')
    observe_skill(game, 'pack reloaded last', 'Local', failures)
    write_skill(local, 'Edited')
    result(game, 'tlm ai_chat reload', 1)
    observe_skill(game, 'config reloaded last', 'Edited', failures)
    write_skill(local, 'Other', 'tlm-other')
    result(game, 'tlm ai_chat reload', 1)
    observe_skill(game, 'config renamed', 'Pack', failures)
    game.command('datapack disable "file/tlm_skills"', r'Loaded \d+ advancements')
    observe_skill(game, 'pack disabled', '-', failures)
    write_skill(local, 'Local')
    result(game, 'tlm ai_chat reload', 1)
    observe_skill(game, 'config only', 'Local', failures)
    for action in ('skill', 'tool', 'context'):
        result(game, 'tlm ai_chat ' + action, 1)
    require(not failures, str(failures))
    print('PASS: /tlm ai_chat skill, summary, reference and offline use_skill response agree for all eight phases')


@contextmanager
def pair(game, artifact, port):
    with client_session(game.cwd.parent, artifact, port, game, 'ADMIN') as admin, \
            client_session(game.cwd.parent, artifact, port, game, 'ADMIN_GUEST') as guest:
        yield admin, guest


def denied(client):
    request(client, 'TREE user')
    for action in ('pack reload', 'debug steal_edible true', 'power set @a 4', 'maid_num set @a 2',
                   'ai_chat tokens set @a 8', 'ai_chat reload', f'maid {SECOND} xp 88',
                   f'maid {SECOND} no_ai false', 'backup get TlmGuest'):
        request(client, 'tlm ' + action, r'command\.unknown\.(command|argument)')


def check_counters(game, clients, label, expected):
    for name, client, values in zip(PLAYERS, clients, expected, strict=True):
        actual = tuple(entity_data_for(game, name, path) for path in (POWER, MAID_COUNT, CHAT_TOKENS))
        require(actual == (f'{values[0]}f', str(values[1]), str(values[2])), f'{label} {name}: {actual} != {values}')
        request(client, 'COUNTERS ' + ' '.join(map(str, values)))
    print(f'PASS: {label} server NBT and both local players: {expected}')


def query(game, expected):
    for i, branch in enumerate(COUNTERS):
        result(game, f'tlm {branch} get @a', 1)
        game.send(f'tlm {branch} get @a')
        rows = [game.expect(r'(TlmTest|TlmGuest): (\d+(?:\.\d+)?)$').groups() for _ in PLAYERS]
        require({name: float(value) for name, value in rows} == dict(zip(PLAYERS, (v[i] for v in expected))),
                f'Incorrect {branch} query: {rows}')


def counter_matrix(game, clients):
    admin, _ = clients
    for action, amounts, expected in (
            ('set @a', (2.5, 4, 8), ((2.5, 4, 8), (2.5, 4, 8))),
            ('min TlmGuest', (2, 3, 6), ((2.5, 4, 8), (0.5, 1, 2))),
            ('add @a', (3, 4, 6), ((5.0, 7, 13), (3.5, 5, 8))),
            ('add @a', (5, 2147483647, 2147483647), ((5.0, 7, 13), (5.0, 7, 13))),
            ('min @a', (5, 100, 100), ((0.0, 0, 0), (0.0, 0, 0)))):
        for branch, amount in zip(COUNTERS, amounts):
            result(game, f'tlm {branch} {action} {amount}', 1)
        check_counters(game, clients, f'{action} {amounts}', expected)
    for target, amounts, count in (('@a', FINAL[0], 2), ('TlmGuest', FINAL[1], 1)):
        for branch, key, amount in zip(COUNTERS, KEYS, amounts):
            request(admin, f'tlm {branch} set {target} {amount}')
            admin.expect('TLM_CMD ' + re.escape(CMD + key) + rf'\.handle\.info args={count} text=修改了{count}位玩家.+$')
        check_counters(game, clients, 'OP set ' + target, (FINAL[0], FINAL[0]) if count == 2 else FINAL)
    for branch, key, values in zip(COUNTERS, KEYS, zip(*FINAL)):
        request(admin, f'tlm {branch} get @a')
        response = 'TLM_CMD ' + re.escape(CMD + key) + r'\.get\.info args=(TlmTest|TlmGuest)\|([0-9.]+) text=.+$'
        rows = [admin.expect(response).groups() for _ in PLAYERS]
        require({name: float(value) for name, value in rows} == dict(zip(PLAYERS, values)), f'{branch}: {rows}')
        result(game, f'tlm {branch} set @a[tag=absent] 1', 0)
        result(game, f'tlm {branch} get @a[tag=absent]', 0)
        for arg in ('', ' -1', ' 6' if branch == 'power' else ' 2147483648'):
            # A parse failure is not a result of zero: no command callback runs at all.
            error = game.command(f'tlm {branch} set @a{arg}', r'Unknown or incomplete command|Incorrect argument|'
                                 r'(?:Float|Integer) must not be (?:less|more) than|Invalid integer|TlmTest: .*|players\x27 .* changed')
            require('changed' not in error[0] and 'TlmTest:' not in error[0], f'Bad {branch} input ran: {error[0]}')
    check_counters(game, clients, 'empty/invalid targets or values', FINAL)
    query(game, FINAL)


def missing_backups(game, admin, guest):
    filename = '2000-01-01-00-00-00.dat'
    for suffix, key, code, arg, text in (
            ('', 'player.no_data', 1, 'TlmGuest', '没有找到玩家 TlmGuest 的女仆备份数据'),
            (' ' + MISSING, 'maid.not_found', 1, MISSING, f'未找到 uuid 为 {MISSING} 的女仆'),
            (f' {MISSING} "{filename}"', 'file.not_found', 0, filename, f'找不到女仆备份文件 {filename}')):
        command = 'tlm backup get TlmGuest' + suffix
        expected = f'TLM_CMD {BACKUP}{key} args={arg} text={text}'
        for sender in ('console', 'op'):
            if sender == 'console':
                result(game, command, code)
            else:
                request(admin, command)
            reply = guest.expect(r'TLM_CMD message\.touhou_little_maid\.maid_backup\..+|TLM_ADMIN key=multiplayer\.message_not_delivered')[0]
            require(reply == expected, f'{sender} {command}: {reply} != {expected}')
    require(not passed(game, 'entity @a[nbt={Inventory:[{id:"touhou_little_maid:photo"}]}]'), 'Unexpected photo')
    print('PASS: both senders delivered localized backup errors to guest; console results 1/1/0')


def player_commands(game, admin, guest):
    for suffix in ('xp 60', 'no_ai true'):
        result(game, 'tlm maid TlmGuest ' + suffix, 1)
        request(admin, 'tlm maid TlmGuest ' + suffix, CMD + 'maid.not_maid')
    request(admin, f'tlm maid {SECOND} xp 19', CMD + 'maid.xp.success')
    for flag in ('false', 'true'):
        request(admin, f'tlm maid {SECOND} no_ai {flag}', CMD + 'maid.no_ai.success')
        require(passed(game, 'entity @e[tag=second,nbt={NoAI:1b}]') == (flag == 'true'), 'Bad maid NoAI')
    missing_backups(game, admin, guest)
    game.command('datapack enable "file/tlm_skills"', r'Loaded \d+ advancements')
    write_skill(game.cwd / 'config/touhoulittlemaid-liequan/skills/fixture', 'Edited')
    request(admin, 'tlm ai_chat reload', 'message.touhou_little_maid.ai_chat.reload_success')
    request(admin, 'tlm ai_chat skill', CMD + 'ai_chat.skill.header')
    admin.expect(r'TLM_CMD commands\.touhou_little_maid\.ai_chat\.skill\.entry args=tlm-lab\|Edited text=.+$')
    request(admin, 'tlm ai_chat tool', CMD + 'ai_chat.tool.header')
    admin.expect(r'TLM_CMD commands\.touhou_little_maid\.ai_chat\.tool\.entry args=use_skill text=.+$')
    request(admin, 'tlm ai_chat context', CMD + 'ai_chat.context.tool.header')
    admin.expect('TLM_ADMIN key=' + re.escape(CMD + 'ai_chat.context.prompt.header'))


def persisted(game, clients, failures, label):
    check_counters(game, clients, label, FINAL)
    query(game, FINAL)
    observe_skill(game, label, 'Edited', failures)
    check_packs(game, failures, 'Third', debug='false', steal='false', forward=0, reverse=0)
    require(entity_data_for(game, SECOND, EXPERIENCE) == '19' and entity_data_for(game, SECOND, 'NoAI') == '1b',
            'Maid XP or NoAI changed')
    ids = tuple(entity_data_for(game, target, 'UUID') for target in (*PLAYERS, FIRST, SECOND))
    require(len(set(ids)) == 4 and owner(game, SECOND) == ids[0], 'Wrong saved identities')
    require(not failures, str(failures))
    return ids, owner(game, FIRST)


def multiplayer(game, artifact, port, failures):
    game.command('forceload add 0 0', 'to be force loaded')
    game.command('tick sprint 100', 'Sprint completed')
    game.command('fill 0 79 0 15 79 15 stone', 'Successfully filled')
    with pair(game, artifact, port) as clients:
        admin, guest = clients
        # reload_as_op already checks normal-user denials. Don't concatenate two bursts of commands.
        query(game, ((0.0, 0, 0), (0.0, 0, 0)))
        reload_as_op(game, admin, artifact, failures)
        debug(game, admin, failures)
        request(admin, 'tlm debug steal_edible false')
        request(admin, 'tlm debug enable false', 'debug.touhou_little_maid.enable.false')
        state(game, failures, forward=0, reverse=0, debug='false', steal='false')
        counter_matrix(game, clients)
        player_commands(game, admin, guest)
        denied(guest)
        saved = persisted(game, clients, failures, 'guest denied while OP online')
        game.command('deop TlmTest', 'Made TlmTest no longer a server operator')
        denied(admin)
        require(persisted(game, clients, failures, 'deop') == saved, 'Identity changed at deop')
        return saved


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--server-only', action='store_true')
    args = parser.parse_args()
    artifact = verify()
    work, port, cp = prepare_admin(artifact, 'commands-')
    if not args.server_only:
        (work / 'server/config/touhoulittlemaid-liequan-common.toml').write_text(
            '[maid]\nOwnerMaxMaidNum = 7\n[ai]\nMaxTokensPerPlayer = 13\n')
    failures = []
    with TestClients() as clients:
        with server(work, cp, 'commands', port, clients=clients) as game:
            console(game, artifact, failures)
            require(not failures, str(failures))
            check_skills(game)
            if args.server_only:
                return
            saved = multiplayer(game, artifact, port, failures)
        with server(work, cp, 'commands-restart', port, clients=clients) as game:
            game.command('tick sprint 100', 'Sprint completed')
            with pair(game, artifact, port) as players:
                for client in players:
                    denied(client)
                local(players[0], 'LOCAL', failures, LOADED)
                require(persisted(game, players, failures, 'restart') == saved, 'Identity changed at restart')
        require(clients.sessions == 4 and set(clients.players) == set(PLAYERS), 'Client JVMs not reused')
    print('PASS: seven /tlm branches, two headless clients, OP/guest/deop and restart, four sessions')


if __name__ == '__main__':
    run()
