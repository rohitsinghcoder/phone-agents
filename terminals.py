"""List live Termux tabs and tmux sessions without reading terminal contents."""
from pathlib import Path
import hashlib
import json
import os
import re
import socket
import stat
import subprocess as sp
import threading
import time

STATE = Path(__file__).resolve().parent / 'run'
DEFAULT_ADB = '127.0.0.1:5555'
FOCUS = (
    'dumpsys window displays | grep -m1 mCurrentFocus | '
    "grep -E '(^|[ {])com\\.termux/com\\.termux\\.app\\.TermuxActivity([ }]|$)'"
)

_VERSION_COMM_RE = re.compile(r'\d+\.\d+(?:\.\d+)*')
_LOOPBACK_ADB_RE = re.compile(
    r'^((?:127\.0\.0\.1|localhost|\[::1\]):([0-9]+))(?=[ \t]+device(?:[ \t\r]|$))',
    re.MULTILINE,
)
_LOOPBACK_ORDER = ('127.0.0.1', 'localhost', '[::1]')
_AGENT_LABELS = (
    ('codex', 'Codex CLI', 'codex'),
    ('agy', 'Antigravity', 'agy'),
    ('claude', 'Claude Code', 'claude'),
    ('tmux: client', 'tmux', 'tmux'),
    ('tmux', 'tmux', 'tmux'),
)
_SHELLS = frozenset({'bash', 'sh', 'zsh', 'fish', 'dash', 'ash', 'login', 'ksh'})
_TLS = threading.local()


def output(*argv, timeout=2):
    try:
        p = sp.run(argv, capture_output=True, text=True, timeout=timeout)
        return p.stdout.strip() if p.returncode == 0 else ''
    except (OSError, sp.TimeoutExpired, UnicodeError):
        return ''


def _is_claude_versioned(name):
    return name.startswith('claude-') and len(name) > 7 and name[7].isdigit()


def process_title(item, title):
    if title in ('codex', 'agy', 'claude'):
        return title
    if title == 'codex-alerts':
        return 'codex'
    if _is_claude_versioned(title):
        return 'claude'
    if title not in ('current', 'node', 'nodejs', 'bun') and not _VERSION_COMM_RE.fullmatch(title):
        return title
    try:
        # Only match executable/script paths. Never display command arguments.
        with open(os.path.join(os.fspath(item), 'cmdline'), 'rb') as stream:
            argv = stream.read(1024).split(b'\0', 2)
    except OSError:
        return title
    if not argv or not argv[0]:
        return title
    exe = Path(os.fsdecode(argv[0]))
    if (
        exe.name == 'claude'
        or _is_claude_versioned(exe.name)
        or 'claude-code-termux' in exe.parts[-3:-1]
        or exe.parts[-3:-1] == ('claude', 'versions')
    ):
        return 'claude'
    if exe.name in ('codex', 'codex-alerts'):
        return 'codex'
    if title in ('node', 'nodejs', 'bun') and len(argv) > 1 and argv[1]:
        script = Path(os.fsdecode(argv[1]))
        if script.name == 'claude' or script.parts[-3:] == ('@anthropic-ai', 'claude-code', 'cli.js'):
            return 'claude'
        if script.name in ('codex', 'codex.js') or (
            '@openai' in script.parts[-4:-1] and 'codex' in script.parts[-3:]
        ):
            return 'codex'
    return title


def processes():
    table = {}
    total = 0
    try:
        with os.scandir('/proc') as entries:
            for entry in entries:
                name = entry.name
                if not name.isdigit():
                    continue
                try:
                    with open(f'/proc/{name}/stat', 'r', encoding='utf-8', errors='replace') as fh:
                        raw = fh.read()
                    title, fields = raw.rsplit(')', 1)
                    f = fields.split()
                    if f[0] == 'Z':
                        continue
                    total += 1
                    tty = int(f[4])
                    if tty == 0:
                        continue
                    comm = title.split('(', 1)[1]
                    table[int(name)] = (
                        int(f[1]), int(f[2]), int(f[3]), tty, int(f[5]),
                        int(f[19]), f[0], process_title(entry.path, comm),
                    )
                except (OSError, ValueError, IndexError):
                    continue
    except OSError:
        pass
    _TLS.proc_count = total
    return table


