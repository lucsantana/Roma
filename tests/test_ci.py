# SPDX-License-Identifier: GPL-3.0-or-later
import importlib.util
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("ci_changes", ROOT / "scripts/ci_changes.py")
ci_changes = importlib.util.module_from_spec(spec)
spec.loader.exec_module(ci_changes)


class ChangedAreaTests(unittest.TestCase):
    def test_unknown_changes_build_everything(self):
        self.assertEqual(ci_changes.areas(None), {"android": True, "apple": True, "desktop": True})
        self.assertEqual(ci_changes.changed_files(""), None)

    def test_each_app_builds_only_for_its_own_sources(self):
        self.assertEqual(ci_changes.areas(["apps/ios/overlay/bitchat/Roma/RomaUI.swift"]),
                         {"android": False, "apple": True, "desktop": False})
        self.assertEqual(ci_changes.areas(["apps/desktop/nostr/src/main/kotlin/org/roma/desktop/nostr/RelayPool.kt"]),
                         {"android": False, "apple": False, "desktop": True})

    def test_android_overlay_also_builds_desktop_which_copies_it(self):
        self.assertEqual(ci_changes.areas(["apps/android/overlay/app/src/main/java/org/roma/messenger/radio/RadioModels.kt"]),
                         {"android": True, "apple": False, "desktop": True})

    def test_shared_inputs_build_everything(self):
        for path in ("scripts/prepare.py", "shared/audio/RomaAudio.cpp", "design/palette.json",
                     ".github/workflows/ci.yml", "upstream.lock.json"):
            self.assertEqual(ci_changes.areas([path]), {"android": True, "apple": True, "desktop": True}, path)

    def test_docs_and_python_tests_need_no_app_build(self):
        self.assertEqual(ci_changes.areas(["docs/desktop.md", "README.md", "tests/test_prepare.py"]),
                         {"android": False, "apple": False, "desktop": False})


if __name__ == "__main__":
    unittest.main()
