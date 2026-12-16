"""Run the shipped script with isolated command doubles, never real network commands."""
from pathlib import Path
import unittest
import tempfile
import subprocess
import shutil

GUARD = Path(__file__).resolve().parents[2] / 'app/src/main/assets/yj-route-guard.sh'
SESSION = '12345678-aaaa-bbbb-cccc-123456789012'
SID = '42.' + SESSION


class GuardTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.work = Path(temp.name)
        self.bin = self.work / 'bin'
        self.bin.mkdir()
        for tool in 'cat mkdir chmod rm grep sed sha256sum head wc cmp mv tail cut cp'.split():
            (self.bin / tool).symlink_to(shutil.which(tool))
        for name, script in {
            'ctl': 'cat "$D/status"',
            'pidof': 'exit 1',
            'id': 'echo 0',
            'iptables': '[ ! -f "$D/broken" ] || exit 1; cat "$D/ipt.$4"',
            'ip6tables': 'exit 0',
            'iptables-restore': 'cat >> "$D/removed"; : > "$D/ipt.mangle"',
            'ip': '''
                if [ "$1" = -4 ]; then
                    if [ "$3" = show ]; then cat "$D/$2"
                    else echo "$@" >> "$D/removed"; : > "$D/$2"; fi
                fi''',
        }.items():
            f = self.bin / name
            f.write_text('#!/bin/sh\nD=' + temp.name + '\n' + script + '\n')
            f.chmod(0o700)
        self.script = self.work / 'test.sh'
        self.script.write_text(GUARD.read_text().replace('/system/bin:/system/xbin', str(self.bin))
            .replace('/data/adb/yj-network-routes', temp.name + '/ledger')
            .replace('/sys/class/net/syj0', temp.name + '/syj0')
            .replace('/proc/sys/kernel/random/boot_id', temp.name + '/boot'))
        for n in ['ipt.mangle', 'ipt.filter', 'ipt.nat', 'rule', 'route']:
            (self.work/n).write_text('')
        (self.work/'boot').write_text('abcd')
        (self.work/'status').write_text('idle')

    def run_guard(self, action, *args, ok=True):
        job = subprocess.run(['/bin/sh', self.script, action, self.bin/'ctl', *args],
                             text=True, capture_output=True, timeout=4)
        self.assertEqual(job.returncode == 0, ok, job)
        return job.stdout.strip()

    def setup_session(self, mode='tproxy'):
        self.run_guard('begin',SESSION)
        (self.work/'status').write_text('active ' + mode + ' running ' + SID)
        if mode == 'tproxy':
            (self.work/'ipt.mangle').write_text(
                '-N ASTERISK_TPROXY_PREROUTING\n-N ASTERISK_TPROXY_OUTPUT\n'
                '-A OUTPUT -j ASTERISK_TPROXY_OUTPUT\n'
                '-A ASTERISK_TPROXY_PREROUTING -p tcp -j TPROXY --on-port 53211 --on-ip 127.0.0.1\n'
                '-A OUTPUT -j OTHER\n')
            (self.work/'rule').write_text('14599: from all fwmark 0x20000000/0x60000000 lookup 160\n'
                                         '14599: from all lookup 51\n')
            (self.work/'route').write_text('local default dev lo scope host\n')
        else:
            (self.work/'syj0').touch()
            (self.work/'ipt.mangle').write_text(
                '-N sing-box-output-mark\n-A OUTPUT -j sing-box-output-mark\n-A OUTPUT -j sing-box-foreign\n')
        self.run_guard('record', SESSION, '53211')
        self.assertTrue(self.run_guard('audit').startswith('matched '))
        (self.work/'status').write_text('idle')
        (self.work/'syj0').unlink(missing_ok=True)
        state = self.run_guard('audit').split()
        self.assertEqual(state[0], 'residue')
        return state[-1]

    def test_exact_repair(self):
        key = self.setup_session()
        self.assertEqual(self.run_guard('clean',key), 'cleaned')
        removed = (self.work/'removed').read_text()
        self.assertIn('rule del pref 14599 from all fwmark 0x20000000/0x60000000 lookup 160',removed)
        self.assertIn('route del local default dev lo table 160',removed)
        self.assertNotIn('OTHER',removed)
        self.assertNotIn('lookup 51',removed)
        self.run_guard('clean',key,ok=False)

    def test_ended_session_cannot_be_replayed(self):
        key = self.setup_session()
        saved = [(path, path.read_text()) for path in [self.work/'ipt.mangle', self.work/'rule']]
        for path, _ in saved:
            path.write_text('')
        self.assertTrue(self.run_guard('audit').startswith('empty '))
        for path, data in saved:
            path.write_text(data)
        self.run_guard('clean',key,ok=False)
        self.assertFalse((self.work/'removed').exists())

    def test_tun(self):
        self.run_guard('clean',self.setup_session('tun'))
        self.assertNotIn('foreign',(self.work/'removed').read_text())

    def test_changed_or_busy(self):
        key = self.setup_session()
        self.run_guard('clean','a'*64,ok=False)
        (self.work/'status').write_text('active tproxy running '+SID)
        self.run_guard('clean',key,ok=False)
        (self.work/'status').write_text('idle')
        (self.work/'ipt.mangle').write_text('-N ASTERISK_TPROXY_PREROUTING\n')
        self.run_guard('clean',key,ok=False)
        self.assertTrue(self.run_guard('audit').startswith('unknown '))
        (self.work/'broken').touch()
        self.run_guard('audit',ok=False)
        self.assertFalse((self.work/'removed').exists())

    def test_wrong_boot(self):
        key = self.setup_session()
        (self.work/'boot').write_text('bab2')
        self.run_guard('clean',key,ok=False)
        self.assertFalse((self.work/'removed').exists())

    def test_existing_resources(self):
        (self.work/'ipt.mangle').write_text('-N ASTERISK_TPROXY_OUTPUT\n')
        self.run_guard('begin',SESSION)
        (self.work/'status').write_text('active tproxy running '+SID)
        self.run_guard('record', SESSION, '53211',ok=False)
        self.assertFalse((self.work/'removed').exists())


if __name__ == '__main__':
    unittest.main()
