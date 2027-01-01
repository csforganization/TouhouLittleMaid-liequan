"""Linux/JDK 25 packaged-mod test. Uses Loom's vanilla caches, not its dev classpath."""

import argparse
from contextlib import contextmanager, ExitStack
import json
import os
from pathlib import Path
import queue
import re
import shutil
import socket
import subprocess
import tempfile
import threading
import time
from zipfile import ZipFile

from client_display import isolated_env, virtual_display
from verify_jar import FABRIC_ID, PROPS, ROOT, VERSION, require, verify

CACHE = Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle')).resolve() / 'caches'
GAME = CACHE / 'fabric-loom' / PROPS['minecraft_version']
MODS = ROOT / 'libs/client-mods'
# One run can expand the server bundle and install several client copies of the default model pack.
MIN_TEST_FREE_GIB = 2
MIN_TMP_FREE_MIB = 256
MAID = '@e[type=touhou_little_maid:maid,tag=tlm_test,limit=1]'
BACKPACK = '"fabric:attachments"."touhou_little_maid:backpack".type'
EXPERIENCE = '"fabric:attachments"."touhou_little_maid:stats".experience'
HAND = 'item replace entity TlmTest weapon.mainhand with '
TOMB = '@e[type=touhou_little_maid:tombstone,limit=1]'
FARMER = '@e[type=touhou_little_maid:maid,tag=tlm_farmer,limit=1]'
MAID_COUNT = '"fabric:attachments"."touhou_little_maid:maid_num".num'
CHAT_TOKENS = '"fabric:attachments"."touhou_little_maid:chat_tokens".num'
POWER = '"fabric:attachments"."touhou_little_maid:power".power'
TOMB_LOOT = ('touhou_little_maid:tank_backpack', 'touhou_little_maid:film', 'minecraft:lava_bucket')


def fixture_directory():
    # For large local comparisons a dedicated temporary filesystem can hold the disposable worlds.
    # Keep the default under build and never use a shared or linked directory as the private parent.
    base = os.environ.get('TLM_TEST_DIRECTORY')
    if not base:
        return ROOT / 'build'
    folder = Path(base)
    require(folder.is_absolute() and folder.resolve(strict=True) == folder and folder.is_dir()
            and folder.stat().st_uid == os.getuid() and folder.stat().st_mode & 0o077 == 0,
            'TLM_TEST_DIRECTORY must be an existing private directory owned by this user')
    return folder


def check_test_space():
    """Fail before staging or launching; return free bytes on the fixture volume for the soak log."""
    def check(path, minimum_mib):
        stats = os.statvfs(path)
        free = stats.f_bavail * stats.f_frsize
        require(free >= minimum_mib * 2**20,
                f'Low test space on {path}: {free / 2**20:.1f} MiB available, need {minimum_mib} MiB')
        # Some filesystems (including Btrfs) do not report a fixed inode pool.
        require(not stats.f_files or stats.f_favail > 0, f'No free inodes for test files on {path}')
        return free

    # A project-local TMPDIR does not cover all JVM startup files or X11 sockets.
    check('/tmp', MIN_TMP_FREE_MIB)
    build_free = check(ROOT / 'build', MIN_TEST_FREE_GIB * 1024)
    directory = fixture_directory()
    return build_free if directory == ROOT / 'build' else check(directory, MIN_TEST_FREE_GIB * 1024)


def cached(coordinate):
    group, name, version, *classifier = coordinate.split(':')
    name_jar = '-'.join([name, version, *classifier]) + '.jar'
    directory = CACHE / 'modules-2/files-2.1' / group / name / version
    files = list(directory.glob('*/' + name_jar))
    require(len(files) == 1, f'Expected one cached jar for {coordinate}: {files}')
    return files[0]


def fabric(side):
    loader = cached('net.fabricmc:fabric-loader:' + os.environ.get('TLM_TEST_LOADER', PROPS['loader_version']))
    with ZipFile(loader) as z:
        libs = json.loads(z.read('fabric-installer.json'))['libraries']
    return [loader] + [cached(lib['name']) for lib in libs['common'] + libs[side]]


def install(directory, artifact, extras=()):
    mods = directory / 'mods'
    mods.mkdir(parents=True)
    api = cached('net.fabricmc.fabric-api:fabric-api:' + os.environ.get('TLM_TEST_FABRIC_API', PROPS['fabric_version']))
    for jar in (artifact, api, MODS / 'forgeconfigapiport-fabric-26.2.1.jar', *extras):
        dest = shutil.copyfile(jar, mods / jar.name)
        require(dest.read_bytes() == jar.read_bytes(), f'Copy changed: {jar.name}')
    return api


def server_cp(directory):
    libs = fabric('server')
    with ZipFile(GAME / 'minecraft-server.jar') as bundle:
        for entry in bundle.namelist():
            if entry.endswith('.jar') and entry.startswith(('META-INF/libraries/', 'META-INF/versions/')):
                lib = directory / Path(entry).name
                lib.write_bytes(bundle.read(entry))
                libs.append(lib)
    return libs


