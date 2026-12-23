"""Codex stdio adapter with a private socket for pairing and status queries."""
import errno
import json
import os
from pathlib import Path
import queue
import re
import selectors
import signal
import socket
import struct
import subprocess
import threading
import time

STARTUP_SECONDS = 45
RPC_SECONDS = 12
CHECK_SECONDS = 3
LIST_SECONDS = 4
CHECK_TIMEOUT = CHECK_SECONDS + LIST_SECONDS + 2
PAIR_TIMEOUT = RPC_SECONDS * 2 + 2
CHECK_CACHE_SECONDS = 3.0
KNOWN_CMDS = (b'check', b'pair', b'link')
PAIR_URL_RE = re.compile(r'(?i)(pairing_code=)[^\s&\'"]+')


def _terminate_process_group(process):
    if process.poll() is not None:
        return
    try:
        os.killpg(process.pid, signal.SIGTERM)
    except ProcessLookupError:
        return
    except OSError:
        try:
            process.terminate()
        except OSError:
            pass
    try:
        process.wait(timeout=3)
    except subprocess.TimeoutExpired:
        try:
            os.killpg(process.pid, signal.SIGKILL)
        except ProcessLookupError:
            pass
        except OSError:
            try:
                process.kill()
            except OSError:
                pass
        try:
            process.wait(timeout=2)
        except subprocess.TimeoutExpired:
            pass


def _activity_from_event(method, params):
    if method == 'turn/started':
        return 'working'
    if method == 'turn/completed':
        return 'idle'
    if method == 'thread/status/changed' and isinstance(params, dict):
        status = params.get('status')
        status_type = status.get('type') if isinstance(status, dict) else status
        flags = status.get('activeFlags') if isinstance(status, dict) else params.get('activeFlags')
        if isinstance(flags, list) and any(
            flag in ('waitingOnApproval', 'waitingOnUserInput') for flag in flags
        ):
            return 'waiting'
        if status_type in ('waitingOnApproval', 'waitingOnUserInput'):
            return 'waiting'
        if status_type == 'active':
            return 'working'
        if status_type in ('idle', 'notLoaded', 'systemError'):
            return 'idle'
    return None


def _redact_error(message, code=''):
    out = PAIR_URL_RE.sub(r'\1[redacted]', str(message))
    if code:
        stripped = code.strip()
        if stripped:
            out = out.replace(stripped, '[redacted]')
        out = out.replace(code, '[redacted]')
    return out


def _peer_allowed(client):
    if not hasattr(socket, 'SO_PEERCRED'):
        return True
    try:
        raw = client.getsockopt(socket.SOL_SOCKET, socket.SO_PEERCRED, struct.calcsize('3i'))
        _, uid, _ = struct.unpack('3i', raw)
        return uid == os.getuid()
    except OSError:
        return False


def _read_command(client):
    buf = bytearray()
    while len(buf) < 64:
        chunk = client.recv(64 - len(buf))
        if not chunk:
            break
        buf.extend(chunk)
        if b'\n' in chunk or bytes(buf) in KNOWN_CMDS:
            break
    return bytes(buf).strip()


def _prepare_socket_path(path):
    if not path.exists():
        return
    try:
        with socket.socket(socket.AF_UNIX) as probe:
            probe.settimeout(0.2)
            probe.connect(str(path))
    except OSError as exc:
        if exc.errno in (errno.ECONNREFUSED, errno.ENOENT):
            path.unlink(missing_ok=True)
            return
        raise
    raise RuntimeError('Another Codex host is already listening')


def serve(folder, report, report_meta=None):
    with subprocess.Popen(
        ['codex', 'app-server', '--stdio'],
        text=True,
        errors='replace',
        stdin=subprocess.PIPE,
        stdout=subprocess.PIPE,
        start_new_session=True,
    ) as process:
        try:
            run(process, folder / 'pair.sock', report, report_meta=report_meta)
        finally:
            _terminate_process_group(process)


