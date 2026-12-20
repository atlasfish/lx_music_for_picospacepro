"""Exercise two isolated LX Android clients against an unmodified official server.
Requires a running PICO-OS6.cmd instance, node, aapt and two fixture APKs.
All server data stays in the per-run scratch directory. No physical ADB devices.
"""
from pathlib import Path
import argparse, http.server, subprocess, os, time, json, threading, socket, secrets, sys, re, shutil

ROOT = Path(__file__).resolve().parents[2]
WORK = ROOT / 'xr/build/sync'
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('server', nargs='?', type=Path, default=ROOT.parent/'Logs/lx-references/sync-server')
parser.add_argument('--scope', help='10 hex characters, also baked into both disposable package IDs')
parser.add_argument('--extended', action='store_true', help='use new, uniquely scoped A/B probes')
parser.add_argument('--merge-choices', action='store_true', help='populate both new profiles and exercise the real merge choices')
parser.add_argument('--songs', type=int, default=512)
parser.add_argument('--hold-seconds', type=int, default=0, help='observe both clients after cold recovery')
parser.add_argument('--check-local', action='store_true', help='verify isolated upstream startup only, no ADB')
ARGS = parser.parse_args()
if ARGS.scope is not None and not re.fullmatch('[0-9a-f]{10}', ARGS.scope):
    parser.error('Invalid probe package scope')
if ARGS.extended and not ARGS.scope:
    parser.error('Extended fixtures must use the two fresh probe IDs produced by Test-Sync.ps1')
if ARGS.merge_choices and not ARGS.extended:
    parser.error('--merge-choices requires --extended')
if not 8 <= ARGS.songs <= 2048:
    parser.error('--songs must be 8 to 2048')
if not 0 <= ARGS.hold_seconds <= 86400 or ARGS.hold_seconds and not ARGS.extended:
    parser.error('--hold-seconds must be 0 to 86400, positive durations require --extended')
SERVER = ARGS.server.resolve()
RUN = ARGS.scope or secrets.token_hex(5)
OUT = WORK / RUN
if ARGS.scope and OUT.exists(): OUT=WORK/(RUN+'-retry-'+secrets.token_hex(3))
APKS = WORK / ('apks-'+RUN) if ARGS.scope else WORK
CODE = secrets.token_urlsafe(16)
SDK = Path(os.environ.get('ANDROID_HOME') or Path(os.environ['LOCALAPPDATA'])/'Android/Sdk')
ADB = [str(SDK/'platform-tools/adb.exe'),
       '-P', '5038', '-s', 'emulator-5580']
STATS = {'a': {}, 'b': {}}
ACTIONS = {'a': '', 'b': ''}
HOLDING = threading.Event()
HISTORY = []
PACKAGES = {r: 'cn.toside.music.mobile.xr.probe'+r+('.r'+RUN if ARGS.scope else '') for r in 'ab'}
REVERSE = []
PROCESSES = []
INSTALLED = set()
BOOT = {'a': 0, 'b': 0}
LAUNCH_ALLOWED = set()
STOPPED = set()
ERRORS = []
DUET = threading.Barrier(2, timeout=12)
INSTANCE = None
START = time.monotonic()
FLAGS = getattr(subprocess,'CREATE_NO_WINDOW',0)


def run(args, timeout=25, check=True):
    result = subprocess.run(args, capture_output=True, timeout=timeout, creationflags=FLAGS)
    if check and result.returncode:
        raise RuntimeError((result.stderr+result.stdout).decode('utf8','replace')[-400:])
    return result.stdout.decode('utf8','replace').strip()


def adb(*args, **kw):
    return run(ADB + list(args), **kw)


def available():
    with socket.socket() as sock:
        sock.bind(('127.0.0.1',0))
        return sock.getsockname()[1]


PORT=available()