class Game:
    def __init__(self, directory, role, classpath, args, log, scenario=None, *, client_env=None):
        self.cwd = directory.resolve(strict=True)
        self.lines = queue.Queue()
        self.log = log
        self.role = role
        self.errors = []
        props = ['-Dtlm.smoke=' + scenario] if scenario else []
        command = ['java', '-Xmx2G', '-XX:ActiveProcessorCount=4', '-Duser.language=en',
                   '-Duser.country=US', *props, '-cp', os.pathsep.join(map(str, classpath)),
                   'net.fabricmc.loader.impl.launch.knot.Knot' + role, *args]
        require(role == 'Server' or (client_env and client_env.get('DISPLAY')), 'A private Xvfb display is required')
        self.proc = subprocess.Popen(command, cwd=self.cwd, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                     stderr=subprocess.STDOUT, text=True, errors='replace',
                                     env=client_env or isolated_env(), start_new_session=True)
        self.reader = threading.Thread(target=self._read, daemon=True)
        self.reader.start()

    def _read(self):
        previous = ''
        with self.proc.stdout as output, self.log.open('w', encoding='utf-8') as log:
            for line in output:
                log.write(line)
                log.flush()
                if re.search(r'NoClassDefFoundError|Mixin apply failed|LinkageError|Encountered an unexpected exception'
                             r'|Failed to (?:load|save) entity|Failed to handle packet|Error loading class: net/minecraft/client'
                             r'|Error sending packet clientbound/minecraft:system_chat|Failed to deliver packet, sending fallback'
                             r'|Missing texture references in model touhou_little_maid:item/(picnic_basket|snack_cabinet)_in_hand:'
                             rf'|Mod {re.escape(FABRIC_ID)} provides a broken implementation of ModMenuApi', line):
                    self.errors.append(line.strip())
                # Only the optional suite installs this version. Require both the exact class and the
                # immediately following Mixin diagnostic naming its owner; never ignore TLM failures.
                if 'from mod farmersdelight' in line and self.role == 'Server' and self.errors and self.errors[-1] == previous:
                    match = re.search(r'@Mixin target net\.minecraft\.client\.(gui\.screens\.recipebook\.GhostSlots|gui\.GuiGraphicsExtractor) '
                                      r'was not found farmersdelight\.mixins\.json:refabricated\.\w+ from mod farmersdelight$', line)
                    if match and 'Error loading class: net/minecraft/client/' + match[1].replace('.', '/') + ' ' in previous:
                        print('External warning:', line.strip(), flush=True)
                        self.errors.pop()
                previous = line.strip()
                self.lines.put(line.strip())
        self.lines.put(None)

    def expect(self, pattern, timeout=45):
        deadline = time.monotonic() + timeout
        while True:
            try:
                line = self.lines.get(timeout=max(0, deadline - time.monotonic()))
            except queue.Empty:
                raise TimeoutError(f'Expected {pattern!r}; inspect {self.log}') from None
            if line is None:
                raise RuntimeError(f'Unexpected {self.role} exit waiting for {pattern!r}; inspect {self.log}')
            if match := re.search(pattern, line):
                print(self.role, match[0][:200], flush=True)
                return match

    def send(self, text):
        print(text, file=self.proc.stdin, flush=True)

    def command(self, text, pattern):
        self.send(text)
        return self.expect(pattern)

    def finish(self):
        code = self.proc.wait(timeout=120 if self.role == 'Server' else 45)
        self.reader.join(timeout=5)
        require(code == 0 and not self.reader.is_alive() and not self.errors,
                f'{self.role} exit {code}, errors: {self.errors[:2]}, inspect {self.log}')

    def cleanup(self):
        try:
            self._stop()
        finally:
            # The reader owns stdout and must drain the last save messages before we leave.
            if self.proc.poll() is not None:
                self.proc.stdin.close()
                self.reader.join(timeout=5)
                require(not self.reader.is_alive(), f'Log reader still active: {self.log}')

    def _stop(self):
        if self.proc.poll() is not None:
            return
        if self.role == 'Server':
            try:
                self.send('stop')
                self.proc.wait(timeout=30)
                return
            except (BrokenPipeError, subprocess.TimeoutExpired):
                pass
        # Only the child started above, never search by Java process name or command line.
        if self.proc.poll() is None:
            # A failed JVM can close stdout and lose /proc/<pid>/cwd just before it exits.
            if Path(f'/proc/{self.proc.pid}/cwd').resolve() != self.cwd:
                try:
                    self.proc.wait(timeout=3)
                    return
                except subprocess.TimeoutExpired:
                    raise RuntimeError('Child directory changed; refusing to terminate') from None
            self.proc.terminate()
            try:
                self.proc.wait(timeout=15)
            except subprocess.TimeoutExpired:
                self.proc.kill()
                self.proc.wait(timeout=10)


def isolate_test_server(directory, port):
    # A pack can include zstdnet, which otherwise replaces even a loopback-only
    # game endpoint with a public proxy. Set this before the first JVM starts.
    props = (directory / 'server.properties').read_text().splitlines()
    require('server-ip=127.0.0.1' in props and f'server-port={port}' in props, 'Unexpected test endpoint')
    config = directory / 'config'
    require(not config.is_symlink(), 'Unexpected test config link')
    config.mkdir(exist_ok=True)
    proxy = config / 'zstdnet-server.properties'
    expected = 'enabled=false\nauto_takeover=false\nlisten=127.0.0.1:0\nvoice_chat_listen=127.0.0.1:0\n'
    if not proxy.exists():
        with proxy.open('x', encoding='ascii') as out:
            out.write(expected)
    require(not proxy.is_symlink() and proxy.read_text() == expected, 'Unexpected test proxy configuration')


@contextmanager
def server(work, cp, stage, port, *, clients=None):
    check_test_space()
    isolate_test_server(work / 'server', port)
    game = Game(work / 'server', 'Server', cp, ['nogui'], work / f'{stage}.log')
    game.clients = clients
    game.departures = 0
    try:
        game.expect(re.escape(FABRIC_ID + ' ' + VERSION))
        game.expect(r'Starting Minecraft server on 127\.0\.0\.1:' + str(port), 90)
        game.expect(r'Done \([\d.]+s\)!', 120)
        # Vanilla logs Done before the startup save. Fabric still rejects handshakes
        # until SERVER_STARTED returns. Console commands run in tickConnection after it.
        game.command('time query gametime', r'The game time is \d+ tick')
        yield game
        game.command('save-all flush', 'Saved the game')
        game.command('stop', 'Stopping server')
        game.finish()
    finally:
        game.cleanup()


def prepare_entity_chunk(game, pos='8 80 8', *, prefix='', sprint=True):
    # A forceload ticket or a successful fill does not imply entity visibility. In 26.2
    # `if loaded` checks both ENTITY_TICKING and completion of the entity load. Keep the
    # original sprint; wait on server command responses without sprinting past a deadline.
    if sprint:
        game.command('tick sprint 100', 'Sprint completed')
    deadline = time.monotonic() + 45
    while time.monotonic() < deadline:
        if game.command(prefix + f'execute if loaded {pos}', 'Test passed|Test failed')[0] == 'Test passed':
            return
        time.sleep(0.2)
    raise ValueError(f'Chunk not ready for entities: {prefix}{pos}; inspect {game.log}')


def entity_data(game, field):
    return entity_data_for(game, MAID, field)


def entity_data_for(game, target, field):
    match = game.command(f'data get entity {target} {field}',
                         r'has the following entity data: (.*)|No entity was found|Found no elements matching .*')
    require(match[1] is not None, f'{target} {field}: {match[0]}')
    return match[1]


