"""Isolate lifecycle and host failure tests from every real session."""
from pathlib import Path
import sqlite3
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import agents


SAMPLE_READY_PANE = '\n'.join([
    'Hostname: localhost-bright-fox',
    '─' * 24,
    '>',
    '─' * 24,
    '? for shortcuts    Gemini Neon · xhigh',
])


class Lifecycle(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.tmp = Path(temp.name)

        run_dir = self.tmp / 'run'
        run_dir.mkdir()
        override = patch.object(agents, 'private', run_dir)
        override.start()
        self.addCleanup(override.stop)

        agy_dir = self.tmp / 'agy'
        agy_dir.mkdir()
        agy_override = patch.object(agents, 'AGY_DATA', agy_dir)
        agy_override.start()
        self.addCleanup(agy_override.stop)

        home_dir = self.tmp / 'home'
        home_dir.mkdir()
        home_override = patch.object(agents, 'home', home_dir)
        home_override.start()
        self.addCleanup(home_override.stop)

    def seed_db(self, rows, with_meta_cols=False, wal=False):
        db = self.tmp / 'agy' / 'conversation_summaries.db'
        con = sqlite3.connect(db)
        try:
            if wal:
                con.execute('PRAGMA journal_mode=WAL')
            if with_meta_cols:
                con.execute(
                    'CREATE TABLE conversation_summaries ('
                    'conversation_id TEXT PRIMARY KEY, step_count INTEGER, '
                    'last_modified_time TEXT, status TEXT, parent_conversation_id TEXT, '
                    'not_fully_idle INTEGER, title TEXT, workspace_uris TEXT)'
                )
                con.executemany(
                    'INSERT INTO conversation_summaries VALUES (?, ?, ?, ?, ?, ?, ?, ?)', rows
                )
            else:
                con.execute(
                    'CREATE TABLE conversation_summaries ('
                    'conversation_id TEXT PRIMARY KEY, step_count INTEGER, '
                    'last_modified_time TEXT, status TEXT, parent_conversation_id TEXT)'
                )
                con.executemany(
                    'INSERT INTO conversation_summaries VALUES (?, ?, ?, ?, ?)', rows
                )
            con.commit()
        finally:
            con.close()

    @patch('agents.sessions', return_value={'agy'})
    def test_auth_problems_do_not_hide_running_agents(self, sessions):
        def stub(*args, **kwargs):
            if args[0] != 'claude':
                return subprocess.CompletedProcess(args, 0, stdout='')
            if isinstance(result, Exception):
                raise result
            return subprocess.CompletedProcess(args, 1, stdout=result)

        for result in [FileNotFoundError(), subprocess.TimeoutExpired('claude', 4), 'invalid', '[]']:
            agents.save('claude', 'login')
            (self.tmp / 'run' / 'claude.auth_stamp').unlink(missing_ok=True)
            with patch('agents.run', side_effect=stub):
                status = agents.action('status', 'all')['agents']
                self.assertEqual(status['agy'], 'running')
                self.assertIn(status['claude'], ('missing', 'auth-unavailable'))
                self.assertFalse(agents.start('claude'))

    @patch('agents.sessions', return_value=set())
    @patch('agents.run', return_value=subprocess.CompletedProcess(['termux-wake-unlock'], 0, stdout='', stderr=''))
    def test_stale_marker(self, run_mock, sessions):
        agents.save('awake', '1')
        self.assertFalse(agents.status()['wake'])
        self.assertFalse((self.tmp / 'run' / 'awake').exists())
        run_mock.assert_any_call('termux-wake-unlock')

    def test_stale_worker(self):
        agents.save('agy.pid', 'old')
        agents.save('agy', 'off')
        agents.update_worker('agy', 'failed', final=True)
        self.assertEqual(agents.load('agy'), 'off')
        self.assertEqual(agents.load('agy.pid'), 'old')

    @patch('agents.query_codex', return_value='ok')
    def test_pairing_states(self, query):
        agents.save('codex.pid', '12')
        agents.save('codex', 'failed')
        with self.assertRaisesRegex(RuntimeError, 'restart Codex'):
            agents.pairing('pair', '12')
        query.assert_not_called()
        agents.save('codex', 'unverified')
        self.assertEqual(agents.pairing('pair', '12'), 'ok')

    @patch('agents.sessions', return_value={'claude'})
    @patch('agents.time.sleep', side_effect=AssertionError('unnecessary wait'))
    def test_repeated_start(self, sleep, sessions):
        agents.save('claude', 'connecting')
        self.assertEqual(agents.action('start', 'claude')['agents']['claude'], 'running')

    def test_clean_env_drops_no_color_and_sets_truecolor(self):
        env = {'NO_COLOR': '1', 'CODEX_CI': '1', 'CODEX_HOME': '/keep', 'PATH': '/bin'}
        cleaned = agents.clean_env(env)
        self.assertNotIn('NO_COLOR', cleaned)
        self.assertNotIn('CODEX_CI', cleaned)
        self.assertEqual(cleaned['CODEX_HOME'], '/keep')
        self.assertEqual(cleaned['COLORTERM'], 'truecolor')

    @patch('agents.sessions', return_value={'agy'})
    def test_agy_hostname_cached_after_scroll_and_cleared_on_restart(self, sessions):
        agents.save('agy.pid', '42')
        with patch('agents.run', return_value=subprocess.CompletedProcess([], 0, stdout='Hostname: localhost-bright-fox\n')):
            self.assertEqual(agents.inspect()['agents']['agy'], 'host localhost-bright-fox')
        with patch('agents.run', return_value=subprocess.CompletedProcess([], 0, stdout='conversation text without banner\n')):
            self.assertEqual(agents.inspect()['agents']['agy'], 'host localhost-bright-fox')
        agents.save('agy.pid', '99')
        with patch('agents.run', return_value=subprocess.CompletedProcess([], 0, stdout='conversation text without banner\n')):
            self.assertEqual(agents.inspect()['agents']['agy'], 'running')

    def test_capture_agy_host_cache_first_prevents_chat_log_overwrite(self):
        agents.save('agy.pid', '42')
        self.assertEqual(agents.capture_agy_host('Hostname: real-phone-host\n'), 'real-phone-host')
        self.assertEqual(agents.capture_agy_host('User pasted: Hostname: spoof-host\n'), 'real-phone-host')
        self.assertEqual(agents.cached_agy_host(), 'real-phone-host')
        with patch('agents.sessions', return_value={'agy'}), \
             patch('agents.run', side_effect=AssertionError('should use cached hostname')):
            self.assertEqual(agents.inspect()['agents']['agy'], 'host real-phone-host')

    def test_agy_prompt_ready_guards_busy_footers_and_accepts_wrapped_footer(self):
        self.assertTrue(agents.agy_prompt_ready(SAMPLE_READY_PANE))

        wrapped = '\n'.join([
            '─' * 16,
            '>',
            '─' * 16,
            'Gemini Neon · xhigh',
            '? for shortcuts',
        ])
        self.assertTrue(agents.agy_prompt_ready(wrapped))

        alt_rule = '\n'.join(['═' * 16, '>   ', '═' * 16, '? for shortcuts'])
        self.assertTrue(agents.agy_prompt_ready(alt_rule))

        for bad_footer in (
            'esc to cancel    ? for shortcuts',
            'Thinking…  ? for shortcuts',
            'Working on step 2  ? for shortcuts',
        ):
            pane = SAMPLE_READY_PANE.replace('? for shortcuts    Gemini Neon · xhigh', bad_footer)
            self.assertFalse(agents.agy_prompt_ready(pane), bad_footer)

        for prompt_line in ('Allow once', 'Deny', '[y/n]', 'Select conversation', 'Trust this folder', 'Sign in with Google'):
            pane = prompt_line + '\n' + SAMPLE_READY_PANE
            self.assertFalse(agents.agy_prompt_ready(pane), prompt_line)

    @patch('agents.sessions', return_value={'agy'})
    def test_sync_agy_resumes_active_chat_and_guards_drafts(self, sessions):
        cid_new = 'f9e46ef0-1fd8-497c-bf5b-6f3d95424618'
        cid_old = '45dd88a9-bfc2-4eda-85ec-74a4de884597'
        cid_blank = '51d28e7d-17cf-49cb-a859-45768d8570b3'
        self.seed_db([
            (cid_new, 12, '2026-12-22 11:36:09.027465778+00:00', 'CASCADE_RUN_STATUS_IDLE', ''),
            (cid_old, 8, '2026-12-21 10:00:00.000000+00:00', 'CASCADE_RUN_STATUS_IDLE', ''),
        ])
        agents.save('agy.pid', '200')
        sent = []

        def fake_run(*args, **kwargs):
            if 'list-panes' in args:
                return subprocess.CompletedProcess(args, 0, stdout='200 0\n')
            if 'capture-pane' in args:
                return subprocess.CompletedProcess(args, 0, stdout=current_pane)
            if 'send-keys' in args:
                sent.append(args)
            return subprocess.CompletedProcess(args, 0, stdout='')

        current_pane = SAMPLE_READY_PANE
        with patch('agents.run', side_effect=fake_run), \
             patch('agents.agy_tui_open_conversation', return_value=(cid_blank, 100.0)):
            self.assertTrue(agents.sync_agy())
            self.assertEqual(agents.cached_agy_host(), 'localhost-bright-fox')
            self.assertTrue(any(f'/resume {cid_new}' in a for a in sent))

        # Already on target -> no-op
        sent.clear()
        with patch('agents.run', side_effect=fake_run), \
             patch('agents.agy_tui_open_conversation', return_value=(cid_new, 100.0)):
            self.assertFalse(agents.sync_agy())
            self.assertEqual(sent, [])

        # Manually opened older chat more recently while target is idle -> no-op
        future_lock_ts = agents.parse_iso_ts('2026-12-22 12:00:00+00:00')
        with patch('agents.run', side_effect=fake_run), \
             patch('agents.agy_tui_open_conversation', return_value=(cid_old, future_lock_ts)):
            self.assertFalse(agents.sync_agy())
            self.assertEqual(sent, [])

        # Draft typed in prompt -> never clobber
        current_pane = SAMPLE_READY_PANE.replace('\n>\n', '\n> draft text\n')
        with patch('agents.run', side_effect=fake_run), \
             patch('agents.agy_tui_open_conversation', return_value=(cid_blank, 100.0)):
            self.assertFalse(agents.sync_agy())
            self.assertEqual(sent, [])

    @patch('agents.sessions', return_value={'agy'})
    def test_sync_agy_copy_mode_running_override_wal_null_parent_and_nonfatal(self, sessions):
        cid_run = '11111111-2222-3333-4444-555555555555'
        cid_old = 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee'
        cid_sub = '99999999-8888-7777-6666-555555555555'
        self.seed_db([
            (cid_run, 4, '2026-12-22 10:00:00+00:00', 'CASCADE_RUN_STATUS_RUNNING', None),
            (cid_old, 9, '2026-12-22 11:00:00+00:00', 'CASCADE_RUN_STATUS_IDLE', ''),
            (cid_sub, 20, '2026-12-22 12:00:00+00:00', 'CASCADE_RUN_STATUS_RUNNING', cid_run),
        ], wal=True)
        agents.save('agy.pid', '200')
        sent = []
        pane_meta = {'out': '200 1\n'}

        def fake_run(*args, **kwargs):
            if 'list-panes' in args:
                return subprocess.CompletedProcess(args, 0, stdout=pane_meta['out'])
            if 'capture-pane' in args:
                return subprocess.CompletedProcess(args, 0, stdout=SAMPLE_READY_PANE)
            if 'send-keys' in args:
                sent.append(args)
            return subprocess.CompletedProcess(args, 0, stdout='')

        # Copy mode active (pane_in_mode == 1) -> never inject
        with patch('agents.run', side_effect=fake_run), \
             patch('agents.agy_tui_open_conversation', return_value=(cid_old, 100.0)):
            self.assertFalse(agents.sync_agy())
            self.assertEqual(sent, [])

        # Running conversation with NULL parent overrides newer lock_ts; subagent ignored
        pane_meta['out'] = '200 0\n'
        future_ts = agents.parse_iso_ts('2026-12-23 00:00:00+00:00')
        with patch('agents.run', side_effect=fake_run), \
             patch('agents.agy_tui_open_conversation', return_value=(cid_old, future_ts)):
            self.assertTrue(agents.sync_agy())
            self.assertTrue(any(f'/resume {cid_run}' in a for a in sent))

        # _try_sync_agy swallows operational errors cleanly
        with patch('agents.sync_agy', side_effect=RuntimeError('tmux offline')):
            self.assertFalse(agents._try_sync_agy())
            self.assertEqual(agents.action('sync-agy', ''), {'synced': False})

    @patch('agents.sessions', return_value=set())
    def test_claude_auth_fingerprint_cache_and_invalidation(self, sessions):
        creds = self.tmp / 'home' / '.claude' / '.credentials.json'
        creds.parent.mkdir(parents=True)
        creds.write_text('{"token":"a"}')
        agents.save('claude', 'login')

        with patch('agents.claude_auth', return_value='login') as auth_mock:
            self.assertEqual(agents.status()['agents']['claude'], 'login')
            self.assertEqual(auth_mock.call_count, 1)
            # Second status with unchanged credentials skips claude_auth subprocess
            self.assertEqual(agents.status()['agents']['claude'], 'login')
            self.assertEqual(auth_mock.call_count, 1)

        # Changing credentials file invalidates fingerprint cache
        creds.write_text('{"token":"updated-longer-token"}')
        with patch('agents.claude_auth', return_value='off') as auth_mock:
            self.assertEqual(agents.status()['agents']['claude'], 'off')
            self.assertEqual(auth_mock.call_count, 1)

        # start('claude') always checks fresh auth and refreshes stamp
        with patch('agents.claude_auth', return_value='login') as auth_mock:
            self.assertFalse(agents.start('claude'))
            self.assertEqual(auth_mock.call_count, 1)
            self.assertTrue(agents.load('claude.auth_stamp').startswith('login:'))

    def test_strict_input_validation_and_path_traversal_blocked(self):
        for bad_key in ('../escape', 'a/b', '.hidden', '..', '', 'UPPER'):
            with self.assertRaisesRegex(ValueError, 'Invalid state key'):
                agents.save(bad_key, 'x')
            with self.assertRaisesRegex(ValueError, 'Invalid state key'):
                agents.load(bad_key)

        for cmd, arg in (
            ('resumecli', 'bogus'),
            ('newcli', 'bogus'),
            ('start', 'bogus'),
            ('restart', 'all'),
        ):
            with self.assertRaisesRegex(ValueError, 'Unknown agent'):
                agents.action(cmd, arg)

        with self.assertRaisesRegex(ValueError, 'Choose on or off'):
            agents.action('alerts-mute', 'maybe')

        with self.assertRaisesRegex(ValueError, 'Unknown action'):
            agents.action('pair', 'agy')

        with self.assertRaisesRegex(ValueError, 'Folder must be inside Termux home'):
            agents.action('newcli', f'codex@{self.tmp}')

        with self.assertRaisesRegex(ValueError, 'Folder does not exist'):
            agents.action('newcli', 'codex@no-such-folder')

    def test_jump_favorite_modes_and_detach(self):
        with patch('terminals.listing', return_value=dict(tabs=[], mux=[], pin='1-2', pin_mux='')), \
             patch('terminals.jump') as jump_mock:
            res = agents.action('jump-favorite', 'all')
            jump_mock.assert_called_once_with('1-2')
            self.assertEqual((res['jumped'], res['mode'], res['key']), (True, 'tab', '1-2'))

        with patch('terminals.listing', return_value=dict(tabs=[], mux=[], pin='', pin_mux='mk9')), \
             patch('terminals.jump') as jump_mock:
            res = agents.action('jump-favorite', 'all')
            jump_mock.assert_not_called()
            self.assertEqual((res['jumped'], res['mode'], res['mux_key']), (False, 'mux', 'mk9'))

        with patch('terminals.listing', return_value=dict(tabs=[], mux=[], pin='', pin_mux='')):
            res = agents.action('jump-favorite', 'all')
            self.assertEqual((res['jumped'], res['mode']), (False, 'none'))

        with patch('terminals.detach') as detach_mock, \
             patch('terminals.listing', return_value=dict(tabs=[], mux=[], pin='')):
            res = agents.action('detach', 'mk9')
            detach_mock.assert_called_once_with('mk9')
            self.assertEqual(res['mux'], [])

    def test_alerts_mute_meta_and_diagnostics_in_overview(self):
        cache = self.tmp / 'home' / '.cache' / 'agy-notify'
        cache.mkdir(parents=True)
        (cache / 'notif-agy-1.json').write_text('{"kind":"ask"}')
        agents.save('codex.meta', '{"activity":"working","server_name":"phone-1"}')
        agents.save('codex', 'connected')
        agents.save('agy.pid', '77')
        self.seed_db([(
            'f9e46ef0-1fd8-497c-bf5b-6f3d95424618',
            5,
            '2026-12-23 10:00:00+00:00',
            'CASCADE_RUN_STATUS_IDLE',
            None,
            0,
            'Polish Phone Agents',
            'file:///home/u/PhoneAgents',
        )], with_meta_cols=True)

        with patch('agents.sessions', return_value={'agy', 'codex'}), \
             patch('agents.query_codex', return_value=None), \
             patch('agents.run', return_value=subprocess.CompletedProcess([], 0, stdout='Hostname: phone-fox\n')), \
             patch('terminals.listing', return_value=dict(tabs=[], mux=[], pin='')):
            res = agents.response('overview', 'all')
            self.assertEqual(res['diagnostics'], {'alerts_available': True, 'alerts_muted': False})
            self.assertEqual(res['meta']['agy']['activity'], 'waiting')
            self.assertEqual(res['meta']['agy']['title'], 'Polish Phone Agents')
            self.assertEqual(res['meta']['codex']['activity'], 'working')
            self.assertEqual(res['meta']['codex']['server_name'], 'phone-1')

            muted = agents.action('alerts-mute', 'on')
            self.assertTrue((cache / 'all-muted').exists())
            self.assertTrue(muted['diagnostics']['alerts_muted'])

            unmuted = agents.action('alerts-mute', 'off')
            self.assertFalse((cache / 'all-muted').exists())
            self.assertFalse(unmuted['diagnostics']['alerts_muted'])

    def test_two_lock_stop_many_and_restart_no_deadlock(self):
        agents.save('agy.pid', '999991')
        agents.save('agy.host', '999991:old-host')
        agents.save('codex.pid', '999992')
        agents.save('codex.meta', '{"activity":"working"}')
        (self.tmp / 'run' / 'pair.sock').write_text('')

        with patch('agents.sessions', side_effect=[{'agy', 'codex'}, set(), set()]), \
             patch('agents.pid_alive', return_value=False), \
             patch('agents.run', return_value=subprocess.CompletedProcess([], 0, stdout='')), \
             patch('agents.os.kill'):
            agents.stop_many(('agy', 'codex'))

        for gone in ('agy.pid', 'agy.host', 'codex.pid', 'codex.meta', 'pair.sock'):
            self.assertFalse((self.tmp / 'run' / gone).exists(), gone)
        self.assertEqual(agents.load('agy'), 'off')
        self.assertEqual(agents.load('codex'), 'off')

        with patch('agents.stop_many') as stop_mock, \
             patch('agents.start', return_value=True) as start_mock, \
             patch('agents._wait_after_start') as wait_mock, \
             patch('agents.sessions', return_value={'agy'}), \
             patch('agents.inspect', return_value={'agents': {'agy': 'host fresh'}, 'wake': True, 'meta': {}, 'diagnostics': {}}):
            res = agents.action('restart', 'agy')
            stop_mock.assert_called_once_with(('agy',))
            start_mock.assert_called_once_with('agy')
            wait_mock.assert_called_once()
            self.assertEqual(res['agents']['agy'], 'host fresh')

    def test_shutdown_termux_stops_agents_kills_tmux_and_schedules_service_stop(self):
        agents.save('agy.pid', '111')
        agents.save('agy.host', '111:host-a')
        agents.save('codex.meta', '{"activity":"working"}')
        agents.save('awake', '1')
        (self.tmp / 'run' / 'pair.sock').write_text('')

        extra_sock = Path('/tmp/tmux-test/default')
        with patch('agents.stop_many') as stop_mock, \
             patch('terminals.servers', return_value=[('k', extra_sock, '$0', 'work', [])]), \
             patch('agents.run', return_value=subprocess.CompletedProcess([], 0, stdout='')) as run_mock, \
             patch('agents.wake') as wake_mock, \
             patch('agents._schedule_termux_stop') as sched_mock:
            res = agents.response('shutdown-termux', 'all')

        stop_mock.assert_called_once_with(agents.agents)
        wake_mock.assert_called_once_with(False)
        sched_mock.assert_called_once_with()
        killed_cmds = [c.args for c in run_mock.call_args_list]
        self.assertTrue(any('kill-server' in cmd for cmd in killed_cmds))
        self.assertTrue(any(str(extra_sock) in cmd and 'kill-server' in cmd for cmd in killed_cmds))
        self.assertTrue(res['shutdown'])
        self.assertFalse(res['wake'])
        self.assertEqual(res['agents'], {'agy': 'off', 'codex': 'off', 'claude': 'off'})
        self.assertEqual((res['tabs'], res['mux'], res['pin']), ([], [], ''))
        for gone in ('agy.pid', 'agy.host', 'codex.meta', 'awake', 'pair.sock'):
            self.assertFalse((self.tmp / 'run' / gone).exists(), gone)

        with patch('agents.sp.Popen') as popen_mock, \
             patch.dict('agents.os.environ', {'TERMUX__USER_ID': '10'}, clear=False):
            agents._schedule_termux_stop(delay=0.5)
        popen_mock.assert_called_once()
        argv = popen_mock.call_args.args[0]
        kwargs = popen_mock.call_args.kwargs
        self.assertIn('com.termux.service_stop', argv[2])
        self.assertEqual(argv[3:], ['0.5', '10'])
        self.assertTrue(kwargs['start_new_session'])
        self.assertTrue(kwargs['close_fds'])


if __name__ == '__main__':
    unittest.main()
