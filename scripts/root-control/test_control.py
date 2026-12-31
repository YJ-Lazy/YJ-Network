"""Exercise yjctl against a private Linux socket and synthetic Android process records.
No Root, Android device, real daemon, routing rules or network connections required.
"""
from pathlib import Path
import json
import os
import socket
import subprocess
import tempfile
import threading
import unittest
from contextlib import contextmanager

@contextmanager
def pair():
    sockets = socket.socketpair() + socket.socketpair()
    try:
        for sock in sockets:
            sock.settimeout(3)
        yield sockets
    finally:
        for sock in sockets:
            sock.close()


BASE = Path(__file__).resolve().parent
SESSION = "44faf765-4e67-4549-9e1a-507571bfc032"
EXE = "/data/app/~~old==/com.yjlazy.singbox-abcdef==/lib/arm64/libasteriskd.so"
CONFIG = "/data/user/0/com.yjlazy.singbox/files/syj-root/session-" + SESSION + "/asteriskd.json"
PID = os.getpid()
TOKEN = f"{PID}.{SESSION}"


class TestControl(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.work = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.work.cleanup)
        cls.path = Path(cls.work.name)
        source = (BASE / "yjctl.c").read_text()
        # Keep the real credential PID, request/response framing and peer checks.
        # The fixture runs under the local test runner account, never as Android Root.
        # Pass only anonymous test socket pairs to the fixture. There is no
        # connection to any daemon, including on a developer's rooted device.
        source = source[:source.index('static int channel(void)')] + """
static int channel(void) {
    static int count = 0;
    const char *fd = getenv(count++ == 0 ? "FIRST_FD" : count == 2 ? "SECOND_FD" : "NONE_FD");
    return fd ? atoi(fd) : -2;
}
""" + source[source.index('static int request('):]
        for old, new in (
                         ('"/proc/%d/', '"' + str(cls.path) + '/%d/'),
                         ('geteuid() != 0', 'geteuid() != getuid()'),
                         ('cred.uid != 0', 'cred.uid != getuid()')):
            assert old in source
            source = source.replace(old, new)
        source = source.replace('opendir("/proc")', f'opendir("{cls.path}")')
        source = source.replace('(void)kill(targets[i].pid, SIGTERM)', '(void)puts("term")')
        source = source.replace('(void)kill(targets[i].pid, SIGKILL)', f'(void)unlink("{cls.path / str(PID)}/exe")')
        assert "kill(" not in source
        source = source.replace("usleep(100000)", "usleep(10)")
        meter = (BASE / 'meter.h').read_text()
        meter = meter[:meter.index('static int meter_socket(')] + """
static int meter_socket(void) {
    const char *fd = getenv("METER_FD");
    return fd ? atoi(fd) : -1;
}
""" + meter[meter.index('static int meter_peer('):]
        meter = meter.replace('cred.uid >= 10000 && cred.uid < 100000', 'cred.uid == getuid()')
        meter = meter.replace('lstat(APP_DATA, &dir)', 'lstat("' + str(cls.path) + '", &dir)')
        meter = meter.replace('dir.st_uid == cred.uid', 'dir.st_uid == cred.uid && !getenv("WRONG_APP")')
        source = source.replace('#include "meter.h"', meter)
        cls.tool = cls.path / 'tool'
        cls.proc = cls.path / str(PID)
        cls.proc.mkdir()
        subprocess.run(['cc','-std=c11','-Wall','-Wextra','-Werror','-O2','-x','c','-','-o',str(cls.tool)],
                       input=source, text=True, check=True)

    def test_force(self):
        (self.proc / "status").write_text("Uid: 10000 0 0 0\n")
        (self.proc / "stat").write_text("1 (a b) S " + "0 " * 18 + "123 0\n")
        def force(**env):
            r = subprocess.run([self.tool, "force-stop", "CONFIRM"], env=env,
                               text=True, capture_output=True)
            return r.returncode, r.stdout.splitlines()
        self.fixture(exe="/system/bin/mihomo")
        self.assertEqual(force(), (1, ["no_match"]))
        self.fixture(deleted=True)
        self.assertEqual(force(), (0, ["term", "closed"]))
        core = EXE.replace('libasteriskd.so', 'libsing-box.so')
        config = CONFIG.replace('asteriskd.json', 'config.json')
        def orphan(exe=core, path=config, extra=()):
            self.fixture(exe=exe, deleted=True)
            argv = [exe, 'run', '--disable-color', '-D', '/data/user/0/com.yjlazy.singbox/files',
                    '-c', path, *extra]
            (self.proc / 'cmdline').write_bytes(('\0'.join(argv) + '\0').encode())
        orphan()
        self.assertEqual(force(), (0, ["term", "closed"]))
        orphan(core.replace('singbox-', 'other-'), config.replace('singbox/', 'other/'))
        self.assertEqual(force(), (1, ["no_match"]))
        orphan(path=config.replace('syj-root/', 'other/'))
        self.assertEqual(force(), (1, ["no_match"]))
        orphan(extra=['--unexpected'])
        self.assertEqual(force(), (1, ["no_match"]))
        orphan()
        (self.proc / 'status').write_text("Uid: 10234 10234 10234 10234\n")
        self.assertEqual(force(), (1, ["no_match"]))
        (self.proc / 'status').write_text("Uid: 10000 0 0 0\n")
        self.fixture(action="monitor")
        self.assertEqual(force(FIRST_FD="0"), (1, ["term", "unknown"]))

    def fixture(self, exe=EXE, config=CONFIG, action="start", deleted=False):
        link = self.proc / 'exe'
        link.unlink(missing_ok=True)
        link.symlink_to(exe + (' (deleted)' if deleted else ''))
        (self.proc / 'cmdline').write_bytes(('\0'.join([exe, action, '--config', config]) + '\0').encode())

    def call(self, *args, mode="tproxy", phase="running", code="ok", pid=PID, owner="asteriskbox",
             change=False, failure=False, bad_protocol=False, meter=None, wrong_app=False, lingering=False):
        seen, errors = [], []
        with pair() as sockets, pair() as telemetry:
            def serve():
                try:
                    for client in (sockets[0], sockets[2]):
                        with client:
                            data = client.recv(1024)
                            if not data:
                                break
                            self.assertTrue(data.endswith(b'\n'))
                            msg = json.loads(data)
                            method = msg["method"]
                            seen.append(method)
                            self.assertEqual(msg,dict(protocolVersion=2, requestId=method,method=method,params={}))
                            stopping = method == 'shutdown'
                            snapshot = dict(phase='stopped' if stopping else phase, owner=owner,coreType='sing-box',
                                            mode=mode, supervisorPid=pid, corePid=None)
                            result = dict(code="stop_failed" if stopping and failure else code, snapshot=snapshot,message=None)
                            answer = dict(protocolVersion=1 if bad_protocol else 2, requestId=method,result=result)
                            if change:
                                self.fixture(config=CONFIG.replace("44fa","66fa"))
                            if stopping and not failure and not lingering:
                                (self.proc / "exe").unlink()
                            client.sendall((json.dumps(answer,separators=(',',':'))+'\n').encode())
                            if stopping and args[0] == "force-stop" and not failure and not lingering:
                                (self.proc / "stat").unlink(missing_ok=True)
                            if stopping or (args[-1] != TOKEN and args[0] != "force-stop"):
                                break
                except Exception as e:
                    errors.append(e)
            t=threading.Thread(target=serve)
            t.start()
            fds = (sockets[1].fileno(), sockets[3].fileno())
            for client in (sockets[1],sockets[3]):
                client.setblocking(True)
            env = dict(os.environ, FIRST_FD=str(fds[0]), SECOND_FD=str(fds[1]))
            if meter is not None:
                if meter:
                    telemetry[0].sendall(meter.encode())
                telemetry[0].shutdown(socket.SHUT_WR)
                telemetry[1].setblocking(True)
                fds += (telemetry[1].fileno(),)
                env['METER_FD'] = str(fds[-1])
                if wrong_app:
                    env['WRONG_APP'] = '1'
            proc=subprocess.run([self.tool,*args],capture_output=True,text=True,timeout=6,env=env,pass_fds=fds)
            sockets[1].close()
            sockets[3].close()
            t.join(4)
            self.assertFalse(t.is_alive())
            self.assertFalse(errors,errors)
            return proc.returncode,proc.stdout.strip(),seen

    def test_unlinked_supervisor_emergency_rpc(self):
        self.fixture(exe="/unresolved/old-install/libasteriskd.so", deleted=True)
        (self.proc / "stat").write_text("1 (a b) S " + "0 " * 18 + "123 0\n")
        self.assertEqual(self.call('status'), (2, 'unverified', []))
        for kw in ({'owner':'other'}, {'pid':PID+1}, {'bad_protocol':True}):
            self.assertEqual(self.call('force-stop','CONFIRM',**kw), (1,'status_denied',['status']))
        self.assertEqual(self.call('force-stop','CONFIRM',failure=True),
                         (1,'shutdown_failed',['status','shutdown']))
        self.assertEqual(self.call('force-stop','CONFIRM'), (0,'closed',['status','shutdown']))

    def test_meter_binding_and_totals(self):
        self.fixture()
        data = f"v1 tproxy {SESSION} 3665 1 ok 1536 4096 1048576 2097152 3 2 4194304\n"
        self.assertEqual(self.call('live', meter=data),
                         (0, f'active tproxy running {TOKEN}\nmeter tproxy 3665 ok 1536 4096 1048576 2097152 3 2 4194304', ['status']))
        code, summary, seen = self.call('card', meter=data)
        self.assertEqual((code, seen), (0, ['status']))
        self.assertIn('01:01:05', summary)
        self.assertIn('已用 3.00 MiB', summary)
        self.assertIn('↑ 1.50 KiB/s', summary)
        self.assertNotIn(SESSION, summary)
        self.assertNotIn('meter', self.call('live', meter=data, phase='paused')[1])
        self.assertIn('定时待机', self.call('card', meter=data, phase='stopped')[1])
        self.assertEqual(self.call('status', meter=data), (0, f'active tproxy running {TOKEN}', ['status']))

    def test_bad_samples_cannot_change_verified_state(self):
        self.fixture()
        data = f"v1 tproxy {SESSION} 1 1 ok 1 2 3 4 5 6 7\n"
        for bad in (data.replace(SESSION, 'local'), data.replace('44fa', '44fb'), data.replace('tproxy', 'tun'),
                    data.replace('v1', 'v2'), data.rstrip(), data+'malformed\n', data.replace('ok', 'ok\0'),
                    data.replace('ok', 'ok 8'), data.replace('ok', 'ok;'), data.replace('ok 1', 'ok -1'),
                    data.replace('ok 1', 'ok 9223372036854775808'), 'x'*260, ''):
            self.assertEqual(self.call('live',meter=bad), (0, f'active tproxy running {TOKEN}', ['status']))
        self.assertEqual(self.call('live',meter=data,wrong_app=True),
                         (0, f'active tproxy running {TOKEN}', ['status']))
        self.fixture(exe='/data/local/tmp/other')
        self.assertEqual(self.call('live',meter=data), (2, 'unverified', []))

    def test_local_meter_never_grants_root_control(self):
        def local(text, command='live'):
            with pair() as (server, client, _, _unused):
                server.sendall(text.encode())
                server.shutdown(socket.SHUT_WR)
                client.setblocking(True)
                fd=client.fileno()
                p=subprocess.run([self.tool,command], capture_output=True, text=True, timeout=3,
                                 env={'METER_FD':str(fd)}, pass_fds=(fd,))
                return p.returncode, p.stdout.strip()
        self.assertEqual(local("v1 vpn local 100 1 pending\n"),(0,'idle\nmeter vpn 100 pending'))
        self.assertEqual(local("v1 proxy local 101 1 off 0 0 0 0 1 2 3\n"),(0,'idle\nmeter proxy 101 off 0 0 0 0 1 2 3'))
        self.assertEqual(local("v1 tun local 1 1 pending\n"),(0,'idle'))
        self.assertEqual(local(f"v1 tun {SESSION} 1 1 pending\n"),(0,'idle'))
        self.assertEqual(local("v1 vpn local 102 0 pending\n",'card'),(10,'VPN · 运行中 · 熄屏暂停刷新流量'))
        self.assertEqual(local("v1 vpn local 102 1 pending\n",'card')[0],11)

    def test_idle(self):
        proc=subprocess.run([self.tool,'status'],capture_output=True,text=True,check=True,env={})
        self.assertEqual('idle',proc.stdout.strip())

    def test_listener_closes_before_supervisor(self):
        self.fixture()
        self.assertEqual(self.call('stop', TOKEN, lingering=True),
                         (1, 'unknown', ['status', 'shutdown']))

    def test_modes_and_monitor(self):
        for mode in ('tun','tproxy','bpf2socks','tun2socks','ebpf'):
            for phase in ('running','paused','stopped'):
                self.fixture(action='monitor' if phase!='running' else 'start')
                self.assertEqual(self.call('status',mode=mode,phase=phase),
                                 (0,f'active {mode} {phase} {TOKEN}',['status']))
                self.assertEqual(self.call('stop',TOKEN,mode=mode,phase=phase),
                                 (0,'closed',['status','shutdown']))

    def test_other_asteriskbox_package_is_recognized(self):
        package = "org.example.asteriskbox"
        exe = f"/data/app/~~random==/{package}-release==/lib/arm64/libasteriskd.so"
        config = f"/data/user/0/{package}/files/asteriskbox/session-{SESSION}/asteriskd.json"
        self.fixture(exe=exe, config=config)
        self.assertEqual(self.call('status'), (0, f'active tproxy running {TOKEN}', ['status']))
        self.fixture(exe=exe, config=CONFIG)
        self.assertEqual(self.call('status'), (2, 'unverified', []))

    def test_replaced_apk(self):
        self.fixture(deleted=True)
        self.assertEqual(self.call('stop',TOKEN),(0,'closed',['status','shutdown']))

    def test_reject_unrelated(self):
        for kw in ({'exe':EXE.replace('singbox-', 'other-')}, {'exe':'/data/local/tmp/libasteriskd.so'},
                   {'config':CONFIG.replace('/0/', '/10/')},{'config':CONFIG.replace('/files/', '/else/')},
                   {'config':CONFIG.replace(SESSION,'invalid')},{'action':'boot'}):
            self.fixture(**kw)
            self.assertEqual(self.call('stop',TOKEN),(2,'unverified',[]))

    def test_bad_status(self):
        self.fixture()
        for kw in ({'pid':PID+1}, {'mode':'vpn'}, {'owner':'other'}, {'code':'not_running'},
                   {'phase':'mystery'}, {'bad_protocol':True}):
            self.assertEqual(self.call('status',**kw),(1,'unknown',['status']))

    def test_replacement_between_checks(self):
        self.fixture()
        self.assertEqual(self.call('stop',TOKEN+'1'),(3,'changed',['status']))
        self.assertEqual(self.call('stop',TOKEN,change=True),(3,'changed',['status']))

    def test_incomplete_cleanup_is_not_success(self):
        self.fixture()
        self.assertEqual(self.call('stop',TOKEN,failure=True),(1,'unknown',['status','shutdown']))


if __name__ == '__main__':
    unittest.main()
