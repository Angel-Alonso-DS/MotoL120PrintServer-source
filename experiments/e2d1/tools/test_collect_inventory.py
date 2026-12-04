# SPDX-License-Identifier: GPL-3.0-or-later
from pathlib import Path
import subprocess
import tempfile
import unittest

from r4_inventory import PreflightError, parse_framed_inventory


SCRIPT = Path(__file__).with_name("collect_inventory.sh")
TOKEN = "host-fixture"
SECTION = "files"


def collect(directory, *, token=TOKEN, section=SECTION):
    source = SCRIPT.read_text()
    return subprocess.run(
        ["sh", "-s", "--", str(directory), token, section],
        input=source,
        text=True,
        capture_output=True,
        check=False,
    )


class InventoryCollectorTests(unittest.TestCase):
    def parse(self, result, expected_code=0):
        self.assertEqual(result.returncode, expected_code, result.stderr)
        return parse_framed_inventory(
            result.stdout,
            adb_exit=0,
            expected_token=TOKEN,
            expected_section=SECTION,
        )

    def test_empty_real_directory_emits_explicit_zero_inventory(self):
        with tempfile.TemporaryDirectory() as root:
            inv = self.parse(collect(root))
            self.assertEqual(inv.entries, ())

    def test_regular_files_hidden_files_prn_and_temp(self):
        with tempfile.TemporaryDirectory() as root:
            path = Path(root)
            (path / "informe.txt").write_text("record")
            (path / "one-shot.xml").write_text("prefs")
            (path / "doc.prn").write_bytes(b"PRN")
            (path / "import-a.tmp").write_bytes(b"")
            (path / ".hidden.xml").write_text("hidden")
            inv = self.parse(collect(root))
            self.assertEqual(inv.names, frozenset({"informe.txt", "one-shot.xml", "doc.prn", "import-a.tmp", ".hidden.xml"}))
            self.assertEqual(inv.categorized()["prn"], ("doc.prn",))
            self.assertEqual(inv.categorized()["temporaries"], ("import-a.tmp",))
            self.assertEqual({e.name: e.size for e in inv.entries}, {
                "informe.txt": 6, "one-shot.xml": 5, "doc.prn": 3,
                "import-a.tmp": 0, ".hidden.xml": 6,
            })

    def test_two_dot_hidden_pattern_is_included(self):
        with tempfile.TemporaryDirectory() as root:
            p = Path(root) / "..private"
            p.write_text("x")
            inv = self.parse(collect(root))
            self.assertEqual(inv.names, frozenset({"..private"}))

    def test_unsafe_ascii_and_non_ascii_names_fail_closed(self):
        for filename in ("name with space", "line\nbreak", "café"):
            with self.subTest(filename=filename), tempfile.TemporaryDirectory() as root:
                (Path(root) / filename).write_text("x")
                result = collect(root)
                self.assertEqual(result.returncode, 3)
                self.assertIn("exit=3", result.stdout)
                with self.assertRaises(PreflightError):
                    parse_framed_inventory(result.stdout, adb_exit=0,
                                            expected_token=TOKEN, expected_section=SECTION)

    def test_symlink_is_reported_without_following(self):
        with tempfile.TemporaryDirectory() as root:
            path = Path(root)
            (path / "target.prn").write_bytes(b"data")
            (path / "link.prn").symlink_to(path / "target.prn")
            inv = self.parse(collect(root))
            kinds = {e.name: e.kind for e in inv.entries}
            self.assertEqual(kinds, {"target.prn": "file", "link.prn": "symlink"})
            self.assertIsNone(next(e.size for e in inv.entries if e.name == "link.prn"))

    def test_missing_directory_is_framed_error(self):
        with tempfile.TemporaryDirectory() as root:
            result = collect(Path(root) / "absent")
            self.assertEqual(result.returncode, 2)
            self.assertIn("exit=2 count=0", result.stdout)
            with self.assertRaises(PreflightError):
                parse_framed_inventory(result.stdout, adb_exit=0,
                                        expected_token=TOKEN, expected_section=SECTION)

    def test_unreadable_directory_fails_closed(self):
        with tempfile.TemporaryDirectory() as root:
            path = Path(root) / "private"
            path.mkdir()
            (path / "inside").write_text("x")
            path.chmod(0)
            try:
                result = collect(path)
                self.assertEqual(result.returncode, 2)
                self.assertIn("exit=2 count=0", result.stdout)
            finally:
                path.chmod(0o700)

    def test_invalid_token_or_section_produces_no_claim_of_inventory(self):
        with tempfile.TemporaryDirectory() as root:
            for token, section in (("bad token", SECTION), (TOKEN, "bad/section")):
                result = collect(root, token=token, section=section)
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(result.stdout, "")


if __name__ == "__main__":
    unittest.main()
