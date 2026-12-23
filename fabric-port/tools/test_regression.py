"""Cheap orchestration checks; no Minecraft processes, build output or test worlds."""

from contextlib import redirect_stderr, redirect_stdout
from io import StringIO
from threading import Barrier
import unittest
from unittest.mock import patch

import regression as runner


class RegressionTest(unittest.TestCase):
    def test_plans_do_not_launch(self):
        with patch.object(runner, 'verify', side_effect=AssertionError('touched artifact')), redirect_stdout(StringIO()):
            for profile in runner.PROFILES:
                runner.run([profile, '--plan'])
                _, groups = runner.plan([profile])
                self.assertEqual(len(set(groups)), len(groups))
                self.assertEqual(groups.count(runner.FOLLOW), int(profile != 'server'))
        _, groups = runner.plan(['full'])
        self.assertEqual(groups, [*runner.LOOK, *runner.MENU, 'task_smoke', runner.FOLLOW, 'smoke'])
        args, groups = runner.plan(['tasks', '--cases', 'ranged_attack', 'crossbow_last'])
        self.assertEqual(groups, ['task_smoke', runner.FOLLOW])
        self.assertEqual(args.cases, ['ranged_attack', 'crossbow_last'])

    def test_rejects_misleading_selections(self):
        with redirect_stderr(StringIO()):
            for args in (['tasks', '--cases', 'bad'], ['tasks', '--cases', 'idle', 'idle'],
                         ['full', '--cases', 'idle'], ['server', '--jobs', '3']):
                with self.assertRaises(SystemExit) as error:
                    runner.plan(args)
                self.assertEqual(error.exception.code, 2)

    def test_pure_failure_blocks_clients_and_success(self):
        both = Barrier(2, timeout=3)

        def exercise(name, batch, digest):
            both.wait()
            if name == 'portal_contact_smoke':
                raise ValueError('test rejection')

        with (patch.object(runner, 'verify') as verify, patch.object(runner, 'guard'),
              patch.object(runner.tempfile, 'mkdtemp', return_value='unused'),
              patch.object(runner, 'pure', side_effect=exercise), patch.object(runner, 'clients') as clients,
              redirect_stdout(StringIO()) as output):
            verify.return_value.read_bytes.return_value = b'fixture'
            with self.assertRaisesRegex(ValueError, 'test rejection'):
                runner.run(['tasks'])
            clients.assert_not_called()
            self.assertNotIn('PASS:', output.getvalue())


if __name__ == '__main__':
    unittest.main()
