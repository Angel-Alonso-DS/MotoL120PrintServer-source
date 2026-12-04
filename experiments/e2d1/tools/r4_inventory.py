# SPDX-License-Identifier: GPL-3.0-or-later
"""Strict host-side validation helpers for the E2-D1-A R4.1 preflight.

This module performs no ADB operations. Inventory acquisition should emit the
framed line protocol documented in ``INVENTORY_PROTOCOL``; parsers reject
missing framing, missing command status, truncated output, and unexplained
empty output. The legacy ``ls -la`` reader exists only to validate archived
R2 evidence, never as the recommended acquisition format.
"""

from __future__ import annotations

from dataclasses import dataclass
import hashlib
import json
import re
from typing import Callable, Iterable, Mapping, Sequence


class PreflightError(ValueError):
    """A preflight observation is missing, malformed, or mismatched."""


INVENTORY_PROTOCOL = r"""One inventory section is captured as raw stdout plus independent
ADB exit status. stdout must contain exactly:
E2D1INV/1 BEGIN <token> <section>
E2D1INV/1 ENTRY {JSON object with name, kind, and optional size}
... zero or more ENTRY records ...
E2D1INV/1 END <token> <section> exit=<remote-exit> count=<entry-count>

The producer must print BEGIN before the remote command, one JSON ENTRY per
entry (JSON-escaped names), then END with the remote command exit and exact
count. The host independently checks adb_exit == 0, matching token/section,
remote exit == 0, count agreement, and a complete final newline. An empty
directory is valid only as BEGIN + END exit=0 count=0; empty stdout is never
evidence of an empty directory. Keep stderr separate and treat any stderr as
an anomaly unless explicitly reviewed. Do not parse localized `ls -la` output
for new acquisitions. This protocol describes a collector; this module does
not execute it or claim it has been tested against Android shell quoting.
"""


@dataclass(frozen=True)
class Entry:
    name: str
    kind: str
    size: int | None = None


@dataclass(frozen=True)
class DirectoryInventory:
    token: str
    section: str
    entries: tuple[Entry, ...]

    @property
    def names(self) -> frozenset[str]:
        return frozenset(entry.name for entry in self.entries)

    def categorized(self) -> dict[str, tuple[str, ...]]:
        """Classify suspicious input artifacts without interpreting contents."""
        prefs = tuple(sorted(n for n in self.names if n.endswith(".xml")))
        prns = tuple(sorted(n for n in self.names if n.lower().endswith(".prn")))
        temps = tuple(sorted(n for n in self.names if ".tmp" in n.lower() or n.lower().endswith(".temp")))
        reports = tuple(sorted(n for n in self.names if n == "informe.txt"))
        return {"preferences": prefs, "prn": prns, "temporaries": temps, "reports": reports}


_BEGIN = re.compile(r"E2D1INV/1 BEGIN ([A-Za-z0-9_-]+) ([A-Za-z0-9_.-]+)\Z")
_ENTRY = "E2D1INV/1 ENTRY "
_END = re.compile(r"E2D1INV/1 END ([A-Za-z0-9_-]+) ([A-Za-z0-9_.-]+) exit=(\d+) count=(\d+)\Z")