def _unpack_proc(entry):
    if len(entry) >= 8:
        return entry[0], entry[1], entry[2], entry[3], entry[4], entry[5], entry[6], entry[7], True
    ppid, sid, tty, start, cmd = entry
    return ppid, sid, sid, tty, -1, start, 'S', cmd, False


def _system_uptime():
    try:
        with open('/proc/uptime', 'r', encoding='ascii') as fh:
            return float(fh.read().split()[0])
    except (OSError, ValueError, IndexError):
        try:
            return float(time.monotonic())
        except Exception:
            return 0.0


def _detect_mode(pid, agent):
    """Detect fixed interactive submode (never exposes arbitrary arguments)."""
    if not pid or agent not in ('agy', 'codex', 'claude'):
        return ''
    try:
        with open(f'/proc/{pid}/cmdline', 'rb') as stream:
            parts = [os.fsdecode(p) for p in stream.read(512).split(b'\0') if p]
    except OSError:
        return ''
    args = parts[1:5]
    if agent == 'agy' and 'agentview' in args:
        return 'agentview'
    if agent == 'codex' and 'resume' in args:
        return 'resume'
    if agent == 'claude' and ('--resume' in args or '-r' in args):
        return 'resume'
    return ''


def _home_paths():
    home = str(Path.home())
    real = os.path.realpath(home)
    return (home,) if real == home else (home, real)


def _read_cwd(pid):
    try:
        raw = os.readlink(f'/proc/{pid}/cwd')
    except OSError:
        return ''
    if not raw or raw.endswith(' (deleted)'):
        return ''
    return raw


def _format_folder(raw_cwd, home_paths):
    if not raw_cwd:
        return 'Termux', ''
    for hp in home_paths:
        if raw_cwd == hp:
            return '~', raw_cwd
        if raw_cwd.startswith(hp + os.sep):
            return os.path.basename(raw_cwd) or '~', raw_cwd
    return os.path.basename(raw_cwd) or raw_cwd, ''


def _infer_termux_pid(unpacked):
    counts = {}
    earliest = {}
    for pid, (pp, _, sid, tty, _, start, _, _, _) in unpacked.items():
        if sid == pid and tty != 0 and pp > 1 and pp not in unpacked:
            counts[pp] = counts.get(pp, 0) + 1
            if pp not in earliest or start < earliest[pp]:
                earliest[pp] = start
    if not counts:
        return 0
    return max(counts, key=lambda pp: (counts[pp], -earliest[pp]))


