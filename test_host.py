"""Isolated unit tests for the Codex stdio adapter in host.py. No live accounts."""
import json
import os
from pathlib import Path
import selectors
import signal
import socket
import stat
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from unittest.mock import patch

import host


class FakeProcess:
    """In-process stdio pipe harness simulating `codex app-server --stdio`."""

    def __init__(self, handler):
        self._handler = handler
        self._in_r, in_w = os.pipe()
        out_r, self._out_w = os.pipe()
        self.stdin = os.fdopen(in_w, 'w', buffering=1, encoding='utf-8')
        self.stdout = os.fdopen(out_r, 'r', buffering=1, encoding='utf-8')
        self._out_file = os.fdopen(self._out_w, 'w', buffering=1, encoding='utf-8')
        self._out_lock = threading.Lock()
        self._stop_reader = threading.Event()
        self._in_closed = False
        self._out_closed = False
        self.returncode = None
        self.requests = []
        self._reader = threading.Thread(target=self._serve_stdin, daemon=True)
        self._reader.start()

    def poll(self):
        return self.returncode

    def send_line(self, line):
        with self._out_lock:
            if self._out_closed:
                return
            try:
                self._out_file.write(line + '\n')
                self._out_file.flush()
            except OSError:
                pass

    def send_json(self, obj):
        self.send_line(json.dumps(obj))

    def _serve_stdin(self):
        buf = bytearray()
        sel = selectors.DefaultSelector()
        try:
            sel.register(self._in_r, selectors.EVENT_READ)
            while not self._stop_reader.is_set():
                events = sel.select(timeout=0.05)
                if not events:
                    continue
                chunk = os.read(self._in_r, 4096)
                if not chunk:
                    break
                buf.extend(chunk)
                while b'\n' in buf:
                    raw, _, rest = buf.partition(b'\n')
                    buf = bytearray(rest)
                    text = raw.decode('utf-8', errors='replace').strip()
                    if not text:
                        continue
                    msg = json.loads(text)
                    self.requests.append(msg)
                    reply = self._handler(msg, self)
                    if reply is not None:
                        self.send_json(reply)
        except OSError:
            pass
        finally:
            try:
                sel.close()
            except OSError:
                pass

    def break_stdin(self):
        """Stop reading stdin and close the read fd so writes raise BrokenPipeError."""
        self._stop_reader.set()
        self._reader.join(timeout=2)
        if not self._in_closed:
            self._in_closed = True
            try:
                os.close(self._in_r)
            except OSError:
                pass

    def close_stdout(self):
        with self._out_lock:
            if self._out_closed:
                return
            self._out_closed = True
            try:
                self._out_file.close()
            except OSError:
                pass

    def stop(self):
        self.returncode = 0
        self.close_stdout()
        self.break_stdin()
        for stream in (self.stdin, self.stdout):
            try:
                stream.close()
            except OSError:
                pass


def _sock_call(sock_path, payload, timeout=5.0):
    with socket.socket(socket.AF_UNIX) as conn:
        conn.settimeout(timeout)
        conn.connect(str(sock_path))
        conn.sendall(payload)
        try:
            conn.shutdown(socket.SHUT_WR)
        except OSError:
            pass
        chunks = []
        while True:
            data = conn.recv(4096)
            if not data:
                break
            chunks.append(data)
        return b''.join(chunks)


