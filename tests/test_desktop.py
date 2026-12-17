# SPDX-License-Identifier: GPL-3.0-or-later
from pathlib import Path
import plistlib
import unittest

ROOT = Path(__file__).resolve().parents[1]


class DesktopTests(unittest.TestCase):
    def test_macos_target_can_reach_usb_radios_and_audio_input(self):
        ios = ROOT / ".build/ios"
        self.assertTrue(ios.exists(), "Prepare iOS before running tests")
        entitlements = plistlib.loads((ios / "bitchat/bitchat-macOS.entitlements").read_bytes())
        for key in ("com.apple.security.app-sandbox", "com.apple.security.device.serial",
                    "com.apple.security.device.audio-input", "com.apple.security.device.bluetooth"):
            self.assertIs(entitlements.get(key), True, key)

    def test_ci_builds_the_mac_app(self):
        workflow = (ROOT / ".github/workflows/ci.yml").read_text()
        self.assertIn("-scheme 'bitchat (macOS)'", workflow)
        self.assertIn("roma-macos-debug", workflow)

    def test_mac_specific_code_is_guarded(self):
        overlay = ROOT / "apps/ios/overlay/bitchat/Roma"
        serial = (overlay / "Radio/MeshtasticSerial.swift").read_text()
        guard = serial.rindex("#if os(macOS)", 0, serial.index("final class MeshtasticSerialLink"))
        self.assertNotIn("#endif", serial[guard:serial.index("final class MeshtasticSerialLink")])
        for name in ("Audio/AudioPane.swift", "Radio/MeshtasticPane.swift", "RomaRootView.swift"):
            text = (overlay / name).read_text()
            for api in ("NSSavePanel", "connectSerial", "sideRail"):
                if api in text:
                    self.assertIn("#if os(macOS)", text, f"{name} uses {api}")


if __name__ == "__main__":
    unittest.main()
