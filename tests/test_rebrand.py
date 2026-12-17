# SPDX-License-Identifier: GPL-3.0-or-later
"""The app is called ROMA everywhere people can read it; the upstream name stays only in wire and code identifiers."""
import importlib.util
import json
from pathlib import Path
import plistlib
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("prepare", ROOT / "scripts/prepare.py")
prepare = importlib.util.module_from_spec(spec)
spec.loader.exec_module(prepare)

# Identifiers that must keep the upstream spelling to interoperate with Bitchat peers.
WIRE = re.compile(r"bitchat://[^\s\"<]*", re.I)
UPSTREAM = re.compile(r"bitchat", re.I)


def readable(text: str) -> bool:
    """True when the upstream name appears in text people read, outside a compatible link."""
    return bool(UPSTREAM.search(WIRE.sub("", text)))


class RebrandRuleTests(unittest.TestCase):
    def test_prose_is_rebranded(self):
        cases = {
            "restart bitchat to apply": "restart ROMA to apply",
            "Share BitChat App": "Share ROMA App",
            "👥 bitchatters nearby!": "👥 ROMA nearby!",
            "tap the bitchat/ logo": "tap the ROMA/ logo",
            "\\nbitchat may not work": "\\nROMA may not work",
            "BitChat-en instalazio": "ROMA-en instalazio",
            "לשמור ב-bitchat": "לשמור ב-ROMA",
        }
        for source, expected in cases.items():
            self.assertEqual(prepare.rebrand_text(source), expected)

    def test_wire_and_code_identifiers_are_kept(self):
        for kept in ("bitchat://geohash/u4pru", "bitchat://verify", "bitchat1:abc", "com.bitchat.android",
                     "bitchat-vouch-v1", "bitchat.nickname", "BitchatMessage", "github.com/permissionlesstech/bitchat-android",
                     "bitchat_dm_notifications", "BITCHAT_GITHUB_RELEASE_CERT_SHA256"):
            self.assertEqual(prepare.rebrand_text(kept), kept)


class GeneratedBrandTests(unittest.TestCase):
    def setUp(self):
        self.ios = ROOT / ".build/ios"
        self.android = ROOT / ".build/android"
        self.assertTrue(self.ios.exists() and self.android.exists(), "Prepare both platforms before running tests")

    def test_ios_and_macos_catalogs_name_roma(self):
        for path in (self.ios / "bitchat/Localizable.xcstrings",
                     self.ios / "bitchatShareExtension/Localization/Localizable.xcstrings"):
            leaks = [m for m in re.findall(r'"value" : "((?:[^"\\]|\\.)*)"', path.read_text()) if readable(m)]
            self.assertEqual(leaks, [], f"{path.name} still shows the upstream name")
        catalog = json.loads((self.ios / "bitchat/Localizable.xcstrings").read_text())
        self.assertEqual(catalog["strings"]["app_info.app_name"]["localizations"]["en"]["stringUnit"]["value"], "ROMA")

    def test_ios_bundle_and_macos_app_are_roma(self):
        for name in ("bitchat/Info.plist", "bitchatShareExtension/Info.plist"):
            data = plistlib.loads((self.ios / name).read_bytes())
            for key, value in data.items():
                if isinstance(value, str) and (key.endswith("UsageDescription") or "Name" in key):
                    self.assertFalse(readable(value), f"{name}:{key} = {value}")
        project = (self.ios / "bitchat.xcodeproj/project.pbxproj").read_text()
        self.assertNotIn("PRODUCT_NAME = bitchat;", project)
        self.assertNotIn("path = bitchat.app;", project)
        self.assertEqual(project.count("PRODUCT_NAME = ROMA;"), 4)
        self.assertEqual(project.count("PRODUCT_MODULE_NAME = bitchat;"), 4)
        workflow = (ROOT / ".github/workflows/ci.yml").read_text()
        self.assertIn("Debug/ROMA.app roma-macos-debug.zip", workflow)
        self.assertNotIn("bitchat.app", workflow)
        header = (self.ios / "bitchat/Views/ContentHeaderView.swift").read_text()
        self.assertIn('Text(verbatim: "ROMA/")', header)

    def test_ios_links_roma_creates_open_roma(self):
        plist = plistlib.loads((self.ios / "bitchat/Info.plist").read_bytes())
        self.assertEqual(plist["CFBundleURLTypes"], [{"CFBundleURLSchemes": ["roma", "bitchat"]}])
        app = self.ios / "bitchat"
        for name in ("ViewModels/ChatMessageFormatter.swift", "Services/NotificationService.swift"):
            source = (app / name).read_text()
            self.assertNotIn('"bitchat://user/', source)
            self.assertNotIn('"bitchat://geohash/\\(geohash)"', source)
        self.assertIn('url.scheme == "roma" || url.scheme == "bitchat", url.host == "share"',
                      (app / "App/AppRuntime.swift").read_text())
        self.assertIn('guard url.scheme == "roma" || url.scheme == "bitchat" else',
                      (app / "Views/MessageListView.swift").read_text())
        # Bitchat peers still verify each other with bitchat:// QR codes.
        self.assertIn('comps.scheme = "bitchat"', (app / "Services/VerificationService.swift").read_text())

    def test_android_resources_name_roma(self):
        leaks = []
        for path in sorted((self.android / "app/src/main/res").glob("values*/*.xml")):
            for name, value in re.findall(r'<string name="([^"]+)"[^>]*>([^<]*)<', path.read_text()):
                if readable(value):
                    leaks.append(f"{path.parent.name}/{name}")
        self.assertEqual(leaks, [])
        manifest = (self.android / "app/src/main/AndroidManifest.xml").read_text()
        for label in re.findall(r'android:label="([^"]+)"', manifest):
            self.assertFalse(readable(label), label)

    def test_roma_screens_never_show_the_upstream_name(self):
        sources = [*(ROOT / "apps/ios/overlay/bitchat/Roma").rglob("*.swift"),
                   *(ROOT / "apps/android/overlay/app/src/main/java/org/roma").rglob("*.kt")]
        for path in sources:
            for line in path.read_text().splitlines():
                if line.strip().startswith(("//", "*", "/*")):
                    continue
                for literal in re.findall(r'"((?:[^"\\]|\\.)*)"', line):
                    self.assertFalse(readable(literal), f"{path.name}: {literal}")
        strings = [*(ROOT / "apps/ios/overlay/bitchat").glob("*.lproj/Roma.strings"),
                   *(ROOT / "apps/android/overlay/app/src/main/res").glob("values*/roma.xml")]
        for path in strings:
            self.assertFalse(readable(re.sub(r'(name="[^"]*"|^"[^"]+" =)', "", path.read_text(), flags=re.M)), path)


if __name__ == "__main__":
    unittest.main()