class TestHostHelpers(unittest.TestCase):
    def test_redact_error_masks_url_and_codes(self):
        msg = 'Link https://chatgpt.com/codex/pair?pairing_code=SECRET_TOK_1&foo=bar failed'
        redacted = host._redact_error(msg)
        self.assertNotIn('SECRET_TOK_1', redacted)
        self.assertIn('pairing_code=[redacted]&foo=bar', redacted)

        msg2 = 'Rejected code ABCD-1234 for user'
        redacted2 = host._redact_error(msg2, ' ABCD-1234 ')
        self.assertNotIn('ABCD-1234', redacted2)
        self.assertEqual(redacted2, 'Rejected code [redacted] for user')

    def test_activity_from_event_variants(self):
        self.assertEqual(host._activity_from_event('turn/started', {}), 'working')
        self.assertEqual(host._activity_from_event('turn/completed', {}), 'idle')
        self.assertEqual(
            host._activity_from_event(
                'thread/status/changed',
                {'status': {'type': 'active', 'activeFlags': ['waitingOnApproval']}},
            ),
            'waiting',
        )
        self.assertEqual(
            host._activity_from_event(
                'thread/status/changed',
                {'status': {'type': 'active', 'activeFlags': ['waitingOnUserInput']}},
            ),
            'waiting',
        )
        self.assertEqual(
            host._activity_from_event('thread/status/changed', {'status': 'waitingOnApproval'}),
            'waiting',
        )
        self.assertEqual(
            host._activity_from_event('thread/status/changed', {'status': {'type': 'active'}}),
            'working',
        )
        self.assertEqual(
            host._activity_from_event('thread/status/changed', {'status': {'type': 'idle'}}),
            'idle',
        )
        self.assertEqual(
            host._activity_from_event('thread/status/changed', {'status': {'type': 'systemError'}}),
            'idle',
        )
        self.assertIsNone(
            host._activity_from_event('thread/status/changed', {'status': {'type': 'mystery'}})
        )
        self.assertIsNone(host._activity_from_event('other/method', {'status': 'active'}))

    def test_serve_terminates_process_group_and_sigkill_fallback(self):
        script = (
            'import subprocess, sys, time\n'
            'child = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(60)"])\n'
            'print(child.pid, flush=True)\n'
            'time.sleep(60)\n'
        )
        proc = subprocess.Popen(
            [sys.executable, '-c', script],
            text=True,
            stdout=subprocess.PIPE,
            start_new_session=True,
        )
        self.addCleanup(lambda: host._terminate_process_group(proc))
        try:
            grandchild_pid = int(proc.stdout.readline().strip())
        finally:
            proc.stdout.close()
        host._terminate_process_group(proc)
        self.assertIsNotNone(proc.poll())
        deadline = time.monotonic() + 2.0
        while time.monotonic() < deadline:
            try:
                os.kill(grandchild_pid, 0)
            except ProcessLookupError:
                break
            time.sleep(0.02)
        with self.assertRaises(ProcessLookupError):
            os.kill(grandchild_pid, 0)

        # Verify SIGTERM -> TimeoutExpired -> SIGKILL escalation path
        class StubProc:
            pid = 424242

            def __init__(self):
                self.waits = 0

            def poll(self):
                return None

            def wait(self, timeout=None):
                self.waits += 1
                if self.waits == 1:
                    raise subprocess.TimeoutExpired('codex', timeout)
                return -9

        stub = StubProc()
        with patch('host.os.killpg') as killpg:
            host._terminate_process_group(stub)
        self.assertEqual(
            killpg.call_args_list,
            [((424242, signal.SIGTERM),), ((424242, signal.SIGKILL),)],
        )


