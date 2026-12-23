"""Run a focused packaged-mod regression. Never infer a pass for omitted suites."""

import argparse
from concurrent.futures import ThreadPoolExecutor
from contextlib import ExitStack, redirect_stdout
import hashlib
import importlib
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import time
from unittest.mock import patch

import smoke
import task_smoke
from verify_jar import ROOT, require, verify


# Pure servers have separate interpreters, worlds, ports and logs. The client phase
# must be serial: SessionProbe reconnects to the address of its first server.
GATES = ('portal_smoke', 'portal_contact_smoke')
LOOK = ('appearance_reopen_smoke', 'model_voice_smoke', 'appearance_smoke',
        'switcher_details_smoke', 'progression_player_smoke')
MENU = ('attack_edit_smoke', 'task_selection_smoke', 'bauble_navigation_smoke')
PROFILES = {
    'server': (),
    'tasks': ('task_smoke',),
    'appearance': LOOK,
    'menu': MENU,
    'main': ('smoke',),
    'full': (*LOOK, *MENU, 'task_smoke', 'smoke'),
}
FOLLOW = 'portal_follow_smoke'
BUILD = ROOT / 'build'


def plan(argv):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('profile', choices=PROFILES)
    parser.add_argument('--cases', nargs='+', choices=task_smoke.CASES, help='only for tasks; default: all')
    parser.add_argument('--jobs', type=int, choices=(1, 2), default=2, help='parallel pure servers only')
    parser.add_argument('--plan', action='store_true', help='print the selection without staging or launching')
    args = parser.parse_args(argv)
    if args.cases and (args.profile != 'tasks' or len(set(args.cases)) != len(args.cases)):
        parser.error('--cases requires tasks and distinct case names')
    groups = list(PROFILES[args.profile])
    if args.profile != 'server':
        groups.insert(groups.index('smoke') if 'smoke' in groups else len(groups), FOLLOW)
    return args, groups


def guard(artifact, digest):
    smoke.check_test_space()
    for path, minimum in ((BUILD, 6500), ('/tmp', 1216), ('/dev/shm', 1216)):
        require(shutil.disk_usage(path).free >= minimum * 2**20, f'Insufficient test space: {path}')
    require(list((BUILD / 'libs').glob('*.jar')) == [artifact]
            and hashlib.sha256(artifact.read_bytes()).hexdigest() == digest, 'Build changed during batch')


def pure(name, batch, digest):
    start = time.monotonic()
    log = batch / (name + '.log')
    with log.open('x') as output:
        result = subprocess.run([sys.executable, '-Bu', str(ROOT / 'tools' / (name + '.py'))],
                                stdout=output, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL)
    text = log.read_text()
    require(result.returncode == 0 and digest in text and '\nPASS: ' in text, f'{name} failed: {log}')
    root, = [line for line in text.splitlines() if line.startswith('Isolated test: ')]
    print(f'{name}: {time.monotonic() - start:.2f}s; {root}', flush=True)


def clients(groups, cases, artifact, digest, batch):
    port = None
    prepare = smoke.prepare_server
    console = sys.stdout

    def fresh(jar, prefix='smoke-', extras=()):
        nonlocal port
        require(jar == artifact and not extras, 'Cannot reuse clients across different mod sets')
        work, selected, cp = prepare(jar, prefix)
        print('Isolated test:', work, file=console, flush=True)
        if port is None:
            port = selected
        else:
            props = work / 'server/server.properties'
            data = props.read_text()
            key = f'server-port={selected}\n'
            require(data.count(key) == 1 and 'server-ip=127.0.0.1\n' in data, 'Unexpected test endpoint')
            props.write_text(data.replace(key, f'server-port={port}\n'))
        return work, port, cp

    class LocalClients(smoke.TestClients):
        # Preserve each original test's own identity and session-count assertions.
        def connect(self, work, jar, address, name, scenario):
            require(address == port and jar == artifact, 'Unexpected reconnect target')
            client = pool.connect(work, jar, address, name, scenario)
            self.players[name] = client
            self.sessions += 1
            return client

    def loaded_pack(work, jar):
        # The first suite installed the identical fixture on both clients before launch.
        require(set(pool.players) == {'TlmTest', 'TlmGuest'} and jar == artifact, 'Missing bound-pack clients')
        packs = [(p.cwd / 'config/touhoulittlemaid-liequan/packs/bound.zip').read_bytes() for p in pool.players.values()]
        require(packs[0] == packs[1] and packs[0], 'Mismatched bound packs')

    with smoke.TestClients() as pool:
        for name in groups:
            guard(artifact, digest)
            suite = importlib.import_module(name)
            flags = {'task_smoke': cases, 'smoke': ['--client']}.get(name, [])
            log = batch / (name + '.log')
            before, start = pool.sessions, time.monotonic()
            print('Starting', name, log, flush=True)
            # Only adapt the test entrypoint's launch dependencies. No game calls,
            # timing, test inputs or assertions are mocked.
            with log.open('x', buffering=1) as output, redirect_stdout(output), ExitStack() as stack:
                stack.enter_context(patch.object(sys, 'argv', [name, *flags]))
                stack.enter_context(patch.object(suite, 'prepare_server', fresh))
                stack.enter_context(patch.object(suite, 'TestClients', LocalClients))
                if name == 'model_voice_smoke':
                    require(suite.pack is sys.modules['appearance_reopen_smoke'].pack, 'Pack fixture changed')
                    stack.enter_context(patch.object(suite, 'pack', loaded_pack))
                suite.run()
            require(pool.sessions > before, f'No client sessions in {name}')
            ids = {n: p.proc.pid for n, p in pool.players.items()}
            print(f'{name}: {time.monotonic() - start:.2f}s; sessions={pool.sessions - before}; JVMs={ids}', flush=True)
    return pool.sessions


def run(argv=None):
    args, groups = plan(argv)
    print('Profile:', args.profile, 'pure:', *GATES, 'client:', *(groups or ['none']))
    omitted = [name for name in (*PROFILES['full'], FOLLOW) if name not in groups]
    print('Not selected:', *(omitted or ['none within this matrix']))
    if 'task_smoke' in groups:
        print('Task cases:', *(args.cases or task_smoke.CASES))
    if args.plan:
        return
    start = time.monotonic()
    artifact = verify()
    digest = hashlib.sha256(artifact.read_bytes()).hexdigest()
    guard(artifact, digest)
    batch = Path(tempfile.mkdtemp(prefix='regression-', dir=BUILD))
    print('Batch:', batch, flush=True)
    begin = time.monotonic()
    with ThreadPoolExecutor(max_workers=args.jobs) as workers:
        jobs = [workers.submit(pure, name, batch, digest) for name in GATES]
        for job in jobs:
            job.result()
    print(f'Pure servers: {time.monotonic() - begin:.2f}s, jobs={args.jobs}', flush=True)
    sessions = clients(groups, args.cases or [], artifact, digest, batch) if groups else 0
    guard(artifact, digest)
    print(f'PASS: {args.profile} only; {len(groups)} client suites, {sessions} sessions, '
          f'{time.monotonic() - start:.2f}s; SHA-256 {digest}')


if __name__ == '__main__':
    run()
