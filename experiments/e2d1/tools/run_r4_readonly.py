#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Explicit read-only adapter for the tested R4.1 coordinator; no install paths."""
import argparse
from dataclasses import fields, replace
from datetime import datetime, timezone
import json
from pathlib import Path
import sys

from r4_inventory import coordinate_preflight
from r4_live_preflight import PackageExpectation, R4Config, build_preflight_steps, parse_process_list, subprocess_executor


def load_private_config(path: Path, serial: str) -> R4Config:
    """Load all historical expectations explicitly; never use synthetic defaults."""
    data = json.loads(path.read_text())
    expected = {field.name for field in fields(R4Config)} - {"serial"}
    if not isinstance(data, dict) or set(data) != expected:
        raise ValueError("config debe incluir exactamente todas las expectativas R4")
    for name in ("app", "test"):
        value = data[name]
        keys = {field.name for field in fields(PackageExpectation)}
        if not isinstance(value, dict) or set(value) != keys:
            raise ValueError("config de paquete incompleta")
        data[name] = PackageExpectation(**value)
    return R4Config(serial=serial, **data)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--evidence", type=Path, required=True)
    parser.add_argument("--serial", required=True, help="Serial ADB autorizado explícitamente")
    parser.add_argument("--android-sdk", type=Path, required=True, help="Raíz del SDK Android")
    parser.add_argument("--baseline-report", type=Path, required=True, help="Captura privada real o informe histórico verificado")
    parser.add_argument("--config", type=Path, required=True, help="Expectativas históricas privadas suministradas explícitamente")
    args = parser.parse_args()
    if not args.serial.strip():
        parser.error("--serial no puede estar vacío")
    config = load_private_config(args.config, args.serial)
    args.evidence.mkdir(parents=False, exist_ok=False)
    root = Path(__file__).resolve().parents[3]
    sdk = args.android_sdk / "build-tools/36.0.0"
    n = 0

    def record(spec):
        nonlocal n
        n += 1
        actual = spec
        if spec.argv[0] == "APKSIGNER_JAR":
            actual = replace(spec, argv=("java", "-jar", str(sdk / "lib/apksigner.jar"), *spec.argv[1:]))
        try:
            result = subprocess_executor(actual)
        except Exception as exc:
            (args.evidence / f"{n:02d}-{spec.name}.json").write_text(json.dumps({"error": repr(exc)}, indent=2))
            raise
        data = {"utc": datetime.now(timezone.utc).isoformat(), "argv": actual.argv,
                "stdin_collector": spec.stdin is not None, "sha256_pipe": spec.sha256_pipe,
                "exit_code": result.exit_code, "downstream_exit": result.downstream_exit,
                "stdout": result.stdout, "stderr": result.stderr}
        path = args.evidence / f"{n:02d}-{spec.name}.json"
        # Persist raw output first, even if parsing subsequently fails.
        path.write_text(json.dumps(data, ensure_ascii=True, indent=2))
        if spec.name == "process-list" and result.exit_code == 0 and not result.stderr:
            data["process_summary"] = parse_process_list(result.stdout, config.app.package, config.test.package)
            path.write_text(json.dumps(data, ensure_ascii=True, indent=2))
        print(f"{n:02d} {spec.name}: exit={result.exit_code}", flush=True)
        return result

    try:
        steps = build_preflight_steps(record, root=root, config=config,
            collector=root / "experiments/e2d1/tools/collect_inventory.sh",
            baseline_report=args.baseline_report,
            aapt=str(sdk / "aapt"), apksigner=("APKSIGNER_JAR",))
        completed = coordinate_preflight(steps)
        print(f"PASS: {len(completed)} verificaciones", flush=True)
        return 0
    except Exception as exc:
        print(f"DETENIDO: {type(exc).__name__}: {exc}", file=sys.stderr, flush=True)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