class Fixture(http.server.BaseHTTPRequestHandler):
    def log_message(self,*args): pass
    def do_POST(self):
        try:
            size = int(self.headers.get('Content-Length', '0'))
        except ValueError:
            self.send_error(400)
            return
        if self.path != '/fixture' or not 1 <= size <= (131072 if ARGS.extended else 4096):
            self.send_error(400)
            return
        try:
            data = json.loads(self.rfile.read(size))
        except ValueError:
            self.send_error(400)
            return
        role = data.get('role') if isinstance(data,dict) else None
        if role not in ('a','b') or data.get('scope') != ARGS.scope:
            self.send_error(403)
            return
        if data.get('boot'):
            if role not in LAUNCH_ALLOWED or (BOOT[role] and not (
                    ARGS.extended and role=='b' and BOOT[role]==1 and role in STOPPED)):
                self.send_error(409)
                return
            LAUNCH_ALLOWED.remove(role)
            STOPPED.discard(role)
            BOOT[role]+=1
            reply = dict(run=RUN, launch=BOOT[role], extended=ARGS.extended, songs=ARGS.songs,
                         restore=BOOT[role]>1, mergeChoices=ARGS.merge_choices, holdSeconds=ARGS.hold_seconds)
            if BOOT[role]==1: reply['code']=CODE
        elif role in STOPPED or not BOOT[role] or (ARGS.scope and data.get('launch')!=BOOT[role]):
            self.send_error(409)
            return
        elif data.get('barrier')=='duet' and ARGS.extended and ACTIONS[role]=='duet':
            try:
                DUET.wait()
                reply={'go':True}
            except threading.BrokenBarrierError:
                reply={'go':False}
        else:
            data['stamp']=round(time.monotonic()-START,2)
            if 'failure' in data:
                ERRORS.append(str(data['failure']).replace(CODE,'[redacted]')[:140])
                data['failure']=ERRORS[-1]
            STATS[role] = data
            reply = {'action': ACTIONS[role], 'holding': HOLDING.is_set()}
        self.answer(reply)

    def answer(self,reply):
        content = json.dumps(reply).encode()
        self.send_response(200)
        self.send_header('Content-Type','application/json')
        self.send_header('Content-Length',str(len(content)))
        self.end_headers()
        try:
            self.wfile.write(content)
        except (ConnectionResetError,BrokenPipeError):
            # The restart test intentionally stops client B at a packet boundary.
            return


def stage_server():
    # The upstream binary unconditionally loads ../config.js. Stage unchanged
    # compiled JS in this run's directory and deliberately omit that file.
    metadata=json.loads((SERVER/'package.json').read_text(encoding='utf8'))
    if metadata.get('name')!='lx-music-sync-server' or metadata.get('version')!='2.1.2':
        raise RuntimeError('Expected lx-music-sync-server 2.1.2')
    if not (SERVER/'node_modules').is_dir() or not (SERVER/'server/index.js').is_file():
        raise RuntimeError('Official server is not built')
    OUT.mkdir(parents=True, exist_ok=False)
    runtime=OUT/'official'
    runtime.mkdir()
    for filename in ('index.js','package.json'):
        shutil.copyfile(SERVER/filename,runtime/filename)
    for js in (SERVER/'server').rglob('*.js'):
        dest=runtime/js.relative_to(SERVER)
        dest.parent.mkdir(parents=True,exist_ok=True)
        shutil.copyfile(js,dest)
    # Node resolves the mobile project's older dependencies before NODE_PATH.
    # Use the unmodified server's small set of locked runtime dependencies.
    lock=json.loads((SERVER/'package-lock.json').read_text(encoding='utf8'))
    for name,info in lock['packages'].items():
        if not name or info.get('dev') or info.get('devOptional'): continue
        if not re.fullmatch(r'node_modules/[\w-]+',name): raise RuntimeError('Unexpected server lockfile layout')
        package=SERVER/name
        actual=json.loads((package/'package.json').read_text(encoding='utf8'))
        if actual['version']!=info['version']: raise RuntimeError('Server dependency differs from lockfile: '+name)
        shutil.copytree(package,runtime/name,ignore=shutil.ignore_patterns('node_modules','.git'))
    (OUT/'fixture.json').write_text(json.dumps(dict(server=metadata['name'], version=metadata['version'],
        mode='extended' if ARGS.extended else 'legacy', count=ARGS.songs if ARGS.extended else 0,
        packages=PACKAGES, endpoint='loopback', mergeChoices=ARGS.merge_choices,
        holdSeconds=ARGS.hold_seconds, codeReusedOnClientRestart=False), indent=2),encoding='utf8')
    print('Server',metadata['name'],metadata['version'],'loopback only',flush=True)


def start_server():
    params={k:v for k,v in os.environ.items() if k.upper() in {'SYSTEMROOT','WINDIR','PATH','TEMP','TMP','COMSPEC'}}
    params.update(BIND_IP='127.0.0.1', PORT=str(PORT), DATA_PATH=str(OUT/'data'),
                  LOG_PATH=str(OUT/'logs'), LX_USER_isolated=CODE, NODE_ENV='production',
                  LIST_ADD_MUSIC_LOCATION_TYPE='top')
    # The official server prints its environment, including the password.
    process = subprocess.Popen(['node', str(OUT/'official/index.js')], cwd=OUT/'official',
                               env=params, stdout=subprocess.DEVNULL,
                               stderr=subprocess.DEVNULL, creationflags=FLAGS)
    PROCESSES.append(process)
    for _ in range(70):
        if process.poll() is not None: raise RuntimeError('Official server exited early')
        try:
            with socket.create_connection(('127.0.0.1',PORT),.25): return process
        except OSError: time.sleep(.15)
    raise RuntimeError('Server readiness timeout')


