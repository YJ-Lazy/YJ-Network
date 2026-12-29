#!/usr/bin/env python3
"""Dispatch the private central signer and verify returned APKs before publishing."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import tempfile
import time
import zipfile

CENTRAL = "YJ-Lazy/Android-Signing"
FINGERPRINT = "b944b7846d5ba3a193d3582a30db17e46c0fd3c6c3fd786ea5b6fc28aeaa512d"
WORKFLOW = "sign.yml"
MAX_BYTES = 2 * 1024**3


def require(ok, message):
    if not ok:
        raise ValueError(message)


def api(path, data=None):
    command = ["gh", "api", "--method", "POST" if data is not None else "GET", path]
    if data is not None:
        command.extend(["--input", "-"])
    result = subprocess.run(command, input=json.dumps(data).encode() if data is not None else None,
                            stdout=subprocess.PIPE, check=True)
    return json.loads(result.stdout) if result.stdout.strip() else None


def sha(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def normalized_digest(value):
    return value.removeprefix("sha256:").lower()


def check_token():
    require(os.environ.get("GH_TOKEN"), "Configure CENTRAL_SIGNING_TOKEN in this repository")
    wf = api(f"repos/{CENTRAL}/actions/workflows/{WORKFLOW}")
    require(wf.get("state") == "active", "Central signing workflow is not active")
    print("Central signing workflow access verified")


def wait_for_run(title, timeout=1800):
    deadline = time.monotonic() + timeout
    run_id = None
    while time.monotonic() < deadline:
        if run_id is None:
            runs = api(f"repos/{CENTRAL}/actions/workflows/{WORKFLOW}/runs?event=workflow_dispatch&branch=main&per_page=100")
            matches = [r for r in runs.get("workflow_runs", []) if r.get("display_title") == title]
            require(len(matches) <= 1, "Ambiguous central signing request; re-run source workflow")
            if matches:
                run_id = matches[0]["id"]
                print(f"Central signing: https://github.com/{CENTRAL}/actions/runs/{run_id}", flush=True)
        if run_id is not None:
            run = api(f"repos/{CENTRAL}/actions/runs/{run_id}")
            if run.get("status") == "completed":
                require(run.get("conclusion") == "success", f"Central signing failed: {run.get('conclusion')}")
                return run_id
        time.sleep(10)
    raise TimeoutError("Central signing timed out; no APK will be published")


def extract(archive, destination, expected):
    allowed = expected | {"source.json", "SHA256SUMS.txt", "signer-sha256.txt"}
    with zipfile.ZipFile(archive) as z:
        files = {}
        total = 0
        for entry in z.infolist():
            require(not entry.is_dir() and entry.filename in allowed and entry.filename not in files,
                    "Unexpected or duplicate signed artifact entry")
            require(not stat.S_ISLNK((entry.external_attr >> 16) & 0xffff), "Symlink in signed artifact")
            total += entry.file_size
            require(0 < entry.file_size <= MAX_BYTES and total <= MAX_BYTES, "Signed artifact size limit")
            files[entry.filename] = entry
        require(set(files) == allowed, "Signed artifact files do not match the expected APK set")
        destination.mkdir()
        for name, entry in files.items():
            with z.open(entry) as src, (destination / name).open("xb") as out:
                shutil.copyfileobj(src, out, 1024*1024)


def apksigner_path():
    sdk = Path(os.environ["ANDROID_HOME"])
    candidates = [p for p in (sdk / "build-tools").glob("*/apksigner") if os.access(p, os.X_OK)]
    require(candidates, "Android apksigner not installed")
    def version(p):
        return tuple(int(x) for x in re.findall(r"[0-9]+", p.parent.name))
    return str(max(candidates, key=version))


def verify_certificate_report(report, name):
    # Build Tools releases report either "Signer #1 certificate..." or
    # scheme-specific "V2 Signer: certificate..." / "V3 Signer: certificate...".
    # Multiple schemes may repeat the same certificate, but no other digest
    # (and no missing/unparseable digest) is accepted.
    digest_lines = [line.strip() for line in report.splitlines()
                    if "certificate sha-256 digest:" in line.lower()]
    require(digest_lines, f"APK certificate digest missing: {name}")
    certs = []
    for line in digest_lines:
        match = re.fullmatch(
            r"(?:Signer #[0-9]+|V[0-9]+(?:\.[0-9]+)? Signer(?: #[0-9]+)?):?\s+certificate SHA-256 digest:\s*([a-fA-F0-9]{64})",
            line, flags=re.I)
        require(match, f"Unrecognized APK certificate digest format: {name}")
        certs.append(match.group(1).lower())
    require(set(certs) == {FINGERPRINT}, f"APK certificate mismatch: {name}")


def verify_result(folder, inputs, expected, source_digest):
    source = json.loads((folder / "source.json").read_text())
    for key, expected_value in {
        "repository": inputs["source_repository"], "run_id": inputs["source_run_id"],
        "run_attempt": int(inputs["source_run_attempt"]), "head_sha": inputs["source_sha"],
        "artifact_id": int(inputs["source_artifact_id"]), "artifact_name": inputs["source_artifact"],
        "request_id": inputs["request_id"], "package": inputs["expected_package"],
        "apk_count": len(expected),
    }.items():
        require(source.get(key) == expected_value, f"Signed artifact source mismatch: {key}")
    require(normalized_digest(source.get("artifact_digest") or "") == source_digest,
            "Signed artifact source digest mismatch")
    require((folder / "signer-sha256.txt").read_text().strip().lower() == FINGERPRINT,
            "Unexpected signing certificate")
    hashes = {}
    for line in (folder / "SHA256SUMS.txt").read_text().splitlines():
        match = re.fullmatch(r"([a-f0-9]{64})  ([A-Za-z0-9._-]+\.apk)", line)
        require(match and match[2] not in hashes, "Invalid signed APK checksum list")
        hashes[match[2]] = match[1]
    require(set(hashes) == expected, "Signed APK checksum list does not match expected names")
    signer = apksigner_path()
    for name in sorted(expected):
        apk = folder / name
        require(sha(apk) == hashes[name], f"APK SHA-256 mismatch: {name}")
        report = subprocess.check_output([signer, "verify", "--verbose", "--print-certs", str(apk)], text=True)
        verify_certificate_report(report, name)
        print(f"Verified signed APK: {name}")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--artifact-id")
    parser.add_argument("--artifact-digest")
    parser.add_argument("--input-dir", type=Path)
    parser.add_argument("--output-dir", type=Path)
    parser.add_argument("--package")
    args = parser.parse_args()
    check_token()
    if args.check:
        return
    require(all((args.artifact_id, args.artifact_digest, args.input_dir, args.output_dir, args.package)),
            "Signing parameters missing")
    require(re.fullmatch(r"[1-9][0-9]*", args.artifact_id), "Invalid immutable artifact ID")
    digest = normalized_digest(args.artifact_digest)
    require(re.fullmatch(r"[a-f0-9]{64}", digest), "Source artifact digest missing")
    expected = {p.name for p in args.input_dir.glob("*.apk") if p.is_file()}
    require(expected and all(re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]*\.apk", n) for n in expected),
            "No valid unsigned APKs")
    repo, run, attempt = (os.environ[k] for k in ("GITHUB_REPOSITORY","GITHUB_RUN_ID","GITHUB_RUN_ATTEMPT"))
    request = f"{os.environ['GITHUB_REPOSITORY_ID']}-{run}-{attempt}-{args.artifact_id}"
    inputs = {"source_repository": repo, "source_run_id": run, "source_run_attempt": attempt,
              "source_sha": os.environ["GITHUB_SHA"], "source_artifact_id": args.artifact_id,
              "source_artifact": f"central-unsigned-{run}-{attempt}", "expected_package": args.package,
              "request_id": request}
    title = "Central signing " + request
    api(f"repos/{CENTRAL}/actions/workflows/{WORKFLOW}/dispatches", {"ref":"main", "inputs":inputs})
    central_run = wait_for_run(title)
    artifacts = api(f"repos/{CENTRAL}/actions/runs/{central_run}/artifacts?per_page=100")
    matches = [a for a in artifacts.get("artifacts", []) if a.get("name") == "signed-apks" and not a.get("expired")]
    require(len(matches) == 1, "Expected exactly one signed artifact")
    artifact = matches[0]
    require(0 < artifact.get("size_in_bytes", 0) <= MAX_BYTES, "Invalid signed artifact size")
    require(re.fullmatch(r"sha256:[a-fA-F0-9]{64}", artifact.get("digest") or ""), "Signed artifact digest missing")
    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / "signed.zip"
        with path.open("wb") as out:
            subprocess.run(["gh", "api", f"repos/{CENTRAL}/actions/artifacts/{artifact['id']}/zip"], stdout=out, check=True)
        require(0 < path.stat().st_size <= MAX_BYTES, "Signed artifact exceeds size limit")
        require(sha(path) == normalized_digest(artifact["digest"]), "Signed artifact digest mismatch")
        extracted = Path(tmp) / "result"
        extract(path, extracted, expected)
        verify_result(extracted, inputs, expected, digest)
        require(not args.output_dir.exists(), "Output path already exists")
        args.output_dir.mkdir(parents=True)
        for name in sorted(expected):
            shutil.copyfile(extracted / name, args.output_dir / name)
    print("Central signing completed; verified APKs ready for original release workflow")


if __name__ == "__main__":
    main()
