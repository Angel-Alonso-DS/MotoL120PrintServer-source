# SPDX-License-Identifier: GPL-3.0-or-later
"""Host-only tests for the conservative adb devices -l parser."""

import unittest

from adb_devices import Device, parse_adb_devices, require_expected_device as _require_expected_device

TEST_SERIAL = "192.0.2.42:5555"

def require_expected_device(output):
    return _require_expected_device(output, TEST_SERIAL)


class AdbDevicesParserTests(unittest.TestCase):
    def test_expected_serial_must_be_explicit(self):
        with self.assertRaises(TypeError):
            _require_expected_device("List of devices attached\n")

    def test_valid_row_separated_by_spaces(self):
        result = require_expected_device(
            "List of devices attached\n"
            "192.0.2.42:5555 device product:athene model:Moto_G4\n"
        )
        self.assertEqual(result, Device(
            "192.0.2.42:5555", "device", ("product:athene", "model:Moto_G4")
        ))

    def test_valid_row_separated_by_tabs(self):
        result = require_expected_device(
            "List of devices attached\r\n"
            "192.0.2.42:5555\tdevice\tproduct:athene\tmodel:Moto_G4\r\n"
        )
        self.assertEqual(result.serial, "192.0.2.42:5555")
        self.assertEqual(result.state, "device")

    def test_offline_rejected(self):
        with self.assertRaisesRegex(ValueError, "state is 'offline'"):
            require_expected_device(
                "List of devices attached\n192.0.2.42:5555 offline\n"
            )

    def test_unauthorized_rejected(self):
        with self.assertRaisesRegex(ValueError, "state is 'unauthorized'"):
            require_expected_device(
                "List of devices attached\n192.0.2.42:5555 unauthorized\n"
            )

    def test_two_devices_rejected(self):
        output = (
            "List of devices attached\n"
            "192.0.2.42:5555 device\n"
            "emulator-5554 device product:sdk\n"
        )
        with self.assertRaisesRegex(ValueError, "found 2"):
            require_expected_device(output)

    def test_empty_output_rejected(self):
        with self.assertRaisesRegex(ValueError, "empty"):
            require_expected_device("")

    def test_header_only_rejected_as_no_devices(self):
        with self.assertRaisesRegex(ValueError, "found 0"):
            require_expected_device("List of devices attached\n\n")

    def test_malformed_header_rejected(self):
        with self.assertRaisesRegex(ValueError, "header"):
            require_expected_device("devices attached\n192.0.2.42:5555 device\n")

    def test_malformed_row_rejected(self):
        with self.assertRaisesRegex(ValueError, "malformed device row"):
            parse_adb_devices("List of devices attached\nnot-a-row\n")

    def test_malformed_long_detail_rejected(self):
        with self.assertRaisesRegex(ValueError, "malformed device detail"):
            parse_adb_devices(
                "List of devices attached\n192.0.2.42:5555 device bad-detail\n"
            )

    def test_wrong_serial_rejected(self):
        with self.assertRaisesRegex(ValueError, "unexpected device serial"):
            require_expected_device("List of devices attached\nemulator-5554 device\n")


if __name__ == "__main__":
    unittest.main()