def mark(message, *, watch=None):
    entry=dict(phase=message,elapsed=round(time.monotonic()-START,2),**STATS)
    if watch:
        fields=('launch','connected','enabled','tick','stamp','pings','closes','playlist','songs',
                'order','crate','love','rules','playing','track','time')
        for role,row in watch.last.items():
            entry[role]={key:row[key] for key in fields if key in row}
        entry['hold']=watch.summary()
    HISTORY.append(entry)
    print(message, json.dumps([(v.get('connected'),v.get('status',''),
        len(v.get('songs',[])) if ARGS.extended else v.get('songs'),v.get('time')) for v in STATS.values()]),flush=True)
    (OUT/'evidence.json').write_text(json.dumps(HISTORY,indent=None if ARGS.extended else 2,
        ensure_ascii=False).replace(CODE,'[redacted]'),encoding='utf8')


def until(message, condition, timeout=36):
    end = time.monotonic()+timeout
    while time.monotonic() < end:
        if ERRORS:
            mark('client error')
            raise RuntimeError(ERRORS[-1])
        if condition(STATS['a'],STATS['b']):
            mark(message)
            return
        time.sleep(.3)
    mark('timeout: '+message)
    raise TimeoutError(message)


def matches(a,b,names,rules):
    return all(v.get('connected') and v.get('songs')==names and v.get('love')==['favorite']
               and len(v.get('rules',[]))==rules for v in (a,b)) and a['rules']==b['rules']


def instance():
    status=run([str(ROOT.parent/'PICO-OS6.cmd'),'status'])
    local=re.search(r'QEMU\s+(\d+)[^\n]*5038 emulator-5580\b',status)
    if not local: raise RuntimeError('PICO-OS6.cmd status mismatch')
    if INSTANCE and local.group(1)!=INSTANCE: raise RuntimeError('PICO instance changed')
    return local.group(1)


def launch_probe(role):
    pkg=PACKAGES[role]
    if role not in INSTALLED: raise RuntimeError('Fixture APK not installed by this run')
    LAUNCH_ALLOWED.add(role)
    adb('shell','am','start','-n',pkg+'/cn.toside.music.mobile.MainActivity')
    until(role+' authenticated',lambda a,b: STATS[role].get('connected'),70)


def foreground_a():
    # Bring back the existing singleTask Activity. No new boot or login allowed.
    instance()
    if 'a' not in INSTALLED or BOOT['a'] != 1:
        raise RuntimeError('Cannot foreground an unowned or inactive probe')
    pkg=PACKAGES['a']
    pid=adb('shell','pidof',pkg)
    if not pid.isdigit(): raise RuntimeError('A probe is not running')
    result=adb('shell','am','start','-W','-n',pkg+'/cn.toside.music.mobile.MainActivity')
    if 'Error:' in result or adb('shell','pidof',pkg)!=pid:
        raise RuntimeError('Unable to resume original A probe')


def stop_probe(role):
    if not ARGS.scope or role not in INSTALLED: raise RuntimeError('Not an owned test package')
    instance()
    pkg=PACKAGES[role]
    before=adb('shell','pidof',pkg,check=False)
    if not before.isdigit(): raise RuntimeError('Probe not running')
    adb('shell','am','force-stop',pkg)
    for _ in range(40):
        if not adb('shell','pidof',pkg,check=False): break
        time.sleep(.2)
    else: raise RuntimeError('Probe did not stop')
    STOPPED.add(role)
    STATS[role]={}
    mark(role+' probe process confirmed stopped')


def begin():
    global INSTANCE
    INSTANCE=instance()
    for role,pkg in PACKAGES.items():
        apk=APKS/(role+'.apk')
        metadata=run(['aapt','dump','badging',str(apk)])
        if "package: name='"+pkg+"'" not in metadata or not re.search(r"(?m)^native-code: 'arm64-v8a'\s*$",metadata):
            raise RuntimeError('Wrong APK identity or ABI')
        if ARGS.scope and adb('shell','pm','path',pkg,check=False):
            raise RuntimeError('Scoped profile already exists. Use a fresh scope.')
    existing=adb('reverse','--list')
    for local,target in [(29651,PORT),(29652,controller.server_port)]:
        port=f'tcp:{local}'
        if port in existing: raise RuntimeError('Port already in use: '+port)
        adb('reverse','--no-rebind',port,'tcp:'+str(target))
        REVERSE.append((port,'tcp:'+str(target)))
    for role,pkg in PACKAGES.items():
        apk=APKS/(role+'.apk')
        options=[] if ARGS.scope else ['-r']
        result=adb('install',*options,str(apk),timeout=140)
        if 'Success' not in result: raise RuntimeError(result)
        INSTALLED.add(role)
    testing=start_server()
    for role in PACKAGES: launch_probe(role)
    if ARGS.merge_choices:
        from sync_extended import initial_choices
        initial_choices(sys.modules[__name__])
    ACTIONS['a']='seed'
    until('A -> B list, favorite and dislike',lambda a,b: matches(a,b,['first'],1) and a.get('playing'))
    ACTIONS['b']='modify'
    until('B -> A rename, append and dislike',lambda a,b: matches(a,b,['first','second'],2) and a['playlist']==b['playlist']=='XR renamed')
    if ARGS.extended:
        from sync_extended import exercise
        exercise(sys.modules[__name__],testing)
    else: smoke(testing)
    ACTIONS.update(a='finish',b='finish')
    until('PASS',lambda a,b: a.get('stopped') and b.get('stopped'),12)