def tabs():
    raw_parent = (os.getenv('TERMUX_APP_PID') or '').strip()
    parent = int(raw_parent) if raw_parent.isdigit() else 0
    _TLS.proc_count = None
    procs = processes()
    unpacked = {pid: _unpack_proc(val) for pid, val in procs.items()}
    if _TLS.proc_count is None:
        _TLS.proc_count = len(unpacked)
    _TLS.procs = unpacked
    if not parent and (os.getenv('TERMUX_VERSION') or os.getenv('TERMUX_APP__DATA_DIR')):
        parent = _infer_termux_pid(unpacked)

    by_session = {}
    roots = []
    for pid, info in unpacked.items():
        pp, _, sid, tty, tpgid, start, _, cmd, is_rich = info
        by_session.setdefault((sid, tty), []).append((pid, info))
        if parent and pp == parent and sid == pid:
            roots.append((start, pid, tty, tpgid, cmd, is_rich))
    roots.sort(key=lambda item: (item[0], item[1]))

    home_paths = _home_paths()
    sys_up = _system_uptime()
    try:
        clk_tck = os.sysconf('SC_CLK_TCK') or 100
    except (AttributeError, ValueError, OSError):
        clk_tck = 100

    result = []
    for index, (start, pid, tty, root_tpgid, cmd, is_rich) in enumerate(roots, 1):
        session_procs = by_session.get((pid, tty), [])
        fg_procs = [(p, info) for p, info in session_procs if root_tpgid > 0 and info[1] == root_tpgid]
        fg_names = {info[7] for _, info in fg_procs}
        all_names = {info[7] for _, info in session_procs}

        matched = None
        for proc_name, label, tag in _AGENT_LABELS:
            if proc_name in fg_names:
                matched = (proc_name, label, tag)
                break
        if not matched:
            for proc_name, label, tag in _AGENT_LABELS:
                if proc_name in all_names:
                    matched = (proc_name, label, tag)
                    break

        fg_non_shell = sorted(
            ((info[5], p, info[7]) for p, info in fg_procs if p != pid and info[7] not in _SHELLS),
            reverse=True,
        )
        fg_children = sorted(
            ((info[5], p, info[7]) for p, info in fg_procs if p != pid),
            reverse=True,
        )

        if matched:
            title = matched[1]
            agent = matched[2]
            active_cmd = fg_non_shell[0][2] if fg_non_shell else ('' if matched[0] in _SHELLS else matched[0])
        elif cmd in _SHELLS and fg_non_shell:
            title = fg_non_shell[0][2]
            agent = ''
            active_cmd = fg_non_shell[0][2]
        elif cmd in _SHELLS and fg_children:
            title = fg_children[0][2]
            agent = ''
            active_cmd = ''
        else:
            title = cmd
            agent = ''
            active_cmd = '' if cmd in _SHELLS else cmd

        cwd_candidates = []
        if matched and matched[2] in ('codex', 'agy', 'claude'):
            agent_fg = sorted(
                (info[5], p) for p, info in fg_procs if info[7] == matched[0]
            )
            agent_any = sorted(
                (info[5], p) for p, info in session_procs if info[7] == matched[0]
            )
            cwd_candidates.extend(p for _, p in agent_fg)
            cwd_candidates.extend(p for _, p in agent_any)
        cwd_candidates.extend(p for _, p, _ in fg_children)
        cwd_candidates.append(pid)

        raw_cwd = ''
        seen_pids = set()
        for cand in cwd_candidates:
            if cand in seen_pids:
                continue
            seen_pids.add(cand)
            raw_cwd = _read_cwd(cand)
            if raw_cwd:
                break
        folder, safe_cwd = _format_folder(raw_cwd, home_paths)

        mode = ''
        if is_rich and agent in ('agy', 'codex', 'claude') and cwd_candidates:
            mode = _detect_mode(cwd_candidates[0], agent)

        uptime_s = 0
        if is_rich and sys_up > 0 and start > 0:
            started_s = start / clk_tck
            if started_s <= sys_up + 5:
                uptime_s = int(max(0, sys_up - started_s))

        row_data = dict(
            key=f'{pid}-{start}',
            number=index,
            title=title,
            folder=folder,
            cwd=safe_cwd,
            tty=f'/dev/pts/{os.minor(tty)}',
            pid=pid,
            agent=agent,
            active_cmd=active_cmd,
            uptime_s=uptime_s,
            _raw_cwd=raw_cwd,
        )
        if mode:
            row_data['mode'] = mode
        result.append(row_data)

    leaf_paths = {}
    for row in result:
        f = row['folder']
        if row['_raw_cwd'] and f not in ('~', 'Termux', ''):
            leaf_paths.setdefault(f, set()).add(row['_raw_cwd'])
    for row in result:
        raw_cwd = row.pop('_raw_cwd')
        f = row['folder']
        if len(leaf_paths.get(f, ())) > 1 and raw_cwd:
            parent_dir = os.path.dirname(raw_cwd)
            parent_name = '~' if parent_dir in home_paths else os.path.basename(parent_dir)
            if parent_name:
                row['folder'] = f'{parent_name}/{f}'

    return result


def _socket_alive(path):
    encoded = os.fsencode(path)
    if len(encoded) >= 104:
        return True
    try:
        with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as sock:
            sock.settimeout(0.05)
            sock.connect(str(path))
        return True
    except OSError:
        return False


