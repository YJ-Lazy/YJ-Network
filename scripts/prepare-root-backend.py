#!/usr/bin/env python3
"""Stage the pinned GPL Root backend and isolate its CLI library from SFA JNI.
See docs/root-backend.md for corresponding source and license notices.
"""
import hashlib
import os
import pathlib
import runpy
import subprocess
import tempfile
import urllib.request
import zipfile

TAG = "v1.2.7"
BPF2SOCKS_REF = "fb358da92cba33ea1d5c9f827ecd56790d669648"
ASTERISKD_REF = "01027cfc782842c7b8e1d00dd7d3ca68bfcc4e8c"
NAME = "AsteriskBOX_1.2.7-755-universal.apk"
SHA256 = "2da904b0f83924a1922cc15f557165ed7559958b3c36d8e9115a086d1fea5f90"
URL = f"https://github.com/Asterisk4Magisk/AsteriskBOX/releases/download/{TAG}/{NAME}"
LAUNCHER_REF = "7b4d408df7e9416eabc5cb6bac177582d91f49f1"
LAUNCHER_BLOB = "737573711a553c26d5e9dcd1f75ed3c885dca5ee"
LAUNCHER_URL = f"https://raw.githubusercontent.com/Asterisk4Magisk/AndroidLibBoxLite/{LAUNCHER_REF}/native/cli/launcher.c"
ROOT_LIBRARY = "libsyjrootbox.so"
ROOT_CORE_RECIPE = "clash-api-v3-tun-batch-singffi"
ABIS = {
    "arm64-v8a": "aarch64-linux-android",
    "armeabi-v7a": "armv7a-linux-androideabi",
    "x86": "i686-linux-android",
    "x86_64": "x86_64-linux-android",
}
HELPERS = ("libasteriskd.so", "libhev-socks5-tunnel-cli.so", "libbpf2socks.so", "libbpf-matcher.so")
ROOT = pathlib.Path(__file__).resolve().parent.parent
NDK = pathlib.Path(os.environ["ANDROID_NDK_HOME"])
BIN = NDK / "toolchains/llvm/prebuilt/linux-x86_64/bin"

build_control = runpy.run_path(str(ROOT / "scripts/build-yj-enhance.py"))["build_control"]

def verify_cli_library(path):
    symbols = subprocess.check_output([str(BIN / "llvm-readelf"), "--dyn-syms", "--wide", str(path)], text=True)
    for line in symbols.splitlines():
        parts = line.split()
        if len(parts) >= 8 and parts[4] in ("GLOBAL", "WEAK") and parts[5] in ("DEFAULT", "PROTECTED") and parts[6] != "UND" and parts[7] == "AndroidBoxCLI_v1":
            return
    raise SystemExit(f"Missing exported AndroidBoxCLI_v1: {path}")

def write_elf(path, data):
    if not data.startswith(b"\x7fELF"):
        raise SystemExit(f"Invalid ELF: {path}")
    path.write_bytes(data)

def build_asteriskd(source_dir, abi, target, output):
    sources = sorted(source_dir.rglob("*.c"))
    if not sources:
        raise SystemExit("No asteriskd C sources found")
    clang = BIN / f"{target}26-clang"
    subprocess.run([
        str(clang), "-O2", "-flto=full", "-Wall", "-Wextra", "-std=c17",
        "-fPIE", "-pie", f"-I{source_dir}", "-ldl", "-lz",
        *map(str, sources), "-o", str(output),
    ], check=True)
    if not output.is_file() or output.stat().st_size == 0:
        raise SystemExit(f"asteriskd build failed: {abi}")
    if output.read_bytes()[:4] != bytes((127, 69, 76, 70)):
        raise SystemExit(f"Invalid asteriskd ELF: {abi}")
    print(f"Built {abi}/libasteriskd.so from asteriskd {ASTERISKD_REF}")


def checkout(tmp, name, revision):
    source = tmp / name
    subprocess.run(["git", "init", "-q", str(source)], check=True)
    git = ["git", "-C", str(source)]
    subprocess.run([*git, "fetch", "--depth=1", f"https://github.com/Asterisk4Magisk/{name}.git",
                    revision], check=True)
    subprocess.run([*git, "checkout", "--detach", "FETCH_HEAD"], check=True)
    if subprocess.check_output([*git, "rev-parse", "HEAD"], text=True).strip() != revision:
        raise SystemExit(f"{name} source revision mismatch")
    return source


with tempfile.TemporaryDirectory() as tmp:
    tmp = pathlib.Path(tmp)
    asteriskd_source = checkout(tmp, "asteriskd", ASTERISKD_REF)
    bridge = checkout(tmp, "bpf2socks", BPF2SOCKS_REF)
    subprocess.run(["make", "-j2", "android", "ANDROID_API=26"], cwd=bridge, check=True)
    apk = tmp / NAME
    urllib.request.urlretrieve(URL, apk)
    with apk.open("rb") as f:
        digest = hashlib.file_digest(f, "sha256").hexdigest()
    if digest != SHA256:
        raise SystemExit("Upstream AsteriskBOX release digest mismatch")
    source = tmp / "launcher.c"
    urllib.request.urlretrieve(LAUNCHER_URL, source)
    data = source.read_bytes()
    blob = hashlib.sha1(f"blob {len(data)}\0".encode() + data).hexdigest()
    if blob != LAUNCHER_BLOB or data.count(b'"libbox.so"') != 2:
        raise SystemExit("Pinned AndroidLibBoxLite launcher source mismatch")
    # The daemon deliberately strips ANDROID_BOX_LIBRARY from the core environment.
    # Resolve the separate Root library next to the executable, not SFA's libbox.so.
    source.write_bytes(data.replace(b'"libbox.so"', f'"{ROOT_LIBRARY}"'.encode()))
    with zipfile.ZipFile(apk) as z, zipfile.ZipFile(ROOT / "root-core-release/root-libbox.aar") as core:
        for abi, target in ABIS.items():
            output = ROOT / "app/src/main/jniLibs" / abi
            output.mkdir(parents=True, exist_ok=True)
            build_control(NDK, abi, output / "libyjcontrol.so")
            for helper in HELPERS:
                if helper == "libasteriskd.so":
                    build_asteriskd(asteriskd_source, abi, target, output / helper)
                elif helper == "libbpf2socks.so":
                    write_elf(output / helper, (bridge / "build/android" / abi / helper).read_bytes())
                else:
                    write_elf(output / helper, z.read(f"lib/{abi}/{helper}"))
                    print(f"Staged {abi}/{helper}")
            root_library = output / ROOT_LIBRARY
            write_elf(root_library, core.read(f"jni/{abi}/libbox.so"))
            verify_cli_library(root_library)
            launcher = output / "libsing-box.so"
            subprocess.run([
                str(BIN / f"{target}26-clang"), "-O2", "-fPIE", "-pie",
                "-Wl,-z,max-page-size=16384", "-Wl,-z,common-page-size=16384",
                str(source), "-o", str(launcher), "-ldl",
            ], check=True)
            if ROOT_LIBRARY.encode() + b"\0" not in launcher.read_bytes():
                raise SystemExit(f"Root launcher library name missing: {launcher}")
            print(f"Verified {abi}: isolated Root CLI ABI v1")