def build_probe(work, classpath, api, artifact, probe='SessionProbe', *, server_side=False, entrypoint=None,
                extra_mixins=(), shared_client=None, extra_probes=()):
    check_test_space()
    out = work / 'probe'
    out.mkdir()
    compile_cp = [*classpath, artifact, *(api.parent.glob("forgeconfigapiport-*.jar"))]
    with ZipFile(api) as bundle:
        for name in bundle.namelist():
            if name.endswith('.jar'):
                dep = out / Path(name).name
                dep.write_bytes(bundle.read(name))
                compile_cp.append(dep)
    sources = [probe] if probe != 'SessionProbe' else [probe, 'MaidSmokeClient', 'TombstoneProbe', 'FarmProbe',
                                                      'AltarProbe', 'BackupProbe', 'MenuProbe', 'ModelProbe', 'AdminProbe',
                                                      'PathProbe', 'BoardProbe', 'BoardPreview', 'TagProbe', 'TransferProbe',
                                                      'StorageProbe', 'LocatorProbe', 'MultiPathView', 'BeaconProbe',
                                                      'SwitcherProbe', 'AnimationProbe', 'LeashProbe', 'GifProbe', 'BackProbe',
                                                      'CarryProbe', 'FairyView']
    mixins = {'SoundProbe': ['SoundReleaseProbeMixin'],
              'AltarDomainProbe': ['PowerPickupProbeMixin'],
              'TtsClientProbe': ['TtsPacketProbeMixin', 'TtsChannelProbeMixin']}.get(probe, [])
    mixins.extend(extra_mixins)
    if probe in ('GoheiLoadProbe', 'MaidCorrectionProbe', 'MaidWorkLoadProbe', 'MaidJobsLoadProbe', 'MaidAiLoadProbe', 'CorrectionLoadProbe',
                 'InventoryCostProbe', 'WorkStorageProbe', 'KitchenStockProbe', 'KitchenIndexProbe', 'SpawnRuleProbe', 'CauldronLookupProbe', 'NavigationMemoryProbe', 'ArchiveFootprint'):
        sources.append('ServerMetrics')
    if probe in ('MaidTuningProbe', 'MaidCorrectionProbe'):
        sources.append('MaidVolleyProbe')
    if probe in ('LegacyWorldWriter', 'LegacyWorldProbe'):
        sources.append('LegacyRegistries')
    if probe == 'LegacyWorldProbe':
        sources.extend(('LegacyAuditCases', 'LegacyRegionCases', 'LegacyFaultCases', 'LegacyIndexCases',
                        'LegacyCarrierCases', 'LegacyDecorationCases', 'LegacyAttachmentCases', 'LegacyBlockCases',
                        'LegacyStructureCases', 'LegacyFurnitureCases'))
    if probe in ('MaidDirectoryProbe', 'PowerRosterProbe'):
        sources.append('ServerMetrics')
    if probe == 'KitchenJeiProbe':
        sources.extend(('SettingsProbe', 'JeiTransferProbe'))
    if probe == 'YsmRevivalProbe':
        sources.append('SettingsProbe')
    sources.extend(extra_probes)
    if probe == 'KitchenAudienceProbe':
        sources.extend(('MaidJobsLoadProbe', 'ServerMetrics'))
    sources.extend(mixins)
    result = subprocess.run(['javac', '-proc:none', '-cp', os.pathsep.join(map(str, compile_cp)), '-d', str(out),
                             *(str(ROOT / 'tools' / (name + '.java')) for name in sources)])
    require(result.returncode == 0, 'Probe compilation failed; see javac diagnostics')
    with ZipFile(work / 'probe.jar', 'w') as jar:
        for file in out.rglob('*.class'):
            jar.write(file, file.relative_to(out))
        side = 'server' if server_side else 'client'
        metadata = {
            'schemaVersion': 1, 'id': 'tlm_test_probe_server' if server_side else 'tlm_test_probe',
            'version': '1.0.0', 'environment': side,
            'entrypoints': {entrypoint or side: ['dev.liequan.smoke.' + name for name in (probe, *extra_probes)]},
            'depends': {FABRIC_ID: '*'}
        }
        if shared_client:
            require(entrypoint == 'little_maid_extension' and not server_side and not mixins,
                    'A shared probe needs a common extension and a separate client entrypoint')
            metadata['environment'] = '*'
            metadata['entrypoints']['client'] = ['dev.liequan.smoke.' + shared_client]
        if mixins:
            metadata['mixins'] = ['tlm_sound_probe.mixins.json']
            jar.writestr(metadata['mixins'][0], json.dumps({
                'required': True, 'package': 'dev.liequan.smoke.mixin', 'compatibilityLevel': 'JAVA_25',
                side: mixins, 'injectors': {'defaultRequire': 1}
            }))
        jar.writestr('fabric.mod.json', json.dumps(metadata))


def client_runtime():
    info = json.loads((GAME / 'mojang_minecraft_info.json').read_text())
    libs = [cached(lib['name']) for lib in info['libraries'] if not lib.get('rules') or
            lib['rules'] == [{'action': 'allow', 'os': {'name': 'linux'}}]]
    return info, [GAME / 'minecraft-client.jar', *libs]


def check_audio(artifact):
    check_test_space()
    _, libs = client_runtime()
    java = ['java', '-classpath', os.pathsep.join(map(str, [artifact, *libs]))]
    subprocess.run([*java, str(ROOT / 'tools/CheckGeckoLoop.java')], check=True, timeout=30)
    for channels in ('1', '2'):
        data = subprocess.check_output(['ffmpeg', '-v', 'error', '-f', 'lavfi', '-i',
                                        'sine=frequency=440:duration=0.4', '-ac', channels,
                                        '-b:a', '128k', '-f', 'mp3', 'pipe:1'])
        subprocess.run([*java, str(ROOT / 'tools/CheckAudio.java')], input=data, check=True)


@contextmanager
def launch_client(work, artifact, port, name, scenario, extras, probe):
    check_test_space()
    directory = work / (name if probe == 'SessionProbe' else scenario).lower()
    api = install(directory, artifact, extras)
    info, libs = client_runtime()
    cp = [*fabric('client'), *libs]
    if not (work / 'probe.jar').exists():
        build_probe(work, [*cp, *extras], directory / 'mods' / api.name, artifact, probe)
    shutil.copyfile(work / 'probe.jar', directory / 'mods/probe.jar')
    with ZipFile(GAME / 'minecraft-client.jar') as jar:
        version = json.loads(jar.read('version.json'))['world_version']
    (directory / 'options.txt').write_text(
        f'version:{version}\nonboardAccessibility:false\nskipMultiplayerWarning:true\ntutorialStep:none\n'
        'lang:zh_cn\npauseOnLostFocus:false\nrenderDistance:3\nsimulationDistance:5\nmaxFps:20\nguiScale:2\n')
    args = ['--gameDir', str(directory), '--assetsDir', str(CACHE / 'fabric-loom/assets'),
            '--assetIndex', info['id'] + '-' + info['assetIndex']['id'], '--version', info['id'],
            '--username', name, '--accessToken', '0', '--width', '960', '--height', '720',
            '--quickPlayMultiplayer', f'127.0.0.1:{port}']
    with ExitStack() as stack:
        env = stack.enter_context(virtual_display(directory))
        client = Game(directory, 'Client', cp, args, work / f'{directory.name}.log', scenario, client_env=env)
        stack.callback(client.cleanup)
        client.expect(re.escape(FABRIC_ID + ' ' + VERSION))
        client.expect('TLM_TEST ready', 90)
        yield client
        if probe == 'SessionProbe':
            client.send('STOP')
        else:
            (directory / 'checked').touch()
        client.finish()


class TestClients(ExitStack):
    """Owned by one run, not one server boot. Never share profiles between players or mod lists."""
    def __init__(self):
        super().__init__()
        self.players = {}
        self.sessions = 0

    def connect(self, work, artifact, port, name, scenario):
        if name not in self.players:
            self.players[name] = self.enter_context(launch_client(work, artifact, port, name, scenario, (), 'SessionProbe'))
        else:
            self.players[name].send(scenario)
        self.sessions += 1
        return self.players[name]