def parse_framed_inventory(
    stdout: str,
    *,
    adb_exit: int,
    expected_token: str,
    expected_section: str,
) -> DirectoryInventory:
    if adb_exit != 0:
        raise PreflightError(f"ADB failed with exit {adb_exit}")
    if not stdout or not stdout.endswith("\n"):
        raise PreflightError("inventory output is empty or incomplete (missing final newline)")
    lines = stdout[:-1].split("\n")
    if len(lines) < 2:
        raise PreflightError("inventory framing is incomplete")
    begin = _BEGIN.fullmatch(lines[0])
    end = _END.fullmatch(lines[-1])
    if not begin or not end:
        raise PreflightError("inventory BEGIN/END marker missing or malformed")
    if (begin.group(1), begin.group(2)) != (expected_token, expected_section):
        raise PreflightError("inventory BEGIN token/section mismatch")
    if (end.group(1), end.group(2)) != (expected_token, expected_section):
        raise PreflightError("inventory END token/section mismatch")
    if int(end.group(3)) != 0:
        raise PreflightError(f"remote inventory command failed with exit {end.group(3)}")
    entries: list[Entry] = []
    names: set[str] = set()
    for line in lines[1:-1]:
        if not line.startswith(_ENTRY):
            raise PreflightError("unexpected unframed inventory output")
        try:
            obj = json.loads(line[len(_ENTRY):])
        except json.JSONDecodeError as exc:
            raise PreflightError("malformed ENTRY JSON") from exc
        if not isinstance(obj, dict) or set(obj) - {"name", "kind", "size"} or not {"name", "kind"} <= set(obj):
            raise PreflightError("ENTRY must contain only name, kind, and optional size")
        name, kind = obj["name"], obj["kind"]
        if not isinstance(name, str) or not name or name in {".", ".."} or "/" in name or "\x00" in name:
            raise PreflightError("invalid inventory entry name")
        if not isinstance(kind, str):
            raise PreflightError(f"invalid entry kind for {name}")
        if kind not in {"file", "directory", "symlink", "other"}:
            raise PreflightError(f"invalid entry kind for {name}")
        size = obj.get("size")
        if size is not None and (not isinstance(size, int) or isinstance(size, bool) or size < 0):
            raise PreflightError(f"invalid size for {name}")
        if name in names:
            raise PreflightError(f"duplicate inventory entry: {name}")
        names.add(name)
        entries.append(Entry(name, kind, size))
    if int(end.group(4)) != len(entries):
        raise PreflightError("inventory count does not match ENTRY records")
    return DirectoryInventory(expected_token, expected_section, tuple(entries))


def format_framed_inventory(
    token: str, section: str, entries: Sequence[Entry], *, remote_exit: int = 0
) -> str:
    """Serialize already structured collector results for host-side framing.

    This makes fixtures and host collectors reproducible. It does not itself
    enumerate Android files or establish that an Android-side collector works.
    """
    if not re.fullmatch(r"[A-Za-z0-9_-]+", token) or not re.fullmatch(r"[A-Za-z0-9_.-]+", section):
        raise PreflightError("invalid inventory token or section")
    if remote_exit < 0:
        raise PreflightError("invalid remote exit code")
    lines = [f"E2D1INV/1 BEGIN {token} {section}"]
    for entry in entries:
        obj = {"name": entry.name, "kind": entry.kind}
        if entry.size is not None:
            obj["size"] = entry.size
        lines.append("E2D1INV/1 ENTRY " + json.dumps(obj, ensure_ascii=True, separators=(",", ":")))
    lines.append(f"E2D1INV/1 END {token} {section} exit={remote_exit} count={len(entries)}")
    return "\n".join(lines) + "\n"


_LS_ROW = re.compile(
    r"^(?P<mode>[bcdlps-][rwxStTs-]{9})\s+\d+\s+\S+\s+\S+\s+(?P<size>\d+)\s+"
    r"\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}\s+(?P<name>.+)$"
)


def parse_archived_ls(output: str, *, exit_code: int) -> tuple[Entry, ...]:
    """Parse archived toybox `ls -la` evidence strictly, including empty dirs."""
    if exit_code != 0:
        raise PreflightError(f"archived ls command failed with exit {exit_code}")
    if not output or not output.endswith("\n"):
        raise PreflightError("archived ls output is empty or truncated")
    lines = output[:-1].split("\n")
    # Archived report writers added a blank separator after captured stdout.
    # Accept precisely that one separator, while rejecting interior blanks.
    if lines and lines[-1] == "":
        lines.pop()
    if not re.fullmatch(r"total \d+", lines[0]):
        raise PreflightError("missing ls total header")
    entries: list[Entry] = []
    seen_dot: set[str] = set()
    names: set[str] = set()
    for row in lines[1:]:
        match = _LS_ROW.fullmatch(row)
        if not match:
            raise PreflightError("malformed ls row")
        name = match.group("name")
        mode = match.group("mode")
        kind = "directory" if mode[0] == "d" else "symlink" if mode[0] == "l" else "file"
        if name in {".", ".."}:
            if name in seen_dot or kind != "directory":
                raise PreflightError("invalid or duplicate dot directory entry")
            seen_dot.add(name)
            continue
        if name in names or "/" in name:
            raise PreflightError("duplicate or invalid filename")
        names.add(name)
        entries.append(Entry(name, kind, int(match.group("size"))))
    if seen_dot != {".", ".."}:
        raise PreflightError("directory listing must explicitly include . and ..")
    return tuple(entries)


