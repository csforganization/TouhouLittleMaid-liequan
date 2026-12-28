"""Select the packaged build or a known, unmodified control for disposable benchmarks."""
from hashlib import sha256
from pathlib import Path
import re
import subprocess

import smoke

CONTROLS = {
    '26bec4383d864b2d2dc571e4b34306af5264bf3e90ebbb5b886440010f74bb4b': '1.7.11+mc26.2',
    '111d4f812e262f0f47d3e8ea9c2ee6cfe1185a6be2e590f543cf670a304c08b6': '1.7.7+mc26.2',
    '01ee3c4d9cbf075968f529c21d35437cd0fca27764cdab517616349072f404fc': '1.7.6+mc26.2',
    'bcae2efa710085fd138d64a015b317f9bd727981fc1c13ff221ac3277baea45b': '1.7.5+mc26.2',
    '5ae964531f5f069260ea3ea40ec4d0d592509b7b2892175e9cea7067b8b4e3c9': '1.7.4+mc26.2',
    'c6fa020f9be160368ac144db3628a97843c932915d7b845c7228e36e9558736f': '1.7.3+mc26.2',
    'fa76eac856af036ab60831113fd8ebd10a5276d8924e314bf8e6d755855098ac': '1.7.2+mc26.2',
    '82f4d7be2832679a7d6287ce6a68630fc1f421b1d997dee9f760f48f4151ecc3': '1.7.1+mc26.2',
    '31bb99017fcb79e31028589d4b0b814e2a8c262a836831c47d48273986d8fc87': '1.6.2+mc26.2',
    '619f34ac120ec40edb70d394f19852ee3ede0833db9b64a01fc2f475a5bb69fe': '1.7.0+mc26.2',
}


def select_build(parser):
    parser.add_argument('--reference', type=Path, help='Local control JAR verified against the recorded SHA-256 values')
    options = parser.parse_args()
    if not options.reference:
        return options, smoke.verify(), smoke.VERSION
    digest = sha256(options.reference.read_bytes()).hexdigest()
    smoke.require(digest in CONTROLS, 'Unexpected benchmark control')
    print('Control', CONTROLS[digest], digest)
    return options, options.reference, CONTROLS[digest]


def live_objects(game, prefix):
    """Collect outside timed windows. Only accept the current child in a disposable fixture."""
    pid = game.proc.pid
    smoke.require(prefix in ('nav-memory-', 'gohei-load-', 'work-load-', 'jobs-load-', 'archive-memory-') and
                  game.role == 'Server' and game.proc.poll() is None and
                  Path(f'/proc/{pid}/cwd').resolve() == game.cwd and game.cwd.name == 'server' and
                  game.cwd.parent.parent == smoke.fixture_directory().resolve() and
                  game.cwd.parent.name.startswith(prefix), 'Not the expected disposable process')
    text = subprocess.check_output(['jcmd', str(pid), 'GC.class_histogram'], text=True, timeout=60)
    rows = {name: (int(count), int(size)) for count, size, name in
            re.findall(r'^\s*\d+:\s+(\d+)\s+(\d+)\s+(\S+)', text, re.M)}
    smoke.require('net.minecraft.server.dedicated.DedicatedServer' in rows, 'No dedicated server histogram')
    heap = int(re.search(r'^Total\s+\d+\s+(\d+)', text, re.M)[1])
    return rows, heap