@contextmanager
def client_session(work, artifact, port, game, scenario, *, extras=(), probe='SessionProbe'):
    guest = scenario in ('GUEST', 'FUNCTIONAL_GUEST', 'TANK_GUEST', 'TOMB_GUEST', 'MENU_GUEST', 'MODEL_GUEST',
                         'PATH_GUEST', 'BOARD_GUEST', 'TAGS_GUEST', 'ADMIN_GUEST', 'TRANSFER_GUEST', 'TTS_GUEST',
                         'BEACON_GUEST', 'SWITCHER_GUEST', 'FAIRY_GUEST')
    name = 'TlmFarm' if scenario.startswith('FARM_') else 'TlmGuest' if guest else 'TlmTest'
    with TestClients() as local:
        if probe == 'SessionProbe':
            require(not extras, 'Reused clients must have the same mod list')
            client = (game.clients or local).connect(work, artifact, port, name, scenario)
        else:
            client = local.enter_context(launch_client(work, artifact, port, name, scenario, extras, probe))
        client.expect(rf'Connecting to 127\.0\.0\.1, {port}\b', 100)
        game.expect(name + ' joined the game')
        on_join = game.departures
        pos = '10.5 80 8.5 90 20' if guest else '8.5 80 10.5 180 20'
        if scenario.startswith('TOMB_'):
            pos = '4.5 80 6.5 180 20'
        elif scenario.startswith('FARM_'):
            pos = '4.5 80 14.5 180 45'
        game.command(f'tp {name} {pos}', 'Teleported')
        yield client
        if probe == 'SessionProbe':
            # The server logs a departure before its system chat reaches the other players.
            # Drain those packets before closing another overlapping connection, not during play.
            if game.departures != on_join:
                marker = f'tlm_leave_{game.departures}'
                game.send(f'tellraw {name} "{marker}"')
                client.expect(r'\[CHAT\] ' + marker + '$')
            client.send('LEAVE')
            client.expect('TLM_SESSION disconnected')
            game.expect(name + ' left the game')
            game.departures += 1


def run_client(work, artifact, port, game):
    # Keep the already-ticked maid in reach during the scripted GUI interaction.
    game.command(f'data merge entity {MAID} {{NoAI:1b}}', 'Modified entity data')
    game.command(f'tp {MAID} 8.5 80 8.5 0 0', 'Teleported')
    with client_session(work, artifact, port, game, 'TAME') as client:
        hand = 'item replace entity TlmTest weapon.mainhand with '
        game.command(hand + 'minecraft:cake', 'Replaced a slot')
        client.expect('TLM_TEST tamed')
        player_id = game.command('data get entity TlmTest UUID', 'has the following entity data: (.*)')[1]
        require(entity_data(game, 'Owner') == player_id, 'Maid owner differs from tester')
        game.command(hand + 'touhou_little_maid:maid_backpack_small', 'Replaced a slot')
        client.expect('TLM_TEST equipped')
        client.expect('TLM_TEST synced attack')
        game.command(hand + 'minecraft:diamond 3', 'Replaced a slot')
        slots = client.expect(r'TLM_TEST menu slots=(\d+)')[1]
        client.expect('TLM_TEST screenshot')
        client.expect('TLM_TEST complete')
        require((client.cwd / 'screenshots/backpack.png').is_file(), 'Missing GUI screenshot')
        return slots


def inventory_count(game, item):
    match = game.command(f'clear TlmTest {item} 0', r'Found (\d+) matching item|No items were found')
    return int(match[1] or 0)


def await_insert(game, item, target='TlmTest', field='Inventory'):
    # A local click marker can beat the packet to the server console. Wait for the new item,
    # not for an expected count: the caller must still reject duplicates and check the source.
    path = f'{field}[{{id:"{item}"}}]'
    deadline = time.monotonic() + 5
    while game.command(f'execute if data entity {target} {path}', 'Test passed|Test failed')[0] == 'Test failed':
        if time.monotonic() >= deadline:
            raise TimeoutError(f'No transfer to {target} {path}; inspect {game.log}')
        time.sleep(0.05)


def check_removal(work, artifact, port, game):
    # Confine the item's random horizontal motion. Otherwise either player may pick it
    # up before the server can sample the ground stack with maid pickup disabled.
    for edge in ('7 80 7 9 80 7', '7 80 9 9 80 9', '7 80 8 7 80 8', '9 80 8 9 80 8'):
        game.command('fill ' + edge + ' minecraft:glass', 'Successfully filled')
    with client_session(work, artifact, port, game, 'GUEST') as guest:
        guest.expect('TLM_TEST guest no menu')
        with client_session(work, artifact, port, game, 'REMOVE') as owner:
            hand = 'item replace entity TlmTest weapon.mainhand with '
            game.command(hand + 'minecraft:shears', 'Replaced a slot')
            result = owner.expect('TLM_TEST after shears (.*)')[1]
            current = entity_data(game, '"fabric:attachments"."touhou_little_maid:backpack".type')
            require(current == '"touhou_little_maid:empty"' and result == 'touhou_little_maid:empty',
                    f'Backpack not removed after restart: server={current}, client={result}')
            guest.expect('TLM_TEST guest saw removal')
            require(inventory_count(game, 'touhou_little_maid:maid_backpack_small') == 1, 'Wrong small backpack count')
            require('minecraft:diamond' not in entity_data(game, 'MaidInventory'), 'Overflow stayed in locked slots')
            drop = game.command('data get entity @e[type=minecraft:item,limit=1] Item',
                                r'has the following entity data: (.*)|No entity was found')[1]
            require(drop and 'minecraft:diamond' in drop and 'count: 3' in drop, f'Incorrect overflow drop: {drop}')
            print('PASS: non-owner denied menu, owner unequipped after restart, observer synced')
            game.command(hand + 'minecraft:stick', 'Replaced a slot')
            owner.expect(r'TLM_TEST pickup slots=48\b')
            owner.expect('TLM_TEST retrieved')
            await_insert(game, 'minecraft:diamond')
            require(inventory_count(game, 'minecraft:diamond') == 3, 'Owner must receive exactly three diamonds')
            require('minecraft:diamond' not in entity_data(game, 'MaidInventory'), 'Diamonds remain in maid inventory')
            require(game.command('data get entity @e[type=minecraft:item,limit=1] Item',
                                 r'has the following entity data: (.*)|No entity was found')[1] is None,
                    'A duplicate item remained on the ground')
            for size, slots in [('middle', 66), ('big', 78)]:
                game.command(hand + 'touhou_little_maid:maid_backpack_' + size, 'Replaced a slot')
                owner.expect(rf'TLM_TEST {size} slots={slots}\b')
            require(inventory_count(game, 'touhou_little_maid:maid_backpack_middle') == 1, 'Wrong middle backpack count')
    game.command('fill 7 80 7 9 80 9 minecraft:air replace minecraft:glass', 'Successfully filled')
    print('PASS: overflow dropped, picked up and retrieved; empty, middle and big menus matched')


