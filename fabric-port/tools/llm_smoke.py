"""Real C2S chat and server callbacks, synthetic OpenAI completions, no external AI traffic."""

import json
import re
import shutil
from http.server import BaseHTTPRequestHandler, HTTPServer
from threading import Thread

from admin_smoke import request, result
from smoke import (TestClients, build_probe, client_runtime, client_session, entity_data_for, fabric,
                   prepare_entity_chunk, prepare_server, require, server, verify)

MAX = 2**31 - 1
LIMIT_KEY = 'message.touhou_little_maid.ai_chat.max_tokens_limit'


def start(game, client, test):
    maid = game.command('tlm_test_llm start ' + test, rf'TLM_LLM start {test} maid=(\d+) sender=\d+')[1]
    if not test.startswith('setting'):
        request(client, f'LLM {maid} {test}')
    if test == 'denied':
        client.expect(r'TLM_ADMIN key=commands.list.players')  # next command on the same connection
    elif test == 'capped':
        client.expect(r'TLM_ADMIN key=message.touhou_little_maid.ai_chat.max_tokens_limit')
    else:
        expected = 'AutoGenSettingCallback' if test.startswith('setting') else (
            'HistorySummaryCallback' if test.startswith('summary') else 'LLMCallback')
        game.expect(f'TLM_LLM sent {test} 1 {expected}$')
    return maid


def release(game, test, kind):
    game.command('tlm_test_llm release ' + kind, rf'TLM_LLM queued {test} {kind} key=-?\d+')
    game.expect(f'TLM_LLM fence {test} {kind}$')


def check(game, errors, test, tokens, history, requests=1, *, last=0, bubbles=0, waiting=0, sitting=False,
          summary=False, setting=False, guest=0, running=False):
    result = game.command('tlm_test_llm check', f'TLM_LLM result {test} (.*)')[1]
    fields = dict(part.split('=') for part in result.split())
    same = not test.endswith('_swap') and test not in ('before', 'replaced', 'offline', 'returned')
    require((fields['sender'] == fields['owner']) == same and (fields['owner'] == '-1') == (test == 'offline')
            and fields['uuid'] == str(same or test == 'returned').lower(), 'Invalid test ownership: ' + result)
    expected = dict(tokens=f'{tokens}:{guest}', last=last, history=history, requests=requests, sitting=sitting,
                    summary=summary, running=running, setting=setting, bubbles=bubbles, waiting=waiting,
                    replacement=test == 'replaced', alive=test != 'removed')
    for key, value in expected.items():
        if fields[key] != str(value).lower():
            errors.append(f'{test} {key}: {fields[key]} != {value}')
    return fields


