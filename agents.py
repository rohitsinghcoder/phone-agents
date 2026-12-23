#!/data/data/com.termux/files/usr/bin/python
"""Local launcher for three independent Termux sessions."""
from contextlib import contextmanager
import fcntl
import json
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess as sp
import sys
import threading
import time

os.umask(0o077)
home = Path.home()
base = Path(__file__).resolve().parent
private = base / 'run'
private.mkdir(exist_ok=True, mode=0o700)
try:
    if (private.stat().st_mode & 0o777) != 0o700:
        private.chmod(0o700)
except OSError:
    pass
prefix = '/data/data/com.termux/files/usr'
bins = [f'{home}/.local/bin', f'{prefix}/bin', f'{home}/bin', *os.get_exec_path()]
os.environ['PATH'] = os.pathsep.join(dict.fromkeys(path for path in bins if path))
os.environ.setdefault('TMUX_TMPDIR', prefix + '/var/run')
DROP_ENV = (
    'NO_COLOR', 'CODEX_CI', 'CODEX_SANDBOX_NETWORK_DISABLED',
    'CODEX_TOOL_CALL_ID', 'CODEX_SESSION_ID', 'CODEX_THREAD_ID',
    'CODEX_PERMISSION_PROFILE', 'CODEX_APPLY_PATCH_PRESERVE_LINE_ENDINGS',
)
AGY_DATA = home / '.gemini' / 'antigravity-cli'
UUID_RE = re.compile(r'^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$', re.I)
HOST_RE = re.compile(r'(?i)hostname\s*[:·]\s*([a-z0-9-]{3,70})')
PROMPT_RE = re.compile(r'(?i)(trust (this|the) (folder|directory)|sign in with google)')
RULE_RE = re.compile(r'^[─━═-]{10,}$')
BUSY_FOOTER_RE = re.compile(r'(?i)(esc to cancel|\bthinking\b|\bworking\b)')
STATE_NAME_RE = re.compile(r'^[a-z0-9][a-z0-9._-]{0,31}$')
agents = ('agy', 'codex', 'claude')
tm = ['tmux', '-L', 'phone-agents']


class UserError(RuntimeError):
    """Safe, user-facing operational error."""


def clean_env(env=None):
    target = os.environ if env is None else env
    for key in DROP_ENV:
        target.pop(key, None)
    target.setdefault('COLORTERM', 'truecolor')
    return target


clean_env()


def run(*args, timeout=6):
    return sp.run(args, capture_output=True, text=True, timeout=timeout)


def sessions():
    out = run(*tm, 'list-sessions', '-F', '#{session_name}')
    if out.returncode:
        err = out.stderr.lower()
        benign = ('no such file', 'no server running', 'no sessions', 'connection refused', 'lost server', 'server exited')
        if not any(s in err for s in benign):
            raise UserError('Termux could not reach tmux')
    return set(out.stdout.splitlines()) & set(agents)


def _state_path(name):
    if not isinstance(name, str) or not STATE_NAME_RE.fullmatch(name) or '..' in name:
        raise ValueError('Invalid state key')
    target = private / name
    if target.parent != private:
        raise ValueError('Invalid state key')
    return target


def save(name, state):
    target = _state_path(name)
    tmp = private / f'{name}.{os.getpid()}.{threading.get_ident()}.tmp'
    try:
        tmp.write_text(state)
        tmp.replace(target)
    except BaseException:
        tmp.unlink(missing_ok=True)
        raise


def load(name):
    try:
        return _state_path(name).read_text()
    except FileNotFoundError:
        return ''


