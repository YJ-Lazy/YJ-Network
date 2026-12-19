"""Exercise the installed card script with simulated KernelSU and module files."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

MODULE = "zygisk-next-yj-network-enhance"
SCRIPT = Path(__file__).with_name("service.sh")
SUMMARY = "TProxy · 运行中 01:01:05 · 已用 3.00 MiB · ↑ 1.50 KiB/s  ↓ 4.00 KiB/s"


class TestCard(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.root = Path(work.name)
        self.prop = self.root / "module.prop"
        self.original = f"id={MODULE}\nname=YJ-Network Enhance\nversion=yjn-1.5.0\nversionCode=6\ndescription=default\n"
        self.prop.write_text(self.original)
        self.script = self.root / 'service.sh'
        self.script.write_text(SCRIPT.read_text().replace('/data/adb/modules/$modid', str(self.root)))
        for name, body in {
            'ksud': 'echo "$@" >> log\nexit "$RC"',
            'yjctl': '[ "$1" = card ] || exit 1\nprintf "%s\\n" "$SUMMARY"',
            'sleep': 'if [ -e first ]; then : > remove; else : > first; fi',
        }.items():
            file = self.root / name
            file.write_text("#!/bin/sh\n" + body + "\n")
            file.chmod(0o700)

    def invoke(self, module=MODULE, rc=0):
        env = dict(PATH=str(self.root) + os.pathsep + '/usr/bin:/bin', KSU_MODULE=module, RC=str(rc), SUMMARY=SUMMARY)
        subprocess.run(['/bin/sh', self.script], env=env, cwd=self.root, check=True, timeout=3)
        log = self.root / 'log'
        return log.read_text().splitlines() if log.exists() else []

    def test_temp_override_only_changes_once(self):
        self.assertEqual(self.invoke(), ['module config set --temp override.description ' + SUMMARY,
                                         'module config delete --temp override.description'])
        self.assertEqual(self.prop.read_text(), self.original)

    def test_unsupported_ksu(self):
        self.assertEqual(len(self.invoke(rc=1)), 1)
        self.assertEqual(self.prop.read_text(), self.original.replace('default', SUMMARY))
        self.assertEqual(self.prop.stat().st_mode & 0o777, 0o644)
        self.assertFalse(list(self.root.glob('.yj-description.*')))

    def test_legacy_manager(self):
        self.assertEqual(self.invoke(module=""), [])
        self.assertEqual(self.prop.read_text(), self.original.replace('default', SUMMARY))

    def test_disabled(self):
        (self.root / "disable").touch()
        self.assertEqual(self.invoke(), [])
        self.assertEqual(self.prop.read_text(), self.original)


if __name__ == "__main__":
    unittest.main()