def exercise(game, owner, guest, errors):
    uuid = entity_data_for(game, 'TlmTest', 'UUID')
    game.command('summon touhou_little_maid:maid 7.5 80 8.5 {NoAI:1b,PersistenceRequired:1b,Owner:' + uuid + '}',
                 'Summoned new')
    start(game, guest, 'denied')
    check(game, errors, 'denied', 0, 0, 0)
    start(game, owner, 'capped')
    check(game, errors, 'capped', MAX, 0, 0)
    for test in ('normal', 'equal', 'over', 'error', 'setting', 'sit', 'skill', 'summary', 'summary_error'):
        start(game, owner, test)
        if test in ('sit', 'skill'):
            release(game, test, test)
            if test == 'skill':
                release(game, test, 'child')
        if test.startswith('summary'):
            release(game, test, 'error' if test == 'summary_error' else 'compress')
        release(game, test, 'error' if test == 'error' else 'text')
        count = {'sit': 2, 'skill': 3, 'summary': 2, 'summary_error': 2}.get(test, 1)
        tokens = {'equal': MAX, 'over': MAX, 'error': 0, 'summary_error': 3}.get(test, count * 3)
        size = {'sit': 4, 'skill': 5, 'summary': 34, 'summary_error': 38, 'over': 1, 'error': 1, 'setting': 0}
        check(game, errors, test, tokens, size.get(test, 2), count, last=0 if test == 'error' else 3,
              bubbles=int(test not in ('over', 'error')), sitting=test in ('sit', 'skill'),
              summary=test == 'summary', setting=test == 'setting')
        request(owner, f'TOKENS {tokens}')
    # Published usage belongs to the original live session, never to a replacement owner.
    for test in ('before', 'queued_swap', 'replaced', 'error_swap', 'sit_swap', 'skill_swap', 'setting_swap',
                 'summary_swap', 'summary_error_swap'):
        start(game, owner, test)
        if test == 'skill_swap':
            release(game, test, 'skill')
        kind = {'sit_swap': 'sit', 'skill_swap': 'child'}.get(test, 'error' if 'error' in test else 'text')
        release(game, test, kind)
        size = {'setting_swap': 0, 'skill_swap': 2}.get(test, 36 if test.startswith('summary') else 1)
        fields = check(game, errors, test, 0 if kind == 'error' else 6 if test == 'skill_swap' else 3,
                       size, 2 if test == 'skill_swap' else 1, last=1000000 if test.startswith('summary') else
                       3 if test == 'skill_swap' else 0, bubbles=int(test == 'replaced'), waiting=int(test == 'replaced'))
        for client, number in zip((owner, guest), fields['tokens'].split(':'), strict=True):
            request(client, 'TOKENS ' + number)

    # Check both sides of dispatch to a knowledge child without contacting the Wiki.
    for test in ('wiki', 'wiki_swap', 'wiki_child_swap'):
        start(game, owner, test)
        release(game, test, 'wiki')
        release(game, test, 'page')
        if test != 'wiki_swap':
            release(game, test, 'child')
        if test == 'wiki':
            release(game, test, 'text')
            check(game, errors, test, 9, 5, 3, last=3, sitting=True, bubbles=1)
        else:
            count = 1 if test == 'wiki_swap' else 2
            check(game, errors, test, count * 3, 2, count, last=3)
    for test in ('voice', 'voice_swap'):
        start(game, owner, test)
        release(game, test, 'voice')
        if test == 'voice':
            check(game, errors, test, 3, 2, last=3, bubbles=1)
        else:
            check(game, errors, test, 3, 1)
    # The previous owner's summary completes while the new owner's summary is running.
    start(game, owner, 'summary_old')
    start(game, guest, 'summary_next')
    release(game, 'summary_next', 'prior')
    check(game, errors, 'summary_next', 3, 36, last=1000000, running=True)
    release(game, 'summary_next', 'compress')
    release(game, 'summary_next', 'text')
    check(game, errors, 'summary_next', 3, 34, 2, last=3, bubbles=1, summary=True, guest=6)


def equipment(game, owner, guest, errors):
    target = '@e[type=touhou_little_maid:maid,limit=1]'
    task = '"fabric:attachments"."touhou_little_maid:task".task_id'
    rod = '{id:"minecraft:fishing_rod",count:1,components:{"minecraft:damage":6}}'
    game.command(f'data modify entity {target} MaidInventory.stacks[0] set value {rod}', 'Modified entity data')
    for test in ('equip_swap', 'equip_blocked', 'equip_ok'):
        held = 'shulker_box' if test == 'equip_blocked' else 'apple 21'
        game.command(f'item replace entity {target} weapon.mainhand with {held}', 'Replaced a slot')
        before = [entity_data_for(game, target, key) for key in ('equipment.mainhand', 'MaidInventory.stacks')]
        require('fishing_rod' in before[1], 'Missing rod before ' + test)
        start(game, owner, test)
        release(game, test, 'equip')
        if test == 'equip_swap':
            check(game, errors, test, 3, 1)
        else:
            release(game, test, 'text')
            check(game, errors, test, 6, 4, 2, last=3, bubbles=1)
        expected_task = 'idle' if test == 'equip_swap' else 'fishing'
        require(entity_data_for(game, target, task) == f'"touhou_little_maid:{expected_task}"', test)
        if test != 'equip_ok':
            require(before == [entity_data_for(game, target, key) for key in ('equipment.mainhand', 'MaidInventory.stacks')],
                    'Unexpected equipment change: ' + test)
        else:
            require(entity_data_for(game, target, 'equipment.mainhand.id') == '"minecraft:fishing_rod"' and
                    entity_data_for(game, target, 'equipment.mainhand.components."minecraft:damage"') == '6' and
                    entity_data_for(game, target, 'MaidInventory.stacks[0]') == before[0], 'Incomplete rod exchange')
        request(owner, 'TOKENS ' + ('3' if test == 'equip_swap' else '6'))
        request(guest, 'TOKENS 0')


