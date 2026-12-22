"""List live Termux tabs and tmux sessions without reading terminal contents."""
from pathlib import Path
import hashlib
import os
import re
import stat
import subprocess as sp
import time

STATE = Path(__file__).resolve().parent / 'run'
DEFAULT_ADB = '127.0.0.1:5555'
FOCUS = ('dumpsys window displays | grep mCurrentFocus | '
         'grep -F com.termux/com.termux.app.TermuxActivity')


def output(*argv, timeout=2):
    try:
        p = sp.run(argv, capture_output=True, text=True, timeout=timeout)
        return p.stdout.strip() if p.returncode == 0 else ''
    except (OSError, sp.TimeoutExpired, UnicodeError):
        return ''


def process_title(item, title):
    if title not in ('current', 'node', 'nodejs'):
        return title
    try:
        # Only match executable/script paths. Never display command arguments.
        with (item / 'cmdline').open('rb') as stream:
            argv = stream.read(1024).split(b'\0', 2)
    except OSError:
        return title
    exe = Path(os.fsdecode(argv[0]))
    if exe.name == 'claude' or exe.parts[-2:] == ('claude-code-termux', 'current'):
        return 'claude'
    if title in ('node', 'nodejs') and len(argv) > 1:
        script = Path(os.fsdecode(argv[1]))
        if script.name == 'claude' or script.parts[-3:] == ('@anthropic-ai', 'claude-code', 'cli.js'):
            return 'claude'
    return title


def processes():
    table = {}
    for item in Path('/proc').iterdir():
        if not item.name.isdigit():
            continue
        try:
            raw = (item/'stat').read_text()
            title, fields = raw.rsplit(')', 1)
            f = fields.split()
            if f[0] == 'Z' or f[4] == '0':
                continue
            table[int(item.name)] = (int(f[1]), int(f[3]), int(f[4]), int(f[19]),
                                     process_title(item, title.split('(', 1)[1]))
        except (OSError, ValueError, IndexError):
            continue
    return table


def tabs():
    parent = int(os.getenv('TERMUX_APP_PID') or '0')
    procs = processes()
    roots = sorted((start,pid,tty,cmd) for pid,(pp,sid,tty,start,cmd) in procs.items()
                   if parent and pp == parent and sid == pid)
    result = []
    for index,(start,pid,tty,cmd) in enumerate(roots,1):
        members = {title for _,sid,term,_,title in procs.values() if term==tty and sid==pid}
        title = next((label for name,label in [('codex','Codex CLI'),('agy','Antigravity'),
                      ('claude','Claude Code'),('tmux: client','tmux')] if name in members),cmd)
        try:
            cwd = (Path('/proc')/str(pid)/'cwd').resolve(strict=True)
            folder = '~' if cwd == Path.home() else cwd.name
        except OSError:
            folder = 'Termux'
        result.append(dict(key=f'{pid}-{start}',number=index,title=title,folder=folder,
                           tty=f'/dev/pts/{os.minor(tty)}',pid=pid))
    return result


def servers():
    prefix = Path(os.getenv('PREFIX') or '/data/data/com.termux/files/usr')
    folders = {Path(os.getenv('TMUX_TMPDIR') or prefix / 'var/run'),
               Path(os.getenv('TMPDIR') or prefix / 'tmp')}
    for folder in folders:
        for path in sorted((folder / ('tmux-'+str(os.getuid()))).glob('*')):
            try:
                info=path.lstat()
                if info.st_uid != os.getuid() or not stat.S_ISSOCK(info.st_mode):
                    continue
            except OSError:
                continue
            args = ['tmux','-N','-S',str(path)]
            entries = output(*args,'list-sessions','-F','#{session_id} #{session_name}')
            if not entries:
                continue
            clients = output(*args,'list-clients','-F','#{session_id} #{client_tty}')
            for line in entries.splitlines():
                sid,_,name=line.partition(' ')
                if not re.fullmatch(r'\$\d+',sid) or not name:
                    continue
                key=hashlib.sha256(f'{path}/{info.st_ino}/{sid}'.encode()).hexdigest()[:16]
                ttys=[c.split(' ',1)[1] for c in clients.splitlines() if c.startswith(sid+' ')]
                yield key,path,sid,name,ttys


def listing():
    items=tabs()
    mux=[]
    labels={'agy':'Antigravity','codex':'Codex host','claude':'Claude Code host'}
    for key,path,sid,name,ttys in servers():
        attached = [row for row in items if row['tty'] in ttys]
        managed=path.name=='phone-agents'
        label=labels.get(name,name) if managed else name
        for row in attached:
            row['title'] = label
            row['folder'] = 'tmux' if not managed or name == 'agy' else 'Background service'
        linked = attached[0] if attached else None
        mux.append(dict(key=key,title=label,tab=linked['key'] if linked else '',
                        number=linked['number'] if linked else 0,server=path.name))
    saved=STATE/'favorite'
    pin=saved.read_text().strip() if saved.exists() else ''
    if pin == 'none':
        pin = ''
    elif pin not in [t['key'] for t in items]:
        pin=next((t['key'] for t in items if t['title']=='Codex CLI'),'')
    return dict(tabs=items,mux=mux,pin=pin)


def attach(key):
    for identifier,path,sid,_,_ in servers():
        if key==identifier:
            os.execvp('tmux',['tmux','-N','-S',str(path),'attach-session','-t',sid])
    raise ValueError('Session ended. Refresh the list.')


def local_device():
    devices = set(re.findall(r'^127[.]0[.]0[.]1:[0-9]+(?=\s+device(?:\s|$))',
                             output('adb', 'devices', timeout=1), re.MULTILINE))
    if DEFAULT_ADB in devices:
        return DEFAULT_ADB
    return devices.pop() if len(devices) == 1 else None


def jump(key):
    def current_index():
        return next((t['number'] for t in tabs() if t['key'] == key), None)

    index = current_index()
    if not index:
        raise ValueError('Tab closed. Refresh and try again.')
    serial = local_device() if index <= 9 else None
    if serial:
        adb = ['adb', '-s', serial, 'shell']
        for _ in range(10):
            if output(*adb, FOCUS):
                # Android can report focus before Termux can receive shortcuts.
                time.sleep(.35)
                # Recheck both the tab number and focus just before dispatch.
                if current_index() == index:
                    cmd = (f'if {FOCUS} >/dev/null; then '
                           f'input keycombination -t 65 KEYCODE_CTRL_LEFT KEYCODE_ALT_LEFT '
                           f'KEYCODE_{index} && echo switched; fi')
                    if output(*adb, cmd) == 'switched':
                        return
                break
            time.sleep(.12)
    number = current_index()
    fallback = f'Tap TABS and choose [{number}]' if number else 'Tab closed. Refresh and try again.'
    output('termux-toast', fallback)
