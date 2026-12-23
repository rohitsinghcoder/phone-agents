"""Tests use synthetic process metadata and never send real key events or touch live state."""
import os
from pathlib import Path
import socket
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import agents
import terminals


class TestTerminals(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.tmp = Path(temp.name)
        self.state_dir = self.tmp / 'run'
        self.state_dir.mkdir()

        state_patch = patch.object(terminals, 'STATE', self.state_dir)
        state_patch.start()
        self.addCleanup(state_patch.stop)

        self._shortcuts_patch = patch('terminals._termux_shortcuts_allowed', return_value=(True, True))
        self._shortcuts_patch.start()
        self.addCleanup(self._shortcuts_patch.stop)

        cwd_patch = patch('terminals._read_cwd', return_value='')
        cwd_patch.start()
        self.addCleanup(cwd_patch.stop)

    @patch.dict(os.environ, {'TERMUX_APP_PID': '100'}, clear=False)
    @patch('terminals.processes')
    def test_tab_order_and_child_detection(self, procs):
        procs.return_value = {
            40: (100, 40, 34819, 720, 'tmux: client'),
            98: (100, 98, 34816, 620, 'bash'),
            1: (98, 98, 34816, 630, 'codex'),
            21: (12, 21, 34817, 632, 'python'),
        }
        rows = terminals.tabs()
        self.assertEqual([x['title'] for x in rows], ['Codex CLI', 'tmux'])
        self.assertEqual(rows[0]['key'], '98-620')
        self.assertEqual(rows[1]['tty'], '/dev/pts/3')
        self.assertEqual(rows[0]['folder'], 'Termux')

    @patch('terminals.output')
    @patch('terminals.tabs', return_value=[])
    def test_closed_tab_never_dispatches(self, tabs, output):
        with self.assertRaises(ValueError):
            terminals.jump('123-4')
        output.assert_not_called()

    @patch('terminals.output')
    @patch('terminals.tabs', return_value=[])
    def test_closed_tab_toast_on_missing_flag(self, tabs, output):
        with self.assertRaises(ValueError):
            terminals.jump('123-4', toast_on_missing=True)
        output.assert_called_once_with('termux-toast', 'Tab closed. Refresh and try again.')

    @patch('terminals.time.sleep')
    @patch('terminals.output', side_effect=['127.0.0.1:5555 device', '', ''])
    @patch('terminals.tabs', return_value=[dict(key='123-4', number=2)])
    def test_no_shortcut_in_another_app(self, tabs, output, sleep):
        terminals.jump('123-4')
        self.assertNotIn('keycombination', str(output.call_args_list))
        self.assertEqual(output.call_args.args[0], 'termux-toast')

    @patch('terminals.output', return_value='')
    @patch('terminals.tabs', return_value=[dict(key='123-4', number=2)])
    def test_offline_fallback(self, tabs, output):
        terminals.jump('123-4')
        self.assertEqual(output.call_args.args[0], 'termux-toast')

    @patch('terminals.time.sleep')
    @patch('terminals.output', side_effect=['127.0.0.1:5555 device', '1', ''])
    @patch('terminals.tabs', side_effect=[[dict(key='123-4', number=i)] for i in (2, 1, 1)])
    def test_no_shortcut_after_reordering(self, tabs, output, sleep):
        terminals.jump('123-4')
        self.assertNotIn('keycombination', str(output.call_args_list))
        self.assertEqual(output.call_args.args[0], 'termux-toast')

    @patch('terminals.time.sleep')
    @patch('terminals.output', side_effect=['127.0.0.1:5555 device', '1', 'switched'])
    @patch('terminals.tabs', return_value=[dict(key='123-4', number=3)])
    def test_jump_happy_path(self, tabs, output, sleep):
        terminals.jump('123-4')
        self.assertIn('KEYCODE_3', output.call_args_list[2].args[-1])
        self.assertNotIn('termux-toast', str(output.call_args_list))

    @patch('terminals.time.sleep')
    @patch('terminals.output', side_effect=['localhost:5555 device', '1', 'switched'])
    @patch('terminals.tabs', return_value=[dict(key='99-1', number=12)])
    def test_jump_high_tabs_10_to_18_steps_from_9(self, tabs, output, sleep):
        terminals.jump('99-1')
        dispatched = output.call_args_list[2].args[-1]
        self.assertIn('KEYCODE_9', dispatched)
        self.assertEqual(dispatched.count('KEYCODE_DPAD_DOWN'), 3)
        self.assertNotIn('termux-toast', str(output.call_args_list))

    @patch('terminals.time.sleep')
    @patch('terminals.output', return_value='')
    @patch('terminals.tabs', return_value=[dict(key='99-1', number=19)])
    def test_jump_above_18_skips_adb_and_toasts(self, tabs, output, sleep):
        terminals.jump('99-1')
        output.assert_called_once_with('termux-toast', 'Tap TABS and choose [19]')

    def test_termux_properties_disables_stepping_or_shortcuts(self):
        self._shortcuts_patch.stop()
        try:
            home_dir = self.tmp / 'fakehome'
            props = home_dir / '.termux' / 'termux.properties'
            props.parent.mkdir(parents=True)
            with patch('terminals.Path.home', return_value=home_dir):
                self.assertEqual(terminals._termux_shortcuts_allowed(), (True, True))

                props.write_text('# disable-hardware-keyboard-shortcuts = true\n')
                self.assertEqual(terminals._termux_shortcuts_allowed(), (True, True))

                props.write_text('shortcut.next-session = ctrl+n\n')
                self.assertEqual(terminals._termux_shortcuts_allowed(), (True, False))
                with patch('terminals.tabs', return_value=[dict(key='12-1', number=12)]), \
                     patch('terminals.output', return_value='') as out:
                    terminals.jump('12-1')
                    out.assert_called_once_with('termux-toast', 'Tap TABS and choose [12]')

                props.write_text('disable-hardware-keyboard-shortcuts = true\n')
                self.assertEqual(terminals._termux_shortcuts_allowed(), (False, True))
                with patch('terminals.tabs', return_value=[dict(key='2-1', number=2)]), \
                     patch('terminals.output', return_value='') as out:
                    terminals.jump('2-1')
                    out.assert_called_once_with('termux-toast', 'Tap TABS and choose [2]')
        finally:
            self._shortcuts_patch.start()

    @patch('agents.status', side_effect=RuntimeError)
    @patch('terminals.listing', return_value=dict(tabs=[{'key': '1-2'}], mux=[], pin=''))
    def test_status_failure_preserves_terminals(self, listing, status):
        result = agents.response('overview', 'all')
        self.assertIn('error', result)
        self.assertEqual(result['tabs'], [{'key': '1-2'}])

    @patch('agents.status', return_value=dict(agents={'agy': 'running'}, wake=True))
    @patch('terminals.listing', side_effect=OSError)
    def test_discovery_failure_preserves_agent_status(self, listing, status):
        result = agents.response('overview', 'all')
        self.assertIn('terminal_error', result)
        self.assertEqual(result['agents'], {'agy': 'running'})

    @patch('terminals.local_device', return_value=None)
    @patch('terminals.servers', return_value=[])
    @patch('terminals.tabs', return_value=[
        dict(key='1-2', title='Codex CLI'),
        dict(key='3-4', title='bash'),
    ])
    def test_favorite_can_be_set_cleared_and_restored(self, tabs, servers, adb):
        with patch.object(agents, 'private', self.state_dir):
            self.assertEqual(terminals.listing()['pin'], '1-2')
            self.assertEqual(agents.action('pin', '3-4')['pin'], '3-4')
            with self.assertRaisesRegex(ValueError, 'closed'):
                agents.action('pin', '5-6')
            self.assertEqual(terminals.listing()['pin'], '3-4')
            self.assertEqual(agents.action('pin', 'none')['pin'], '')
            self.assertEqual(terminals.listing()['pin'], '')
            self.assertEqual(agents.action('pin', '1-2')['pin'], '1-2')

    def test_claude_and_codex_process_titles(self):
        self.assertEqual(terminals.process_title(self.tmp, 'claude-2.1.280'), 'claude')
        self.assertEqual(terminals.process_title(self.tmp, 'codex-alerts'), 'codex')
        self.assertEqual(terminals.process_title(self.tmp, 'agy'), 'agy')
        for title, cmd, expected in [
            ('current', b'/opt/claude-code-termux/current\0', 'claude'),
            ('current', b'/usr/bin/claude\0', 'claude'),
            ('current', b'/usr/bin/codex-alerts\0', 'codex'),
            ('2.1.280', b'/opt/claude-code-termux/2.1.280/claude\0', 'claude'),
            ('2.1.280', b'/home/u/.local/share/claude/versions/2.1.280\0', 'claude'),
            ('node', b'node\0/lib/@anthropic-ai/claude-code/cli.js\0', 'claude'),
            ('bun', b'bun\0/lib/@anthropic-ai/claude-code/cli.js\0', 'claude'),
            ('bun', b'bun\0/usr/bin/claude\0', 'claude'),
            ('node', b'node\0/usr/lib/@openai/codex/bin/codex.js\0--secret=123', 'codex'),
            ('node', b'node\0main.js\0claude', 'node'),
            ('current', b'/foo/current\0', 'current'),
            ('node', b'', 'node'),
        ]:
            (self.tmp / 'cmdline').write_bytes(cmd)
            self.assertEqual(terminals.process_title(self.tmp, title), expected)

        missing = self.tmp / 'nonexistent'
        self.assertEqual(terminals.process_title(missing, 'node'), 'node')

    def test_unset_directories(self):
        with patch.dict(os.environ, {'PREFIX': str(self.tmp)}, clear=True):
            self.assertEqual(list(terminals.servers()), [])

    @patch('terminals.output')
    def test_adb_selection_loopback_priority_and_filtering(self, out):
        out.return_value = '127.0.0.1:3333 device\n192.168.1.100:5555 device'
        self.assertEqual(terminals.local_device(), '127.0.0.1:3333')

        out.return_value = '192.168.1.100:5555 device'
        self.assertIsNone(terminals.local_device())

        out.return_value = '127.0.0.1:5555 offline\nlocalhost:5555 unauthorized'
        self.assertIsNone(terminals.local_device())

        out.return_value = 'localhost:5555 device'
        self.assertEqual(terminals.local_device(), 'localhost:5555')

        out.return_value = '[::1]:5555 device'
        self.assertEqual(terminals.local_device(), '[::1]:5555')

        # 127.0.0.1 beats localhost and [::1] on same port 5555
        out.return_value = '[::1]:5555 device\nlocalhost:5555 device\n127.0.0.1:5555 device'
        self.assertEqual(terminals.local_device(), '127.0.0.1:5555')

        # Duplicate aliases for same non-5555 port dedupe to a single winner
        out.return_value = 'localhost:4444 device\n127.0.0.1:4444 device'
        self.assertEqual(terminals.local_device(), '127.0.0.1:4444')

        # Two distinct non-5555 loopback ports are ambiguous -> None
        out.return_value = '127.0.0.1:3333 device\nlocalhost:4444 device'
        self.assertIsNone(terminals.local_device())

        # Port 5555 still wins when present alongside other ports
        out.return_value += '\nlocalhost:5555 device'
        self.assertEqual(terminals.local_device(), 'localhost:5555')

    @patch('terminals.local_device', return_value=None)
    @patch('terminals.servers', return_value=[('k', Path('phone-agents'), '$0', 'agy', ['a', 'b'])])
    @patch('terminals.tabs', return_value=[dict(key=k, tty=k, number=i) for i, k in enumerate('ab', 1)])
    def test_repeated_attachment(self, tabs, servers, adb):
        self.assertEqual([row['title'] for row in terminals.listing()['tabs']], ['Antigravity'] * 2)

    @patch('terminals._system_uptime', return_value=1000.0)
    @patch('terminals._home_paths', return_value=('/home/u',))
    @patch('terminals.processes')
    def test_foreground_pgrp_cwd_and_duplicate_folder_disambiguation(self, procs, home_paths, uptime):
        # 8-tuples: (ppid, pgrp, sid, tty, tpgid, start, state, cmd)
        procs.return_value = {
            10: (100, 10, 10, 34816, 11, 100, 'S', 'bash'),
            11: (10, 11, 10, 34816, 11, 105, 'S', 'agy'),
            12: (10, 12, 10, 34816, 11, 102, 'S', 'codex'),
            20: (100, 20, 20, 34817, 21, 200, 'S', 'bash'),
            21: (20, 21, 20, 34817, 21, 205, 'S', 'vim'),
            30: (100, 30, 30, 34818, 30, 300, 'S', 'bash'),
        }
        cwds = {
            10: '/home/u/wrong-shell-dir',
            11: '/home/u',
            20: '/home/u',
            21: '/home/u/projA/src',
            30: '/home/u/projB/src',
        }
        with patch.dict(os.environ, {'TERMUX_APP_PID': '100'}, clear=False), \
             patch('terminals._read_cwd', side_effect=lambda p: cwds.get(p, '')):
            rows = terminals.tabs()

        self.assertEqual([r['title'] for r in rows], ['Antigravity', 'vim', 'bash'])
        self.assertEqual(rows[0]['agent'], 'agy')
        self.assertEqual(rows[0]['folder'], '~')
        self.assertEqual(rows[1]['active_cmd'], 'vim')
        self.assertEqual(rows[1]['folder'], 'projA/src')
        self.assertEqual(rows[2]['folder'], 'projB/src')

    @patch('terminals.processes')
    def test_termux_app_pid_guards_and_hidden_parent_fallback(self, procs):
        procs.return_value = {
            50: (777, 50, 50, 34816, 50, 100, 'S', 'bash'),
            51: (777, 51, 51, 34817, 51, 110, 'S', 'bash'),
        }
        with patch.dict(os.environ, {}, clear=True):
            self.assertEqual(terminals.tabs(), [])
        with patch.dict(os.environ, {'TERMUX_APP_PID': 'not-a-pid'}, clear=True):
            self.assertEqual(terminals.tabs(), [])
        with patch.dict(os.environ, {'TERMUX_VERSION': '0.118.1'}, clear=True):
            rows = terminals.tabs()
            self.assertEqual(len(rows), 2)
            self.assertEqual([r['pid'] for r in rows], [50, 51])

    def test_chained_tmux_server_parsing_dead_socket_attach_and_detach(self):
        tmux_dir = self.tmp / f'tmux-{os.getuid()}'
        tmux_dir.mkdir()
        (tmux_dir / 'regular-file').write_text('ignore')

        dead_sock = tmux_dir / 'stale'
        with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as s:
            s.bind(str(dead_sock))

        live_sock = tmux_dir / 'phone-agents'
        srv = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        srv.bind(str(live_sock))
        srv.listen(8)
        self.addCleanup(srv.close)

        chained = '\n'.join([
            'S\t$1\tagy\t2\t1700000000',
            'S\t$10\tcodex\t1\t1700000001',
            'S\tinvalid\tskip\t1\t0',
            'C\t$1\t/dev/pts/1',
            'C\t$10\t/dev/pts/2',
            'P\t$1\t0\t0\t111\tbash\t/home/u/old',
            'P\t$1\t1\t1\t222\tagy\t/home/u/proj',
            'P\t$10\t1\t1\t333\tpython\t/home/u',
        ])
        env = {'TMUX_TMPDIR': str(self.tmp), 'TMPDIR': str(self.tmp), 'PREFIX': str(self.tmp)}
        with patch.dict(os.environ, env, clear=True), \
             patch('terminals.output', return_value=chained):
            found = list(terminals.servers())

        self.assertEqual(len(found), 2)
        key1, path1, sid1, name1, ttys1 = found[0]
        key10, _, sid10, name10, ttys10 = found[1]
        self.assertEqual((path1, sid1, name1, ttys1), (live_sock, '$1', 'agy', ['/dev/pts/1']))
        self.assertEqual((sid10, name10, ttys10), ('$10', 'codex', ['/dev/pts/2']))
        detail1 = terminals._TLS.server_details[key1]
        self.assertEqual(detail1['windows'], 2)
        self.assertEqual(detail1['pane_pid'], 222)
        self.assertEqual(detail1['pane_cmd'], 'agy')
        self.assertEqual(detail1['pane_path'], '/home/u/proj')

        with patch('terminals.os.execvp') as execvp:
            terminals.attach(key1, target=(live_sock, '$1'))
            execvp.assert_called_once_with(
                'tmux', ['tmux', '-N', '-S', str(live_sock), 'attach-session', '-t', '$1']
            )

        with patch.dict(os.environ, env, clear=True), \
             patch('terminals.output', return_value=chained), \
             patch('terminals.os.execvp') as execvp:
            terminals.attach(key1)
            execvp.assert_called_once_with(
                'tmux', ['tmux', '-N', '-S', str(live_sock), 'attach-session', '-t', '$1']
            )
            with self.assertRaisesRegex(ValueError, 'Session ended'):
                terminals.attach('does-not-exist')

        # detach() happy path, error path, and no-op when detached
        with patch('terminals.servers', return_value=[(key1, live_sock, '$1', 'agy', ['/dev/pts/1'])]):
            with patch('terminals.sp.run', return_value=subprocess.CompletedProcess([], 0, '', '')) as run_mock:
                terminals.detach(key1)
                run_mock.assert_called_once()
            with patch('terminals.sp.run', return_value=subprocess.CompletedProcess([], 1, '', 'err')):
                with self.assertRaisesRegex(ValueError, 'Could not detach'):
                    terminals.detach(key1)
            with self.assertRaisesRegex(ValueError, 'Session ended'):
                terminals.detach('unknown')

        with patch('terminals.servers', return_value=[(key1, live_sock, '$1', 'agy', [])]), \
             patch('terminals.sp.run') as run_mock:
            terminals.detach(key1)
            run_mock.assert_not_called()

    @patch('terminals.local_device', return_value=None)
    def test_smart_persistent_json_favorites(self, adb):
        mux_entry = ('mk1', Path('phone-agents'), '$0', 'agy', ['/dev/pts/1'])
        tab1 = dict(key='10-100', number=1, title='tmux', folder='~', tty='/dev/pts/1', pid=10, agent='tmux')
        tab2 = dict(key='20-200', number=2, title='Codex CLI', folder='~', tty='/dev/pts/2', pid=20, agent='codex')

        with patch('terminals.servers', return_value=[mux_entry]), \
             patch('terminals.tabs', return_value=[tab1, tab2]):
            terminals.save_favorite('10-100')
            exact = terminals.listing()
            self.assertEqual(exact['pin'], '10-100')
            self.assertEqual(exact['pin_state'], 'exact')

        # Same tmux session reattached in a brand-new Termux tab -> pin follows as 'moved'
        tab1_new = dict(key='99-900', number=1, title='tmux', folder='~', tty='/dev/pts/9', pid=99, agent='tmux')
        mux_reattached = ('mk1', Path('phone-agents'), '$0', 'agy', ['/dev/pts/9'])
        with patch('terminals.servers', return_value=[mux_reattached]), \
             patch('terminals.tabs', return_value=[tab1_new, tab2]):
            moved = terminals.listing()
            self.assertEqual(moved['pin'], '99-900')
            self.assertEqual(moved['pin_state'], 'moved')

        # Session detached -> pin_state='detached' and pin_mux='mk1'
        mux_detached = ('mk1', Path('phone-agents'), '$0', 'agy', [])
        with patch('terminals.servers', return_value=[mux_detached]), \
             patch('terminals.tabs', return_value=[tab2]):
            detached = terminals.listing()
            self.assertEqual(detached['pin'], '')
            self.assertEqual(detached['pin_mux'], 'mk1')
            self.assertEqual(detached['pin_state'], 'detached')

            # Pinning a detached mux directly via mux:<key>
            terminals.save_favorite('mux:mk1')
            recheck = terminals.listing()
            self.assertEqual(recheck['pin_mux'], 'mk1')
            self.assertEqual(recheck['pin_state'], 'detached')

            with self.assertRaisesRegex(ValueError, 'closed'):
                terminals.save_favorite('mux:missing')

            # Explicit 'none' suppresses Codex CLI fallback
            terminals.save_favorite('none')
            cleared = terminals.listing()
            self.assertEqual((cleared['pin'], cleared['pin_mux'], cleared['pin_state']), ('', '', 'none'))

    def test_duplicate_tmux_per_client_detach_and_submode(self):
        mux_entry = ('mk1', Path('/tmp/phone-agents'), '$0', 'agy', ['/dev/pts/0', '/dev/pts/3'])
        t1 = dict(key='10-100', number=1, title='tmux', folder='~', tty='/dev/pts/0', pid=10, agent='tmux')
        t2 = dict(key='20-200', number=2, title='tmux', folder='~', tty='/dev/pts/3', pid=20, agent='tmux')
        with patch('terminals.servers', return_value=[mux_entry]), \
             patch('terminals.tabs', return_value=[t1, t2]):
            data = terminals.listing()
            self.assertFalse(data['tabs'][0]['tmux']['duplicate'])
            self.assertTrue(data['tabs'][1]['tmux']['duplicate'])
            self.assertEqual(data['tabs'][1]['tmux']['primary_tab'], 1)
            self.assertEqual(data['tabs'][1]['mux_key'], 'mk1')

            with patch('terminals.sp.run', return_value=subprocess.CompletedProcess([], 0, '', '')) as run_mock:
                terminals.detach('mk1@/dev/pts/3')
                run_mock.assert_called_once_with(
                    ['tmux', '-N', '-S', '/tmp/phone-agents', 'detach-client', '-t', '/dev/pts/3'],
                    capture_output=True, text=True, timeout=2,
                )
            with self.assertRaisesRegex(ValueError, 'Invalid terminal target'):
                terminals.detach('mk1@../bad')

        with tempfile.TemporaryDirectory() as folder:
            fake_proc = Path(folder) / 'cmdline'
            fake_proc.write_bytes(b'/bin/agy\0agentview\0--needs-you\0')
            real_open = open

            def fake_open(path, *args, **kwargs):
                if path == '/proc/999/cmdline':
                    return real_open(fake_proc, *args, **kwargs)
                return real_open(path, *args, **kwargs)

            with patch('builtins.open', side_effect=fake_open):
                self.assertEqual(terminals._detect_mode(999, 'agy'), 'agentview')
                self.assertEqual(terminals._detect_mode(999, 'codex'), '')

    def test_output_error_handling(self):
        with patch('terminals.sp.run', side_effect=FileNotFoundError):
            self.assertEqual(terminals.output('missing-bin'), '')
        with patch('terminals.sp.run', side_effect=subprocess.TimeoutExpired('cmd', 1)):
            self.assertEqual(terminals.output('slow-cmd'), '')
        with patch('terminals.sp.run', return_value=subprocess.CompletedProcess([], 1, 'out', 'err')):
            self.assertEqual(terminals.output('failing-cmd'), '')


if __name__ == '__main__':
    unittest.main()