def _socket_paths():
    prefix = Path(os.getenv('PREFIX') or '/data/data/com.termux/files/usr')
    uid = os.getuid()
    candidates = [
        os.getenv('TMUX_TMPDIR') or str(prefix / 'var/run'),
        os.getenv('TMPDIR') or str(prefix / 'tmp'),
    ]
    seen_dirs = set()
    seen_socks = set()
    for raw in candidates:
        folder = Path(raw)
        if not folder.is_absolute():
            continue
        tmux_dir = folder / f'tmux-{uid}'
        try:
            dir_info = tmux_dir.lstat()
            if dir_info.st_uid != uid or not stat.S_ISDIR(dir_info.st_mode):
                continue
        except OSError:
            continue
        dir_id = (dir_info.st_dev, dir_info.st_ino)
        if dir_id in seen_dirs:
            continue
        seen_dirs.add(dir_id)
        try:
            names = sorted(os.listdir(tmux_dir))
        except OSError:
            continue
        for name in names:
            path = tmux_dir / name
            try:
                info = path.lstat()
                if info.st_uid != uid or not stat.S_ISSOCK(info.st_mode):
                    continue
            except OSError:
                continue
            sock_id = (info.st_dev, info.st_ino)
            if sock_id in seen_socks:
                continue
            seen_socks.add(sock_id)
            yield path, info


def _query_server(path):
    raw = output(
        'tmux', '-N', '-S', str(path),
        'list-sessions', '-F', 'S\t#{session_id}\t#{session_name}\t#{session_windows}\t#{session_activity}',
        ';', 'list-clients', '-F', 'C\t#{session_id}\t#{client_tty}',
        ';', 'list-panes', '-a', '-F',
        'P\t#{session_id}\t#{window_active}\t#{pane_active}\t#{pane_pid}\t#{pane_current_command}\t#{pane_current_path}',
    )
    if not raw:
        return [], {}, {}
    sessions = []
    clients = {}
    panes = {}
    for line in raw.splitlines():
        kind, sep, rest = line.partition('\t')
        if not sep:
            continue
        if kind == 'S':
            parts = rest.split('\t', 3)
            if len(parts) < 2:
                continue
            sid, name = parts[0], parts[1]
            if not re.fullmatch(r'\$\d+', sid) or not name:
                continue
            windows = int(parts[2]) if len(parts) > 2 and parts[2].isdigit() else 1
            activity = int(parts[3]) if len(parts) > 3 and parts[3].isdigit() else 0
            sessions.append((sid, name, windows, activity))
        elif kind == 'C':
            sid, sep2, tty = rest.partition('\t')
            if sep2 and sid and tty:
                clients.setdefault(sid, []).append(tty)
        elif kind == 'P':
            parts = rest.split('\t', 5)
            if len(parts) < 5:
                continue
            sid, win_act, pane_act, pid_str, pane_cmd = parts[:5]
            pane_path = parts[5] if len(parts) > 5 else ''
            is_active = win_act == '1' and pane_act == '1'
            if sid not in panes or is_active:
                panes[sid] = (
                    int(pid_str) if pid_str.isdigit() else 0,
                    pane_cmd,
                    pane_path,
                )
    return sessions, clients, panes


def servers():
    details = {}
    _TLS.server_details = details
    for path, info in _socket_paths():
        if not _socket_alive(path):
            continue
        sessions, clients, panes = _query_server(path)
        for sid, name, windows, activity in sessions:
            key = hashlib.sha256(f'{path}/{info.st_ino}/{sid}'.encode()).hexdigest()[:16]
            ttys = clients.get(sid, [])
            pane_pid, pane_cmd, pane_path = panes.get(sid, (0, '', ''))
            details[key] = dict(
                windows=windows,
                activity=activity,
                pane_pid=pane_pid,
                pane_cmd=pane_cmd,
                pane_path=pane_path,
            )
            yield key, path, sid, name, ttys


def _resolve_pane_agent(pane_pid, pane_cmd, children_map, unpacked):
    found = set()
    if pane_pid and unpacked:
        queue = [pane_pid]
        seen = set()
        while queue and len(seen) < 32:
            cur = queue.pop(0)
            if cur in seen:
                continue
            seen.add(cur)
            info = unpacked.get(cur)
            if info:
                found.add(info[7])
            queue.extend(children_map.get(cur, ()))
    for proc_name, _, tag in _AGENT_LABELS[:3]:
        if proc_name in found:
            return tag
    if pane_cmd in ('codex', 'codex-alerts'):
        return 'codex'
    if pane_cmd == 'agy':
        return 'agy'
    if pane_cmd == 'claude' or _is_claude_versioned(pane_cmd):
        return 'claude'
    return ''