def validate_inventory_baseline(
    observed: Sequence[Entry], expected: Mapping[str, tuple[str, int | None]]
) -> None:
    """Require exact names, kinds, and sizes against a documented baseline."""
    got = {entry.name: (entry.kind, entry.size) for entry in observed}
    if len(got) != len(observed):
        raise PreflightError("inventory contains duplicate names")
    if got != dict(expected):
        raise PreflightError(f"inventory differs from baseline: observed={got!r}")


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def validate_digest_pair(adb_exit: int, sha_exit: int, stdout: str, expected: str) -> str:
    if adb_exit != 0 or sha_exit != 0:
        raise PreflightError(f"hash pipeline failed: adb_exit={adb_exit}, sha256_exit={sha_exit}")
    if not re.fullmatch(r"[0-9a-f]{64}", expected):
        raise PreflightError("expected SHA-256 must be 64 lowercase hex characters")
    # Hashes are produced from stdin via `sha256sum`; require its `  -` marker
    # so additional lines cannot be mistaken for a filename.
    match = re.fullmatch(r"([0-9a-f]{64})  -\n", stdout)
    if not match:
        raise PreflightError("hash output is empty, incomplete, or malformed")
    digest = match.group(1)
    if digest != expected:
        raise PreflightError("SHA-256 mismatch")
    return digest


@dataclass(frozen=True)
class PackageIdentity:
    package: str
    uid: int
    version_code: int
    version_name: str | None
    code_path: str
    apk_path: str
    apk_sha256: str
    certificate_sha256: str


def validate_package_identity(observed: PackageIdentity, expected: PackageIdentity) -> None:
    for field in PackageIdentity.__dataclass_fields__:
        got, want = getattr(observed, field), getattr(expected, field)
        if (got is None and field != "version_name") or got == "" or got != want:
            raise PreflightError(f"package identity mismatch: {field}")
    for label, digest in (("APK", observed.apk_sha256), ("certificate", observed.certificate_sha256)):
        if not re.fullmatch(r"[0-9a-f]{64}", digest):
            raise PreflightError(f"invalid {label} SHA-256")
    if observed.uid <= 0 or observed.version_code < 0 or not observed.code_path.startswith("/data/app/"):
        raise PreflightError("invalid UID/version/path metadata")
    if observed.apk_path != observed.code_path.rstrip("/") + "/base.apk":
        raise PreflightError("APK path is not the base APK under codePath")


@dataclass(frozen=True)
class CheckObservation:
    name: str
    exit_code: int
    stdout: str
    validate: Callable[[str], object]


@dataclass(frozen=True)
class CheckStep:
    name: str
    execute: Callable[[], CheckObservation]


def run_fail_fast(checks: Iterable[CheckStep]) -> tuple[str, ...]:
    """Execute checks lazily; stop before invoking any step after first error."""
    completed: list[str] = []
    for step in checks:
        check = step.execute()
        if check.name != step.name:
            raise PreflightError(f"{step.name}: observation name mismatch")
        if check.exit_code != 0:
            raise PreflightError(f"{check.name}: command exit {check.exit_code}")
        if not check.stdout.strip():
            raise PreflightError(f"{check.name}: unexpected empty output")
        try:
            result = check.validate(check.stdout)
            if result is False:
                raise PreflightError("validator returned false")
        except Exception as exc:
            raise PreflightError(f"{check.name}: {exc}") from exc
        completed.append(check.name)
    return tuple(completed)


def coordinate_preflight(checks: Iterable[CheckStep]) -> tuple[str, ...]:
    """Public coordinator entry point used by host fixtures and live adapters.

    A live adapter supplies lazy CheckStep callbacks that run exactly one
    read-only command and return its exit/stdout. The coordinator itself does
    not launch ADB and preserves first-error stop semantics.
    """
    return run_fail_fast(checks)