@contextmanager
def _file_lock(filename):
    with _state_path(filename).open('a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        yield


@contextmanager
def locked():
    """Short-lived state lock. Never held across sleeps or slow subprocess waits."""
    with _file_lock('lock'):
        yield


@contextmanager
def lifecycle_locked():
    """Operation lock serializing start, stop, restart, and pairing transitions."""
    with _file_lock('lifecycle.lock'):
        yield


@contextmanager
def sync_locked():
    """Serialize Antigravity pane /resume sync injections."""
    with _file_lock('sync.lock'):
        yield


def wake(active):
    # Termux has one shared lock. Change it only when crossing zero agents.
    try:
        if active and not load('awake'):
            result = run('termux-wake-lock')
            if not result.returncode and 'Error' not in result.stderr:
                save('awake', '1')
        elif not active and load('awake'):
            result = run('termux-wake-unlock')
            if not result.returncode and 'Error' not in result.stderr:
                (private / 'awake').unlink(missing_ok=True)
    except (OSError, sp.TimeoutExpired):
        pass


def _parse_json_object(text):
    raw = (text or '').strip()
    if not raw:
        return None
    try:
        data = json.loads(raw)
        if isinstance(data, dict):
            return data
    except ValueError:
        pass
    for line in reversed(raw.splitlines()):
        line = line.strip()
        if line.startswith('{') and line.endswith('}'):
            try:
                data = json.loads(line)
                if isinstance(data, dict):
                    return data
            except ValueError:
                continue
    return None


def _claude_auth_fingerprint():
    parts = []
    for path in (home / '.claude' / '.credentials.json', home / '.claude.json'):
        try:
            st = path.stat()
            parts.append(f'{st.st_mtime_ns}:{st.st_size}')
        except OSError:
            parts.append('0')
    exe = shutil.which('claude') or ''
    if exe:
        try:
            st = Path(exe).stat()
            parts.append(f'{exe}:{st.st_mtime_ns}:{st.st_size}')
        except OSError:
            parts.append(exe)
    else:
        parts.append('missing')
    parts.append('1' if os.environ.get('ANTHROPIC_API_KEY') else '0')
    parts.append('1' if os.environ.get('CLAUDE_CODE_OAUTH_TOKEN') else '0')
    return '|'.join(parts)


def claude_auth():
    try:
        auth = run('claude', 'auth', 'status', timeout=7)
        data = _parse_json_object(auth.stdout)
        if isinstance(data, dict) and isinstance(data.get('loggedIn'), bool):
            return 'off' if data['loggedIn'] else 'login'
    except FileNotFoundError:
        return 'missing'
    except (OSError, sp.TimeoutExpired, ValueError):
        pass
    return 'auth-unavailable'


def pid_alive(pid_str):
    raw = str(pid_str or '').strip()
    if not raw.isdigit():
        return False
    pid = int(raw)
    if pid <= 1:
        return False
    try:
        os.kill(pid, 0)
    except OSError:
        return False
    try:
        stat_text = (Path('/proc') / str(pid) / 'stat').read_text()
        state = stat_text.rsplit(')', 1)[1].split()[0]
        return state != 'Z'
    except (OSError, IndexError):
        return False


def _descendants(root_pid):
    children = {}
    for item in Path('/proc').iterdir():
        if not item.name.isdigit():
            continue
        try:
            raw = (item / 'stat').read_text()
            fields = raw.rsplit(')', 1)[1].split()
            if fields[0] == 'Z':
                continue
            pid = int(item.name)
            ppid = int(fields[1])
            children.setdefault(ppid, []).append(pid)
        except (OSError, ValueError, IndexError):
            continue
    found = []
    stack = list(children.get(root_pid, ()))
    seen = {root_pid}
    while stack:
        pid = stack.pop()
        if pid in seen:
            continue
        seen.add(pid)
        found.append(pid)
        stack.extend(children.get(pid, ()))
    return found


def _mask_stop_signals():
    import signal
    for sig in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
        try:
            signal.signal(sig, signal.SIG_IGN)
        except OSError:
            pass


def _stop_child(proc):
    if proc.poll() is not None:
        return
    import signal
    targets = _descendants(proc.pid)
    try:
        proc.terminate()
    except OSError:
        pass
    for pid in targets:
        try:
            os.kill(pid, signal.SIGTERM)
        except OSError:
            pass
    try:
        proc.wait(3)
    except sp.TimeoutExpired:
        for pid in dict.fromkeys(_descendants(proc.pid) + targets):
            try:
                os.kill(pid, signal.SIGKILL)
            except OSError:
                pass
        try:
            proc.kill()
        except OSError:
            pass
        try:
            proc.wait(2)
        except sp.TimeoutExpired:
            pass


def update_worker_meta(name, meta):
    if not isinstance(meta, dict):
        return
    with locked():
        if load(name + '.pid').strip() != str(os.getpid()):
            return
        save(name + '.meta', json.dumps(meta))


def update_worker(name, state, final=False):
    should_wake = None
    with locked():
        if load(name + '.pid').strip() != str(os.getpid()):
            return
        save(name, state)
        if final:
            (private / (name + '.pid')).unlink(missing_ok=True)
            if name == 'codex':
                (private / 'pair.sock').unlink(missing_ok=True)
                (private / 'codex.meta').unlink(missing_ok=True)
            if name == 'agy':
                (private / 'agy.host').unlink(missing_ok=True)
            try:
                should_wake = any(load(a + '.pid') for a in sessions() - {name})
            except (OSError, RuntimeError, sp.TimeoutExpired):
                should_wake = any(load(a + '.pid') for a in set(agents) - {name})
    if should_wake is not None:
        with locked():
            if not should_wake and any(load(a + '.pid').strip() for a in agents):
                should_wake = True
            wake(should_wake)


def worker(name):
    import signal

    def finish(*_):
        _mask_stop_signals()
        raise KeyboardInterrupt

    clean_env()
    signal.signal(signal.SIGHUP, finish)
    signal.signal(signal.SIGTERM, finish)
    signal.signal(signal.SIGINT, finish)
    outcome = 'exited'
    try:
        if name == 'codex':
            import host
            host.serve(
                private,
                lambda state: update_worker(name, state),
                report_meta=lambda meta: update_worker_meta(name, meta),
            )
        else:
            args = ['agy', '--remote-control'] if name == 'agy' else ['claude', 'remote-control']
            with sp.Popen(args) as proc:
                try:
                    if name == 'claude':
                        # Catch immediate CLI crashes before advertising running.
                        try:
                            rc = proc.wait(timeout=0.15)
                            outcome = 'failed' if rc else 'exited'
                            return
                        except sp.TimeoutExpired:
                            pass
                    update_worker(name, 'running')
                    if proc.wait():
                        outcome = 'failed'
                finally:
                    _mask_stop_signals()
                    _stop_child(proc)
    except KeyboardInterrupt:
        outcome = 'off'
    except Exception as err:
        print(str(err), file=sys.stderr)
        outcome = 'failed'
    finally:
        _mask_stop_signals()
        update_worker(name, outcome, final=True)


def start(name):
    if name in sessions():
        return False
    if name == 'claude':
        fp = _claude_auth_fingerprint()
        state = claude_auth()
        with locked():
            if state in ('off', 'login', 'missing'):
                save('claude.auth_stamp', f'{state}:{fp}')
            else:
                (private / 'claude.auth_stamp').unlink(missing_ok=True)
            if state != 'off':
                save(name, state)
                return False
    cmd = [
        *tm,
        'new-session', '-d', '-x', '118', '-y', '38', '-s', name,
        '-e', 'COLORTERM=truecolor', '-c', str(home), '-P', '-F', '#{pane_pid}',
        sys.executable, str(base / 'agents.py'), 'worker', name,
    ]
    for key in DROP_ENV:
        cmd.extend([';', 'set-environment', '-gu', key])
    cmd.extend([';', 'set-environment', '-g', 'COLORTERM', 'truecolor'])
    if name == 'agy':
        cmd.extend([';', 'set-option', '-t', name, 'status', 'off'])
    else:
        cmd.extend([
            ';', 'set-option', '-t', name, 'mouse', 'off',
            ';', 'rename-window', '-t', name, name.title() + ' host',
        ])
    with locked():
        if name == 'codex':
            (private / 'pair.sock').unlink(missing_ok=True)
            (private / 'codex.meta').unlink(missing_ok=True)
        if name == 'agy':
            (private / 'agy.host').unlink(missing_ok=True)
        save(name, 'connecting')
        try:
            launch = run(*cmd)
        except (OSError, sp.TimeoutExpired):
            save(name, 'failed')
            raise UserError('Could not create a Termux session') from None
        pid = launch.stdout.strip()
        if launch.returncode or not pid.isdigit():
            save(name, 'failed')
            raise UserError('Could not create a Termux session')
        save(name + '.pid', pid)
    with locked():
        wake(True)
    return True


def stop_many(names):
    import signal

    targets = [n for n in dict.fromkeys(names) if n in agents]
    if not targets:
        return
    pids = {}
    with locked():
        for name in targets:
            raw = load(name + '.pid').strip()
            if raw.isdigit():
                pids[name] = int(raw)
            # Clear ownership first so exiting workers never deadlock or write stale state.
            (private / (name + '.pid')).unlink(missing_ok=True)

    active = sessions() & set(targets)
    descendant_map = {n: _descendants(p) for n, p in pids.items() if pid_alive(p)}

    for pid in pids.values():
        try:
            os.kill(pid, signal.SIGTERM)
        except OSError:
            pass

    if active:
        cmd = [*tm]
        for idx, name in enumerate(sorted(active)):
            if idx:
                cmd.append(';')
            cmd.extend(['send-keys', '-t', name, 'C-c'])
        try:
            run(*cmd)
        except (OSError, sp.TimeoutExpired):
            pass

    if active or pids:
        deadline = time.monotonic() + 2.5
        while time.monotonic() < deadline:
            live_pids = any(pid_alive(p) for p in pids.values())
            live_sessions = bool(sessions() & set(targets)) if active else False
            if not live_pids and not live_sessions:
                break
            time.sleep(0.04)

    remaining = sessions() & set(targets)
    if remaining:
        cmd = [*tm]
        for idx, name in enumerate(sorted(remaining)):
            if idx:
                cmd.append(';')
            cmd.extend(['kill-session', '-t', name])
        try:
            run(*cmd)
        except (OSError, sp.TimeoutExpired):
            pass

    for name, pid in pids.items():
        stubborn = _descendants(pid) if pid_alive(pid) else []
        for child in dict.fromkeys(stubborn + descendant_map.get(name, [])):
            if pid_alive(child):
                try:
                    os.kill(child, signal.SIGKILL)
                except OSError:
                    pass
        if pid_alive(pid):
            try:
                os.kill(pid, signal.SIGKILL)
            except OSError:
                pass

    with locked():
        for name in targets:
            (private / (name + '.pid')).unlink(missing_ok=True)
            if name == 'codex':
                (private / 'pair.sock').unlink(missing_ok=True)
                (private / 'codex.meta').unlink(missing_ok=True)
            if name == 'agy':
                (private / 'agy.host').unlink(missing_ok=True)
            save(name, 'off')


def stop(name):
    stop_many((name,))


def cached_agy_host():
    pid = load('agy.pid').strip()
    owner, sep, hostname = load('agy.host').strip().partition(':')
    return hostname if sep and pid and owner == pid and hostname else ''


def capture_agy_host(pane):
    cached = cached_agy_host()
    if cached:
        return cached
    match = HOST_RE.search(pane)
    if match:
        pid = load('agy.pid').strip()
        if pid:
            with locked():
                if load('agy.pid').strip() == pid:
                    save('agy.host', f'{pid}:{match[1]}')
        return match[1]
    return ''


def parse_iso_ts(raw):
    if not raw or not isinstance(raw, str):
        return 0.0
    from datetime import datetime
    text = raw.strip()
    text = re.sub(
        r'\.(\d+)',
        lambda m: '.' + m.group(1)[:6].ljust(6, '0'),
        text,
        count=1,
    )
    if text.endswith(('Z', 'z')):
        text = text[:-1] + '+00:00'
    try:
        return datetime.fromisoformat(text).timestamp()
    except ValueError:
        return 0.0


@contextmanager
def _open_agy_db():
    import sqlite3
    from urllib.parse import quote

    db = AGY_DATA / 'conversation_summaries.db'
    if not db.exists():
        yield None
        return
    uri = f'file:{quote(str(db), safe="/:")}?mode=ro'
    con = None
    try:
        con = sqlite3.connect(uri, uri=True, timeout=2)
        con.execute('SELECT 1 FROM sqlite_master LIMIT 1').fetchone()
    except sqlite3.Error:
        if con is not None:
            con.close()
            con = None
        try:
            con = sqlite3.connect(str(db), timeout=2)
            con.execute('PRAGMA query_only = ON')
        except sqlite3.Error:
            if con is not None:
                con.close()
            yield None
            return
    try:
        yield con
    finally:
        con.close()


def _query_latest_agy_row(con):
    return con.execute(
        "SELECT conversation_id, last_modified_time, status "
        "FROM conversation_summaries "
        "WHERE COALESCE(parent_conversation_id, '') = '' AND step_count > 0 "
        "ORDER BY (status = 'CASCADE_RUN_STATUS_RUNNING') DESC, "
        "last_modified_time DESC LIMIT 1"
    ).fetchone()


def latest_agy_conversation():
    import sqlite3
    try:
        with _open_agy_db() as con:
            if con is None:
                return None
            row = _query_latest_agy_row(con)
    except sqlite3.Error:
        return None
    if not row or not UUID_RE.fullmatch(row[0] or ''):
        return None
    return row[0], parse_iso_ts(row[1]), row[2] or ''


def agy_conversation_steps(conv_id):
    if not conv_id:
        return 0
    import sqlite3
    try:
        with _open_agy_db() as con:
            if con is None:
                return 0
            row = con.execute(
                'SELECT step_count FROM conversation_summaries WHERE conversation_id = ?',
                (conv_id,),
            ).fetchone()
    except sqlite3.Error:
        return 0
    return int(row[0]) if row and row[0] else 0


def agy_tui_open_conversation(pane_pid):
    children = {}
    comms = {}
    for item in Path('/proc').iterdir():
        if not item.name.isdigit():
            continue
        try:
            raw = (item / 'stat').read_text()
            title, fields = raw.rsplit(')', 1)
            f = fields.split()
            if f[0] == 'Z':
                continue
            pid = int(item.name)
            ppid = int(f[1])
            comms[pid] = title.split('(', 1)[1]
            children.setdefault(ppid, []).append(pid)
        except (OSError, ValueError, IndexError):
            continue
    queue = [pane_pid]
    seen = set()
    candidates = []
    while queue:
        pid = queue.pop(0)
        if pid in seen:
            continue
        seen.add(pid)
        candidates.append(pid)
        queue.extend(children.get(pid, ()))
    candidates.sort(key=lambda p: (0 if comms.get(p) == 'agy' else 1, 0 if p != pane_pid else 1))
    presence_dir = AGY_DATA / 'presence'
    best_id = None
    best_mtime = -1.0
    for pid in candidates:
        try:
            for fd in (Path('/proc') / str(pid) / 'fd').iterdir():
                try:
                    dest = Path(os.readlink(fd))
                except OSError:
                    continue
                if dest.parent == presence_dir and dest.suffix == '.lock' and UUID_RE.fullmatch(dest.stem):
                    try:
                        mtime = dest.stat().st_mtime
                    except OSError:
                        mtime = 0.0
                    if mtime >= best_mtime:
                        best_mtime = mtime
                        best_id = dest.stem
        except OSError:
            continue
        if best_id is not None:
            return best_id, max(0.0, best_mtime)
    return None, 0.0


def agy_prompt_ready(pane):
    lines = [line.strip() for line in pane.splitlines() if line.strip()]
    if len(lines) < 4:
        return False
    tail = '\n'.join(lines[-12:])
    if PROMPT_RE.search(tail) or re.search(r'(?i)(allow once|deny|\[y/n\]|select conversation)', tail):
        return False
    window = lines[-8:]
    for idx in range(len(window) - 4, -1, -1):
        if (
            RULE_RE.fullmatch(window[idx])
            and re.fullmatch(r'>\s*', window[idx + 1])
            and RULE_RE.fullmatch(window[idx + 2])
        ):
            footer = ' '.join(window[idx + 3:]).lower()
            if BUSY_FOOTER_RE.search(footer):
                return False
            return 'shortcuts' in footer
    return False


def sync_agy():
    with sync_locked():
        if 'agy' not in sessions():
            return False
        meta = run(*tm, 'list-panes', '-t', 'agy', '-F', '#{pane_pid} #{pane_in_mode}').stdout.strip().split()
        if len(meta) != 2 or meta[1] != '0' or not meta[0].isdigit():
            return False
        open_id, lock_ts = agy_tui_open_conversation(int(meta[0]))
        import sqlite3
        try:
            with _open_agy_db() as con:
                if con is None:
                    return False
                row = _query_latest_agy_row(con)
                if not row or not UUID_RE.fullmatch(row[0] or ''):
                    return False
                target_id, target_ts, target_status = row[0], parse_iso_ts(row[1]), row[2] or ''
                if open_id == target_id:
                    return False
                open_steps = 0
                if open_id:
                    step_row = con.execute(
                        'SELECT step_count FROM conversation_summaries WHERE conversation_id = ?',
                        (open_id,),
                    ).fetchone()
                    open_steps = int(step_row[0]) if step_row and step_row[0] else 0
        except sqlite3.Error:
            return False
        if open_id and open_steps > 0:
            if target_status != 'CASCADE_RUN_STATUS_RUNNING' and target_ts <= lock_ts:
                return False
        cap = run(*tm, 'capture-pane', '-p', '-t', 'agy')
        if cap.returncode:
            return False
        pane = cap.stdout
        capture_agy_host(pane)
        if not agy_prompt_ready(pane):
            return False
        sent = run(
            *tm,
            'send-keys', '-t', 'agy', '-l', f'/resume {target_id}',
            ';',
            'send-keys', '-t', 'agy', 'Enter',
        )
        return sent.returncode == 0


def _try_sync_agy():
    try:
        return sync_agy()
    except (OSError, RuntimeError, sp.SubprocessError):
        return False


def _latest_cache_mtime(cache_dir, pattern):
    latest = 0.0
    try:
        for item in cache_dir.glob(pattern):
            try:
                mtime = item.stat().st_mtime
                if mtime > latest:
                    latest = mtime
            except OSError:
                continue
    except OSError:
        pass
    return latest


def _agy_ask_pending(cache_dir):
    try:
        for item in cache_dir.glob('notif-agy-*.json'):
            try:
                data = json.loads(item.read_text())
            except (OSError, ValueError):
                continue
            if isinstance(data, dict) and data.get('kind') == 'ask':
                return True
    except OSError:
        pass
    return False


def _agy_live_meta(cache_dir):
    info = {}
    import sqlite3
    try:
        with _open_agy_db() as con:
            if con is not None:
                cols = {
                    row[1] for row in con.execute('PRAGMA table_info(conversation_summaries)').fetchall()
                }
                fields = ['status']
                for opt in ('not_fully_idle', 'title', 'workspace_uris'):
                    if opt in cols:
                        fields.append(opt)
                row = con.execute(
                    f"SELECT {', '.join(fields)} FROM conversation_summaries "
                    "WHERE COALESCE(parent_conversation_id, '') = '' AND step_count > 0 "
                    "ORDER BY (status = 'CASCADE_RUN_STATUS_RUNNING') DESC, "
                    "last_modified_time DESC LIMIT 1"
                ).fetchone()
                if row:
                    data = dict(zip(fields, row))
                    conv_status = data.get('status') or ''
                    not_idle = bool(data.get('not_fully_idle'))
                    if conv_status:
                        info['status'] = conv_status
                    if 'not_fully_idle' in data:
                        info['not_fully_idle'] = not_idle
                    title = data.get('title')
                    if isinstance(title, str) and title.strip():
                        info['title'] = title.strip()[:80]
                    ws = data.get('workspace_uris')
                    if isinstance(ws, str) and ws.strip():
                        info['workspace_uris'] = ws.strip()[:160]
                    if _agy_ask_pending(cache_dir):
                        info['activity'] = 'waiting'
                    elif conv_status == 'CASCADE_RUN_STATUS_RUNNING' or not_idle:
                        info['activity'] = 'working'
                    else:
                        info['activity'] = 'idle'
    except sqlite3.Error:
        pass
    if 'activity' not in info and _agy_ask_pending(cache_dir):
        info['activity'] = 'waiting'
    turn_ts = _latest_cache_mtime(cache_dir, 'turn-agy-*.ts')
    if turn_ts:
        info['turn_ts'] = turn_ts
    return info


def _collect_meta(active):
    cache_dir = home / '.cache' / 'agy-notify'
    meta = {}
    if 'agy' in active:
        agy_meta = _agy_live_meta(cache_dir)
        if agy_meta:
            meta['agy'] = agy_meta
    if 'codex' in active:
        raw = load('codex.meta')
        parsed = _parse_json_object(raw) if raw else None
        if parsed:
            meta['codex'] = parsed
    if 'claude' in active:
        claude_meta = {}
        turn_ts = _latest_cache_mtime(cache_dir, 'turn-claude-*.ts')
        if turn_ts:
            claude_meta['turn_ts'] = turn_ts
        if claude_meta:
            meta['claude'] = claude_meta
    return meta


def _diagnostics():
    cache_dir = home / '.cache' / 'agy-notify'
    alerts_available = cache_dir.is_dir() or (home / '.local' / 'bin' / 'agy-notify').exists()
    return dict(
        alerts_available=alerts_available,
        alerts_muted=(cache_dir / 'all-muted').exists(),
    )


def inspect(active=None, preloaded=None):
    if active is None:
        active = sessions()
    else:
        active = set(active)
    states = {}
    for name in agents:
        state = preloaded[name] if preloaded and name in preloaded else load(name)
        if name not in active:
            states[name] = state if state in ('failed', 'login', 'exited', 'missing', 'auth-unavailable') else 'off'
        elif name == 'codex':
            states[name] = state or 'connecting'
        elif name == 'agy':
            hostname = cached_agy_host()
            if hostname:
                states[name] = 'host ' + hostname
            else:
                cap = run(*tm, 'capture-pane', '-p', '-t', 'agy', '-S', '-120')
                if cap.returncode:
                    states[name] = state if state in ('failed', 'exited') else 'off'
                else:
                    hostname = capture_agy_host(cap.stdout)
                    if hostname:
                        states[name] = 'host ' + hostname
                    elif PROMPT_RE.search(cap.stdout):
                        states[name] = 'prompt'
                    else:
                        states[name] = 'running'
        else:
            states[name] = 'running'
    return dict(
        agents=states,
        wake=bool(load('awake')),
        meta=_collect_meta(active),
        diagnostics=_diagnostics(),
    )


def query_codex(cmd):
    import host
    timeout = host.CHECK_TIMEOUT if cmd == 'check' else host.PAIR_TIMEOUT
    try:
        with socket.socket(socket.AF_UNIX) as conn:
            conn.settimeout(timeout)
            conn.connect(str(private / 'pair.sock'))
            conn.sendall((cmd + '\n').encode())
            try:
                conn.shutdown(socket.SHUT_WR)
            except OSError:
                pass
            response_stream = conn.makefile('rb')
            with response_stream:
                payload = response_stream.read(8192)
    except socket.timeout:
        raise UserError('Codex did not reply in time. Try again.') from None
    except OSError:
        raise UserError('Codex host unavailable. Restart Codex and try again.') from None
    if cmd == 'check' and payload == b'ok':
        return
    try:
        data = json.loads(payload)
    except ValueError:
        raise UserError('Invalid response from the Codex host. Restart Codex.') from None
    if not isinstance(data, dict):
        raise UserError('Invalid response from the Codex host.')
    if data.get('error'):
        raise UserError(str(data['error']))
    if not data.get('code') or cmd == 'check':
        raise UserError('Codex did not return a pairing code.')
    return data['code']


def status():
    active = sessions()
    had_awake = False
    with locked():
        had_awake = bool(load('awake'))
        for name in active - {'codex'}:
            # Repair the marker left by older, still-running launchers.
            if load(name) == 'connecting':
                save(name, 'running')
        owner = load('codex.pid').strip()
        codex_state = load('codex')
        auth_state = load('claude')
    if not active and had_awake:
        with locked():
            wake(False)
            (private / 'awake').unlink(missing_ok=True)
    if 'codex' in active and (codex_state == 'connected' or (private / 'pair.sock').exists()):
        try:
            query_codex('check')
        except RuntimeError:
            with locked():
                if owner and owner == load('codex.pid').strip() and load('codex') in ('connected', 'pair'):
                    save('codex', 'unverified')
    if 'claude' not in active and auth_state in ('login', 'missing', 'auth-unavailable'):
        fp = _claude_auth_fingerprint()
        cached_stamp = load('claude.auth_stamp').strip()
        if auth_state == 'auth-unavailable' or cached_stamp != f'{auth_state}:{fp}':
            state = claude_auth()
            with locked():
                if load('claude') == auth_state:
                    save('claude', state)
                    if state in ('off', 'login', 'missing'):
                        save('claude.auth_stamp', f'{state}:{fp}')
                    else:
                        (private / 'claude.auth_stamp').unlink(missing_ok=True)
    return inspect(active=active)


def pairing(cmd, owner):
    import host
    owner = str(owner or '').strip()
    deadline = time.monotonic() + host.STARTUP_SECONDS + 2
    while True:
        state = load('codex')
        if not owner or load('codex.pid').strip() != owner or state in ('failed', 'off', 'exited', 'disabled', 'errored'):
            raise UserError('Codex stopped or failed to connect. Check login and restart Codex.')
        if state in ('connected', 'pair', 'unverified'):
            return query_codex(cmd)
        if not pid_alive(owner):
            raise UserError('Codex stopped or failed to connect. Check login and restart Codex.')
        if time.monotonic() >= deadline:
            raise UserError('Codex is still connecting. Refresh before pairing.')
        time.sleep(.15)


def _wait_after_start(name, owner):
    owner = str(owner or '').strip()
    if name == 'codex':
        import host
        total = host.STARTUP_SECONDS + 2
    elif name == 'agy':
        total = 8.0
    else:
        total = 2.25
    start_ts = time.monotonic()
    deadline = start_ts + total
    while time.monotonic() < deadline:
        if not owner or load(name + '.pid').strip() != owner:
            break
        if not pid_alive(owner):
            break
        if name == 'agy':
            if cached_agy_host():
                break
            cap = run(*tm, 'capture-pane', '-p', '-t', 'agy', '-S', '-120')
            if cap.returncode == 0 and (capture_agy_host(cap.stdout) or PROMPT_RE.search(cap.stdout)):
                break
        elif load(name) != 'connecting':
            break
        elapsed = time.monotonic() - start_ts
        step = 0.05 if elapsed < 0.5 else (0.10 if elapsed < 2.0 else 0.15)
        time.sleep(step)


def _resolve_workdir(raw):
    if not raw or raw == '~':
        return home
    candidate = Path(raw).expanduser()
    if not candidate.is_absolute():
        candidate = home / candidate
    try:
        resolved = candidate.resolve(strict=True)
        home_resolved = home.resolve(strict=True)
    except OSError:
        raise ValueError('Folder does not exist.') from None
    if not resolved.is_dir():
        raise ValueError('Folder does not exist.')
    try:
        resolved.relative_to(home_resolved)
    except ValueError:
        raise ValueError('Folder must be inside Termux home.') from None
    return resolved


def _is_agy_tab(tab_key):
    if 'agy' not in sessions():
        return False
    clients = run(*tm, 'list-clients', '-t', 'agy', '-F', '#{client_tty}')
    if clients.returncode or not clients.stdout.strip():
        return False
    ttys = set(clients.stdout.splitlines())
    import terminals
    return any(t.get('key') == tab_key and t.get('tty') in ttys for t in terminals.tabs())


def _kill_all_tmux_servers():
    try:
        run(*tm, 'kill-server', timeout=4)
    except (OSError, sp.TimeoutExpired):
        pass
    try:
        import terminals
        paths = {path for _, path, _, _, _ in terminals.servers()}
    except Exception:
        paths = set()
    for path in paths:
        try:
            run('tmux', '-N', '-S', str(path), 'kill-server', timeout=3)
        except (OSError, sp.TimeoutExpired):
            pass


def _schedule_termux_stop(delay=0.6):
    raw_user = os.getenv('TERMUX__USER_ID', '0')
    user_id = raw_user if raw_user.isdigit() else '0'
    helper = (
        'import subprocess, sys, time; '
        'time.sleep(float(sys.argv[1])); '
        'subprocess.run(["am", "startservice", "--user", sys.argv[2], '
        '"-a", "com.termux.service_stop", "com.termux/com.termux.app.TermuxService"], '
        'stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)'
    )
    try:
        sp.Popen(
            [sys.executable, '-c', helper, str(delay), user_id],
            start_new_session=True,
            stdin=sp.DEVNULL,
            stdout=sp.DEVNULL,
            stderr=sp.DEVNULL,
            close_fds=True,
        )
    except OSError:
        pass


def shutdown_termux():
    with lifecycle_locked():
        stop_many(agents)
        _kill_all_tmux_servers()
        with locked():
            wake(False)
            (private / 'awake').unlink(missing_ok=True)
            (private / 'pair.sock').unlink(missing_ok=True)
            (private / 'agy.host').unlink(missing_ok=True)
            (private / 'codex.meta').unlink(missing_ok=True)
            for a in agents:
                (private / (a + '.pid')).unlink(missing_ok=True)
                save(a, 'off')
    _schedule_termux_stop()
    return dict(
        agents={a: 'off' for a in agents},
        wake=False,
        meta={},
        diagnostics=_diagnostics(),
        tabs=[],
        mux=[],
        pin='',
        pin_mux='',
        pin_state='none',
        shutdown=True,
    )


def action(cmd, name):
    if cmd == 'shutdown-termux':
        return shutdown_termux()
    if cmd == 'sync-agy':
        return {'synced': bool(_try_sync_agy())}
    if cmd == 'alerts-mute':
        if name not in ('on', 'off'):
            raise ValueError('Choose on or off.')
        cache_dir = home / '.cache' / 'agy-notify'
        if cache_dir.is_dir():
            flag = cache_dir / 'all-muted'
            if name == 'on':
                flag.touch()
            else:
                flag.unlink(missing_ok=True)
        return status()
    if cmd in ('terminals', 'findtab', 'jump', 'jump-favorite', 'pin', 'mux', 'detach', 'newcli', 'resumecli', 'newshell'):
        import terminals
        if cmd == 'resumecli':
            agent_name, sep, raw_cwd = name.partition('@')
            if agent_name not in agents:
                raise ValueError('Unknown agent')
            os.chdir(_resolve_workdir(raw_cwd if sep else ''))
            if agent_name == 'codex':
                os.execlp('codex', 'codex', 'resume', '--all', '--include-non-interactive')
            if agent_name == 'claude':
                os.execlp('claude', 'claude', '--resume')
            os.execlp('agy', 'agy', 'agentview', '--needs-you')
        if cmd == 'newcli':
            agent_name, sep, raw_cwd = name.partition('@')
            if agent_name not in agents:
                raise ValueError('Unknown agent')
            target_dir = _resolve_workdir(raw_cwd if sep else '')
            os.chdir(target_dir)
            if agent_name == 'agy' and target_dir.resolve() == home.resolve():
                latest = latest_agy_conversation()
                if latest:
                    os.execlp('agy', 'agy', '--conversation', latest[0])
            os.execlp(agent_name, agent_name)
        if cmd == 'newshell':
            target_dir = _resolve_workdir(name)
            os.chdir(target_dir)
            os.execlp('bash', 'bash', '-l')
        server = Path(tm[-1]).name
        if cmd == 'mux':
            if any(k == name and p.name == server and n == 'agy' for k, p, _, n, _ in terminals.servers()):
                _try_sync_agy()
            terminals.attach(name)
        if cmd == 'detach':
            if not hasattr(terminals, 'detach'):
                raise ValueError('Detach is unavailable.')
            terminals.detach(name)
            return terminals.listing()
        if cmd == 'jump':
            if _is_agy_tab(name):
                _try_sync_agy()
            terminals.jump(name)
            return terminals.listing()
        if cmd == 'jump-favorite':
            data = terminals.listing()
            pin = data.get('pin') or ''
            pin_mux = data.get('pin_mux') or ''
            if pin:
                if any(
                    m.get('server') == server and m.get('title') == 'Antigravity' and m.get('tab') == pin
                    for m in data.get('mux', ())
                ):
                    _try_sync_agy()
                if hasattr(terminals, 'bring_termux_front') and data.get('adb_ready'):
                    terminals.bring_termux_front()
                terminals.jump(pin)
                return dict(data, jumped=True, mode='tab', key=pin)
            if pin_mux:
                return dict(data, jumped=False, mode='mux', mux_key=pin_mux)
            return dict(data, jumped=False, mode='none')
        if cmd == 'pin':
            if hasattr(terminals, 'save_favorite'):
                terminals.save_favorite(name)
            else:
                if name != 'none' and not any(t['key'] == name for t in terminals.tabs()):
                    raise ValueError('That tab has closed. Refresh to see the current tabs.')
                save('favorite', name)
        return terminals.listing()
    if cmd == 'attach' and name in agents:
        if name == 'agy':
            _try_sync_agy()
        os.execvp('tmux', tm + ['attach-session', '-t', name])
    if cmd == 'login' and name == 'claude':
        os.chdir(home)
        os.execlp('claude', 'claude', 'auth', 'login')
    if cmd == 'status':
        return status()
    if name not in agents and (cmd, name) != ('stop', 'all'):
        raise ValueError('Unknown agent')
    with lifecycle_locked():
        if cmd == 'start' or (cmd in ('pair', 'link') and name == 'codex'):
            if not sessions() and load('awake'):
                with locked():
                    (private / 'awake').unlink(missing_ok=True)
            started = start(name)
            owner = load(name + '.pid').strip()
        elif cmd == 'restart':
            if name not in agents:
                raise ValueError('Unknown agent')
            stop_many((name,))
            if not sessions() and load('awake'):
                with locked():
                    (private / 'awake').unlink(missing_ok=True)
            started = start(name)
            owner = load(name + '.pid').strip()
        elif cmd == 'stop':
            stop_many(agents if name == 'all' else (name,))
            with locked():
                wake(bool(sessions()))
            started = False
            owner = ''
        else:
            raise ValueError('Unknown action')
    if cmd in ('pair', 'link'):
        code = pairing(cmd, owner)
        return dict(inspect(), **{cmd: code})
    if cmd in ('start', 'restart'):
        if not started:
            if name == 'codex':
                codex_state = load('codex')
                if codex_state in ('pair', 'unverified', 'errored', 'disabled', 'connecting') and (private / 'pair.sock').exists():
                    return status()
            return inspect()
        _wait_after_start(name, owner)
    return inspect()


def response(cmd, name):
    # Update both screens in one Termux task, including after session changes.
    if cmd == 'overview':
        try:
            result = status()
        except (OSError, RuntimeError, ValueError, sp.TimeoutExpired):
            result = {'error': 'Could not check agents. Tap Refresh to try again.'}
    else:
        result = action(cmd, name)
    if cmd in ('overview', 'start', 'stop', 'restart', 'pair', 'link', 'alerts-mute'):
        import terminals
        try:
            listing = terminals.listing()
            result.update(listing)
            if isinstance(result.get('diagnostics'), dict):
                proc_count = listing.get('proc_count', listing.get('termux_procs'))
                if isinstance(proc_count, int):
                    result['diagnostics']['proc_count'] = proc_count
                    result['diagnostics']['termux_procs'] = proc_count
        except Exception:
            # A terminal discovery failure must not mask a successful command.
            result['terminal_error'] = 'Could not list terminals. Tap Refresh to try again.'
    return result


if __name__ == '__main__':
    cmd = sys.argv[1] if len(sys.argv) > 1 else 'status'
    name = sys.argv[2] if len(sys.argv) > 2 else ''
    extra = sys.argv[3] if len(sys.argv) > 3 else ''
    if cmd in ('newcli', 'resumecli') and extra and '@' not in name:
        name = f'{name}@{extra}'
    if cmd == 'worker' and name in agents:
        worker(name)
    else:
        try:
            print(json.dumps(response(cmd, name)))
        except (UserError, ValueError) as e:
            print(json.dumps({'error': str(e)[:180]}))
            sys.exit(1)
        except sp.TimeoutExpired:
            print(json.dumps({'error': 'Termux command timed out. Try again.'}))
            sys.exit(1)
        except RuntimeError as e:
            print(json.dumps({'error': str(e)[:180]}))
            sys.exit(1)
        except Exception:
            print(json.dumps({'error': 'Unexpected Termux error. Tap Refresh to try again.'}))
            sys.exit(1)
