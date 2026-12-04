# SPDX-License-Identifier: GPL-3.0-or-later
from pathlib import Path
import unittest

from r4_inventory import (
    CheckObservation,
    CheckStep,
    DirectoryInventory,
    Entry,
    PackageIdentity,
    PreflightError,
    parse_archived_ls,
    format_framed_inventory,
    coordinate_preflight,
    parse_framed_inventory,
    run_fail_fast,
    validate_digest_pair,
    validate_inventory_baseline,
    validate_package_identity,
)


TOKEN = "preflight-test"


def framed(section="files", entries=(), *, exit_code=0, count=None):
    lines = [f"E2D1INV/1 BEGIN {TOKEN} {section}"]
    import json
    lines.extend("E2D1INV/1 ENTRY " + json.dumps(e, separators=(",", ":")) for e in entries)
    if count is None:
        count = len(entries)
    lines.append(f"E2D1INV/1 END {TOKEN} {section} exit={exit_code} count={count}")
    return "\n".join(lines) + "\n"


class FramedInventoryTests(unittest.TestCase):
    def parse(self, entries=(), **kwargs):
        return parse_framed_inventory(framed(entries=entries, **kwargs), adb_exit=0,
                                      expected_token=TOKEN, expected_section="files")

    def test_explicit_empty_directory_is_valid(self):
        self.assertEqual(self.parse().entries, ())

    def test_structured_producer_round_trip(self):
        produced = format_framed_inventory(TOKEN, "files", [Entry("sample.prn", "file", 5)])
        self.assertEqual(parse_framed_inventory(produced, adb_exit=0,
                                                expected_token=TOKEN, expected_section="files").entries,
                         (Entry("sample.prn", "file", 5),))

    def test_one_shot_preference_report_prn_and_temporary_classification(self):
        inv = self.parse([
            {"name": "one-shot.xml", "kind": "file", "size": 144},
            {"name": "informe.txt", "kind": "file", "size": 501},
            {"name": "sample.prn", "kind": "file", "size": 5},
            {"name": "import-23.tmp", "kind": "file", "size": 0},
        ])
        self.assertEqual(inv.categorized(), {
            "preferences": ("one-shot.xml",), "prn": ("sample.prn",),
            "temporaries": ("import-23.tmp",), "reports": ("informe.txt",),
        })

    def test_adb_remote_error_malformed_incomplete_and_unexpected_empty_fail(self):
        for output, code in (("", 0), ("E2D1INV/1 BEGIN", 0),
                             (framed(exit_code=1), 0), (framed(count=1), 0),
                             (framed() + "noise\n", 0)):
            with self.subTest(output=output):
                with self.assertRaises(PreflightError):
                    parse_framed_inventory(output, adb_exit=code,
                                           expected_token=TOKEN, expected_section="files")
        with self.assertRaises(PreflightError):
            parse_framed_inventory(framed(), adb_exit=1,
                                   expected_token=TOKEN, expected_section="files")

    def test_malformed_json_duplicate_dot_and_duplicate_names_fail(self):
        bads = [
            f"E2D1INV/1 BEGIN {TOKEN} files\nE2D1INV/1 ENTRY {{bad}}\nE2D1INV/1 END {TOKEN} files exit=0 count=1\n",
            framed(entries=[{"name": ".", "kind": "directory"}]),
            framed(entries=[{"name": "x", "kind": "file"}, {"name": "x", "kind": "file"}]),
            framed(entries=[{"name": "../x", "kind": "file"}]),
        ]
        for text in bads:
            with self.subTest(text=text), self.assertRaises(PreflightError):
                parse_framed_inventory(text, adb_exit=0, expected_token=TOKEN, expected_section="files")

    def test_token_section_and_count_are_bound(self):
        with self.assertRaises(PreflightError):
            parse_framed_inventory(framed(), adb_exit=0, expected_token="other", expected_section="files")
        with self.assertRaises(PreflightError):
            parse_framed_inventory(framed(), adb_exit=0, expected_token=TOKEN, expected_section="prefs")


class SyntheticArchivedFormatTests(unittest.TestCase):
    def test_synthetic_empty_shared_prefs_and_files_are_parsed(self):
        root = Path(__file__).resolve().parents[1]
        evidence = root / "tests/fixtures/r4_synthetic"
        prefs_raw = (evidence / "inventario-4.txt").read_text()
        files_raw = (evidence / "inventario-5.txt").read_text()
        prefs = prefs_raw.split("\n", 2)[2]
        files = files_raw.split("\n", 2)[2]
        self.assertEqual(parse_archived_ls(prefs, exit_code=0), ())
        parsed_files = parse_archived_ls(files, exit_code=0)
        self.assertEqual(parsed_files, (Entry("informe.txt", "file", 501),))
        validate_inventory_baseline((), {})
        validate_inventory_baseline(parsed_files, {"informe.txt": ("file", 501)})
        with self.assertRaises(PreflightError):
            validate_inventory_baseline(parsed_files, {})

    def test_synthetic_fixtures_use_same_lazy_coordinator(self):
        root = Path(__file__).resolve().parents[1]
        evidence = root / "tests/fixtures/r4_synthetic"
        called = []
        def make_step(name, filename, expected):
            def execute():
                called.append(name)
                wrapped = (evidence / filename).read_text()
                lines = wrapped.splitlines()
                exit_line = next((x for x in lines if x.startswith("exit=")), None)
                if exit_line is None:
                    return CheckObservation(name, 1, "", lambda _: False)
                command_exit = int(exit_line.split("=", 1)[1])
                # Archived wrapper has command + exit metadata before stdout.
                index = lines.index(exit_line)
                payload = "\n".join(lines[index + 1:]) + "\n"
                def validate(text):
                    parsed = parse_archived_ls(text, exit_code=command_exit)
                    validate_inventory_baseline(parsed, expected)
                    return True
                return CheckObservation(name, command_exit, payload, validate)
            return CheckStep(name, execute)
        steps = [
            make_step("shared_prefs", "inventario-4.txt", {}),
            make_step("files", "inventario-5.txt", {"informe.txt": ("file", 501)}),
        ]
        self.assertEqual(coordinate_preflight(steps), ("shared_prefs", "files"))
        self.assertEqual(called, ["shared_prefs", "files"])

    def test_archived_listing_must_explicitly_prove_empty_and_be_complete(self):
        valid_empty = "total 32\ndrwxrwx--x 2 synthetic1 synthetic1 4096 2026-12-01 16:45 .\ndrwx------ 5 synthetic1 synthetic1 4096 2026-12-01 16:45 ..\n"
        self.assertEqual(parse_archived_ls(valid_empty, exit_code=0), ())
        for output, status in (("", 0), ("total 0\n", 0),
                               (valid_empty.rstrip("\n"), 0), (valid_empty, 1),
                               ("total 0\nmalformed\n", 0)):
            with self.subTest(output=output, status=status), self.assertRaises(PreflightError):
                parse_archived_ls(output, exit_code=status)


