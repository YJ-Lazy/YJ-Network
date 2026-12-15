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
        cls.tool = cls.path / 'tool'
        cls.proc = cls.path / str(PID)
        cls.proc.mkdir()
        subprocess.run(['cc','-std=c11','-Wall','-Wextra','-Werror','-O2','-x','c','-','-o',str(cls.tool)],
                       input=source, text=True, check=True)

    def fixture(self, exe=EXE, config=CONFIG, action="start", deleted=False):
        link = self.proc / 'exe'
        link.unlink(missing_ok=True)
        link.symlink_to(exe + (' (deleted)' if deleted else ''))
        (self.proc / 'cmdline').write_bytes(('\0'.join([exe, action, '--config', config]) + '\0').encode())

    def call(self, *args, mode="tproxy", phase="running", code="ok", pid=PID, owner="asteriskbox",
             change=False, failure=False, bad_protocol=False):
        seen, errors = [], []
        with pair() as sockets:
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
                            client.sendall((json.dumps(answer,separators=(',',':'))+'\n').encode())
                            if stopping or args[-1] != TOKEN:
                                break
                except Exception as e:
                    errors.append(e)
            t=threading.Thread(target=serve)
            t.start()
            fds = (sockets[1].fileno(), sockets[3].fileno())
            for client in (sockets[1],sockets[3]):
                client.setblocking(True)
            env = dict(os.environ, FIRST_FD=str(fds[0]), SECOND_FD=str(fds[1]))
            proc=subprocess.run([self.tool,*args],capture_output=True,text=True,timeout=6,env=env,pass_fds=fds)
            sockets[1].close()
            sockets[3].close()
            t.join(4)
            self.assertFalse(t.is_alive())
            self.assertFalse(errors,errors)
            return proc.returncode,proc.stdout.strip(),seen

    def test_idle(self):
        proc=subprocess.run([self.tool,'status'],capture_output=True,text=True,check=True,env={})
        self.assertEqual('idle',proc.stdout.strip())

    def test_modes_and_monitor(self):
        for mode in ('tun','tproxy','bpf2socks','tun2socks','ebpf'):
            for phase in ('running','paused','stopped'):
                self.fixture(action='monitor' if phase!='running' else 'start')
                self.assertEqual(self.call('status',mode=mode,phase=phase),
                                 (0,f'active {mode} {phase} {TOKEN}',['status']))
                self.assertEqual(self.call('stop',TOKEN,mode=mode,phase=phase),
                                 (0,'closed',['status','shutdown']))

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
