# SPDX-License-Identifier: GPL-3.0-or-later
"""Read-only R4.1 preflight adapter.

The module defines an executable plan but never runs it at import time. A caller
must explicitly pass an executor to ``build_preflight_steps`` and then invoke
``coordinate_preflight``. Host tests use a fake executor; no ADB is started here.
"""

from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
import re
import subprocess
from typing import Callable, Iterable

from adb_devices import parse_adb_devices, require_expected_device
from r4_inventory import (
    CheckObservation,
    CheckStep,
    Entry,
    PreflightError,
    coordinate_preflight,
    parse_framed_inventory,
    validate_digest_pair,
    validate_inventory_baseline,
)


@dataclass(frozen=True)
class ProbeSpec:
    name: str
    argv: tuple[str, ...]
    stdin: bytes | None = None
    sha256_pipe: bool = False
    allow_stderr: bool = False


@dataclass(frozen=True)
class ProbeResult:
    exit_code: int
    stdout: str
    stderr: str = ""
    downstream_exit: int | None = None


Executor = Callable[[ProbeSpec], ProbeResult]


class RecordingExecutor:
    """Wrap an executor and retain complete per-probe evidence in memory."""

    def __init__(self, executor: Executor):
        self.executor = executor
        self.records: list[tuple[ProbeSpec, ProbeResult]] = []

    def __call__(self, spec: ProbeSpec) -> ProbeResult:
        result = self.executor(spec)
        self.records.append((spec, result))
        return result


@dataclass(frozen=True)
class PackageExpectation:
    package: str
    uid: int
    version_code: int
    version_name: str | None
    code_path: str
    apk_path: str
    apk_sha256: str


@dataclass(frozen=True)
class R4Config:
    serial: str
    api: int = 24
    # Synthetic defaults are for host tests only. The CLI requires a private config.
    build: str = "SYNTHETIC-BUILD"
    adb_version: str = "35.0.2"
    app: PackageExpectation = PackageExpectation(
        "org.motoprint.e2d1", 12001, 1, "0.1-e2d1-sim",
        "/data/app/org.motoprint.e2d1-1", "/data/app/org.motoprint.e2d1-1/base.apk",
        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
    )
    test: PackageExpectation = PackageExpectation(
        "org.motoprint.e2d1.test", 12002, 0, None,
        "/data/app/org.motoprint.e2d1.test-1", "/data/app/org.motoprint.e2d1.test-1/base.apk",
        "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
    )
    r1_sha256: str = "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc"
    r1_certificate_sha256: str = "dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd"
    r2_report_size: int = 501
    r2_report_sha256: str = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee"
    original_app_apk: str = "/synthetic/app.apk"
    original_test_apk: str = "/synthetic/test.apk"
    owner_user: int = 0
    guest_user: int = 42