def maid_state(game):
    owner = entity_data(game, 'Owner')
    backpack = entity_data(game, '"fabric:attachments"."touhou_little_maid:backpack".type')
    task = entity_data(game, '"fabric:attachments"."touhou_little_maid:task".task_id')
    items = entity_data(game, 'MaidInventory')
    require('small_backpack' in backpack and 'touhou_little_maid:attack' in task, 'State not authoritative')
    extra = entity_data(game, 'MaidInventory.stacks[6]')
    require('minecraft:diamond' in extra and 'count: 3' in extra, 'Items missing from first expanded slot')
    return owner, backpack, task, items


def check_melee(game):
    # The player-selected attack task must still run after a restart, not just show up in NBT.
    require(entity_data(game, 'KillRecord.TotalCount') == '0', 'Unexpected prior kill')
    game.command('difficulty normal', 'difficulty has been set')
    game.command(f'item replace entity {MAID} weapon.mainhand with minecraft:diamond_sword', 'Replaced a slot')
    game.command('summon minecraft:husk 12.5 80 8.5 {Tags:["tlm_target"],PersistenceRequired:1b,NoAI:1b}',
                 'Summoned new')
    game.command(f'data merge entity {MAID} {{NoAI:0b}}', 'Modified entity data')
    game.command('tick sprint 160', 'Sprint completed')
    require(entity_data(game, 'KillRecord.TotalCount') == '1', 'Maid did not score a melee kill')
    target = game.command('data get entity @e[tag=tlm_target,limit=1] Health',
                          r'has the following entity data: (.*)|No entity was found')[1]
    require(target is None, f'Target survived with health {target}')
    weapon = entity_data(game, 'equipment.mainhand')
    require('id: "minecraft:diamond_sword"' in weapon and re.search(r'"minecraft:damage": [1-9]\d*\b', weapon),
            f'Restored attack task did not wear the diamond sword: {weapon}')
    print('PASS: the restored maid killed a stationary husk four blocks away and wore the diamond sword')


def functional_state(game):
    owner, backpack, task, maid_inventory = maid_functional_state(game)
    return owner, backpack, task, entity_data_for(game, 'TlmTest', 'EnderItems'), maid_inventory


def maid_functional_state(game):
    return (entity_data(game, 'Owner'),
            entity_data(game, '"fabric:attachments"."touhou_little_maid:backpack".type'),
            entity_data(game, '"fabric:attachments"."touhou_little_maid:task".task_id'),
            entity_data(game, 'MaidInventory'))


def check_functional_backpacks(work, artifact, port, game):
    hand = 'item replace entity TlmTest weapon.mainhand with '
    saved_state = None
    owner_ender = None
    with client_session(work, artifact, port, game, 'FUNCTIONAL') as owner:
        game.command(hand + 'touhou_little_maid:crafting_table_backpack', 'Replaced a slot')
        owner.expect('TLM_TEST crafting equipped')
        game.command(hand + 'minecraft:oak_log 2', 'Replaced a slot')
        owner.expect('TLM_TEST crafting result')
        owner.expect('TLM_TEST crafting closed')
        await_insert(game, 'minecraft:oak_planks')
        require(inventory_count(game, 'minecraft:oak_planks') == 4,
                'Crafting backpack did not return exactly four oak planks')
        returned = inventory_count(game, 'minecraft:oak_log')
        drop = game.command('data get entity @e[type=minecraft:item,limit=1,sort=nearest] Item',
                            r'has the following entity data: (.*)|No entity was found')[1]
        has_ground_log = drop and 'minecraft:oak_log' in drop and 'count: 1' in drop
        require((returned == 1 and not has_ground_log) or (returned == 0 and has_ground_log),
                f'Crafting grid did not return exactly one unused oak log: inventory={returned}, ground={drop}')
        game.command(hand + 'touhou_little_maid:ender_chest_backpack', 'Replaced a slot')
        owner.expect('TLM_TEST ender equipped')
        game.command(hand + 'minecraft:emerald 5', 'Replaced a slot')
        owner.expect('TLM_TEST ender stored')
        await_insert(game, 'minecraft:emerald', field='EnderItems')
        ender = entity_data_for(game, 'TlmTest', 'EnderItems')
        require('minecraft:emerald' in ender and 'count: 5' in ender,
                f'Owner ender chest missing five emeralds: {ender}')
        require('minecraft:emerald' not in entity_data(game, 'MaidInventory'),
                'Ender chest item leaked into maid inventory')
        owner_ender = ender
        saved_state = functional_state(game)
        owner.expect('TLM_TEST functional complete')

    with client_session(work, artifact, port, game, 'FUNCTIONAL_GUEST') as guest:
        game.command('item replace entity TlmGuest enderchest.26 with minecraft:gold_ingot 7',
                     'Replaced a slot')
        guest.expect('TLM_TEST functional guest denied')
        guest_ender = entity_data_for(game, 'TlmGuest', 'EnderItems')
        require('minecraft:emerald' in owner_ender and 'minecraft:gold_ingot' not in owner_ender,
                f'Owner ender chest changed while guest tested: {owner_ender}')
        require('minecraft:gold_ingot' in guest_ender and 'count: 7,' in guest_ender and 'minecraft:emerald' not in guest_ender,
                f'Guest ender chest was not isolated: {guest_ender}')
    print('PASS: crafting output, close-time material return, ender ownership and guest denial')
    return saved_state


def start_furnace(work, artifact, port, game, expected_ender=None):
    # Stats are lazy; set a known nonzero value and check the command's authoritative result.
    game.send(f'tlm maid {MAID} xp 7')
    initial_xp = int(entity_data(game, EXPERIENCE))
    require(initial_xp == 7, 'Admin XP command did not initialize the selected maid')
    with client_session(work, artifact, port, game, 'FUNCTIONAL_REOPEN') as owner:
        owner.expect('TLM_TEST ender restored')
        if expected_ender is not None:
            require(entity_data_for(game, 'TlmTest', 'EnderItems') == expected_ender,
                    'Ender chest changed after guest interaction or restart')
        game.command(HAND + 'touhou_little_maid:furnace_backpack', 'Replaced a slot')
        owner.expect('TLM_TEST furnace menu')
        # Force a normal in-place entity reload with the menu open. Its slots must still be live.
        game.command(f'data merge entity {MAID} {{NoGravity:1b}}', 'Modified entity data')
        game.command(HAND + 'minecraft:raw_gold 2', 'Replaced a slot')
        owner.expect('TLM_TEST furnace input')
        await_insert(game, 'minecraft:raw_gold', MAID, 'MaidBackpackState.furnace.Items')
        game.command(HAND + 'minecraft:coal', 'Replaced a slot')
        owner.expect('TLM_TEST furnace burning')
        owner.expect('TLM_TEST complete')
        require((owner.cwd / 'screenshots/furnace.png').is_file(), 'Missing furnace screenshot')
    game.command('tick freeze', 'The game is frozen')
    require(entity_data(game, BACKPACK) == '"touhou_little_maid:furnace_backpack"', 'Furnace not equipped')
    slots = entity_data(game, 'MaidBackpackState.furnace.Items')
    require('minecraft:raw_gold' in slots and 'count: 2' in slots and 'minecraft:coal' not in slots,
            f'Wrong materials after ignition: {slots}')
    progress = int(entity_data(game, 'MaidBackpackState.furnace.cooking_progress'))
    lit = int(entity_data(game, 'MaidBackpackState.furnace.lit_time'))
    require(0 < progress < 200 and lit + progress == 1601, 'Expected in-progress smelting on a single coal')
    print(f'PASS: ender contents restored; furnace menu survived entity reload, frozen at {progress}/200')
    return initial_xp, progress


