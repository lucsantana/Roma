# SPDX-License-Identifier: GPL-3.0-or-later
import importlib.util
import json
from pathlib import Path
import plistlib
import re
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("prepare", ROOT / "scripts/prepare.py")
prepare = importlib.util.module_from_spec(spec)
spec.loader.exec_module(prepare)


class PreparationSafetyTests(unittest.TestCase):
    def test_changed_upstream_fails_without_rewriting_file(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "source"
            path.write_text("changed implementation")
            with self.assertRaises(ValueError):
                prepare.replace_exact(path, "expected upstream", "replacement")
            self.assertEqual(path.read_text(), "changed implementation")

    def test_ambiguous_match_fails_without_partial_edit(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "source"
            path.write_text("needle needle")
            with self.assertRaises(ValueError):
                prepare.replace_exact(path, "needle", "replacement")
            self.assertEqual(path.read_text(), "needle needle")

    def test_existing_output_is_never_overwritten(self):
        original_root = prepare.ROOT
        with tempfile.TemporaryDirectory() as directory:
            prepare.ROOT = Path(directory)
            try:
                (prepare.ROOT / "upstream.lock.json").write_bytes((ROOT / "upstream.lock.json").read_bytes())
                output = prepare.ROOT / ".build/android"
                output.mkdir(parents=True)
                sentinel = output / "local-work"
                sentinel.write_text("preserve this work")
                with self.assertRaises(FileExistsError):
                    prepare.prepare("android", offline=True)
                self.assertEqual(sentinel.read_text(), "preserve this work")
            finally:
                prepare.ROOT = original_root

    def test_refresh_never_touches_an_output_it_did_not_make(self):
        original_root = prepare.ROOT
        with tempfile.TemporaryDirectory() as directory:
            prepare.ROOT = Path(directory)
            try:
                (prepare.ROOT / "upstream.lock.json").write_bytes((ROOT / "upstream.lock.json").read_bytes())
                output = prepare.ROOT / ".build/android"
                output.mkdir(parents=True)
                sentinel = output / "local-work"
                sentinel.write_text("preserve this work")
                with self.assertRaises(FileExistsError):
                    prepare.prepare("android", offline=True, refresh=True)
                self.assertEqual(sentinel.read_text(), "preserve this work")
            finally:
                prepare.ROOT = original_root

    def test_refresh_keeps_build_outputs_caches_and_local_settings_only(self):
        with tempfile.TemporaryDirectory() as directory:
            previous, stage = Path(directory) / "previous", Path(directory) / "stage"
            for path in ("build/out", ".gradle/cache", "app/build/apk", "app/.cxx/obj", "nostr/.kotlin/x",
                         "local.properties", "Configs/Local.xcconfig", "app/src/main/Main.kt", "app/build/nested/build/x"):
                (previous / path).parent.mkdir(parents=True, exist_ok=True)
                (previous / path).write_text(path)
            (stage / "app/src/main").mkdir(parents=True)
            (stage / "app/src/main/Main.kt").write_text("regenerated")
            kept = sorted(str(path) for path in prepare.kept_paths(previous, stage))
            self.assertEqual(kept, sorted([".gradle", "build", "app/build", "app/.cxx", "nostr/.kotlin",
                                           "local.properties", "Configs/Local.xcconfig"]))

    def test_cached_revision_is_not_fetched_again(self):
        lock = json.loads((ROOT / "upstream.lock.json").read_text())["android"]
        cache = ROOT / ".upstream" / lock["cache"]
        if not cache.exists():
            self.skipTest("Prepare Android first")
        self.assertTrue(prepare.has_commit(cache, lock["revision"]))
        self.assertFalse(prepare.has_commit(cache, "0" * 40))

    def test_overlays_replace_only_reviewed_upstream_files(self):
        """A whole-file overlay silently drops upstream changes; patch with replace_exact instead."""
        lock = json.loads((ROOT / "upstream.lock.json").read_text())
        allowed = {
            # Roma's launcher icons and launch screen.
            "android": re.compile(r"app/src/main/res/(mipmap-[a-z]+dpi/ic_launcher[a-z_]*\.png|drawable/ic_launcher_[a-z]+\.xml)"
                                  r"|app/gradle\.lockfile|gradle/verification-metadata\.xml"),
            "ios": re.compile(r"bitchat/LaunchScreen\.storyboard|bitchat/Assets\.xcassets/AppIcon\.appiconset/.+"),
        }
        for platform in ("android", "ios"):
            cache = ROOT / ".upstream" / lock[platform]["cache"]
            if not cache.exists():
                self.skipTest("Prepare both platforms first")
            upstream = set(prepare.git("ls-tree", "-r", "--name-only", lock[platform]["revision"], cwd=cache).splitlines())
            overlay = ROOT / "apps" / platform / "overlay"
            for path in sorted(overlay.rglob("*")):
                name = path.relative_to(overlay).as_posix()
                if path.is_file() and name in upstream:
                    self.assertTrue(allowed[platform].fullmatch(name), f"{platform} overlay replaces upstream {name}")


class GeneratedSourceTests(unittest.TestCase):
    """Run after preparation. Checks actual upstream files, not fabricated network success."""

    def test_generated_identity_and_entry_points(self):
        android = ROOT / ".build/android"
        ios = ROOT / ".build/ios"
        self.assertTrue(android.exists(), "Prepare both platforms before running tests")
        self.assertTrue(ios.exists(), "Prepare both platforms before running tests")
        self.assertIn(f'applicationId = "{prepare.APP_ID}"', (android / "app/build.gradle.kts").read_text())
        manifest = (android / "app/src/main/AndroidManifest.xml").read_text()
        self.assertNotIn("com.bitchat.android.permission.FORCE_FINISH", manifest)
        self.assertIn(f"{prepare.APP_ID}.permission.FORCE_FINISH", manifest)
        self.assertIn("org.roma.messenger.RomaRoot", (android / "app/src/main/java/com/bitchat/android/MainActivity.kt").read_text())
        self.assertIn("RomaRootView(runtime: runtime) { ContentView() }", (ios / "bitchat/BitchatApp.swift").read_text())
        config = (ios / "Configs/Release.xcconfig").read_text()
        self.assertIn(f"PRODUCT_BUNDLE_IDENTIFIER = {prepare.APP_ID}\n", config)
        self.assertIn("DEVELOPMENT_TEAM =\n", config)
        plist = plistlib.loads((ios / "bitchat/Info.plist").read_bytes())
        self.assertEqual(plist["CFBundleDisplayName"], "ROMA Dev")
        self.assertIn("bluetooth-central", plist["UIBackgroundModes"])
        self.assertIn("bluetooth-peripheral", plist["UIBackgroundModes"])

    def test_ble_gatt_identifiers_match_across_platforms_and_build_modes(self):
        android = (ROOT / ".build/android/app/src/main/java/com/bitchat/android/util/AppConstants.kt").read_text()
        ios = (ROOT / ".build/ios/bitchat/Services/BLE/BLEService.swift").read_text()
        for android_name, ios_name in (("SERVICE_UUID", "serviceUUID"),
                                       ("CHARACTERISTIC_UUID", "characteristicUUID")):
            android_ids = re.findall(rf'{android_name}: UUID = UUID.fromString\("([A-F0-9-]+)"\)', android)
            ios_ids = re.findall(rf'static let {ios_name} = CBUUID\(string: "([A-F0-9-]+)"\)', ios)
            self.assertEqual(len(android_ids), 1)
            self.assertEqual(ios_ids, android_ids, "Every iOS build must discover the Android/public Bitchat BLE service")

    def test_upstream_network_and_license_bytes_preserved_except_discovery_selection(self):
        lock = json.loads((ROOT / "upstream.lock.json").read_text())
        prefixes = {
            "android": ("app/src/main/java/com/bitchat/android/mesh/", "app/src/main/java/com/bitchat/android/protocol/", "app/src/main/java/com/bitchat/android/noise/"),
            "ios": ("bitchat/Services/BLE/", "bitchat/Noise/", "bitchat/Protocols/"),
        }
        for platform, entry in lock.items():
            if platform == "schema":
                continue
            cache = ROOT / ".upstream" / entry["cache"]
            tree = ROOT / ".build" / platform
            names = prepare.git("ls-tree", "-r", "--name-only", entry["revision"], cwd=cache).splitlines()
            checked = 0
            for name in names:
                if name == entry["license_file"] or name.startswith(prefixes[platform]):
                    original = subprocess.check_output(["git", "show", f'{entry["revision"]}:{name}'], cwd=cache)
                    if platform == "ios" and name == "bitchat/Services/BLE/BLEService.swift":
                        # Only remove the upstream Debug/testnet selector. All other
                        # bytes, including packet handling and crypto, stay protected.
                        selector = re.compile(
                            rb'    #if DEBUG\n'
                            rb'    static let serviceUUID = CBUUID\(string: "F47B5E2D-4A9E-4C5A-9B3F-8E1D2C3A4B5A"\) // testnet\n'
                            rb'    #else\n'
                            rb'(    static let serviceUUID = CBUUID\(string: "F47B5E2D-4A9E-4C5A-9B3F-8E1D2C3A4B5C"\) // mainnet\n)'
                            rb'    #endif\n')
                        original, count = selector.subn(rb'\1', original)
                        self.assertEqual(count, 1, "Review upstream discovery changes explicitly")
                    self.assertEqual((tree / name).read_bytes(), original, f"Unexpected protocol/license change: {platform}/{name}")
                    checked += 1
            self.assertGreater(checked, 10, "A source layout change requires reviewing the protected paths")

    def test_android_downloads_target_roma(self):
        base = ROOT / ".build/android/app/src/main/java/com/bitchat/android/util"
        for name in ("GitHubReleaseClient.kt", "ApkDownloadSource.kt"):
            content = (base / name).read_text()
            self.assertIn("lucsantana/Roma", content)
            self.assertNotIn("permissionlesstech/bitchat-android/releases", content)


class SharedVectorTests(unittest.TestCase):
    def test_every_vector_reaches_kotlin_and_swift(self):
        data = prepare.load_vectors()
        kotlin, swift = prepare.kotlin_vectors(data), prepare.swift_vectors(data)
        for group in ("audio_envelopes", "audio_envelopes_rejected", "audio_pairings", "radio_configs", "radio_texts"):
            self.assertTrue(data[group], group)
            for item in data[group]:
                value = item.get("hex") or item.get("packet") or item["input"]
                self.assertIn(prepare.kotlin_string(value), kotlin)
                self.assertIn(prepare.swift_string(value), swift)

    def test_malformed_vectors_are_refused(self):
        good = json.loads(prepare.VECTORS.read_text(encoding="utf-8"))
        for group, item in (("radio_texts", {**good["radio_texts"][0], "to": 2**32}),
                            ("radio_configs", {"id": 1, "hex": "18 01"}),
                            ("audio_pairings", {"input": "x", "qr": False}),
                            ("audio_envelopes", {**good["audio_envelopes"][0], "encrypted": "yes"})):
            with tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / "vectors.json"
                path.write_text(json.dumps({**good, group: [item]}), encoding="utf-8")
                original, prepare.VECTORS = prepare.VECTORS, path
                try:
                    with self.assertRaises(ValueError, msg=group):
                        prepare.load_vectors()
                finally:
                    prepare.VECTORS = original

    def test_swift_strings_escape_quotes_and_newlines(self):
        self.assertEqual(prepare.swift_string('a"b\\c\n'), '"a\\"b\\\\c\\n"')


if __name__ == "__main__":
    unittest.main()