def _read_favorite():
    saved = STATE / 'favorite'
    try:
        raw = saved.read_text().strip()
    except OSError:
        return None
    if not raw:
        return None
    if raw == 'none':
        return {'none': True}
    if raw.startswith('{'):
        try:
            data = json.loads(raw)
            if isinstance(data, dict):
                return data
        except ValueError:
            pass
    return {'key': raw}


def _atomic_write(path, text):
    path.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    tmp = path.parent / f'{path.name}.{os.getpid()}.tmp'
    tmp.write_text(text)
    tmp.replace(path)


def save_favorite(target, current_listing=None):
    fav_path = STATE / 'favorite'
    if target == 'none':
        _atomic_write(fav_path, 'none')
        return
    data = current_listing if current_listing is not None else listing()
    if target.startswith('mux:'):
        mux_key = target[4:]
        session = next((m for m in data.get('mux', []) if m.get('key') == mux_key), None)
        if not session:
            raise ValueError('That session has closed. Refresh to see the current sessions.')
        payload = dict(
            key=session.get('tab', ''),
            mux_key=session['key'],
            mux_server=session.get('server', ''),
            mux_name=session.get('session', session.get('title', '')),
            title=session.get('title', ''),
            agent=session.get('agent', ''),
            folder=session.get('folder', ''),
        )
        _atomic_write(fav_path, json.dumps(payload, separators=(',', ':')))
        return
    tab = next((t for t in data.get('tabs', []) if t.get('key') == target), None)
    if not tab:
        raise ValueError('That tab has closed. Refresh to see the current tabs.')
    tmux_info = tab.get('tmux') or {}
    payload = dict(
        key=tab['key'],
        mux_key=tmux_info.get('key', ''),
        mux_server=tmux_info.get('server', ''),
        mux_name=tmux_info.get('session', ''),
        title=tab.get('title', ''),
        agent=tab.get('agent', ''),
        folder=tab.get('folder', ''),
    )
    _atomic_write(fav_path, json.dumps(payload, separators=(',', ':')))


def _resolve_favorite(fav, items, mux):
    if fav and fav.get('none'):
        return '', '', 'none'
    tab_keys = {t['key'] for t in items if 'key' in t}
    if fav:
        fav_key = fav.get('key', '')
        if fav_key and fav_key in tab_keys:
            return fav_key, '', 'exact'
        ms = fav.get('mux_server', '')
        mn = fav.get('mux_name', '')
        mk = fav.get('mux_key', '')
        if (ms and mn) or mk:
            session = next(
                (
                    m for m in mux
                    if (ms and mn and m.get('server') == ms and m.get('session') == mn)
                    or (mk and m.get('key') == mk)
                ),
                None,
            )
            if session:
                if session.get('tab') and session['tab'] in tab_keys:
                    return session['tab'], '', 'moved'
                return '', session['key'], 'detached'
        fa = fav.get('agent', '')
        ff = fav.get('folder', '')
        if fa:
            matches = [
                t for t in items
                if t.get('agent') == fa and (not ff or t.get('folder') == ff)
            ]
            if len(matches) == 1:
                return matches[0]['key'], '', 'moved'
    fallback = next((t['key'] for t in items if t.get('title') == 'Codex CLI'), '')
    if fallback:
        return fallback, '', 'fallback'
    return '', '', 'none'