def check_smelting(game, xp, progress):
    require(entity_data(game, BACKPACK) == '"touhou_little_maid:furnace_backpack"', 'Lost furnace on restart')
    current = int(entity_data(game, 'MaidBackpackState.furnace.cooking_progress'))
    require(progress <= current < 200, f'Lost interrupted cook progress: {progress} -> {current}')
    game.command('tick sprint 400', 'Sprint completed')
    slots = entity_data(game, 'MaidBackpackState.furnace.Items')
    require('minecraft:gold_ingot' in slots and 'count: 2' in slots and 'minecraft:raw_gold' not in slots,
            f'Expected exactly two smelted ingots: {slots}')
    require(int(entity_data(game, EXPERIENCE)) == xp + 2, 'Smelting XP must go to the maid once')
    print('PASS: furnace resumed with the menu closed, two gold ingots and two maid XP')


def tank_state(game):
    require(entity_data(game, BACKPACK) == '"touhou_little_maid:tank"', 'Tank not equipped')
    fluid = entity_data(game, 'MaidBackpackState.tank.fluid')
    require('minecraft:water' in fluid and 'amount: 81000L' in fluid, f'Expected one bucket of water: {fluid}')
    items = entity_data(game, 'MaidBackpackState.tank.Items')
    inventory = entity_data(game, 'MaidInventory')
    require(items.count('minecraft:lava_bucket') == 1 and 'count: 1' in items, 'Rejected lava not in input')
    require(inventory.count('minecraft:bucket') == 1 and 'count: 1' in inventory and 'water_bucket' not in inventory,
            'Expected one empty bucket in the maid inventory')
    return fluid, items, inventory


def fill_tank(work, artifact, port, game):
    with client_session(work, artifact, port, game, 'FURNACE_REOPEN') as owner:
        owner.expect('TLM_TEST gold taken')
        await_insert(game, 'minecraft:gold_ingot')
        require(inventory_count(game, 'minecraft:gold_ingot') == 2, 'Furnace output count differs')
        require(entity_data(game, 'MaidBackpackState.furnace.Items') == '[]', 'Output remained after quick move')
        game.command(HAND + 'touhou_little_maid:tank_backpack', 'Replaced a slot')
        owner.expect('TLM_TEST tank menu')
        require(inventory_count(game, 'touhou_little_maid:furnace_backpack') == 1, 'Furnace not returned once')
        game.command(f'data merge entity {MAID} {{NoGravity:0b}}', 'Modified entity data')
        game.command(HAND + 'minecraft:water_bucket', 'Replaced a slot')
        owner.expect('TLM_TEST water stored')
        game.command(HAND + 'minecraft:lava_bucket', 'Replaced a slot')
        owner.expect('TLM_TEST lava retained')
        owner.expect('TLM_TEST complete')
        require((owner.cwd / 'screenshots/tank.png').is_file(), 'Missing tank screenshot')
    state = tank_state(game)
    with client_session(work, artifact, port, game, 'TANK_GUEST') as guest:
        guest.expect('TLM_TEST functional guest denied')
    require(tank_state(game) == state, 'Tank state changed during guest interaction')
    print('PASS: output retrieved; water stored, mixed lava rejected, guest denied')
    return state


def recover_tank(work, artifact, port, game, state):
    require(tank_state(game) == state, 'Tank contents changed on restart')
    with client_session(work, artifact, port, game, 'TANK_REOPEN') as owner:
        owner.expect('TLM_TEST tank restored')
        await_insert(game, 'minecraft:lava_bucket')
        require(inventory_count(game, 'minecraft:lava_bucket') == 1, 'Rejected lava not returned once')
        require(entity_data(game, 'MaidBackpackState.tank.Items') == '[]', 'Lava remained after quick move')
        game.command(HAND + 'minecraft:shears', 'Replaced a slot')
        owner.expect('TLM_TEST tank removed')
        require(inventory_count(game, 'touhou_little_maid:tank_backpack') == 1, 'Expected one removed tank')
        stack = entity_data_for(game, 'TlmTest', 'Inventory[{id:"touhou_little_maid:tank_backpack"}]')
        require('minecraft:water' in stack and 'amount: 81000L' in stack, f'Liquid lost on removal: {stack}')
        owner.expect('TLM_TEST water recovered')
        require(inventory_count(game, 'touhou_little_maid:tank_backpack') == 0, 'Tank remained after re-equipping')
        inventory = entity_data(game, 'MaidInventory')
        require(inventory.count('minecraft:water_bucket') == 1 and 'minecraft:bucket' not in inventory,
                f'Wrong inventory after drain: {inventory}')
        tank = entity_data(game, 'MaidBackpackState.tank')
        require('minecraft:water' not in tank and 'Items: []' in tank, f'Nonempty drained tank: {tank}')
        owner.expect('TLM_TEST complete')
    print('PASS: removed and re-equipped the same filled tank, recovered water in the original bucket')


def check_commands(game, client):
    for name in ('maid_num', 'power', 'ai_chat tokens'):
        game.command(f'tlm {name} get TlmFarm', r'TlmFarm: 0(?:\.0+)?$')
        result = game.command(f'tlm {name} set TlmFarm', r'Unknown or incomplete command|Incorrect argument|TlmFarm: .*')
        require(not result[0].startswith('TlmFarm:'), f'Incomplete {name} command executed a query')
    for op, expected in [('set 2147483647', 2147483647), ('add 1', 2147483647), ('min 2147483635', 12)]:
        action, number = op.split()
        game.send(f'tlm ai_chat tokens {action} TlmFarm {number}')
        require(entity_data_for(game, 'TlmFarm', CHAT_TOKENS) == str(expected), 'Chat counter overflow or wrong value')
        if action != 'add':
            client.expect(f'TLM_FARM client tokens={expected}$', 10)
    for op, expected in [('set 2.5', 2.5), ('add 4', 5.0), ('min 1.25', 3.75)]:
        action, number = op.split()
        game.send(f'tlm power {action} TlmFarm {number}')
        require(entity_data_for(game, 'TlmFarm', POWER) == f'{expected}f', 'Incorrect power')
        client.expect('TLM_FARM client power=' + re.escape(str(expected)) + '$', 10)
    print('PASS: missing command values rejected, chat counter saturated, power capped and client synchronized')


