# SPDX-License-Identifier: GPL-3.0-or-later
"""Conservative parser for the output of ``adb devices -l``.

This module only parses text. It does not invoke ADB or inspect a device.
"""

from dataclasses import dataclass
import re


_HEADER = "List of devices attached"
_EXTRA_FIELD = re.compile(r"^[A-Za-z0-9_.-]+:[^\s]+$")


@dataclass(frozen=True)
class Device:
    serial: str
    state: str
    details: tuple[str, ...] = ()


def parse_adb_devices(output: str) -> list[Device]:
    """Parse standard ``adb devices -l`` output, rejecting malformed rows.

    The first nonempty line must be the exact ADB header. Device rows must
    contain serial and state; optional long-form fields must be key:value.
    Whitespace (including tabs) separates fields, as in ADB's output.
    """
    if not isinstance(output, str) or not output.strip():
        raise ValueError("empty adb devices output")

    lines = output.splitlines()
    nonempty = [(index, line.strip()) for index, line in enumerate(lines) if line.strip()]
    if not nonempty or nonempty[0][1] != _HEADER:
        raise ValueError("missing or malformed adb devices header")

    devices: list[Device] = []
    for line_number, raw in enumerate(lines[nonempty[0][0] + 1 :], start=nonempty[0][0] + 2):
        line = raw.strip()
        if not line:
            continue
        fields = line.split()
        if len(fields) < 2 or fields[0] == _HEADER:
            raise ValueError(f"malformed device row at line {line_number}")
        details = tuple(fields[2:])
        if any(not _EXTRA_FIELD.fullmatch(field) for field in details):
            raise ValueError(f"malformed device detail at line {line_number}")
        devices.append(Device(fields[0], fields[1], details))

    return devices


def require_expected_device(output: str, serial: str) -> Device:
    """Require exactly the authorized serial, in ADB's ``device`` state."""
    devices = parse_adb_devices(output)
    if len(devices) != 1:
        raise ValueError(f"expected exactly one device, found {len(devices)}")
    device = devices[0]
    if device.serial != serial:
        raise ValueError(f"unexpected device serial: {device.serial!r}")
    if device.state != "device":
        raise ValueError(f"device state is {device.state!r}, expected 'device'")
    return device
