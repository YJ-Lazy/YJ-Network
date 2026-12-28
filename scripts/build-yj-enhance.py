#!/usr/bin/env python3
"""Build the dedicated YJ-Network Enhance module from pinned GPL source.

Run after checking out AsteriskEnhance at UPSTREAM_COMMIT. Only a disposable
source checkout is modified. The upstream wire protocol and resolver algorithms
are preserved; the root control owner is additionally scoped to YJ-Network.
"""
import argparse
import hashlib
import os
import pathlib
import shutil
import subprocess
import tempfile
import zipfile

UPSTREAM_COMMIT = "db5bcde511e362084b0018187c3843b162cccf89"
VERSION = "yjn-1.6.6"
VERSION_CODE = "13"
MODULE_ID = "a_yj_network"
PREVIOUS_ID = "zygisk-next-yj-network-enhance"
LEGACY_ID = "zygisk-next-singbox-yj-enhance"
APP_ID = "com.yjlazy.singbox"
ORIGINAL_ID = "zygisk-next-asterisk-enhance"
ABIS = ("arm64-v8a", "armeabi-v7a", "x86", "x86_64")

CONTROL = pathlib.Path(__file__).resolve().parent / "root-control"
GUARD = CONTROL.parents[1] / "app/src/main/assets/yj-route-guard.sh"
WEB = ("index.html", "control.js", "style.css")
# Pin all extra inputs in the builder, whose digest also keys CI's immutable
# release recipe and cache. Check this even when runpy restores a cached ZIP.
CONTROL_SHA256 = "2aec309b85b0c2594542e8b19f693a45bf5f807026198105aecc62cf07b605e4"  # yjn-1.6.6
def control_digest():
    digest = hashlib.sha256()
    for name in ("yjctl.c", "meter.h", "service.sh", *("webroot/" + n for n in WEB)):
        digest.update(name.encode() + b"\0" + (CONTROL / name).read_bytes() + b"\0")
    digest.update(b"yj-route-guard.sh\0" + GUARD.read_bytes() + b"\0")
    return digest.hexdigest()

if control_digest() != CONTROL_SHA256:
    raise RuntimeError("Update the control digest and bump the Enhance version before building")

def build_control(ndk, abi, output):
    target = {"arm64-v8a": "aarch64-linux-android", "armeabi-v7a": "armv7a-linux-androideabi",
              "x86": "i686-linux-android", "x86_64": "x86_64-linux-android"}[abi]
    clang = ndk / "toolchains/llvm/prebuilt/linux-x86_64/bin" / f"{target}26-clang"
    subprocess.run([str(clang), "-std=c11", "-O2", "-fPIE", "-pie", "-Wall", "-Wextra",
                    "-Werror", "-fstack-protector-strong", "-D_FORTIFY_SOURCE=2",
                    "-Wl,-z,relro,-z,now,-z,max-page-size=16384,-z,common-page-size=16384",
                    str(CONTROL / "yjctl.c"), "-o", str(output)], check=True)
    if not output.read_bytes().startswith(b"\x7fELF"):
        raise RuntimeError(f"Invalid control helper: {abi}")

def add_control(module):
    shutil.copyfile(GUARD, module / GUARD.name)
    shutil.copyfile(CONTROL / "service.sh", module / "service.sh")
    shutil.copytree(CONTROL / "webroot", module / "webroot")
    replace(module / "customize.sh", 'touch "$MODPATH/skip_mount"', '''mkdir -p "$MODPATH/webroot"
unzip -oj "$ZIPFILE" "bin/$ABI/yjctl" service.sh yj-route-guard.sh -d "$MODPATH" >&2
unzip -oj "$ZIPFILE" webroot/index.html webroot/style.css webroot/control.js -d "$MODPATH/webroot" >&2
for entry in yjctl service.sh yj-route-guard.sh webroot/index.html webroot/style.css webroot/control.js; do
    [ -s "$MODPATH/$entry" ] || abort "Missing YJ-Network control file: $entry"
done
touch "$MODPATH/skip_mount"''')
    replace(module / "customize.sh", 'set_perm "$MODPATH/action.sh" 0 0 0755',
            'set_perm "$MODPATH/action.sh" 0 0 0755\nset_perm "$MODPATH/yjctl" 0 0 0755\nset_perm "$MODPATH/service.sh" 0 0 0755')

def replace(path, old, new):
    data = path.read_text()
    if data.count(old) != 1:
        raise RuntimeError(f"Upstream patch anchor mismatch: {path}")
    path.write_text(data.replace(old, new, 1), newline="\n")