def start_farm(work, artifact, port, game):
    game.command('gamerule minecraft:random_tick_speed 0', 'Gamerule random_tick_speed is now set to: 0')
    game.send('time set noon')
    game.send('difficulty peaceful')
    game.send(f'tlm maid {MAID} no_ai true')
    game.command(f'tp {MAID} 13.5 80 3.5', 'Teleported')
    with client_session(work, artifact, port, game, 'FARM_START') as client:
        client.expect('TLM_TEST farm ready')
        require(entity_data_for(game, 'TlmFarm', MAID_COUNT) == '0', 'Fresh player already has maids')
        check_commands(game, client)
        game.send('tlm maid_num set TlmFarm 2147483647')
        require(entity_data_for(game, 'TlmFarm', MAID_COUNT) == '2147483647', 'Maid count did not change')
        client.expect('TLM_FARM client count=2147483647', 10)
        client.expect('TLM_TEST slab denied', 10)
        game.send('tlm maid_num add TlmFarm 1')
        require(entity_data_for(game, 'TlmFarm', MAID_COUNT) == '2147483647', 'Maid count overflow')
        require('smart_slab_init' in entity_data_for(game, 'TlmFarm', 'SelectedItem'), 'Lost unused slab')
        game.send('tlm maid_num min TlmFarm 2147483647')
        client.expect('TLM_TEST slab created')
        game.command('tag @e[type=touhou_little_maid:maid,tag=!tlm_test,limit=1] add tlm_farmer', 'Added tag')
        game.send(f'tlm maid {FARMER} no_ai true')
        require(entity_data_for(game, FARMER, 'Owner') == entity_data_for(game, 'TlmFarm', 'UUID'),
                'Slab spawned a maid with the wrong owner')
        require(entity_data_for(game, 'TlmFarm', MAID_COUNT) == '1', 'Initial slab counted incorrectly')
        require('smart_slab_empty' in entity_data_for(game, 'TlmFarm', 'SelectedItem'), 'Slab not consumed')
        client.expect('TLM_TEST farm selected')
        uid = entity_data_for(game, FARMER, 'UUID')
    # Seed only the first slot of the existing inventory. Do not replace its size or the task data.
    game.command(f'data modify entity {FARMER} MaidInventory.stacks[0] set value '
                 '{id:"minecraft:wheat_seeds",count:3}', 'Modified entity data')
    game.command('fill 5 79 12 6 79 12 minecraft:farmland[moisture=7]', 'Successfully filled')
    print('PASS: non-OP command tree, count sync and cap, initial slab denial, spawn, home and farm requests')
    return uid


def check_farm(work, artifact, port, game, uid):
    require(entity_data_for(game, FARMER, 'UUID') == uid, 'Farmer UUID changed')
    require(entity_data_for(game, FARMER, '"fabric:attachments"."touhou_little_maid:task".task_id') ==
            '"touhou_little_maid:farm"', 'Farm task not restored')
    game.send(f'tlm maid {FARMER} no_ai false')
    game.command('tick sprint 450', 'Sprint completed')
    for x in (5, 6):
        require(game.command(f'execute if block {x} 80 12 minecraft:wheat[age=0]', r'Test passed|Test failed')[0]
                == 'Test passed', f'Farmland {x} was not planted')
    seed = entity_data_for(game, FARMER, 'MaidInventory.stacks[0]')
    require('minecraft:wheat_seeds' in seed and 'count: 1' in seed, 'Each planted crop must cost one seed')
    game.command('setblock 6 80 12 minecraft:wheat[age=7]', 'Changed the block')
    game.command('tick sprint 600', 'Sprint completed')
    require(game.command('execute if block 6 80 12 minecraft:wheat[age=0]', r'Test passed|Test failed')[0]
            == 'Test passed', 'Mature wheat did not reset')
    wheat = entity_data_for(game, FARMER, 'MaidInventory.stacks[{id:"minecraft:wheat"}].count')
    require(wheat == '1', 'Mature wheat was not harvested exactly once')
    with client_session(work, artifact, port, game, 'FARM_REJOIN') as client:
        client.expect('TLM_TEST farm owner restored')
        require(entity_data_for(game, 'TlmFarm', MAID_COUNT) == '1', 'Maid count changed on restart')
        require(entity_data_for(game, 'TlmFarm', POWER) == '3.75f', 'Power changed on restart')
        require(entity_data_for(game, 'TlmFarm', CHAT_TOKENS) == '12', 'Chat counter changed on restart')
    print('PASS: restored home farmer planted two wheat, used two seeds and harvested one ripe wheat offline')


def check_tombstone(game):
    count = game.command('execute if entity @e[type=touhou_little_maid:tombstone]',
                         r'Test passed. Count: (\d+)|Test failed')[1]
    require(count == '1', f'Expected exactly one tombstone, found {count}')
    contents = entity_data_for(game, TOMB, 'TombstoneItems.stacks')
    for item in TOMB_LOOT:
        path = f'TombstoneItems.stacks[{{id:"{item}"}}].count'
        require(contents.count(f'id: "{item}"') == 1 and entity_data_for(game, TOMB, path) == '1',
                f'Tombstone must contain exactly one {item}')
    require(contents.count('amount: 81000L') == 1 and 'minecraft:water' in contents and
            'MaidBackpackState' not in contents, 'Incorrect tank or duplicate state in film')
    return entity_data_for(game, TOMB, 'UUID')


def start_death_test(game, owner='[I;1,2,3,4]'):
    # The owner is offline. Never kill the maid used for the client and combat assertions.
    game.command('summon touhou_little_maid:maid 4.5 80 4.5 {Tags:["tlm_death"],PersistenceRequired:1b,'
                 'NoAI:1b,Owner:' + owner + ',"fabric:attachments":{"touhou_little_maid:backpack":'
                 '{type:"touhou_little_maid:tank"}},MaidBackpackState:{tank:{Items:[{Slot:0b,id:"minecraft:lava_bucket",'
                 'count:1}],fluid:{amount:81000L,variant:{fluid:"minecraft:water"}}}}}', 'Summoned new')
    game.command('tick sprint 30', 'Sprint completed')
    game.command('tick freeze', 'The game is frozen')
    game.command('kill @e[type=touhou_little_maid:maid,tag=tlm_death,limit=1]', 'Killed')
    return check_tombstone(game)


