"""Check how two private SavedData tables recover from temporary write failures."""
import re
import shutil

import smoke


def run():
    jar = smoke.verify()
    work, port, cp = smoke.prepare_server(jar, 'recovery-')
    root = work / 'server'
    api, = (root / 'mods').glob('fabric-api-*.jar')
    smoke.build_probe(root, cp, api, jar, 'MaidTableProbe', server_side=True)
    shutil.copyfile(root / 'probe.jar', root / 'mods/check.jar')
    with smoke.server(work, cp, 'tables', port) as game:
        result = game.command('tlm_table_retry', r'TLM_PROBE (PASS|FAIL).*')
        smoke.require(result[0] == 'TLM_PROBE PASS table_retry', result[0])
    trace = (work / 'tables.log').read_text()
    errors = [line for line in trace.splitlines() if '/ERROR]' in line]
    smoke.require(len(errors) == 9 and all(re.search(r'Could not save data to (world_data|maid_archive)\.dat$', line)
                                           for line in errors), str(errors[:10]))
    smoke.require(trace.count('TLM_PROBE CHECK table ') == 6, 'Missing table recovery checks')
    smoke.require(not list(root.glob('probe-tables-*')), 'Unclosed scratch directory')
    print('PASS transient folder, replacement, single table, close, latest changes, pending writes and idle saves')


if __name__ == '__main__':
    run()
