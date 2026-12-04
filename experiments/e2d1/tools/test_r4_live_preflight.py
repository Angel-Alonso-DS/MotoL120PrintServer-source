# SPDX-License-Identifier: GPL-3.0-or-later
from pathlib import Path
from dataclasses import asdict, replace
import hashlib
import contextlib
import io
import json
import tempfile
import unittest
from unittest.mock import patch

import run_r4_readonly
import r4_live_preflight

from r4_inventory import Entry, PreflightError, format_framed_inventory
from r4_live_preflight import (
    ProbeResult,
    R4Config,
    build_preflight_steps,
    coordinate_preflight,
    parse_process_list,
)


TEST_SERIAL = "192.0.2.42:5555"
TEST_SDK = Path(tempfile.gettempdir()) / "synthetic-android-sdk"
ROOT = Path(__file__).resolve().parents[1]
EVIDENCE = ROOT / "tests/fixtures/r4_synthetic"
PS_HEADER = "USER PID PPID VSIZE RSS WCHAN PC NAME\n"
PS_ROW = "shell 123 1 1234 512 poll 00000000 R ps\n"


def payload(filename):
    lines = (EVIDENCE / filename).read_text().splitlines()
    idx = next(i for i, line in enumerate(lines) if line.startswith("exit="))
    return "\n".join(lines[idx + 1:])


def response(spec):
    name = spec.name
    if name == "adb-devices": return ProbeResult(0, f"List of devices attached\n{TEST_SERIAL} device\n")
    if name == "adb-version": return ProbeResult(0, "Android Debug Bridge version 1.0.41\nVersion 35.0.2\n")
    if name == "android-api": return ProbeResult(0, "24\n")
    if name == "android-build": return ProbeResult(0, "SYNTHETIC-BUILD\n")
    if name == "android-users": return ProbeResult(0, "Users:\n\tUserInfo{0:Owner:13} running\n\tUserInfo{42:Synthetic:30}\n")
    if name == "path-app": return ProbeResult(0, "package:/data/app/org.motoprint.e2d1-1/base.apk\n")
    if name == "path-test": return ProbeResult(0, "package:/data/app/org.motoprint.e2d1.test-1/base.apk\n")
    if name == "package-app":
        pkg=R4Config(serial=TEST_SERIAL).app
        return ProbeResult(0, f"Package [{pkg.package}]\n  userId={pkg.uid}\n  codePath={pkg.code_path}\n  versionCode={pkg.version_code}\n  versionName={pkg.version_name}\n  User 0: installed=true\n  User 42: installed=true\n")
    if name == "package-test":
        pkg=R4Config(serial=TEST_SERIAL).test
        return ProbeResult(0, f"Package [{pkg.package}]\n  userId={pkg.uid}\n  codePath={pkg.code_path}\n  versionCode={pkg.version_code}\n  versionName=null\n  User 0: installed=true\n  User 42: installed=true\n")
    if name == "sha256-app": return ProbeResult(0, R4Config(serial=TEST_SERIAL).app.apk_sha256 + "  -\n", downstream_exit=0)
    if name == "sha256-test": return ProbeResult(0, R4Config(serial=TEST_SERIAL).test.apk_sha256 + "  -\n", downstream_exit=0)
    if name == "main-shared-prefs": return ProbeResult(0, format_framed_inventory("r41-preflight", "main_shared_prefs", []))
    if name == "main-files": return ProbeResult(0, format_framed_inventory("r41-preflight", "main_files", [Entry("informe.txt", "file", 501)]))
    if name == "test-home": return ProbeResult(0, format_framed_inventory("r41-preflight", "test_home", []))
    if name == "report-exact-r2": return ProbeResult(0, (EVIDENCE / "inventario-6.txt").read_text())
    if name == "process-list": return ProbeResult(0, PS_HEADER + PS_ROW)
    if name.endswith("-sha256") and name.startswith("original-"):
        pkg = R4Config(serial=TEST_SERIAL).app if name == "original-app-sha256" else R4Config(serial=TEST_SERIAL).test
        return ProbeResult(0, pkg.apk_sha256 + "  original.apk\n")
    if name.endswith("-apksigner") and name.startswith("original-"):
        return ProbeResult(0, "Signer #1 certificate SHA-256 digest: " + R4Config(serial=TEST_SERIAL).r1_certificate_sha256 + "\nVerified using v2 scheme (APK Signature Scheme v2): true\nVerified using v3 scheme (APK Signature Scheme v3): true\n")
    if name == "original-app-badging":
        return ProbeResult(0, "package: name='org.motoprint.e2d1' versionCode='1' versionName='0.1-e2d1-sim'\nsdkVersion:'24'\ntargetSdkVersion:'28'\n")
    if name == "original-test-badging":
        return ProbeResult(0, "package: name='org.motoprint.e2d1.test' versionCode='' versionName=''\nsdkVersion:'24'\ntargetSdkVersion:'28'\n")
    if name == "original-app-manifest":
        return ProbeResult(0, 'E: manifest\nA: package="org.motoprint.e2d1"\nE: uses-sdk\n')
    if name == "original-test-manifest":
        return ProbeResult(0, 'E: manifest\nA: package="org.motoprint.e2d1.test"\nE: instrumentation\nA: android:targetPackage(0x01010021)="org.motoprint.e2d1"\n')
    if name.endswith("-no-usb-backend") and name.startswith("original-"):
        return ProbeResult(0, "PASS: physical USB backend and Android USB symbols absent\n")
    if name == "r1-sha256": return ProbeResult(0, R4Config(serial=TEST_SERIAL).r1_sha256 + "  experiments/e2d1/artifacts/e2d1-test-r1.apk\n")
    if name == "r1-apksigner": return ProbeResult(0, "Signer #1 certificate SHA-256 digest: " + R4Config(serial=TEST_SERIAL).r1_certificate_sha256 + "\nVerified using v2 scheme (APK Signature Scheme v2): true\nVerified using v3 scheme (APK Signature Scheme v3): true\n")
    if name == "r1-badging": return ProbeResult(0, "package: name='org.motoprint.e2d1.test' versionCode='' versionName=''\nsdkVersion:'24'\ntargetSdkVersion:'28'\n")
    if name == "r1-manifest": return ProbeResult(0, 'E: manifest\nA: package="org.motoprint.e2d1.test"\nE: instrumentation\nA: android:targetPackage(0x01010021)="org.motoprint.e2d1"\n')
    if name == "r1-no-usb-backend": return ProbeResult(0, "PASS: physical USB backend and Android USB symbols absent\n")
    raise AssertionError(f"Unmapped fake probe {name}")


