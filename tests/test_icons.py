# SPDX-License-Identifier: GPL-3.0-or-later
import json
import re
from pathlib import Path
import subprocess
import sys
import unittest

ROOT = Path(__file__).resolve().parents[1]


class SharedIconTests(unittest.TestCase):
    def test_generated_icons_match_the_shared_source(self):
        result = subprocess.run([sys.executable, str(ROOT / "scripts/icons.py"), "--check"], capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_both_platforms_ship_the_same_icon_names(self):
        names = set(json.loads((ROOT / "design/icons/icons.json").read_text())["icons"])
        android = {p.stem.removeprefix("roma_ic_") for p in (ROOT / "apps/android/overlay/app/src/main/res/drawable").glob("roma_ic_*.xml")}
        ios = {p.stem.removeprefix("roma_") for p in (ROOT / "apps/ios/overlay/bitchat/Assets.xcassets/RomaIcons").glob("roma_*.imageset")}
        self.assertEqual(android, names)
        self.assertEqual(ios, names)

    def test_icon_license_is_preserved(self):
        self.assertIn("MIT License", (ROOT / "design/icons/LICENSE").read_text())

    def test_roma_sources_use_only_shared_icons(self):
        names = set(json.loads((ROOT / "design/icons/icons.json").read_text())["icons"])
        for path in (ROOT / "apps/ios/overlay/bitchat/Roma").rglob("*.swift"):
            for name in re.findall(r"RomaIcon\.(\w+)", path.read_text()):
                self.assertIn(name, names | {"self"}, f"{path.name}: {name}")
            text = path.read_text()
            self.assertFalse("systemImage:" in text or "Image(systemName:" in text, f"{path.name} should use the shared icon set")
        for path in (ROOT / "apps/android/overlay/app/src/main/java/org/roma/messenger").rglob("*.kt"):
            text = path.read_text()
            for name in re.findall(r"R\.drawable\.roma_ic_(\w+)", text):
                self.assertIn(name, names, f"{path.name}: {name}")
            self.assertFalse("material.icons" in text or "Icons." in text, f"{path.name} should use the shared icon set")


if __name__ == "__main__":
    unittest.main()