def smoke(testing):
    t=STATS['a']['time']
    testing.terminate()
    testing.wait(timeout=12)
    until('both sockets offline',lambda a,b: not a.get('connected') and not b.get('connected'),48)
    ACTIONS['a']='offline'
    until('offline mutation isolated',lambda a,b: a.get('songs')==['first','second','offline'] and b.get('songs')==['first','second'])
    time.sleep(2.5)
    start_server()
    # Official 2.1.2 default: list.addMusicLocationType=top for snapshot merges.
    until('reconnected with offline edit',lambda a,b: matches(a,b,['offline','first','second'],2),90)
    ACTIONS['b']='remove'
    until('post-reconnect B -> A removal',lambda a,b: matches(a,b,['offline','second'],2))
    if STATS['a']['time'] <= t or STATS['a']['track']!='local__lx_xr_coast': raise RuntimeError('Playback discontinuity')
    ACTIONS['b']='unlink'
    until('B manually disconnected',lambda a,b: not b.get('connected') and 'unlink' in b.get('done',[]))
    ACTIONS['a']='local'
    until('disabled sync does not propagate',lambda a,b: a.get('songs')==['offline','second','isolated'] and b.get('songs')==['offline','second'])
    time.sleep(2)
    if STATS['b']['songs']!=['offline','second']:raise RuntimeError('Disabled client still received updates')


def cleanup_device():
    if not INSTANCE or not (INSTALLED or REVERSE): return
    instance()
    mappings=[line.split()[-2:] for line in adb('reverse','--list').splitlines()]
    for local,target in REVERSE:
        if [local,target] in mappings: adb('reverse','--remove',local,check=False)
    for role in sorted(INSTALLED):
        pkg=PACKAGES[role]
        pid=adb('shell','pidof',pkg,check=False)
        if pid and pid.isdigit():
            logs=adb('logcat','-d','--pid='+pid,'-v','brief','ReactNativeJS:I','LXRoom:I','AndroidRuntime:E','*:S',check=False)
            selected=[line[:180] for line in logs.splitlines() if 'LX test' in line or 'LX fixture' in line or 'PROBE' in line or 'Error:' in line or 'Exception' in line]
            for line in selected[-10:]: print(line.replace(CODE,'[redacted]'))
            adb('shell','am','force-stop',pkg,check=False)
        if ARGS.scope:
            # Scoped packages were absent at preflight, and install did not
            # allow a replacement. Never uninstall legacy or Lab packages.
            if 'Success' not in adb('uninstall', pkg, timeout=65):
                raise RuntimeError('Could not remove disposable probe '+pkg)


if __name__=='__main__':
    stage_server()
    controller=http.server.ThreadingHTTPServer(('127.0.0.1',0),Fixture)
    threading.Thread(target=controller.serve_forever,daemon=True).start()
    if not ARGS.check_local: print('Fixture',RUN,'evidence',OUT/'evidence.json',flush=True)
    try:
        if ARGS.check_local:
            local=start_server()
            local.terminate()
            local.wait(timeout=12)
            start_server()
            print('Local server and isolated restart OK. No device used.')
        else:
            begin()
    finally:
        ACTIONS.update(a='finish',b='finish')
        if INSTALLED: time.sleep(1.1)
        for process in PROCESSES:
            if process.poll() is None:
                process.terminate()
                process.wait(timeout=12)
        controller.shutdown()
        controller.server_close()
        cleanup_device()
    if ARGS.extended and not ARGS.check_local:
        from sync_audit import audit
        summary=audit(OUT)
        (OUT/'audit.json').write_text(json.dumps(summary,indent=2),encoding='utf8')
        print('Verified synthetic snapshots and cold recovery',OUT/'audit.json')