def run(process, path, report, report_meta=None):
    path = Path(path)
    write_lock = threading.Lock()
    meta_lock = threading.Lock()
    cache_lock = threading.Lock()
    pending = {}
    meta_state = {}
    check_cache = {'ts': 0.0, 'state': None}
    closed = threading.Event()
    recheck = threading.Event()
    serial = 0
    startup_deadline = time.monotonic() + STARTUP_SECONDS

    wake_r, wake_w = os.pipe()
    os.set_blocking(wake_r, False)
    os.set_blocking(wake_w, False)

    def wake_loop():
        try:
            os.write(wake_w, b'\x00')
        except OSError:
            pass

    def drain_wake():
        while True:
            try:
                if not os.read(wake_r, 64):
                    break
            except (BlockingIOError, OSError):
                break

    def invalidate_cache():
        with cache_lock:
            check_cache['ts'] = 0.0
            check_cache['state'] = None

    def update_cache(state):
        with cache_lock:
            if state == 'connected':
                check_cache['ts'] = time.monotonic()
                check_cache['state'] = 'connected'
            else:
                check_cache['ts'] = 0.0
                check_cache['state'] = None

    def emit_meta(**updates):
        if not report_meta:
            return
        changed = False
        with meta_lock:
            for key, value in updates.items():
                if value is not None and meta_state.get(key) != value:
                    meta_state[key] = value
                    changed = True
            snapshot = dict(meta_state) if changed else None
        if snapshot is not None:
            try:
                report_meta(snapshot)
            except Exception:
                pass

    def read():
        try:
            for line in process.stdout:
                try:
                    event = json.loads(line)
                except json.JSONDecodeError:
                    continue
                if not isinstance(event, dict):
                    continue
                if 'method' not in event and 'id' in event:
                    with write_lock:
                        waiter = pending.pop(event['id'], None)
                    if waiter is not None:
                        waiter.put(event)
                else:
                    method = str(event.get('method', ''))
                    params = event.get('params')
                    if method.startswith('remoteControl/'):
                        state = params.get('status') if isinstance(params, dict) else None
                        if isinstance(params, dict):
                            server_name = params.get('serverName')
                            if isinstance(server_name, str) and server_name:
                                emit_meta(server_name=server_name)
                        if state in ('connecting', 'errored', 'disabled', 'connected'):
                            invalidate_cache()
                            if state == 'connected':
                                recheck.set()
                                wake_loop()
                            else:
                                try:
                                    report(state)
                                except Exception:
                                    pass
                    else:
                        activity = _activity_from_event(method, params)
                        if activity:
                            emit_meta(activity=activity)
        finally:
            closed.set()
            with write_lock:
                waiters = list(pending.values())
                pending.clear()
            for waiter in waiters:
                waiter.put(None)
            wake_loop()

    def send(obj):
        with write_lock:
            if closed.is_set():
                raise RuntimeError('Codex closed its output stream')
            try:
                print(json.dumps(obj), file=process.stdin, flush=True)
            except OSError:
                closed.set()
                wake_loop()
                raise RuntimeError('Codex closed its input stream') from None

    def request(method, params=None, timeout=RPC_SECONDS):
        nonlocal serial
        waiter = queue.Queue()
        deadline = time.monotonic() + timeout
        limit = startup_deadline
        if limit is not None:
            deadline = min(deadline, limit)
        with write_lock:
            if closed.is_set():
                raise RuntimeError('Codex closed its output stream')
            serial += 1
            req_id = serial
            pending[req_id] = waiter
            try:
                print(
                    json.dumps(dict(id=req_id, method=method, params=params)),
                    file=process.stdin,
                    flush=True,
                )
            except OSError:
                pending.pop(req_id, None)
                closed.set()
                wake_loop()
                raise RuntimeError('Codex closed its input stream') from None
        try:
            try:
                reply = waiter.get(timeout=max(0.0, deadline - time.monotonic()))
            except queue.Empty:
                raise RuntimeError(f'Codex timed out during {method}') from None
        finally:
            with write_lock:
                pending.pop(req_id, None)
        if reply is None:
            raise RuntimeError('Codex closed its output stream')
        if 'error' in reply:
            error = reply['error']
            message = error.get('message') if isinstance(error, dict) else None
            raise RuntimeError(str(message or f'Codex rejected {method}'))
        if not isinstance(reply.get('result'), dict):
            raise RuntimeError(f'Invalid Codex response to {method}')
        return reply['result']

    try:
        threading.Thread(target=read, daemon=True).start()
        request(
            'initialize',
            dict(
                clientInfo=dict(name='termux_remote', version='1.0'),
                capabilities=dict(experimentalApi=True),
            ),
        )
        send({'method': 'initialized'})
        info = request('remoteControl/enable', {'ephemeral': True})
        while info.get('status') == 'connecting' and time.monotonic() < startup_deadline:
            time.sleep(.4)
            if time.monotonic() >= startup_deadline:
                break
            info = request('remoteControl/status/read')
        if info.get('status') != 'connected':
            raise RuntimeError('Check Codex login and network')

        if isinstance(info.get('serverName'), str) and info['serverName']:
            emit_meta(server_name=info['serverName'])

        def connection_state(status):
            state = status.get('status')
            if state != 'connected':
                return state if state in ('disabled', 'connecting', 'errored') else 'unverified'
            env_id = status.get('environmentId') or info.get('environmentId')
            if not env_id:
                return 'unverified'
            try:
                clients = request(
                    'remoteControl/client/list',
                    {'environmentId': env_id, 'limit': 1},
                    timeout=LIST_SECONDS,
                )
            except RuntimeError:
                return 'unverified'
            if not isinstance(clients.get('data'), list):
                return 'unverified'
            return 'connected' if clients['data'] else 'pair'

        def refresh_state():
            status = request('remoteControl/status/read', timeout=CHECK_SECONDS)
            server_name = status.get('serverName')
            if isinstance(server_name, str) and server_name:
                emit_meta(server_name=server_name)
            state = connection_state(status)
            update_cache(state)
            report(state)
            return state

        def handle(cmd):
            if cmd == b'check':
                now = time.monotonic()
                with cache_lock:
                    cached_ok = (
                        check_cache['state'] == 'connected'
                        and now - check_cache['ts'] < CHECK_CACHE_SECONDS
                    )
                if cached_ok:
                    report('connected')
                    return b'ok'
                refresh_state()
                return b'ok'
            if cmd not in (b'link', b'pair'):
                raise RuntimeError('Unknown Codex request')
            invalidate_cache()
            manual = cmd == b'pair'
            try:
                result = request('remoteControl/pairing/start', {'manualCode': manual})
            except RuntimeError as exc:
                raise RuntimeError(_redact_error(str(exc))) from None
            key = 'manualPairingCode' if manual else 'pairingCode'
            code = result.get(key)
            if not isinstance(code, str) or not code.strip():
                raise RuntimeError('Codex returned no pairing code. Request a new one.')
            try:
                status = request('remoteControl/pairing/status', {key: code})
            except RuntimeError as exc:
                raise RuntimeError(_redact_error(str(exc), code)) from None
            if status.get('claimed') is not False:
                raise RuntimeError('Pairing code unavailable or already used. Request a new one.')
            return json.dumps({'code': code}).encode()

        # Clear startup clamp before the initial client/list verification RPC.
        recheck.clear()
        startup_deadline = None
        initial = connection_state(info)
        if closed.is_set():
            raise RuntimeError('Codex closed during startup')

        _prepare_socket_path(path)
        slots = threading.Semaphore(4)

        def serve_client(client):
            try:
                with client:
                    client.settimeout(2)
                    if not _peer_allowed(client):
                        return
                    try:
                        cmd = _read_command(client)
                        try:
                            data = handle(cmd)
                        except RuntimeError as exc:
                            data = json.dumps({'error': str(exc)[:240]}).encode()
                        client.settimeout(5)
                        client.sendall(data)
                    except OSError:
                        if closed.is_set():
                            wake_loop()
            finally:
                slots.release()

        with socket.socket(socket.AF_UNIX) as listener:
            listener.bind(str(path))
            os.chmod(path, 0o600)
            listener.listen(8)
            listener.setblocking(False)
            with selectors.DefaultSelector() as sel:
                sel.register(listener, selectors.EVENT_READ, 'accept')
                sel.register(wake_r, selectors.EVENT_READ, 'wake')
                print('Connected host:', info.get('serverName'), flush=True)
                report(initial)
                while process.poll() is None and not closed.is_set():
                    for key, _ in sel.select():
                        if key.data == 'wake':
                            drain_wake()
                            if closed.is_set() or process.poll() is not None:
                                break
                            if recheck.is_set():
                                recheck.clear()
                                try:
                                    refresh_state()
                                except RuntimeError:
                                    pass
                        elif key.data == 'accept':
                            while True:
                                try:
                                    client, _ = listener.accept()
                                except (BlockingIOError, OSError):
                                    break
                                if slots.acquire(blocking=False):
                                    threading.Thread(
                                        target=serve_client,
                                        args=(client,),
                                        daemon=True,
                                    ).start()
                                else:
                                    try:
                                        client.settimeout(1)
                                        client.sendall(
                                            json.dumps({'error': 'Codex host busy. Try again.'}).encode()
                                        )
                                    except OSError:
                                        pass
                                    finally:
                                        client.close()
        raise RuntimeError('Codex app server disconnected. Restart Codex.')
    finally:
        for fd in (wake_r, wake_w):
            try:
                os.close(fd)
            except OSError:
                pass