def subprocess_executor(spec: ProbeSpec) -> ProbeResult:
    """Run one read-only host/ADB command, preserving both pipeline statuses."""
    if spec.sha256_pipe:
        source = subprocess.Popen(spec.argv, stdin=subprocess.PIPE if spec.stdin is not None else None,
                                  stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        downstream = subprocess.Popen(["sha256sum"], stdin=source.stdout,
                                      stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
        assert source.stdout is not None
        source.stdout.close()
        if spec.stdin is not None:
            assert source.stdin is not None
            source.stdin.write(spec.stdin)
            source.stdin.close()
        out, sha_err = downstream.communicate()
        adb_err = source.stderr.read().decode("utf-8", errors="replace") if source.stderr else ""
        adb_rc = source.wait()
        return ProbeResult(adb_rc, out, adb_err + sha_err, downstream.returncode)
    completed = subprocess.run(spec.argv, input=spec.stdin, stdout=subprocess.PIPE,
                               stderr=subprocess.PIPE, check=False)
    return ProbeResult(completed.returncode,
                       completed.stdout.decode("utf-8", errors="surrogateescape" if spec.name == "process-list" else "replace"),
                       completed.stderr.decode("utf-8", errors="surrogateescape" if spec.name == "process-list" else "replace"))


def parse_process_list(output: str, app: str, test: str) -> dict:
    """Interpret the observed Android 7 ps table, never infer engine state."""
    if not output.endswith("\n"):
        raise PreflightError("ps output is empty or lacks final newline")
    lines = output[:-1].split("\n")
    expected = ["USER", "PID", "PPID", "VSIZE", "RSS", "WCHAN", "PC", "NAME"]
    if not lines or re.split(r"[ \t]+", lines[0].strip(" \t")) != expected or len(lines) < 2:
        raise PreflightError("ps header is unexpected or has no process rows")
    found = []
    seen = set()
    for line in lines[1:]:
        fields = re.split(r"[ \t]+", line.strip(" \t"))
        # Android 7 may render an empty WCHAN as its fixed-width blank field.
        # Only accept the observed layout: fixed prefix columns, ten blanks,
        # and PC/state/name in their exact positions. Compact eight-token rows
        # are ambiguous and must not be guessed into this layout.
        if len(fields) == 8 and len(line) > 57:
            prefix = list(re.finditer(r"\S+", line[:35]))
            if ([m.start() for m in prefix] == [0, 10, 16, 22, 29]
                    and all(m.end() <= end for m, end in zip(prefix, [9, 15, 21, 28, 34]))
                    and line[35:46] == " " * 11
                    and re.fullmatch(r"[0-9a-fA-F]{8}", line[46:54])
                    and line[54] == " " and line[56] == " "):
                fields = [*(m.group() for m in prefix), "", line[46:54], line[55], line[57:]]
        if len(fields) != 9:
            raise PreflightError("ps row has unexpected columns")
        row = dict(zip([*expected[:-1], "STATE", "NAME"], fields))
        if (not all(re.fullmatch(r"[0-9]+", row[key]) for key in ("PID", "PPID", "VSIZE", "RSS"))
                or int(row["PID"]) == 0 or not re.fullmatch(r"(?:0x)?[0-9a-fA-F]+", row["PC"])):
            raise PreflightError("ps row has invalid numeric fields")
        if row["STATE"] not in ("R", "S", "D", "T", "t", "Z", "X", "x", "K", "W", "P", "I"):
            raise PreflightError("ps row has unexpected process state")
        if not re.fullmatch(r"[A-Za-z0-9_./:@+\-]+", row["NAME"]):
            raise PreflightError("ps row has invalid process name")
        if not re.fullmatch(r"[A-Za-z0-9_]+", row["USER"]) or (row["WCHAN"] and not re.fullmatch(r"[A-Za-z0-9_]+", row["WCHAN"])):
            raise PreflightError("ps row has invalid user or wait channel")
        pid = int(row["PID"])
        if pid in seen:
            raise PreflightError("ps has duplicate PID")
        seen.add(pid)
        name = row["NAME"]
        if name == app:
            kind = "main"
        elif name == test:
            kind = "instrumentation_package"
        elif name.startswith((test + ":", test + ".")):
            kind = "possible_test_secondary"
        elif name.startswith((app + ":", app + ".")):
            kind = "possible_app_secondary"
        else:
            continue
        found.append({"kind": kind, "user": row["USER"], "state": row["STATE"], "pid": pid,
                      "ppid": int(row["PPID"]), "name": name})
    return {"interpretation": "informational_snapshot_only", "observed_rows": len(lines) - 1,
            "related_processes": found}


def _one_line(output: str, label: str) -> str:
    lines = output.splitlines()
    if len(lines) != 1 or not lines[0].strip():
        raise PreflightError(f"{label}: expected exactly one nonempty line")
    return lines[0].strip()


def _package_details(output: str, expected: PackageExpectation, guest_user: int) -> None:
    if f"Package [{expected.package}]" not in output:
        raise PreflightError("dumpsys package identity mismatch")
    uid = re.search(r"^\s*userId=(\d+)\s*$", output, re.MULTILINE)
    code_path = re.search(r"^\s*codePath=(\S+)\s*$", output, re.MULTILINE)
    version = re.search(r"^\s*versionCode=(\d+)(?:\s|$)", output, re.MULTILINE)
    version_name = re.search(r"^\s*versionName=(\S+)\s*$", output, re.MULTILINE)
    if not uid or int(uid.group(1)) != expected.uid:
        raise PreflightError("package UID/appId mismatch")
    if not code_path or code_path.group(1) != expected.code_path:
        raise PreflightError("package codePath mismatch")
    if not version or int(version.group(1)) != expected.version_code:
        raise PreflightError("package versionCode mismatch")
    got_name = version_name.group(1) if version_name else None
    if got_name == "null":
        got_name = None
    if got_name != expected.version_name:
        raise PreflightError("package versionName mismatch")
    for user in (0, guest_user):
        match = re.search(rf"^\s*User {user}:.*\binstalled=true\b", output, re.MULTILINE)
        if not match:
            raise PreflightError(f"package not confirmed installed for Android user {user}")


def _path(output: str, expected: PackageExpectation) -> None:
    if _one_line(output, "pm path") != f"package:{expected.apk_path}":
        raise PreflightError("pm path mismatch")


def _validate_device(output: str, serial: str) -> None:
    require_expected_device(output, serial)


def _validate_users(output: str, owner: int, guest: int) -> None:
    records = re.findall(r"(?m)^\s*UserInfo\{(\d+):[^}]*\}(.*)$", output)
    ids = {int(user_id) for user_id, _ in records}
    if ids != {owner, guest} or len(records) != 2:
        raise PreflightError(f"unexpected Android users: {sorted(ids)}")
    owner_state = next(state for user_id, state in records if int(user_id) == owner)
    if not re.search(r"\brunning\b", owner_state):
        raise PreflightError("owner Android user is not running")


def _validate_adb_version(output: str, expected: str) -> None:
    if not output.strip() or not re.search(rf"(?m)^Version {re.escape(expected)}(?:\.|-|$)", output):
        raise PreflightError("ADB host version mismatch")


def _validate_apk_static(output: str, expected: R4Config) -> None:
    if not re.search(r"(?m)^Signer #1 certificate SHA-256 digest: " + expected.r1_certificate_sha256 + r"$", output):
        raise PreflightError("R1 signing certificate mismatch")
    if not re.search(r"(?m)^Verified using v2 scheme \(APK Signature Scheme v2\): true$", output):
        raise PreflightError("R1 APK v2 signature is not verified")
    if not re.search(r"(?m)^Verified using v3 scheme \(APK Signature Scheme v3\): true$", output):
        raise PreflightError("R1 APK v3 signature is not verified")


def _validate_badging(output: str) -> None:
    if not re.search(r"(?m)^package: name='org\.motoprint\.e2d1\.test' versionCode='' versionName=''", output):
        raise PreflightError("R1 package name mismatch")
    if "sdkVersion:'24'" not in output or "targetSdkVersion:'28'" not in output:
        raise PreflightError("R1 SDK metadata mismatch")
    if re.search(r"(?m)^\s*uses-permission:", output):
        raise PreflightError("R1 unexpectedly declares Android permissions")


def _validate_local_badging(output: str, package: str, version_code: int) -> None:
    match = re.search(r"(?m)^package: name='([^']+)' versionCode='([^']*)'", output)
    if not match or match.group(1) != package:
        raise PreflightError(f"APK package identity mismatch: {package}")
    # AAPT renders an omitted manifest versionCode as empty; Android defaults
    # that attribute to zero. Explicit numeric metadata must match as written.
    parsed_version = int(match.group(2)) if match.group(2) else 0
    if parsed_version != version_code:
        raise PreflightError(f"APK versionCode mismatch: {package}")
    if "sdkVersion:'24'" not in output or "targetSdkVersion:'28'" not in output:
        raise PreflightError(f"APK SDK mismatch: {package}")
    if re.search(r"(?m)^\s*uses-permission:", output):
        raise PreflightError(f"APK unexpectedly declares permissions: {package}")


def _validate_original_manifest(output: str, package: str, instrumentation_target: str | None) -> None:
    if f'package="{package}"' not in output:
        raise PreflightError(f"APK manifest package mismatch: {package}")
    if "E: uses-permission" in output:
        raise PreflightError(f"APK manifest declares permissions: {package}")
    if instrumentation_target is None:
        if "E: instrumentation" in output:
            raise PreflightError("main APK unexpectedly declares instrumentation")
    elif ("E: instrumentation" not in output or
          f'android:targetPackage(0x01010021)="{instrumentation_target}"' not in output):
        raise PreflightError("test APK instrumentation target mismatch")


def _validate_manifest_tree(output: str) -> None:
    for needed in ('package="org.motoprint.e2d1.test"',
                   'android:targetPackage(0x01010021)="org.motoprint.e2d1"'):
        if needed not in output:
            raise PreflightError("R1 instrumentation manifest identity/target mismatch")
    if ("E: instrumentation" not in output or any(
        f"E: {component}" in output for component in ("activity", "service", "receiver", "provider")
    )):
        raise PreflightError("R1 manifest has unexpected/missing components")
    if "E: uses-permission" in output or "E: uses-permission-sdk-23" in output:
        raise PreflightError("R1 manifest unexpectedly declares permissions")


def _read_r2_report_capture(path: Path, config: R4Config) -> bytes:
    """Load the exact report bytes from its archived command wrapper or raw file."""
    raw = path.read_bytes()
    if raw.startswith(b"cmd="):
        first, sep, rest = raw.partition(b"\n")
        second, sep2, body = rest.partition(b"\n")
        expected_cmd = ("cmd=adb -s " + config.serial + " shell run-as " +
                        config.app.package + " cat files/informe.txt").encode()
        if not sep or not sep2 or first != expected_cmd or second != b"exit=0":
            raise PreflightError("R2 report capture wrapper/command/exit mismatch")
        # The evidence writer appends one blank separator after captured stdout.
        if not body.endswith(b"\n\n"):
            raise PreflightError("R2 report capture has no unambiguous archive separator")
        raw = body[:-1]
    if len(raw) != config.r2_report_size:
        raise PreflightError("R2 report baseline length is not the documented 501 bytes")
    import hashlib
    if hashlib.sha256(raw).hexdigest() != config.r2_report_sha256:
        raise PreflightError("R2 report baseline SHA-256 mismatch")
    return raw


def _step(name: str, executor: Executor, spec: ProbeSpec,
          validator: Callable[[ProbeResult], object]) -> CheckStep:
    def execute() -> CheckObservation:
        result = executor(spec)
        def validate(_stdout: str) -> object:
            if result.stderr and not spec.allow_stderr:
                raise PreflightError(f"unexpected stderr: {result.stderr.strip()}")
            return validator(result)
        return CheckObservation(name, result.exit_code, result.stdout, validate)
    return CheckStep(name, execute)


def build_preflight_steps(
    executor: Executor,
    *,
    root: Path,
    collector: Path,
    baseline_report: Path,
    config: R4Config,
    adb: str = "adb",
    aapt: str,
    apksigner: tuple[str, ...],
    python: str = "python3",
) -> tuple[CheckStep, ...]:
    """Build ordered, lazy read-only steps. Creating this plan runs nothing."""
    artifact = root / "experiments/e2d1/artifacts/e2d1-test-r1.apk"
    audit_script = root / "experiments/e2d1/tools/audit-apk.py"
    report_bytes = _read_r2_report_capture(baseline_report, config)
    report_expected = report_bytes.decode("utf-8")
    collector_bytes = collector.read_bytes()
    token = "r41-preflight"
    serial_arg = ("-s", config.serial)
    steps: list[CheckStep] = []

    def add(name, argv, validator, *, stdin=None, sha=False, allow_stderr=False):
        spec = ProbeSpec(name, tuple(argv), stdin, sha, allow_stderr)
        steps.append(_step(name, executor, spec, validator))

    add("adb-devices", (adb, "devices", "-l"),
        lambda r: _validate_device(r.stdout, config.serial))
    add("adb-version", (adb, "version"),
        lambda r: _validate_adb_version(r.stdout, config.adb_version))
    add("android-api", (adb, *serial_arg, "shell", "getprop", "ro.build.version.sdk"),
        lambda r: int(_one_line(r.stdout, "API")) == config.api or (_ for _ in ()).throw(PreflightError("API mismatch")))
    add("android-build", (adb, *serial_arg, "shell", "getprop", "ro.build.display.id"),
        lambda r: _one_line(r.stdout, "build") == config.build or (_ for _ in ()).throw(PreflightError("build mismatch")))
    add("android-users", (adb, *serial_arg, "shell", "pm", "list", "users"),
        lambda r: _validate_users(r.stdout, config.owner_user, config.guest_user))

    for label, pkg in (("app", config.app), ("test", config.test)):
        add(f"path-{label}", (adb, *serial_arg, "shell", "pm", "path", pkg.package),
            lambda r, p=pkg: _path(r.stdout, p))
        add(f"package-{label}", (adb, *serial_arg, "shell", "dumpsys", "package", pkg.package),
            lambda r, p=pkg: _package_details(r.stdout, p, config.guest_user))
        add(f"sha256-{label}", (adb, *serial_arg, "exec-out", "cat", pkg.apk_path),
            lambda r, p=pkg: validate_digest_pair(r.exit_code, r.downstream_exit if r.downstream_exit is not None else -1,
                                                   r.stdout, p.apk_sha256), sha=True)

    def inventory_step(name: str, package: str, directory: str,
                       expected: dict[str, tuple[str, int | None]]) -> None:
        section = name.replace("-", "_")
        argv = (adb, *serial_arg, "shell", "run-as", package, "sh", "-s", "--", directory, token, section)
        def check(r):
            inv = parse_framed_inventory(r.stdout, adb_exit=r.exit_code,
                                         expected_token=token, expected_section=section)
            validate_inventory_baseline(inv.entries, expected)
            return inv
        add(name, argv, check, stdin=collector_bytes)

    inventory_step("main-shared-prefs", config.app.package, "shared_prefs", {})
    inventory_step("main-files", config.app.package, "files", {"informe.txt": ("file", 501)})
    inventory_step("test-home", config.test.package, ".", {})
    add("report-exact-r2", (adb, *serial_arg, "shell", "run-as", config.app.package,
                            "cat", "files/informe.txt"),
        lambda r: True if r.stdout == report_expected else (_ for _ in ()).throw(PreflightError("report differs from R2 byte-for-byte")))
    add("process-list", (adb, *serial_arg, "shell", "ps"),
        lambda r: parse_process_list(r.stdout, config.app.package, config.test.package))

    # Audit the exact locally preserved pre-update APKs when present. Their
    # paths are external evidence artifacts supplied by the project handoff.
    for label, apk_path, pkg in (
        ("original-app", config.original_app_apk, config.app),
        ("original-test", config.original_test_apk, config.test),
    ):
        add(f"{label}-sha256", ("sha256sum", apk_path),
            lambda r, p=pkg: _validate_sha_file(r.stdout, p.apk_sha256))
        add(f"{label}-apksigner", (*apksigner, "verify", "--verbose", "--print-certs", apk_path),
            lambda r: _validate_apk_static(r.stdout + "\n" + r.stderr, config), allow_stderr=True)
        add(f"{label}-badging", (aapt, "dump", "badging", apk_path),
            lambda r, p=pkg: _validate_local_badging(r.stdout, p.package, p.version_code))
        target = None if label == "original-app" else config.app.package
        add(f"{label}-manifest", (aapt, "dump", "xmltree", apk_path, "AndroidManifest.xml"),
            lambda r, p=pkg, t=target: _validate_original_manifest(r.stdout, p.package, t))
        add(f"{label}-no-usb-backend", (python, str(audit_script), apk_path),
            lambda r: True if "PASS: physical USB backend" in r.stdout else (_ for _ in ()).throw(PreflightError("static USB-backend audit failed")))

    add("r1-sha256", ("sha256sum", str(artifact)),
        lambda r: _validate_sha_file(r.stdout, config.r1_sha256))
    add("r1-apksigner", (*apksigner, "verify", "--verbose", "--print-certs", str(artifact)),
        lambda r: _validate_apk_static(r.stdout + "\n" + r.stderr, config), allow_stderr=True)
    add("r1-badging", (aapt, "dump", "badging", str(artifact)),
        lambda r: _validate_badging(r.stdout))
    add("r1-manifest", (aapt, "dump", "xmltree", str(artifact), "AndroidManifest.xml"),
        lambda r: _validate_manifest_tree(r.stdout))
    add("r1-no-usb-backend", (python, str(audit_script), str(artifact)),
        lambda r: True if "PASS: physical USB backend" in r.stdout else (_ for _ in ()).throw(PreflightError("static USB-backend audit failed")))
    return tuple(steps)


def _validate_sha_file(output: str, expected: str) -> None:
    match = re.fullmatch(r"([0-9a-f]{64})\s+\S+\n", output)
    if not match or match.group(1) != expected:
        raise PreflightError("R1 local SHA-256 mismatch or malformed output")