# Replace only the expected digest in the fake test configuration; production
# validation retains its fixed historical digest and never accepts this fixture.
_original_capture = r4_live_preflight._read_r2_report_capture

def _synthetic_capture(path, config):
    expected = (EVIDENCE / "inventario-6.txt").read_bytes()
    digest = hashlib.sha256(expected).hexdigest()
    return _original_capture(path, replace(config, r2_report_size=len(expected), r2_report_sha256=digest))

class LivePreflightAdapterTests(unittest.TestCase):
    def setUp(self):
        patcher = patch.object(r4_live_preflight, "_read_r2_report_capture", side_effect=_synthetic_capture)
        patcher.start()
        self.addCleanup(patcher.stop)

    def test_synthetic_baseline_rejected_by_real_runner_before_any_probe(self):
        with tempfile.TemporaryDirectory() as directory:
            evidence = Path(directory) / "evidence"
            config_file = Path(directory) / 'config.json'
            config_data = asdict(R4Config(serial=TEST_SERIAL)); config_data.pop('serial')
            config_file.write_text(json.dumps(config_data))
            with patch.object(r4_live_preflight, "_read_r2_report_capture", _original_capture), \
                 patch.object(run_r4_readonly, "subprocess_executor") as executor, \
                 patch("sys.argv", ["run_r4_readonly.py", "--evidence", str(evidence), "--serial", TEST_SERIAL, "--android-sdk", str(TEST_SDK), "--baseline-report", str(EVIDENCE / "inventario-6.txt"), "--config", str(config_file)]), \
                 contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                self.assertEqual(run_r4_readonly.main(), 1)
                executor.assert_not_called()

    def test_fake_baseline_tampering_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            bad = Path(directory) / "baseline.txt"
            good = (EVIDENCE / "inventario-6.txt").read_bytes()
            bad.write_bytes(b"X" + good[1:])
            with self.assertRaises(PreflightError):
                _synthetic_capture(bad, R4Config(serial=TEST_SERIAL))

    def test_explicit_config_rejects_missing_and_unknown_fields(self):
        with tempfile.TemporaryDirectory() as directory:
            path=Path(directory) / "config.json"
            data=asdict(R4Config(serial=TEST_SERIAL)); data.pop("serial")
            missing=dict(data); missing.pop("app")
            for bad in (missing, dict(data, unknown="not permitted")):
                path.write_text(json.dumps(bad))
                with self.assertRaises(ValueError):
                    run_r4_readonly.load_private_config(path, TEST_SERIAL)
            path.write_text(json.dumps(data))
            self.assertEqual(run_r4_readonly.load_private_config(path, TEST_SERIAL), R4Config(serial=TEST_SERIAL))

    def test_serial_must_be_explicit(self):
        with self.assertRaises(TypeError):
            R4Config()

    def test_process_parser_distinguishes_observations(self):
        app = R4Config(serial=TEST_SERIAL).app.package
        test = R4Config(serial=TEST_SERIAL).test.package
        # R2/R3 document PID <ID_LOCAL>; no complete raw ps table survived.
        raw = (PS_HEADER + "synthetic1\t31415  1 10000 1000 wait 00000000 S " + app + "\n"
               + "synthetic2 31416 1 10000 1000 wait 00000000 R " + test + "\n"
               + "synthetic1 31417 1 10000 1000 wait 00000000 D " + app + ":worker\n"
               + "synthetic2 31418 1 10000 1000 wait 00000000 S " + test + ":remote\n"
               + PS_ROW)
        summary = parse_process_list(raw, app, test)
        self.assertEqual([p["kind"] for p in summary["related_processes"]],
                         ["main", "instrumentation_package", "possible_app_secondary", "possible_test_secondary"])
        self.assertEqual(summary["related_processes"][0]["pid"], 31415)
        self.assertEqual(summary["observed_rows"], 5)
        empty = parse_process_list(PS_HEADER + PS_ROW, app, test)
        self.assertEqual(empty["related_processes"], [])
        self.assertEqual(empty["interpretation"], "informational_snapshot_only")

    def test_process_parser_rejects_ambiguous_or_incomplete_tables(self):
        app, test = R4Config(serial=TEST_SERIAL).app.package, R4Config(serial=TEST_SERIAL).test.package
        archived = json.loads((EVIDENCE / "process-header-only.json").read_text())["stdout"]
        for raw in ("", PS_HEADER, archived, PS_HEADER + PS_ROW.rstrip("\n"),
                    "USER PID NAME\n" + PS_ROW,
                    PS_HEADER + "shell 123 1 1234 512 poll 00000000\n",
                    PS_HEADER + PS_ROW + PS_ROW):
            with self.subTest(raw=raw), self.assertRaises(PreflightError):
                parse_process_list(raw, app, test)

    def test_process_parser_accepts_complete_synthetic_android7_layout(self):
        capture = json.loads((EVIDENCE / "process-complete.json").read_text())
        self.assertEqual(capture["exit_code"], 0)
        self.assertEqual(capture["stderr"], "")
        parsed = parse_process_list(capture["stdout"], R4Config(serial=TEST_SERIAL).app.package, R4Config(serial=TEST_SERIAL).test.package)
        self.assertEqual(parsed["observed_rows"], 2)
        self.assertEqual(parsed["related_processes"], [])

    def test_synthetic_empty_wchan_and_ambiguous_rows(self):
        capture = json.loads((EVIDENCE / "process-empty-wchan.json").read_text())["stdout"]
        header, *rows = capture.splitlines()
        empty = next(row for row in rows if len(row.split()) == 8)
        parsed = parse_process_list(capture, R4Config(serial=TEST_SERIAL).app.package, R4Config(serial=TEST_SERIAL).test.package)
        self.assertEqual(parsed["observed_rows"], len(rows))
        related = empty.replace("synthetic_process", R4Config(serial=TEST_SERIAL).app.package + ":worker")
        parsed = parse_process_list(header + "\n" + related + "\n", R4Config(serial=TEST_SERIAL).app.package, R4Config(serial=TEST_SERIAL).test.package)
        self.assertEqual(parsed["related_processes"][0]["kind"], "possible_app_secondary")
        for row in (" ".join(empty.split()), empty[:46] + "zzzzzzzz" + empty[54:],
                    empty[:55] + "?" + empty[56:], empty[:57] + "bad name",
                    empty[:35] + empty[36:], empty.rstrip("synthetic_process")):
            with self.subTest(row=row), self.assertRaises(PreflightError):
                parse_process_list(header + "\n" + row + "\n", R4Config(serial=TEST_SERIAL).app.package, R4Config(serial=TEST_SERIAL).test.package)

    def test_process_parser_rejects_mutations_of_synthetic_rows(self):
        capture = json.loads((EVIDENCE / "process-complete.json").read_text())["stdout"]
        header, first, *_ = capture.splitlines()
        columns = first.split()
        mutations = []
        for index, bad in ((1, "bad"), (6, "nothex"), (7, "?"), (8, "bad\x00name"), (8, "")):
            changed = columns.copy()
            changed[index] = bad
            mutations.append(header + "\n" + " ".join(changed) + "\n")
        mutations.extend((header + "\n" + " ".join(columns[:7] + columns[8:]) + "\n",
                          header + "\n" + first,
                          header.replace(" PC ", " XX ") + "\n" + first + "\n",
                          header + "\n" + first + "\n\n"))
        for raw in mutations:
            with self.subTest(raw=raw), self.assertRaises(PreflightError):
                parse_process_list(raw, R4Config(serial=TEST_SERIAL).app.package, R4Config(serial=TEST_SERIAL).test.package)

    def test_process_failures_stop_before_next_probe(self):
        for bad in (ProbeResult(1, PS_HEADER + PS_ROW, "device offline"),
                    ProbeResult(0, PS_HEADER), ProbeResult(0, PS_HEADER + PS_ROW.rstrip("\n"))):
            called = []
            def fake(spec):
                called.append(spec.name)
                return bad if spec.name == "process-list" else response(spec)
            with self.subTest(result=bad), self.assertRaises(PreflightError):
                coordinate_preflight(self.build(fake))
            self.assertEqual(called[-1], "process-list")

    def test_record_preserves_complete_ps_and_parser_error_stops(self):
        raw = (PS_HEADER + PS_ROW + "synthetic1 31415 1 10000 1000 wait 00000000 S org.motoprint.e2d1\n"
               + "shell 124 1 1000 100 wait 00000000 S other\n")
        for failure in (False, True):
            called = []
            def fake(spec):
                called.append(spec.name)
                return ProbeResult(0, raw) if spec.name == "process-list" else response(spec)
            with tempfile.TemporaryDirectory() as directory:
                evidence = Path(directory) / "evidence"
                config_file = Path(directory) / 'config.json'
                config_data = asdict(R4Config(serial=TEST_SERIAL)); config_data.pop('serial')
                config_file.write_text(json.dumps(config_data))
                parser_patch = patch.object(run_r4_readonly, "parse_process_list", side_effect=RuntimeError("parser error")) if failure else contextlib.nullcontext()
                with patch.object(run_r4_readonly, "subprocess_executor", fake), parser_patch, \
                     patch("sys.argv", ["run_r4_readonly.py", "--evidence", str(evidence), "--serial", TEST_SERIAL, "--android-sdk", str(TEST_SDK), "--baseline-report", str(EVIDENCE / "inventario-6.txt"), "--config", str(config_file)]), \
                     contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                    result = run_r4_readonly.main()
                self.assertEqual(result, 1 if failure else 0)
                saved = json.loads((evidence / "16-process-list.json").read_text())
                self.assertEqual(saved["stdout"], raw)
                self.assertEqual(saved["stderr"], "")
                self.assertEqual(saved["exit_code"], 0)
                self.assertIn("utc", saved)
                self.assertEqual(saved["argv"][-2:], ["shell", "ps"])
                if failure:
                    self.assertEqual(called[-1], "process-list")
                    self.assertNotIn("process_summary", saved)
                else:
                    self.assertEqual(saved["process_summary"]["related_processes"][0]["pid"], 31415)

    def test_readonly_entrypoint_resolves_apksigner_and_stops_on_local_error(self):
        called = []
        def fake(spec):
            called.append(spec)
            if spec.name == "original-app-apksigner":
                self.assertEqual(spec.argv[:3], ("java", "-jar", str(TEST_SDK / "build-tools/36.0.0/lib/apksigner.jar")))
                raise FileNotFoundError("simulated local executable failure")
            return response(spec)

        with tempfile.TemporaryDirectory() as directory:
            evidence = Path(directory) / "evidence"
            config_file = Path(directory) / 'config.json'
            config_data = asdict(R4Config(serial=TEST_SERIAL)); config_data.pop('serial')
            config_file.write_text(json.dumps(config_data))
            with patch.object(run_r4_readonly, "subprocess_executor", fake), \
                 patch("sys.argv", ["run_r4_readonly.py", "--evidence", str(evidence), "--serial", TEST_SERIAL, "--android-sdk", str(TEST_SDK), "--baseline-report", str(EVIDENCE / "inventario-6.txt"), "--config", str(config_file)]), \
                 contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
                self.assertEqual(run_r4_readonly.main(), 1)
            self.assertEqual(called[-1].name, "original-app-apksigner")
            self.assertEqual(len(called), 18)
            self.assertIn("FileNotFoundError", (evidence / "18-original-app-apksigner.json").read_text())
            self.assertEqual(len(list(evidence.iterdir())), 18)

    def build(self, executor):
        # The source APK/collector/audit scripts are only read to construct the
        # plan. The fake executor prevents subprocess and ADB invocation.
        return build_preflight_steps(
            executor, root=ROOT, collector=ROOT / "tools/collect_inventory.sh",
            baseline_report=EVIDENCE / "inventario-6.txt", config=R4Config(serial=TEST_SERIAL), aapt=str(TEST_SDK / "build-tools/36.0.0/aapt"), apksigner=("java", "-jar", str(TEST_SDK / "build-tools/36.0.0/lib/apksigner.jar")),
        )

    def test_fixture_end_to_end_uses_lazy_coordinator_without_adb(self):
        invoked = []
        def fake(spec):
            invoked.append(spec.name)
            return response(spec)
        steps = self.build(fake)
        names = coordinate_preflight(steps)
        self.assertEqual(names, tuple(step.name for step in steps))
        self.assertEqual(invoked, list(names))
        self.assertTrue(all("install" not in arg and "force-stop" not in arg
                            for step in steps for arg in step.execute.__closure__ or ()
                            if isinstance(arg, str)))

    def test_every_step_failure_stops_before_any_later_probe(self):
        # Exercise failure at the first, a middle, and the final check. The
        # step runner must not invoke any subsequent probe.
        probe_names = [
            "adb-devices", "adb-version", "android-api", "android-build", "android-users",
            "path-app", "package-app", "sha256-app", "path-test", "package-test", "sha256-test",
            "main-shared-prefs", "main-files", "test-home", "report-exact-r2", "process-list",
            "original-app-sha256", "original-app-apksigner", "original-app-badging", "original-app-manifest", "original-app-no-usb-backend",
            "original-test-sha256", "original-test-apksigner", "original-test-badging", "original-test-manifest", "original-test-no-usb-backend",
            "r1-sha256", "r1-apksigner", "r1-badging", "r1-manifest", "r1-no-usb-backend",
        ]
        self.assertEqual([s.name for s in self.build(lambda spec: response(spec))], probe_names)
        for failing in range(len(probe_names)):
            called = []
            def fake(spec):
                called.append(spec.name)
                if len(called) - 1 == failing:
                    return ProbeResult(19, "fixture failure\n")
                return response(spec)
            steps = build_preflight_steps(
                fake, root=ROOT, collector=ROOT / "tools/collect_inventory.sh",
                baseline_report=EVIDENCE / "inventario-6.txt", config=R4Config(serial=TEST_SERIAL), aapt=str(TEST_SDK / "build-tools/36.0.0/aapt"), apksigner=("java", "-jar", str(TEST_SDK / "build-tools/36.0.0/lib/apksigner.jar")),
            )
            with self.subTest(failing_step=probe_names[failing]), self.assertRaises(PreflightError):
                coordinate_preflight(steps)
            self.assertEqual(called, probe_names[:failing + 1])

    def test_specs_are_read_only_and_collector_uses_stdin(self):
        observed = []
        def fake(spec):
            observed.append(spec)
            return response(spec)
        coordinate_preflight(self.build(fake))
        argv = [arg for spec in observed for arg in spec.argv]
        forbidden = {"install", "uninstall", "clear", "force-stop", "input", "am", "start", "broadcast"}
        self.assertFalse(forbidden.intersection(argv))
        inventory = next(spec for spec in observed if spec.name == "main-files")
        self.assertIn("run-as", inventory.argv)
        self.assertEqual(inventory.stdin, (ROOT / "tools/collect_inventory.sh").read_bytes())


if __name__ == "__main__":
    unittest.main()
