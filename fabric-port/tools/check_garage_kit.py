"""Exercise the packaged hand-held and placed models without starting a game or creating a window."""

import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZipFile

from smoke import PROPS, ROOT, cached, check_test_space, client_runtime, fabric, require, verify


def run(before):
    check_test_space()
    artifact = verify()
    version = PROPS['minecraft_version']
    # Use Loom's locally widened ModelPart, just as compileJava does.
    candidates = (ROOT / '.gradle/loom-cache/minecraftMaven').glob(
        f'net/minecraft/minecraft-merged-*/{version}/minecraft-merged-*-{version}.jar')
    game = max(candidates, key=lambda p: p.stat().st_mtime_ns, default=None)
    require(game is not None, 'Build the mod first to prepare Loom’s Minecraft classes')
    print(f'Minecraft {game.name}')
    api = cached('net.fabricmc.fabric-api:fabric-api:' + PROPS['fabric_version'])
    _, libs = client_runtime()
    with tempfile.TemporaryDirectory(prefix='garage-kit-', dir=ROOT / 'build') as temp:
        work = Path(temp)
        deps = [game, *fabric('client'), *libs[1:]]
        with ZipFile(api) as bundle:
            for name in bundle.namelist():
                if name.endswith('.jar'):
                    path = work / Path(name).name
                    path.write_bytes(bundle.read(name))
                    deps.append(path)

        def classpath(mod):
            return os.pathsep.join(map(str, [work, mod, *deps]))

        flags = ['-XX:ActiveProcessorCount=1', '-XX:+UseSerialGC', '-XX:TieredStopAtLevel=1']
        subprocess.run(['javac', *['-J' + option for option in flags], '-proc:none', '-cp', classpath(artifact),
                        '-d', work, ROOT / 'tools/CheckGarageKit.java'], cwd=work, check=True, timeout=90)

        def check(mod, mode):
            print(mode, mod.name, hashlib.sha256(mod.read_bytes()).hexdigest(), flush=True)
            result = subprocess.run(['java', *flags, '-Xmx768M', '-ea', '-Djava.awt.headless=true',
                                     '-cp', classpath(mod),
                                     'com.github.tartaricacid.touhoulittlemaid.client.resource.bedrock.CheckGarageKit',
                                     mode], cwd=work, timeout=120, text=True, stdout=subprocess.PIPE,
                                    stderr=subprocess.STDOUT)
            for line in result.stdout.splitlines():
                if 'Loading bedrock model file:' not in line:
                    print(line)
            require(result.returncode == 0, 'Garage kit regression failed')
            errors = [line for line in result.stdout.splitlines() if '/ERROR]' in line or '/FATAL]' in line]
            require(not errors if mode == 'before' else len(errors) == 1 and
                    errors[0].endswith('Not found model file: touhou_little_maid:models/bedrock/block/statue_base.json'),
                    f'Unexpected resource errors: {errors}')
            return next(line.split('VERTICES ')[1] for line in result.stdout.splitlines() if 'VERTICES ' in line)

        old = check(before.resolve(strict=True), 'before') if before else None
        new = check(artifact, 'fixed')
        if old is not None:
            require(old == new, f'Normal hand-held geometry changed: {old} -> {new}')
            print('PASS identical vertex stream for the packaged base before and after the fix')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--before', type=Path, help='Also reproduce the failure with a local pre-fix JAR')
    run(parser.parse_args().before)