def check_tombstone_pickup(work, artifact, port, game, tombstone):
    owner_id = entity_data_for(game, TOMB, 'OwnerId')
    with client_session(work, artifact, port, game, 'TOMB_GUEST') as guest:
        guest.expect('TLM_TEST tomb guest denied')
        require(check_tombstone(game) == tombstone, 'Guest changed tombstone')
    with client_session(work, artifact, port, game, 'TOMB_OWNER') as owner:
        require(entity_data_for(game, 'TlmTest', 'UUID') == owner_id, 'Tombstone owner changed')
        # Set up exactly two free slots for three unstackable items, then release a third.
        game.send('clear TlmTest')
        game.send('give TlmTest minecraft:cobblestone 2176')
        game.command(HAND + 'touhou_little_maid:white_fox_scroll', 'Replaced a slot')
        owner.expect('TLM_TEST tomb tracked')
        owner.expect('TLM_TEST tomb full')
        require(check_tombstone(game) == tombstone, 'Tombstone was partially drained')
        require(all(inventory_count(game, item) == 0 for item in TOMB_LOOT), 'Failed transfer granted items')
        game.command('item replace entity TlmTest inventory.24 with minecraft:air', 'Replaced a slot')
        owner.expect('TLM_TEST tomb recovered and unlisted')
        require(all(inventory_count(game, item) == 1 for item in TOMB_LOOT), 'Incorrect tombstone loot')
        stack = entity_data_for(game, 'TlmTest', 'Inventory[{id:"touhou_little_maid:tank_backpack"}]')
        require('minecraft:water' in stack and 'amount: 81000L' in stack, 'Recovered tank lost water')
        # Melee drops elsewhere in this same world are unrelated to the grave.
        area = 'type=minecraft:item,x=4.5,y=80,z=5.5,distance=..4'
        require(game.command(f'execute if entity @e[{area}]', r'Test passed|Test failed')[0] == 'Test failed',
                'Ordinary retrieval left ground items at the tomb')
        game.command('summon touhou_little_maid:tombstone 4.5 80 4.5 {OwnerId:' + owner_id +
                     ',TombstoneItems:{stacks:[{id:"minecraft:sponge",count:2}]}}', 'Summoned new')
        owner.expect('TLM_TEST tomb forced')
        drop = entity_data_for(game, f'@e[{area},limit=1]', 'Item')
        require('minecraft:sponge' in drop and 'count: 2' in drop, 'Shift did not drop the exact overflow')
        require(game.command(f'execute if entity {TOMB}', r'Test passed|Test failed')[0] == 'Test failed',
                'Forced retrieval left a tombstone')
    print('PASS: offline white scroll tracking, guest denial, whole-batch rollback, retrieval and Shift overflow')


def prepare_server(artifact, prefix='smoke-', extras=()):
    eula = ROOT / 'run/eula.txt'
    require(eula.is_file() and 'eula=true' in eula.read_text().splitlines(), 'Development EULA not accepted')
    check_test_space()
    work = Path(tempfile.mkdtemp(dir=fixture_directory(), prefix=prefix)).resolve()
    print('Isolated test:', work, flush=True)
    directory = work / 'server'
    install(directory, artifact, extras)
    shutil.copyfile(eula, directory / 'eula.txt')
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', 0))
        port = sock.getsockname()[1]
    require(port != 25565, 'Reserved port')
    (directory / 'server.properties').write_text(
        f'server-ip=127.0.0.1\nserver-port={port}\nonline-mode=false\nenforce-secure-profile=false\n'
        'gamemode=survival\ndifficulty=peaceful\nlevel-type=minecraft:flat\ngenerate-structures=false\n'
        'generator-settings={"biome":"minecraft:plains","layers":[{"block":"minecraft:bedrock","height":1},'
        '{"block":"minecraft:grass_block","height":3}]}\n'
        'view-distance=3\nsimulation-distance=3\npause-when-empty-seconds=-1\nspawn-protection=0\n')
    return work, port, server_cp(work)


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--client', action='store_true', help='also run headless clients (one JVM per player)')
    parser.add_argument('--audio', action='store_true', help='test Gecko loop cleanup and MP3 decoding with ffmpeg')
    args = parser.parse_args()
    artifact = verify()
    if args.audio:
        check_audio(artifact)
    work, port, cp = prepare_server(artifact)
    with TestClients() as clients:
        def boot(stage):
            return server(work, cp, stage, port, clients=clients)

        run_world(work, artifact, port, boot, args.client)
    if args.client:
        require(set(clients.players) == {'TlmTest', 'TlmGuest', 'TlmFarm'}, 'Wrong test identities')
        print(f'PASS: {clients.sessions} sessions on {len(clients.players)} headless client JVMs')


def run_world(work, artifact, port, boot, with_clients):
    with boot('initial') as game:
        game.command('forceload add 0 0', 'to be force loaded')
        prepare_entity_chunk(game)
        game.command('fill 0 79 0 15 79 15 minecraft:stone', 'Successfully filled')
        game.command('summon touhou_little_maid:maid 8.5 80 8.5 {Tags:["tlm_test"],PersistenceRequired:1b}',
                     'Summoned new')
        game.command('tick sprint 100', 'Sprint completed')
        uuid = entity_data(game, 'UUID')
        require(uuid.startswith('[I;'), 'Missing maid UUID')
        if with_clients:
            slots = run_client(work, artifact, port, game)
            saved = maid_state(game)
    functional_saved = None
    with boot('restart') as game:
        game.command('tick sprint 100', 'Sprint completed')
        require(uuid == entity_data(game, 'UUID'), 'Maid was not restored')
        if with_clients:
            require(maid_state(game) == saved, 'Owner, backpack, task or inventory changed across restart')
            print('PASS: owner, equipped backpack, task and inventory all persisted')
            check_removal(work, artifact, port, game)
            require(slots == '54', f'Expected 36 player + 6 equipment + 12 maid slots, found {slots}')
            functional_saved = check_functional_backpacks(work, artifact, port, game)
    if with_clients:
        with boot('functional-restart') as game:
            game.command('tick sprint 100', 'Sprint completed')
            require(maid_functional_state(game) == (functional_saved[0], functional_saved[1],
                                                    functional_saved[2], functional_saved[4]),
                    'Functional backpack owner, task or maid inventory changed across restart')
            xp, progress = start_furnace(work, artifact, port, game, functional_saved[3])
        with boot('furnace-restart') as game:
            game.command('tick sprint 10', 'Sprint completed')
            check_smelting(game, xp, progress)
            tank = fill_tank(work, artifact, port, game)
        with boot('tank-restart') as game:
            game.command('tick sprint 100', 'Sprint completed')
            recover_tank(work, artifact, port, game, tank)
            check_melee(game)
    with boot('death') as game:
        game.command('tick sprint 100', 'Sprint completed')
        tombstone = start_death_test(game, saved[0]) if with_clients else start_death_test(game)
    with boot('death-restart') as game:
        game.command('tick sprint 100', 'Sprint completed')
        require(check_tombstone(game) == tombstone, 'Original tombstone replaced on restart')
        print('PASS: shutdown during death animation did not duplicate the tombstone or tank')
        if with_clients:
            check_tombstone_pickup(work, artifact, port, game, tombstone)
            farmer = start_farm(work, artifact, port, game)
    if with_clients:
        with boot('farm-restart') as game:
            game.command('tick sprint 100', 'Sprint completed')
            check_farm(work, artifact, port, game, farmer)
            require(entity_data(game, 'UUID') == uuid, 'Original maid missing after additional restarts')
    print('PASS: same maid persisted through save, shutdown, restart and 100 further ticks')


if __name__ == '__main__':
    run()