class IdentityAndFailFastTests(unittest.TestCase):
    def test_digest_both_codes_output_and_value_are_required(self):
        good = "a" * 64
        self.assertEqual(validate_digest_pair(0, 0, good + "  -\n", good), good)
        for adb, sha, output, expected in (
            (1, 0, good + "  -\n", good), (0, 1, good + "  -\n", good),
            (0, 0, "", good), (0, 0, "b" * 64 + "  -\n", good),
            (0, 0, good + "\nextra\n", good),
        ):
            with self.subTest(adb=adb, sha=sha, output=output), self.assertRaises(PreflightError):
                validate_digest_pair(adb, sha, output, expected)

    def identity(self):
        return PackageIdentity("org.motoprint.e2d1", 12001, 1, "0.1-e2d1-sim",
                               "/data/app/org.motoprint.e2d1-1",
                               "/data/app/org.motoprint.e2d1-1/base.apk",
                               "a" * 64, "b" * 64)

    def test_package_identity_requires_all_fields_and_valid_paths(self):
        good = self.identity()
        validate_package_identity(good, good)
        fields = {f: getattr(good, f) for f in PackageIdentity.__dataclass_fields__}
        for field, wrong in (("package", "wrong.pkg"), ("uid", 12002), ("version_code", 2),
                             ("version_name", ""), ("code_path", "/data/other/app"),
                             ("apk_path", "/data/app/not-base.apk"), ("apk_sha256", ""),
                             ("certificate_sha256", "c" * 64)):
            changed = dict(fields)
            changed[field] = wrong
            with self.subTest(field=field), self.assertRaises(PreflightError):
                validate_package_identity(PackageIdentity(**changed), good)

    def test_null_version_name_is_valid_when_both_sides_agree(self):
        test_pkg = PackageIdentity("org.motoprint.e2d1.test", 12002, 0, None,
                                   "/data/app/org.motoprint.e2d1.test-1",
                                   "/data/app/org.motoprint.e2d1.test-1/base.apk",
                                   "c" * 64, "b" * 64)
        validate_package_identity(test_pkg, test_pkg)

    def test_fail_fast_stops_at_first_error_and_rejects_empty_output(self):
        visited = []
        def check(name, exit_code, output, validation=lambda _s: True):
            def wrapped(s):
                return validation(s)
            def execute():
                visited.append(name)
                return CheckObservation(name, exit_code, output, wrapped)
            return CheckStep(name, execute)
        with self.assertRaises(PreflightError):
            run_fail_fast([check("first", 0, "ok"), check("broken", 1, "bad"), check("later", 0, "ok")])
        self.assertEqual(visited, ["first", "broken"])
        visited.clear()
        with self.assertRaises(PreflightError):
            run_fail_fast([check("empty", 0, ""), check("later", 0, "ok")])
        self.assertEqual(visited, ["empty"])

    def test_coordinator_first_and_middle_failures_do_not_execute_later_steps(self):
        for failing_index in (0, 1):
            visited = []
            steps = []
            for index in range(3):
                def execute(i=index):
                    visited.append(i)
                    code = 7 if i == failing_index else 0
                    return CheckObservation(str(i), code, "present", lambda _: True)
                steps.append(CheckStep(str(index), execute))
            with self.subTest(failing_index=failing_index), self.assertRaises(PreflightError):
                coordinate_preflight(steps)
            self.assertEqual(visited, list(range(failing_index + 1)))

    def test_validator_failure_is_fail_fast(self):
        visited = []
        def invalid(_):
            raise ValueError("mismatch")
        def later(_):
            visited.append("later")
            return True
        def invalid_step():
            visited.append("invalid")
            return CheckObservation("invalid", 0, "present", invalid)
        def later_step():
            return CheckObservation("later", 0, "present", later)
        with self.assertRaises(PreflightError):
            run_fail_fast([CheckStep("invalid", invalid_step), CheckStep("later", later_step)])
        self.assertEqual(visited, ["invalid"])

    def test_explicit_false_validator_result_fails(self):
        visited = []
        def false_result(_):
            return False
        def false_step():
            visited.append("false")
            return CheckObservation("false", 0, "present", false_result)
        def later_step():
            visited.append("later")
            return CheckObservation("later", 0, "present", lambda _: True)
        with self.assertRaises(PreflightError):
            run_fail_fast([CheckStep("false", false_step), CheckStep("later", later_step)])
        self.assertEqual(visited, ["false"])


if __name__ == "__main__":
    unittest.main()