def add_keepalive(module):
    # The module only supplies policy for its own client. Its manager action
    # opens a visible settings page and cannot start a service or opt a user in.
    (module / "keepalive.prop").write_text(
        f"protocol=1\npackage={APP_ID}\nrearmSeconds=60\n", newline="\n")
    (module / "action.sh").write_text(
        "#!/system/bin/sh\n"
        f"exec am start --user current -n {APP_ID}/io.nekohasekai.sfa.compose.MainActivity "
        f"-a {APP_ID}.action.SERVICE_SETTINGS\n", newline="\n")
    replace(module / "customize.sh", "module.prop zn_modules.txt",
            "module.prop keepalive.prop action.sh zn_modules.txt")
    replace(module / "customize.sh", 'set_perm "$MODPATH/$BOOT_SCRIPT" 0 0 0755',
            '''set_perm "$MODPATH/$BOOT_SCRIPT" 0 0 0755
[ -s "$MODPATH/keepalive.prop" ] && [ -s "$MODPATH/action.sh" ] || abort "Missing YJ-Network policy"
set_perm "$MODPATH/action.sh" 0 0 0755''')

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", required=True, type=pathlib.Path)
    parser.add_argument("--ndk", required=True, type=pathlib.Path)
    parser.add_argument("--sdk", required=True, type=pathlib.Path)
    parser.add_argument("--output", required=True, type=pathlib.Path)
    args = parser.parse_args()
    source = args.source.resolve()
    head = subprocess.check_output(["git", "-C", str(source), "rev-parse", "HEAD"], text=True).strip()
    if head != UPSTREAM_COMMIT:
        raise RuntimeError(f"Wrong upstream revision: {head}")
    if subprocess.check_output(["git", "-C", str(source), "status", "--porcelain", "--untracked-files=no"], text=True).strip():
        raise RuntimeError("Upstream checkout has local modifications")
    output = args.output.resolve()
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="yjn-enhance-") as tmp:
        tree = pathlib.Path(tmp) / "source"
        shutil.copytree(source, tree, ignore=shutil.ignore_patterns(".git", "build", "dist"))
        module = tree / "module"
        (module / "module.prop").write_text(
            f"id={MODULE_ID}\nname=YJ-Network Enhance\nversion={VERSION}\nversionCode={VERSION_CODE}\n"
            "author=YJ-Lazy; based on Asterisk4Magisk\n"
            "description=YJ-Network · 打开 WebUI 查看服务和流量 · 需要 Zygisk Next，与 AsteriskEnhance 冲突。\n",
            newline="\n",
        )
        add_keepalive(module)
        add_control(module)
        # Only one module can own the resolver. Never disable or remove another
        # module automatically. The user must remove the original and reboot.
        replace(module / "customize.sh", "before AsteriskEnhance", "before YJ-Network Enhance")
        replace(module / "customize.sh", 'SKIPUNZIP=1', f"""SKIPUNZIP=1
for id in {ORIGINAL_ID} {LEGACY_ID} {PREVIOUS_ID}; do
    for base in /data/adb/modules /data/adb/modules_update; do
        [ ! -e "$base/$id" ] || abort "Remove $id and reboot before installing YJ-Network Enhance"
    done
done
if grep -q ' @asterisk.enhance.dns$' /proc/net/unix 2>/dev/null; then
    [ -d /data/adb/modules/{MODULE_ID} ] || abort "DNS module still loaded; reboot first"
fi""")
        # The bridge normally resolves relative to the loaded image. The fallback
        # path must point to the installed module even when the image is anonymous.
        replace(tree / "native/netd/entry.cpp", f"/data/adb/modules/{ORIGINAL_ID}/lib/",
                f"/data/adb/modules/{MODULE_ID}/lib/")
        # Deliberately keep original library basenames and abstract DNS socket
        # for the unchanged daemon protocol. Add a product-specific, fail-closed
        # executable identity check ON TOP OF the existing kernel peer checks.
        auth = tree / "native/broker/peer_auth.cpp"
        replace(auth, "#include <poll.h>", "#include <poll.h>\n#include <cstdio>\n#include <climits>\n#include <string>")
        replace(auth, "bool ae_authorize_control_owner(int connection) {", '''namespace {
bool yjn_is_backend(pid_t pid) {
    char proc[64];
    const int n = std::snprintf(proc, sizeof(proc), "/proc/%d/exe", static_cast<int>(pid));
    if (n <= 0 || static_cast<size_t>(n) >= sizeof(proc)) return false;
    char path[PATH_MAX];
    const ssize_t length = readlink(proc, path, sizeof(path) - 1);
    if (length <= 0 || static_cast<size_t>(length) >= sizeof(path) - 1) return false;
    path[length] = 0;
    const std::string exe(path);
    // Only the app's installed native executable, not a file in writable
    // shared storage or another app's asteriskd binary, may set DNS policy.
    if (exe.compare(0, 10, "/data/app/") != 0 &&
        exe.compare(0, 12, "/mnt/expand/") != 0) return false;
    constexpr char package[] = "/com.yjlazy.singbox-";
    const auto package_pos = exe.find(package);
    if (package_pos == std::string::npos) return false;
    const auto lib_pos = exe.find("/lib/", package_pos + sizeof(package) - 1);
    if (lib_pos == std::string::npos) return false;
    const std::string tail = exe.substr(lib_pos);
    return tail == "/lib/arm64/libasteriskd.so" ||
           tail == "/lib/arm/libasteriskd.so" ||
           tail == "/lib/x86/libasteriskd.so" ||
           tail == "/lib/x86_64/libasteriskd.so";
}
}
bool ae_authorize_control_owner(int connection) {''')
        replace(auth, "    return ae_peer_is_authority(&caller_identity, &authority_identity) != 0;",
                "    return ae_peer_is_authority(&caller_identity, &authority_identity) != 0 && yjn_is_backend(caller.pid);")
        # Log branding only; preserve wire and marker identifiers.
        for path in (tree / "native").rglob("*.cpp"):
            data = path.read_text()
            if '"AsteriskEnhance"' in data:
                path.write_text(data.replace('"AsteriskEnhance"', '"YJNetworkEnhance"'), newline="\n")
        recovery = module / "post-fs-data.sh"
        data = recovery.read_text().replace("-t AsteriskEnhance ", "-t YJNetworkEnhance ")
        # Preserve the shared recovery lock so only one early-boot recovery
        # can run, even if a conflicting module was installed outside the app.
        guards = "".join(f'    [ ! -e /data/adb/modules/{module_id} ] || return 1\n'
                         for module_id in (ORIGINAL_ID, LEGACY_ID, PREVIOUS_ID))
        data = data.replace("ae_enabled() {\n", "ae_enabled() {\n" + guards, 1)
        recovery.write_text(data, newline="\n")
        native_out = pathlib.Path(tmp) / "native"
        subprocess.run([
            "python3", str(tree / "tools/build.py"), "--ndk", str(args.ndk.resolve()),
            "--sdk", str(args.sdk.resolve()), "--min-sdk", "26",
            "--abis", *ABIS, "--work-directory", str(pathlib.Path(tmp) / "work"),
            "--output-directory", str(native_out), "--skip-package",
        ], check=True)
        # Source and GPL license remain available in the pinned repo; include
        # the original license in every redistributable module.
        with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as z:
            for path in sorted(module.rglob("*")):
                if path.is_file():
                    z.write(path, path.relative_to(module).as_posix())
            z.write(tree / "LICENSE", "LICENSE")
            z.writestr("SOURCE.txt", "Based on https://github.com/Asterisk4Magisk/AsteriskEnhance/tree/"
                       + UPSTREAM_COMMIT + "\nYJ-Network source and build patch: https://github.com/YJ-Lazy/YJ-Network\n")
            for abi in ABIS:
                helper = pathlib.Path(tmp) / ("yjctl-" + abi)
                build_control(args.ndk.resolve(), abi, helper)
                z.write(helper, f"bin/{abi}/yjctl")
                for name in ("libasterisk_enhance.so", "libae_resolver29.so", "runtime-identity.prop"):
                    path = native_out / abi / name
                    if name.endswith(".so") and not path.read_bytes().startswith(b"\x7fELF"):
                        raise RuntimeError(f"Not an ELF library: {path}")
                    z.write(path, f"lib/{abi}/{name}")
        with zipfile.ZipFile(output) as z:
            if z.read("keepalive.prop") != (module / "keepalive.prop").read_bytes() or not z.read("action.sh"):
                raise RuntimeError("Missing service recovery files")
            assert z.read("service.sh") == (CONTROL / "service.sh").read_bytes()
            assert z.read(GUARD.name) == GUARD.read_bytes()
            for name in WEB:
                if z.read("webroot/" + name) != (CONTROL / "webroot" / name).read_bytes():
                    raise RuntimeError("Unexpected WebUI contents")
            if z.testzip() is not None:
                raise RuntimeError("Generated module ZIP is invalid")
        print(f"Built {output} ({VERSION})")

if __name__ == "__main__":
    main()