def listing(preloaded=None):
    if isinstance(preloaded, dict) and 'tabs' in preloaded:
        return preloaded
    _TLS.procs = None
    _TLS.proc_count = None
    items = [dict(row) for row in (preloaded if isinstance(preloaded, list) else tabs())]
    unpacked = _TLS.procs or {}
    proc_count = _TLS.proc_count if _TLS.proc_count is not None else len(items)

    children_map = {}
    for pid, info in unpacked.items():
        children_map.setdefault(info[0], []).append(pid)

    home_paths = _home_paths()
    now = int(time.time())
    labels = {'agy': 'Antigravity', 'codex': 'Codex host', 'claude': 'Claude Code host'}

    _TLS.server_details = {}
    mux = []
    for key, path, sid, name, ttys in servers():
        detail = _TLS.server_details.get(key, {})
        attached = [row for row in items if row.get('tty') in ttys]
        managed = path.name == 'phone-agents'
        label = labels.get(name, name) if managed else name
        windows = detail.get('windows', 1)
        activity = detail.get('activity', 0)
        activity_s = max(0, now - activity) if activity > 0 else 0
        pane_pid = detail.get('pane_pid', 0)
        pane_cmd = detail.get('pane_cmd', '')
        pane_path = detail.get('pane_path', '') or (_read_cwd(pane_pid) if pane_pid else '')
        pane_folder, pane_safe_cwd = _format_folder(pane_path, home_paths) if pane_path else ('', '')

        if managed:
            mux_agent = 'agy' if name == 'agy' else ''
            row_folder = (pane_folder or 'tmux') if name == 'agy' else 'Background service'
            row_cwd = pane_safe_cwd if name == 'agy' else ''
        else:
            mux_agent = _resolve_pane_agent(pane_pid, pane_cmd, children_map, unpacked)
            row_folder = pane_folder or 'tmux'
            row_cwd = pane_safe_cwd

        linked = attached[0] if attached else None
        primary_num = linked.get('number', 0) if linked else 0
        for idx, row in enumerate(attached):
            row['title'] = label
            row['folder'] = row_folder
            if row_cwd:
                row['cwd'] = row_cwd
            if mux_agent:
                row['agent'] = mux_agent
            elif 'agent' in row and not row['agent']:
                row['agent'] = 'tmux'
            row['mux_key'] = key
            row['tmux'] = dict(
                key=key,
                server=path.name,
                session=name,
                windows=windows,
                managed=managed,
                duplicate=idx > 0,
                primary_tab=primary_num,
            )
        mux.append(dict(
            key=key,
            title=label,
            session=name,
            tab=linked['key'] if linked else '',
            number=linked.get('number', 0) if linked else 0,
            server=path.name,
            managed=managed,
            windows=windows,
            folder=row_folder,
            cwd=row_cwd,
            agent=mux_agent,
            cmd=pane_cmd,
            activity_s=activity_s,
        ))

    adb_ready = bool(local_device())
    shortcuts_ok, can_step = _termux_shortcuts_allowed()
    max_jump = 18 if can_step else 9
    for row in items:
        num = row.get('number', 0)
        row['jumpable'] = bool(adb_ready and shortcuts_ok and 1 <= num <= max_jump)

    pin, pin_mux, pin_state = _resolve_favorite(_read_favorite(), items, mux)
    return dict(
        tabs=items,
        mux=mux,
        pin=pin,
        pin_mux=pin_mux,
        pin_state=pin_state,
        adb_ready=adb_ready,
        proc_count=proc_count,
    )


def attach(key, target=None):
    if target is not None:
        path, sid = target
        os.execvp('tmux', ['tmux', '-N', '-S', str(path), 'attach-session', '-t', sid])
        return
    for identifier, path, sid, _, _ in servers():
        if key == identifier:
            os.execvp('tmux', ['tmux', '-N', '-S', str(path), 'attach-session', '-t', sid])
            return
    raise ValueError('Session ended. Refresh the list.')


def detach(key):
    target_key, sep, target_tty = str(key).partition('@')
    if sep and not re.fullmatch(r'/dev/pts/\d+', target_tty):
        raise ValueError('Invalid terminal target.')
    for identifier, path, sid, _, ttys in servers():
        if target_key == identifier:
            if not ttys:
                return
            if sep:
                if target_tty not in ttys:
                    return
                cmd = ['tmux', '-N', '-S', str(path), 'detach-client', '-t', target_tty]
            else:
                cmd = ['tmux', '-N', '-S', str(path), 'detach-client', '-s', sid]
            try:
                res = sp.run(cmd, capture_output=True, text=True, timeout=2)
            except (OSError, sp.TimeoutExpired):
                raise ValueError('Could not detach session. Refresh the list.') from None
            if res.returncode != 0:
                raise ValueError('Could not detach session. Refresh the list.')
            return
    raise ValueError('Session ended. Refresh the list.')


