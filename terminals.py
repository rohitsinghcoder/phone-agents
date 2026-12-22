"""List live Termux tabs and tmux sessions without reading terminal contents."""
from pathlib import Path
import hashlib
import os
import re
import stat
import subprocess as sp
import time

STATE = Path(__file__).resolve().parent / 'run'
ADB = ['adb', '-s', '127.0.0.1:5555']


def output(*argv, timeout=2):
    try:
        p = sp.run(argv, capture_output=True, text=True, timeout=timeout)
        return p.stdout.strip() if p.returncode == 0 else ''
    except (OSError, sp.TimeoutExpired, UnicodeError):
        return ''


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
                                     title.split('(', 1)[1])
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
    folders = {Path(os.environ['TMUX_TMPDIR']), Path(os.environ['TMPDIR'])}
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
        linked=next((row for row in items if row['tty'] in ttys),None)
        managed=path.name=='phone-agents'
        label=labels.get(name,name) if managed else name
        if linked:
            linked['title']=label
            linked['folder']='tmux' if not managed or name=='agy' else 'Background service'
        mux.append(dict(key=key,title=label,tab=linked['key'] if linked else '',
                        number=linked['number'] if linked else 0,server=path.name))
    saved=STATE/'favorite'
    pin=saved.read_text().strip() if saved.exists() else ''
    if pin not in [t['key'] for t in items]:
        pin=next((t['key'] for t in items if t['title']=='Codex CLI'),'')
    return dict(tabs=items,mux=mux,pin=pin)


def attach(key):
    for identifier,path,sid,_,_ in servers():
        if key==identifier:
            os.execvp('tmux',['tmux','-N','-S',str(path),'attach-session','-t',sid])
    raise ValueError('Session ended. Refresh the list.')


def jump(key):
    # Never type into another app or a shell. Only dispatch Termux's tab shortcut.
    index=next((t['number'] for t in tabs() if t['key']==key),None)
    if not index:
        raise ValueError('Tab closed. Refresh and try again.')
    if index<=9 and output(*ADB,'get-state',timeout=1)=='device':
        for _ in range(10):
            if output(*ADB,'shell','dumpsys window | grep mCurrentFocus | grep -F com.termux/com.termux.app.TermuxActivity'):
                break
            time.sleep(.12)
        else:
            return
        if not any(t['key']==key and t['number']==index for t in tabs()):
            return
        cmd=('if dumpsys window | grep mCurrentFocus | grep -qF com.termux/com.termux.app.TermuxActivity; '
             f'then input keycombination -t 65 KEYCODE_CTRL_LEFT KEYCODE_ALT_LEFT KEYCODE_{index}; fi')
        output(*ADB,'shell',cmd)
    else:
        output('termux-toast',f'Tap TABS and choose [{index}]')