class TestHostProtocol(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.tmp = Path(temp.name)
        self.sock = self.tmp / 'pair.sock'

    def _start_host(self, handler):
        fake = FakeProcess(handler)
        self.addCleanup(fake.stop)
        cond = threading.Condition()
        reports = []
        metas = []
        result = {'exc': None}

        def report(state):
            with cond:
                reports.append(state)
                cond.notify_all()

        def report_meta(snapshot):
            with cond:
                metas.append(dict(snapshot))
                cond.notify_all()

        def runner():
            try:
                host.run(fake, self.sock, report, report_meta=report_meta)
            except Exception as exc:
                with cond:
                    result['exc'] = exc
                    cond.notify_all()

        thread = threading.Thread(target=runner, daemon=True)
        thread.start()

        def cleanup():
            fake.stop()
            thread.join(timeout=5)

        self.addCleanup(cleanup)

        with cond:
            ok = cond.wait_for(lambda: bool(reports) or result['exc'] is not None, timeout=5.0)
        self.assertTrue(ok, 'host.run did not become ready in time')
        if result['exc'] is not None:
            raise result['exc']
        return fake, thread, cond, reports, metas, result

    def _base_reply(self, msg, *, clients=None, server_name='test-phone'):
        method = msg.get('method')
        req_id = msg.get('id')
        if req_id is None:
            return None
        if method == 'initialize':
            return {'id': req_id, 'result': {'ok': True}}
        if method in ('remoteControl/enable', 'remoteControl/status/read'):
            return {
                'id': req_id,
                'result': {
                    'status': 'connected',
                    'environmentId': 'env-1',
                    'serverName': server_name,
                },
            }
        if method == 'remoteControl/client/list':
            return {'id': req_id, 'result': {'data': list(clients or [])}}
        return None

    def test_pairing_code_redacted_on_start_and_status_errors(self):
        def handler(msg, fake):
            base = self._base_reply(msg)
            if base is not None:
                return base
            method = msg.get('method')
            req_id = msg.get('id')
            if method == 'remoteControl/pairing/start':
                if not msg['params']['manualCode']:
                    return {
                        'id': req_id,
                        'error': {
                            'message': 'Bad link https://chatgpt.com/codex/pair?pairing_code=RAW_LINK_SECRET&m=1'
                        },
                    }
                return {'id': req_id, 'result': {'manualPairingCode': 'MANUAL-SECRET-99'}}
            if method == 'remoteControl/pairing/status':
                return {
                    'id': req_id,
                    'error': {'message': 'Rejected token MANUAL-SECRET-99 for device'},
                }
            return None

        self._start_host(handler)

        link_resp = json.loads(_sock_call(self.sock, b'link\n'))
        self.assertIn('[redacted]', link_resp['error'])
        self.assertNotIn('RAW_LINK_SECRET', link_resp['error'])

        pair_resp = json.loads(_sock_call(self.sock, b'pair\n'))
        self.assertIn('[redacted]', pair_resp['error'])
        self.assertNotIn('MANUAL-SECRET-99', pair_resp['error'])

    def test_pairing_validation_unknown_cmd_and_240_truncation(self):
        step = {'n': 0}

        def handler(msg, fake):
            base = self._base_reply(msg)
            if base is not None:
                return base
            method = msg.get('method')
            req_id = msg.get('id')
            if method == 'remoteControl/pairing/start':
                step['n'] += 1
                n = step['n']
                if n == 1:
                    return {'id': req_id, 'result': {'manualPairingCode': 'USED-1'}}
                if n == 2:
                    return {'id': req_id, 'result': {'manualPairingCode': 'NULL-2'}}
                if n == 3:
                    return {'id': req_id, 'result': {'manualPairingCode': '   '}}
                if n == 4:
                    return {'id': req_id, 'result': {'manualPairingCode': 12345}}
                if n == 5:
                    return {'id': req_id, 'error': {'message': 'E' * 400}}
            if method == 'remoteControl/pairing/status':
                code = msg['params']['manualPairingCode']
                if code == 'USED-1':
                    return {'id': req_id, 'result': {'claimed': True}}
                if code == 'NULL-2':
                    return {'id': req_id, 'result': {'claimed': None}}
            return None

        self._start_host(handler)

        for expected in (
            'already used',
            'already used',
            'no pairing code',
            'no pairing code',
        ):
            res = json.loads(_sock_call(self.sock, b'pair\n'))
            self.assertIn(expected, res['error'])

        trunc = json.loads(_sock_call(self.sock, b'pair\n'))
        self.assertEqual(len(trunc['error']), 240)
        self.assertEqual(trunc['error'], 'E' * 240)

        unknown = json.loads(_sock_call(self.sock, b'bogus\n'))
        self.assertEqual(unknown['error'], 'Unknown Codex request')

    def test_startup_polling_and_deadline_cleared_before_initial_check(self):
        reads = {'n': 0}
        gate = threading.Event()

        def handler(msg, fake):
            method = msg.get('method')
            req_id = msg.get('id')
            if req_id is None:
                return None
            if method == 'initialize':
                return {'id': req_id, 'result': {'ok': True}}
            if method == 'remoteControl/enable':
                return {'id': req_id, 'result': {'status': 'connecting'}}
            if method == 'remoteControl/status/read':
                reads['n'] += 1
                if reads['n'] == 1:
                    return {'id': req_id, 'result': {'status': 'connecting'}}
                gate.wait(0.05)
                return {
                    'id': req_id,
                    'result': {
                        'status': 'connected',
                        'environmentId': 'env-1',
                        'serverName': 'oneplus-phone',
                    },
                }
            if method == 'remoteControl/client/list':
                # Exceeds STARTUP_SECONDS (0.25s) to prove startup_deadline was cleared first.
                gate.wait(0.32)
                return {'id': req_id, 'result': {'data': [{'clientId': 'c1'}]}}
            return None

        with patch.object(host, 'STARTUP_SECONDS', 0.25), \
             patch.object(host.time, 'sleep', lambda _: None):
            _, _, _, reports, metas, _ = self._start_host(handler)

        self.assertEqual(reads['n'], 2)
        self.assertEqual(reports[0], 'connected')
        self.assertTrue(any(m.get('server_name') == 'oneplus-phone' for m in metas))

    def test_startup_timeout_and_disabled_error(self):
        def stuck_handler(msg, fake):
            method = msg.get('method')
            req_id = msg.get('id')
            if req_id is None:
                return None
            if method == 'initialize':
                return {'id': req_id, 'result': {'ok': True}}
            if method in ('remoteControl/enable', 'remoteControl/status/read'):
                return {'id': req_id, 'result': {'status': 'connecting'}}
            return None

        fake1 = FakeProcess(stuck_handler)
        self.addCleanup(fake1.stop)
        real_sleep = time.sleep
        with patch.object(host, 'STARTUP_SECONDS', 0.06), \
             patch.object(host.time, 'sleep', lambda _: real_sleep(0.02)):
            with self.assertRaisesRegex(RuntimeError, 'Check Codex login and network'):
                host.run(fake1, self.sock, lambda _: None)

        def disabled_handler(msg, fake):
            method = msg.get('method')
            req_id = msg.get('id')
            if req_id is None:
                return None
            if method == 'initialize':
                return {'id': req_id, 'result': {'ok': True}}
            if method == 'remoteControl/enable':
                return {'id': req_id, 'result': {'status': 'disabled'}}
            return None

        fake2 = FakeProcess(disabled_handler)
        self.addCleanup(fake2.stop)
        with self.assertRaisesRegex(RuntimeError, 'Check Codex login and network'):
            host.run(fake2, self.sock, lambda _: None)

    def test_reconnect_recovery_and_live_activity_meta(self):
        state = {'clients': [{'clientId': 'c1'}]}

        def handler(msg, fake):
            return self._base_reply(msg, clients=state['clients'], server_name='phone-a')

        fake, _, cond, reports, metas, _ = self._start_host(handler)
        self.assertEqual(reports[0], 'connected')

        # Errored -> connected notification triggers wake pipe recheck back to connected
        fake.send_json({'method': 'remoteControl/status/changed', 'params': {'status': 'errored'}})
        with cond:
            self.assertTrue(cond.wait_for(lambda: reports[-1] == 'errored', timeout=5.0))

        fake.send_json({
            'method': 'remoteControl/status/changed',
            'params': {'status': 'connected', 'serverName': 'phone-b'},
        })
        with cond:
            self.assertTrue(
                cond.wait_for(
                    lambda: reports[-1] == 'connected'
                    and any(m.get('server_name') == 'phone-b' for m in metas),
                    timeout=5.0,
                )
            )

        # Reconnect with zero clients transitions back to 'pair'
        state['clients'] = []
        fake.send_json({'method': 'remoteControl/status/changed', 'params': {'status': 'connected'}})
        with cond:
            self.assertTrue(cond.wait_for(lambda: reports[-1] == 'pair', timeout=5.0))

        # Live Codex activity notifications emit via report_meta
        fake.send_json({'method': 'turn/started', 'params': {}})
        with cond:
            self.assertTrue(cond.wait_for(lambda: metas and metas[-1].get('activity') == 'working', timeout=5.0))

        fake.send_json({
            'method': 'thread/status/changed',
            'params': {'status': {'type': 'active', 'activeFlags': ['waitingOnApproval']}},
        })
        with cond:
            self.assertTrue(cond.wait_for(lambda: metas[-1].get('activity') == 'waiting', timeout=5.0))

        fake.send_json({
            'method': 'thread/status/changed',
            'params': {'status': {'type': 'active'}},
        })
        with cond:
            self.assertTrue(cond.wait_for(lambda: metas[-1].get('activity') == 'working', timeout=5.0))

        fake.send_json({
            'method': 'thread/status/changed',
            'params': {'status': {'type': 'active', 'activeFlags': ['waitingOnUserInput']}},
        })
        with cond:
            self.assertTrue(cond.wait_for(lambda: metas[-1].get('activity') == 'waiting', timeout=5.0))

        fake.send_json({'method': 'turn/completed', 'params': {}})
        with cond:
            self.assertTrue(cond.wait_for(lambda: metas[-1].get('activity') == 'idle', timeout=5.0))

    def test_concurrent_clients_and_check_cache_invalidation(self):
        status_reads = {'n': 0}
        pair_entered = threading.Event()
        release_pair = threading.Event()

        def handler(msg, fake):
            method = msg.get('method')
            req_id = msg.get('id')
            if method == 'remoteControl/status/read':
                status_reads['n'] += 1
            base = self._base_reply(msg, clients=[{'clientId': 'c1'}])
            if base is not None:
                return base
            if method == 'remoteControl/pairing/start':
                def delayed():
                    pair_entered.set()
                    release_pair.wait(timeout=5.0)
                    fake.send_json({'id': req_id, 'result': {'manualPairingCode': 'CONC-123'}})

                threading.Thread(target=delayed, daemon=True).start()
                return None
            if method == 'remoteControl/pairing/status':
                return {'id': req_id, 'result': {'claimed': False}}
            return None

        fake, _, cond, reports, _, _ = self._start_host(handler)

        # First check populates cache; second check hits TTL cache without RPC
        self.assertEqual(_sock_call(self.sock, b'check\n'), b'ok')
        self.assertEqual(status_reads['n'], 1)
        self.assertEqual(_sock_call(self.sock, b'check\n'), b'ok')
        self.assertEqual(status_reads['n'], 1)

        # Slow pair invalidates cache; concurrent check must NOT block behind pair
        pair_out = {}

        def do_pair():
            pair_out['raw'] = _sock_call(self.sock, b'pair\n')

        t_pair = threading.Thread(target=do_pair, daemon=True)
        t_pair.start()
        self.assertTrue(pair_entered.wait(timeout=5.0))

        self.assertEqual(_sock_call(self.sock, b'check\n'), b'ok')
        self.assertEqual(status_reads['n'], 2)
        self.assertTrue(t_pair.is_alive(), 'check should finish while pair RPC is still in flight')

        release_pair.set()
        t_pair.join(timeout=5.0)
        self.assertEqual(json.loads(pair_out['raw'])['code'], 'CONC-123')

        # Check is cached again until remoteControl/* notification invalidates it
        self.assertEqual(_sock_call(self.sock, b'check\n'), b'ok')
        self.assertEqual(status_reads['n'], 2)

        fake.send_json({'method': 'remoteControl/status/changed', 'params': {'status': 'connecting'}})
        with cond:
            self.assertTrue(cond.wait_for(lambda: reports[-1] == 'connecting', timeout=5.0))

        self.assertEqual(_sock_call(self.sock, b'check\n'), b'ok')
        self.assertEqual(status_reads['n'], 3)

    def test_stale_socket_cleanup_permissions_and_active_guard(self):
        with socket.socket(socket.AF_UNIX) as stale:
            stale.bind(str(self.sock))
        self.assertTrue(self.sock.exists())

        self._start_host(lambda msg, fake: self._base_reply(msg))
        self.assertEqual(stat.S_IMODE(self.sock.stat().st_mode), 0o600)
        with self.assertRaisesRegex(RuntimeError, 'already listening'):
            host._prepare_socket_path(self.sock)

    def test_client_disconnect_nonfatal_and_broken_pipe_is_fatal(self):
        fake, thread, _, _, _, result = self._start_host(lambda msg, fake: self._base_reply(msg))

        # Client connects and drops immediately: host must stay alive
        with socket.socket(socket.AF_UNIX) as abrupt:
            abrupt.connect(str(self.sock))
        self.assertEqual(_sock_call(self.sock, b'check\n'), b'ok')

        # Closing stdin read end causes BrokenPipeError -> fatal EOF, exits main loop
        fake.break_stdin()
        resp = json.loads(_sock_call(self.sock, b'pair\n'))
        self.assertIn('closed its input stream', resp['error'])
        thread.join(timeout=5.0)
        self.assertFalse(thread.is_alive())
        self.assertIsInstance(result['exc'], RuntimeError)

    def test_rpc_malformed_lines_and_connection_state_branches(self):
        mode = {'case': 'bad_result'}

        def handler(msg, fake):
            method = msg.get('method')
            req_id = msg.get('id')
            if method == 'initialize':
                fake.send_line('not json at all')
                fake.send_line('[]')
                fake.send_line('123')
                fake.send_line('null')
                fake.send_json({'id': 99999, 'result': {'stale': True}})
                return {'id': req_id, 'result': {'ok': True}}
            if method == 'remoteControl/enable':
                return {'id': req_id, 'result': {'status': 'connected', 'environmentId': 'env-1'}}
            if method == 'remoteControl/status/read':
                if mode['case'] == 'disabled':
                    return {'id': req_id, 'result': {'status': 'disabled'}}
                return {'id': req_id, 'result': {'status': 'connected', 'environmentId': 'env-1'}}
            if method == 'remoteControl/client/list':
                if mode['case'] == 'bad_data':
                    return {'id': req_id, 'result': {'data': 'not-a-list'}}
                if mode['case'] == 'list_err':
                    return {'id': req_id, 'error': {'message': 'boom'}}
                return {'id': req_id, 'result': {'data': []}}
            if method == 'remoteControl/pairing/start':
                if mode['case'] == 'bad_result':
                    return {'id': req_id, 'result': 'not-a-dict'}
                if mode['case'] == 'bad_error':
                    return {'id': req_id, 'error': 'raw-string-error'}
            return None

        _, _, cond, reports, _, _ = self._start_host(handler)

        res1 = json.loads(_sock_call(self.sock, b'pair\n'))
        self.assertIn('Invalid Codex response', res1['error'])

        mode['case'] = 'bad_error'
        res2 = json.loads(_sock_call(self.sock, b'pair\n'))
        self.assertIn('Codex rejected remoteControl/pairing/start', res2['error'])

        mode['case'] = 'bad_data'
        self.assertEqual(_sock_call(self.sock, b'check\n'), b'ok')
        self.assertEqual(reports[-1], 'unverified')

        mode['case'] = 'list_err'
        self.assertEqual(_sock_call(self.sock, b'check\n'), b'ok')
        self.assertEqual(reports[-1], 'unverified')

        mode['case'] = 'disabled'
        self.assertEqual(_sock_call(self.sock, b'check\n'), b'ok')
        self.assertEqual(reports[-1], 'disabled')


if __name__ == '__main__':
    unittest.main()