def _adb_rank(serial):
    host = serial.rsplit(':', 1)[0]
    try:
        return _LOOPBACK_ORDER.index(host)
    except ValueError:
        return len(_LOOPBACK_ORDER)


def local_device():
    by_port = {}
    for serial, port in _LOOPBACK_ADB_RE.findall(output('adb', 'devices', timeout=1)):
        prev = by_port.get(port)
        if prev is None or _adb_rank(serial) < _adb_rank(prev):
            by_port[port] = serial
    if '5555' in by_port:
        return by_port['5555']
    return next(iter(by_port.values())) if len(by_port) == 1 else None


def _termux_shortcuts_allowed():
    props = Path.home() / '.termux' / 'termux.properties'
    try:
        text = props.read_text(encoding='utf-8', errors='replace')
    except OSError:
        return True, True
    enabled = True
    can_step = True
    for raw in text.splitlines():
        line = raw.strip()
        if not line or line.startswith('#') or line.startswith('!'):
            continue
        key, sep, val = line.partition('=')
        if not sep:
            key, sep, val = line.partition(':')
        if not sep:
            continue
        k = key.strip()
        v = val.strip().lower()
        if k == 'disable-hardware-keyboard-shortcuts' and v == 'true':
            enabled = False
        elif k == 'shortcut.next-session':
            can_step = False
    return enabled, can_step


def _can_step_tabs():
    enabled, can_step = _termux_shortcuts_allowed()
    return enabled and can_step


def bring_termux_front():
    serial = local_device()
    if not serial:
        return False
    return bool(output(
        'adb', '-s', serial, 'shell',
        'am start --activity-reorder-to-front -n com.termux/.app.TermuxActivity >/dev/null 2>&1 && echo ok',
        timeout=2,
    ))


def jump(key, toast_on_missing=False):
    def current_index():
        return next((t['number'] for t in tabs() if t['key'] == key), None)

    index = current_index()
    if not index:
        if toast_on_missing:
            output('termux-toast', 'Tab closed. Refresh and try again.')
        raise ValueError('Tab closed. Refresh and try again.')
    shortcuts_ok, can_step = _termux_shortcuts_allowed()
    max_index = 18 if can_step else 9
    serial = local_device() if (shortcuts_ok and 1 <= index <= max_index) else None
    if serial:
        adb = ['adb', '-s', serial, 'shell']
        wait_cmd = (
            f'for i in 1 2 3 4 5 6 7 8 9 10 11 12; do '
            f'if {FOCUS} >/dev/null; then echo $i; exit 0; fi; '
            f'sleep 0.08; done'
        )
        focused = output(*adb, wait_cmd, timeout=2.5)
        if focused:
            # Android can report focus before Termux can receive shortcuts.
            time.sleep(0.14 if focused == '1' else 0.28)
            # Recheck both the tab number and focus just before dispatch.
            if current_index() == index:
                if index <= 9:
                    keys = f'input keycombination -t 65 KEYCODE_CTRL_LEFT KEYCODE_ALT_LEFT KEYCODE_{index}'
                else:
                    step = ' && sleep 0.04 && input keycombination -t 65 KEYCODE_CTRL_LEFT KEYCODE_ALT_LEFT KEYCODE_DPAD_DOWN'
                    keys = 'input keycombination -t 65 KEYCODE_CTRL_LEFT KEYCODE_ALT_LEFT KEYCODE_9' + step * (index - 9)
                cmd = f'if {FOCUS} >/dev/null; then {keys} && echo switched; fi'
                if output(*adb, cmd, timeout=5 if index > 9 else 4) == 'switched':
                    return
    number = current_index()
    fallback = f'Tap TABS and choose [{number}]' if number else 'Tab closed. Refresh and try again.'
    output('termux-toast', fallback)