def targeting(game, owner, guest, errors):
    game.command('time set noon', 'Set minecraft:overworld to time marker minecraft:noon')
    game.command('summon cow 9 80 8 {NoAI:1b,UUID:[I;0,0,0,9450]}', 'Summoned new')
    target = '@e[type=touhou_little_maid:maid,limit=1]'
    game.command(f'item replace entity {target} weapon.mainhand with iron_sword', 'Replaced a slot')
    for test, expected in [('order_swap', 'fishing'), ('order_guest', 'feed_animal'),
                           ('order_owner', 'attack'), ('order_cow', 'attack')]:
        start(game, owner, test)
        release(game, test, 'order')
        if test == 'order_swap':
            check(game, errors, test, 3, 1)
        else:
            release(game, test, 'text')
            check(game, errors, test, 6, 4, 2, last=3, bubbles=1)
        task = entity_data_for(game, target, '"fabric:attachments"."touhou_little_maid:task".task_id')
        require(task == f'"touhou_little_maid:{expected}"', test + ': ' + task)
        request(owner, 'TOKENS ' + ('3' if test == 'order_swap' else '6'))
        request(guest, 'TOKENS 0')


def endpoints(game, owner, guest, errors):
    """Use the production HTTP client, never an external model or a real credential."""
    received = []

    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):
            payload = json.loads(self.rfile.read(int(self.headers['Content-Length'])))
            received.append((self.path, payload.get('model'), payload['messages'][-1]['content'].endswith('endpoint_retry')))
            body = b'{"usage":{"total_tokens":3},"choices":[{"message":{"content":"endpoint_success"}}]}'
            self.send_response(200)
            self.send_header('Content-Type', 'application/json')
            self.send_header('Content-Length', str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def log_message(self, *args):
            pass

    with HTTPServer(('127.0.0.1', 0), Handler) as http:
        worker = Thread(target=http.serve_forever, daemon=True)
        worker.start()
        try:
            for case in ['setting_endpoint_bad', 'endpoint_header', 'endpoint_bad']:
                test = f'{case}_{http.server_port}'
                maid = start(game, owner, test)
                key = 'request_sending_error' if case == 'endpoint_header' else 'invalid_endpoint'
                owner.expect('TLM_ADMIN key=ai.touhou_little_maid.chat.llm.' + key + '$')
                check(game, errors, test, 0, int(not case.startswith('setting')))
                require(not received, 'Bad config reached HTTP server')
            # Reuse the failed request's player, maid, history and connection.
            request(owner, f'LLM {maid} endpoint_retry')
            game.expect(f'TLM_LLM sent {test} 2 LLMCallback$')
            owner.expect(r'\[CHAT\].*endpoint_success')
            check(game, errors, test, 3, 3, 2, last=3, bubbles=1)
            request(owner, 'TOKENS 3')
            request(guest, 'TOKENS 0')
        finally:
            http.shutdown()
            worker.join()
    require(received == [('/v1/chat/completions', 'fixture', True)], f'Unexpected HTTP calls {received}')
    print('PASS: invalid endpoint and header, no waiting bubble, one loopback POST, same-session retry')


def malformed_responses(game, owner, guest, errors):
    """Malformed successful HTTP responses should use the existing failure and retry paths."""
    def mark(name):
        game.send(f'tellraw @a "response_end_{name}"')
        for client in (owner, guest):
            client.expect(r'\[CHAT\] response_end_' + name + '$')

    mark('begin')
    notices = {}
    for test, kind, usage in [('bad_empty', 'empty_body', 0), ('bad_null', 'json_null', 0),
                              ('bad_missing', 'no_choices', 3), ('setting_bad', 'json_null', 0),
                              ('bad_null_swap', 'json_null', 0), ('bad_first_swap', 'null_first', 3),
                              ('bad_first', 'null_first', 3)]:
        maid = start(game, owner, test)
        release(game, test, kind)
        stale = test.endswith('_swap')
        check(game, errors, test, usage, int(test != 'setting_bad'), last=0 if stale else usage)
        request(owner, f'TOKENS {usage}')
        request(guest, 'TOKENS 0')
        mark(test)
        key = 'chat_choice_is_empty' if usage else 'json_decode_error'
        notices[test] = [] if stale else [key]

    # Retry on the same connection without resetting the prior input, counters or bubbles.
    request(owner, f'LLM {maid} retry')
    game.expect('TLM_LLM sent bad_first 2 LLMCallback$')
    release(game, 'bad_first', 'text')
    check(game, errors, 'bad_first', 6, 3, 2, last=3, bubbles=1)
    request(owner, 'TOKENS 6')
    for test, kind, usage in [('summary_bad_null', 'json_null', 0), ('summary_bad_first', 'null_first', 3)]:
        start(game, owner, test)
        release(game, test, kind)
        check(game, errors, test, usage, 37, 2, last=1000000, bubbles=1, waiting=1)
        release(game, test, 'text')
        check(game, errors, test, usage + 3, 38, 2, last=3, bubbles=1)
    start(game, owner, 'bad_skill')
    for step in ('skill', 'json_null', 'text'):
        release(game, 'bad_skill', step)
    check(game, errors, 'bad_skill', 6, 5, 3, last=3, sitting=True, bubbles=1)
    mark('recovery')
    notices['recovery'] = []
    return notices


def check_response_messages(log, player, notices, errors):
    _, found, log = log.partition('[CHAT] response_end_begin\n')
    require(found, f'{player}: missing response start')
    for name, keys in notices.items():
        before, found, log = log.partition(f'[CHAT] response_end_{name}\n')
        require(found, f'{player}: missing response marker {name}')
        actual = re.findall(r'TLM_ADMIN key=ai\.touhou_little_maid\.chat\.llm\.(\S+)', before)
        expected = keys if player == 'TlmTest' else []
        if actual != expected:
            errors.append(f'{player} {name}: expected {expected}, got {actual}')


def quotas(game, owner, guest, errors):
    """A sent request costs 3 on success, 0 on transport failure; limit is 9. Never reset between releases."""
    game.command('scoreboard objectives add admin dummy', 'Created new objective')
    messages = {}

    def mark(name, expect_limit=False):
        marker = 'quota_end_' + name
        game.send(f'tellraw @a "{marker}"')
        for client in (owner, guest):
            client.expect(r'\[CHAT\] ' + marker + '$')
        messages[marker] = int(expect_limit)

    def set_usage(count):
        result(game, f'tlm ai_chat tokens set TlmTest {count}', 1)
        request(owner, f'TOKENS {count}')

    mark('begin')
    for test, steps, history, last in (
            ('summary_quota_equal', (6, 'compress'), 32, 0),
            ('summary_quota_over', (7, 'compress'), 36, 1000000),
            ('summary_quota_error', (9, 'error'), 36, 1000000),
            ('summary_quota_missing', (6, 'no_choices'), 36, 1000000),
            ('quota_sit_equal', (6, 'sit'), 1, 3),
            ('quota_skill_first', (6, 'skill'), 1, 3),
            ('quota_skill_equal', ('skill', 6, 'child'), 2, 3),
            ('quota_skill_over', ('skill', 7, 'child'), 2, 3),
            ('quota_skill_error', ('skill', 9, 'error'), 2, 3),
            ('quota_wiki_page', ('wiki', 9, 'page'), 2, 3),
            ('quota_wiki_equal', ('wiki', 'page', 6, 'child'), 2, 3),
            ('quota_wiki_over', ('wiki', 'page', 7, 'child'), 2, 3),
            ('summary_quota_swap', (7, 'compress'), 36, 1000000),
            ('quota_sit_over', (7, 'sit'), 1, 3)):
        maid = start(game, owner, test)
        for step in steps:
            if isinstance(step, int):
                set_usage(step)  # replace the server attachment while the model or page is pending
            else:
                release(game, test, step)
        check(game, errors, test, 9, history, 1 + int('child' in steps or test == 'quota_skill_error'),
              last=last, summary=test == 'summary_quota_equal')
        request(owner, 'TOKENS 9')
        mark(test, not test.endswith('_swap'))

    # Same player, maid and history. A real admin reset must immediately allow a new C2S chat.
    set_usage(6)
    request(owner, f'LLM {maid} retry')
    game.expect('TLM_LLM sent quota_sit_over 2 LLMCallback$')
    release(game, 'quota_sit_over', 'text')
    check(game, errors, 'quota_sit_over', 9, 3, 2, last=3, bubbles=1)
    request(owner, 'TOKENS 9')
    mark('retry')
    for test, steps, tokens in [('quota_skill_ok', ('skill', 'child', 'text'), 9),
                                ('quota_skill_recover', ('skill', 'error', 'text'), 6),
                                ('quota_wiki_recover', ('wiki', 'page', 'error', 'text'), 6)]:
        start(game, owner, test)
        for step in steps:
            release(game, test, step)
        check(game, errors, test, tokens, 5, 3, last=3, sitting=True, bubbles=1)
        request(owner, f'TOKENS {tokens}')
        mark(test)
    return messages


def check_quota_messages(log, player, messages, errors):
    for marker, count in messages.items():
        before, found, log = log.partition('[CHAT] ' + marker + '\n')
        require(found, f'{player}: missing {marker}')
        if marker == 'quota_end_begin':
            continue
        expected = count if player == 'TlmTest' else 0
        keys = re.findall(r'TLM_ADMIN key=((?:ai\.touhou_little_maid\.chat\.llm\.|message\.touhou_little_maid\.ai_chat\.)\S+)', before)
        if keys != [LIMIT_KEY] * expected or before.count('[CHAT] AI 聊天 token 超过上限，无法继续使用') != expected:
            errors.append(f'{player} {marker}: expected {expected} limits only, got {keys}')


def fresh_state(game, owner, guest):
    # Read before the next test's start command resets owner, memory and both players' usage.
    target = '@e[type=touhou_little_maid:maid,limit=1]'
    keys = ('UUID', 'Owner', 'MaidLastChatTokenUsage', 'MaidHistoryChat')
    state = {key: entity_data_for(game, target, key) for key in keys}
    require(state['Owner'] == entity_data_for(game, 'TlmGuest', 'UUID') and state['MaidLastChatTokenUsage'] == '3'
            and 'llm_reply_fresh' in state['MaidHistoryChat'], 'Missing fresh guest reply: ' + str(state))
    for name, client, count in [('TlmTest', owner, 0), ('TlmGuest', guest, 3)]:
        request(client, f'TOKENS {count}')
        value = entity_data_for(game, name, '"fabric:attachments"."touhou_little_maid:chat_tokens".num')
        require(value == str(count), f'{name}: unexpected usage {value}')
    return state


def run():
    artifact = verify()
    work, port, cp = prepare_server(artifact, 'llm-test-')
    directory = work / 'server'
    api, = (directory / 'mods').glob('fabric-api-*.jar')
    config_api, = (directory / 'mods').glob('forgeconfigapiport-fabric-*.jar')
    build_probe(directory, [*cp, config_api], api, artifact, 'LlmSenderProbe', server_side=True,
                extra_mixins=('LlmWikiProbeMixin',))
    shutil.copyfile(directory / 'probe.jar', directory / 'mods/llm-sender.jar')
    build_probe(work, [*fabric('client'), *client_runtime()[1]], api, artifact, extra_mixins=('LlmVoiceProbeMixin',))
    skill = directory / 'config/touhoulittlemaid-liequan/skills/fixture'
    skill.mkdir(parents=True)
    (skill / 'skill.md').write_text('---\nname: fixture\ndescription: local\nmetadata:\n  tlm-type: knowledge\n---\nstone\n')
    errors = []
    with TestClients() as clients:
        dedicated, notices, markers, saved = first_boot(work, artifact, port, cp, clients, errors)
        with server(work, cp, 'reload', port, clients=clients) as game:
            prepare_entity_chunk(game)
            with client_session(work, artifact, port, game, 'ADMIN') as owner, \
                    client_session(work, artifact, port, game, 'ADMIN_GUEST') as guest:
                require(fresh_state(game, owner, guest) == saved, 'Chat changed on restart')
                print('PASS: fresh guest history, last usage, maid identity and both token counts after restart')
                start(game, owner, 'removed')
                release(game, 'removed', 'text')
                check(game, errors, 'removed', 0, 1, bubbles=1, waiting=1)
                game.send('tellraw @a "llm_done"')
                for client in (owner, guest):
                    client.expect(r'\[CHAT\] llm_done')
        require(clients.sessions == 6 and len(clients.players) == 2, 'Unexpected client restart')
    validate(dedicated + game.log.read_text(), clients, notices, markers, errors)


def first_boot(work, artifact, port, cp, clients, errors):
    with server(work, cp, 'dedicated', port, clients=clients) as game:
        game.command('forceload add 0 0', 'to be force loaded')
        game.command('tick sprint 100', 'Sprint completed')
        game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
        with client_session(work, artifact, port, game, 'ADMIN') as owner:
            with client_session(work, artifact, port, game, 'ADMIN_GUEST') as guest:
                exercise(game, owner, guest, errors)
                endpoints(game, owner, guest, errors)
                equipment(game, owner, guest, errors)
                targeting(game, owner, guest, errors)
                notices = malformed_responses(game, owner, guest, errors)
                markers = quotas(game, owner, guest, errors)
                start(game, guest, 'offline')
            release(game, 'offline', 'text')
            check(game, errors, 'offline', 0, 1, guest=-1)
            with client_session(work, artifact, port, game, 'ADMIN_GUEST') as guest:
                start(game, guest, 'returned')
            with client_session(work, artifact, port, game, 'ADMIN_GUEST') as guest:
                release(game, 'returned', 'text')
                check(game, errors, 'returned', 0, 1)
                start(game, guest, 'fresh')
                release(game, 'fresh', 'text')
                check(game, errors, 'fresh', 0, 2, last=3, bubbles=1, guest=3)
                saved = fresh_state(game, owner, guest)
    dedicated = game.log.read_text()
    require(dedicated.count('TlmGuest joined the game') == dedicated.count('TlmGuest left the game') == 3,
            'Missing reconnect')
    return dedicated, notices, markers, saved


def validate(dedicated, clients, notices, markers, errors):
    require(dedicated.count('TLM_LLM wiki local stone') == 7, 'Expected exactly seven synthetic Wiki lookups')
    success = 'Switched to task touhou_little_maid:fishing'
    require(re.findall(r'TLM_LLM equipment (.*)', dedicated) == [
        'equip_blocked ' + success + ', but a required item is missing', 'equip_ok ' + success], 'Wrong equipment replies')
    require(re.findall(r'TLM_LLM order (.*)', dedicated) == [
        'order_guest The task switch succeeded, but cannot attack TlmGuest because it is excluded by attack rules.',
        'order_owner The task switch succeeded, but cannot attack TlmTest because it is excluded by attack rules.',
        'order_cow The task switch succeeded, and the attack target is successfully set to Cow'], 'Wrong target replies')
    dispatches = re.findall(r'TLM_LLM dispatch (\w+) used=(\d+) limit=(\d+)', dedicated)
    require(len(dispatches) == len(re.findall(r'TLM_LLM sent \w*quota\w* ', dedicated)) > 0, 'Missing dispatch trace')
    for name, used, limit in dispatches:
        if int(used) >= int(limit) or limit != '9':
            errors.append(f'{name}: dispatched at {used}/{limit}')
    for name in ('skill', 'skill_swap', 'wiki', 'wiki_child_swap', 'bad_skill'):
        require(f'TLM_LLM sent {name} 2 GroundedAnswerCallback' in dedicated, 'No knowledge child for ' + name)
    # A timeout can also resume the parent. Require the actual child decode failure instead.
    require(dedicated.count('Grounded answer request failed, error code 2: Empty LLM response') == 1,
            'Missing or repeated malformed knowledge response')
    for player, client in clients.players.items():
        log = client.log.read_text()
        require('invalid_url_marker' not in log + dedicated and 'private_header_marker' not in log + dedicated,
                'Request setup error exposed configuration')
        require(log.count('TLM_ADMIN key=ai.touhou_little_maid.chat.llm.invalid_endpoint') == (2 if player == 'TlmTest' else 0),
                'Wrong endpoint error recipient')
        if player == 'TlmGuest':
            require('endpoint_success' not in log and 'TLM_ADMIN key=ai.touhou_little_maid.chat.llm.request_sending_error' not in log,
                    'Visitor received endpoint reply or error')
        check_response_messages(log, player, notices, errors)
        check_quota_messages(log, player, markers, errors)
        messages = re.findall(r'\[CHAT\].*?(llm_(?:reply|error)_\w+)', log)
        voices = re.findall(r'TLM_LLM voice (.*)', log)
        require(voices == (['system spoken_voice'] if player == 'TlmTest' else []), f'{player}: voices {voices}')
        expected = ['llm_reply_summary_next', 'llm_reply_fresh'] if player == 'TlmGuest' else [
            'llm_reply_normal', 'llm_reply_equal', 'llm_error_error', 'llm_reply_sit',
            'llm_reply_skill', 'llm_reply_summary', 'llm_reply_summary_error', 'llm_reply_wiki', 'llm_reply_voice',
            'llm_reply_equip_blocked', 'llm_reply_equip_ok',
            'llm_reply_order_guest', 'llm_reply_order_owner', 'llm_reply_order_cow',
            'llm_reply_bad_first', 'llm_reply_summary_bad_null', 'llm_reply_summary_bad_first', 'llm_reply_bad_skill',
            'llm_reply_quota_sit_over', 'llm_reply_quota_skill_ok', 'llm_reply_quota_skill_recover', 'llm_reply_quota_wiki_recover']
        if messages != expected:
            errors.append(f'{player} messages: {messages} != {expected}')
        for key, count in [(LIMIT_KEY, 2 + sum(markers.values())),
                           ('ai.touhou_little_maid.chat.llm.auto_gen_setting', 1)]:
            if log.count('TLM_ADMIN key=' + key) != (count if player == 'TlmTest' else 0):
                errors.append(f'{player}: wrong count for {key}')
    require(not errors, '\n'.join(errors))
    require(dedicated.count('TLM_LLM result ') == 73, 'Missing server checkpoints')
    print('PASS: 73 LLM checks, real C2S ownership, targeting, equipment, both token attachments, quotas, replies, malformed responses, summary, setting, tools, '
          'owner changes, disconnect, same-UUID reconnect, recovery, removal, Wiki child and decoded voice packet')


if __name__ == '__main__':
    run()
