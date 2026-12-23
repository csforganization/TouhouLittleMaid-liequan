"""Private, software-rendered X server for a disposable Linux game client."""

from contextlib import contextmanager
import os
import secrets
import select
import shutil
import subprocess
import tempfile

from verify_jar import ROOT, require


def isolated_env():
    env = dict(os.environ, ALSOFT_DRIVERS='null')
    for key in ('DISPLAY', 'XAUTHORITY', 'WAYLAND_DISPLAY', 'WAYLAND_SOCKET', 'GAMESCOPE_WAYLAND_DISPLAY',
                'XDG_RUNTIME_DIR', 'DBUS_SESSION_BUS_ADDRESS'):
        env.pop(key, None)
    return env


@contextmanager
def virtual_display(directory):
    # Do not use a caller's DISPLAY, even on startup failure. GLFW needs an actual GL context;
    # java.awt.headless alone does not hide the game window.
    xvfb = shutil.which('Xvfb') or shutil.which(str(ROOT / 'build/test-tools/Xvfb'))
    require(xvfb and shutil.which('xauth'), 'Client tests need Xvfb and xauth; desktop fallback is disabled')
    log = directory / 'xvfb.log'
    with tempfile.TemporaryDirectory(dir=directory, prefix='display-') as runtime, log.open('x') as output:
        env = dict(isolated_env(), XDG_RUNTIME_DIR=runtime, XDG_SESSION_TYPE='x11',
                   XAUTHORITY=os.path.join(runtime, 'auth'), LIBGL_ALWAYS_SOFTWARE='1',
                   __GLX_VENDOR_LIBRARY_NAME='mesa', LP_NUM_THREADS='2')
        cookie = secrets.token_hex(16)

        def authorize(number):
            subprocess.run(['xauth', '-q', '-'], input=f'add :{number} MIT-MAGIC-COOKIE-1 {cookie}\n',
                           text=True, env=env, cwd=directory, stderr=output, check=True, timeout=10)

        # The server reads the cookie before choosing a free display. The client looks it up by number.
        authorize(0)
        read_fd, write_fd = os.pipe()
        with os.fdopen(read_fd, 'rb', buffering=0) as ready:
            try:
                process = subprocess.Popen([xvfb, '-displayfd', str(write_fd), '-nolisten', 'tcp', '-noreset',
                                            '-auth', env['XAUTHORITY'], '-screen', '0', '1280x900x24'],
                                           pass_fds=(write_fd,), cwd=directory, env=env, start_new_session=True,
                                           stdin=subprocess.DEVNULL, stdout=output, stderr=subprocess.STDOUT)
            finally:
                os.close(write_fd)
            try:
                require(select.select([ready], [], [], 15)[0], f'Xvfb startup timed out; inspect {log}')
                number = ready.read(32).decode('ascii').strip()
                require(number.isdecimal() and process.poll() is None, f'Xvfb failed; inspect {log}')
                authorize(number)
                env['DISPLAY'] = ':' + number
                print(f'Headless: Xvfb {env["DISPLAY"]}, Mesa software rendering, {directory.name}', flush=True)
                yield env
                require(process.poll() is None, f'Xvfb exited during test; inspect {log}')
            finally:
                if process.poll() is None:
                    process.terminate()
                    try:
                        process.wait(timeout=5)
                    except subprocess.TimeoutExpired:
                        process.kill()
                        process.wait(timeout=5)
