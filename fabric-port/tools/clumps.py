"""Optional Clumps 26.2.1 regression using a locally supplied server dependency."""
import argparse
import hashlib
from pathlib import Path

from pack_fixture import require, run_probe


def restart(game):
    result = game.command('tlm_clumps_restart', r'TLM_PROBE (PASS|FAIL).*')
    require(result[1] == 'PASS', result[0])


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('jar', type=Path)
    clumps = parser.parse_args().jar
    require(hashlib.sha256(clumps.read_bytes()).hexdigest() ==
            'dc9544190abfb65a3c9ddc5dad1523c9dfc5a732344f528d908b950894398e8c', 'Expected Clumps Fabric 26.2.1')
    run_probe('ClumpsProbe', 'tlm_clumps_start', sample=False, dependencies=(clumps,), restart=restart)
    print('PASS Clumps: mixed and equal denominations, cancellation, repair, partial pickup, large death, merge and restart')
