# SPDX-License-Identifier: GPL-3.0-or-later
import json
from pathlib import Path
import plistlib
import importlib.util
import subprocess
import unittest

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("prepare", ROOT / "scripts/prepare.py")
prepare = importlib.util.module_from_spec(spec)
spec.loader.exec_module(prepare)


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

    def test_ci_builds_windows_and_linux_installers(self):
        workflow = (ROOT / ".github/workflows/ci.yml").read_text()
        for needle in ("windows-latest", "packageMsi", "roma-windows-debug", "packageDeb", "roma-linux-debug",
                       "python scripts/prepare.py desktop"):
            self.assertIn(needle, workflow)

    def test_desktop_core_is_unchanged_bitchat_source(self):
        desktop = ROOT / ".build/desktop"
        self.assertTrue(desktop.exists(), "Prepare desktop before running tests")
        manifest = json.loads((desktop / "roma-build.json").read_text())
        self.assertEqual(manifest["upstream"], json.loads((ROOT / "upstream.lock.json").read_text())["android"])
        cache = ROOT / ".upstream" / manifest["upstream"]["cache"]
        revision = manifest["upstream"]["revision"]
        core = desktop / "bitchat-core/src/main/java"
        shimmed = prepare.shimmed_names(ROOT / "apps/desktop/android-shims/src/main/kotlin")
        self.assertNotIn("android.bluetooth.BluetoothDevice", shimmed)
        files = sorted(core.rglob("*.kt")) + sorted(core.rglob("*.java"))
        self.assertGreater(len(files), 40)
        for path in files:
            upstream = subprocess.check_output(
                ["git", "show", f"{revision}:app/src/main/java/{path.relative_to(core).as_posix()}"], cwd=cache)
            self.assertEqual(path.read_bytes(), upstream, path.name)
            # Android names are allowed only where :android-shims supplies them (Context, SharedPreferences, Log...).
            for name in prepare.ANDROID_IMPORT.findall(path.read_text(encoding="utf-8")):
                self.assertIn(name, shimmed, f"{path.name} imports {name}")

    def test_desktop_uses_shared_palette_icons_and_strings(self):
        generated = ROOT / ".build/desktop/app/src/main/kotlin/org/roma/desktop/generated"
        palette = json.loads((ROOT / "design/palette.json").read_text())
        kotlin = (generated / "RomaPalette.kt").read_text(encoding="utf-8")
        for mode in ("light", "dark"):
            for role, value in palette[mode].items():
                self.assertIn(f"{role} = Color(0xFF{value[1:]})", kotlin)
        icons = (generated / "RomaIcons.kt").read_text(encoding="utf-8")
        for svg in (ROOT / "design/icons/svg").glob("*.svg"):
            self.assertIn(f'glyph("{svg.stem}"', icons)
        strings = (generated / "RomaStrings.kt").read_text(encoding="utf-8")
        self.assertIn('"roma_tab_settings" to "Ajustes"', strings)

    def test_desktop_audio_shares_android_code_and_tests(self):
        desktop = ROOT / ".build/desktop"
        android = ROOT / "apps/android/overlay/app/src"
        pairs = {
            "main/cpp/AudioJni.cpp": "native/AudioJni.cpp",
            "main/java/org/roma/messenger/audio/AudioEnvelope.kt": "app/src/main/kotlin/org/roma/messenger/audio/AudioEnvelope.kt",
            "main/java/org/roma/messenger/audio/AudioModels.kt": "app/src/main/kotlin/org/roma/messenger/audio/AudioModels.kt",
            "main/java/org/roma/messenger/audio/AudioArchive.kt": "app/src/main/kotlin/org/roma/messenger/audio/AudioArchive.kt",
            "test/java/org/roma/messenger/audio/AudioEnvelopeTest.kt": "app/src/test/kotlin/org/roma/messenger/audio/AudioEnvelopeTest.kt",
        }
        for source, target in pairs.items():
            self.assertEqual((android / source).read_bytes(), (desktop / target).read_bytes(), source)
        archive_test = (desktop / "app/src/test/kotlin/org/roma/messenger/audio/AudioArchiveTest.kt").read_text(encoding="utf-8")
        self.assertNotIn("Robolectric", archive_test)
        self.assertIn("fun pagingPersistenceRotationAndPanicBarrier", archive_test)
        history_test = (desktop / "app/src/test/kotlin/org/roma/messenger/radio/RadioHistoryTest.kt").read_text(encoding="utf-8")
        self.assertNotIn("RunWith", history_test)
        self.assertIn("RobolectricTestRunner", (android / "test/java/org/roma/messenger/radio/RadioHistoryTest.kt").read_text())
        build = (ROOT / "apps/desktop/app/build.gradle.kts").read_text()
        self.assertIn('systemProperty("roma.native.dir"', build)
        self.assertIn("appResourcesRootDir.set(nativeResources)", build)

    def test_desktop_radio_shares_android_code_and_reaches_usb_ble_and_tcp(self):
        desktop = ROOT / ".build/desktop"
        android = ROOT / "apps/android/overlay/app/src"
        pairs = {
            "main/java/org/roma/messenger/radio/RadioModels.kt": "app/src/main/kotlin/org/roma/messenger/radio/RadioModels.kt",
            "test/java/org/roma/messenger/radio/RadioCodecTest.kt": "app/src/test/kotlin/org/roma/messenger/radio/RadioCodecTest.kt",
        }
        for source, target in pairs.items():
            self.assertEqual((android / source).read_bytes(), (desktop / target).read_bytes(), source)
        versions = (ROOT / "apps/desktop/gradle/libs.versions.toml").read_text()
        lock = json.loads((ROOT / "meshtastic.lock.json").read_text())
        self.assertIn(f'meshtastic-protobufs = "{lock["android"]["version"]}"', versions)
        radio = ROOT / "apps/desktop/app/src/main/kotlin/org/roma/desktop/radio"
        links = (radio / "RadioLink.kt").read_text(encoding="utf-8") + (radio / "BleRadio.kt").read_text(encoding="utf-8")
        for name in ("class SerialLink", "class TcpLink", "class BleRadioLink", "6ba1b218-15a8-461f-9fa8-5dcae273eafd"):
            self.assertIn(name, links)
        self.assertIn("4403", links)
        cmake = (ROOT / "apps/desktop/native/CMakeLists.txt").read_text()
        self.assertIn("roma_ble", cmake)

    def test_desktop_internet_chat_reuses_bitchat_nostr(self):
        desktop = ROOT / ".build/desktop"
        manifest = json.loads((desktop / "roma-build.json").read_text())
        cache = ROOT / ".upstream" / manifest["upstream"]["cache"]
        revision = manifest["upstream"]["revision"]

        def upstream(path):
            return subprocess.check_output(["git", "show", f"{revision}:{path}"], cwd=cache)

        core = desktop / "bitchat-core/src/main/java/com/bitchat/android"
        for name in ("nostr/NostrProtocol.kt", "nostr/NostrEmbeddedBitChat.kt", "nostr/NostrCrypto.kt", "geohash/Geohash.kt"):
            self.assertTrue((core / name).is_file(), name)
        tests = desktop / "bitchat-core/src/test/kotlin/com/bitchat/android/nostr"
        for name in ("NostrProtocolTest.kt", "NostrEventDeduplicatorTest.kt"):
            self.assertEqual((tests / name).read_bytes(), upstream(f"app/src/test/kotlin/com/bitchat/android/nostr/{name}"), name)
        self.assertEqual((tests / "Bech32PaddingTest.kt").read_bytes(),
                         upstream("app/src/test/java/com/bitchat/android/nostr/Bech32PaddingTest.kt"))
        # Only the Android-bound identity bridge is cut out of NostrIdentity.kt; the rest stays as upstream.
        identity = (desktop / "bitchat-core/src/patched/kotlin/com/bitchat/android/nostr/NostrIdentity.kt").read_text(encoding="utf-8")
        self.assertIn("data class NostrIdentity", identity)
        self.assertNotIn("object NostrIdentityBridge", identity)
        self.assertNotRegex(identity, r"(?m)^import (android\.(content|bluetooth)|androidx\.)")
        self.assertEqual((desktop / "nostr/src/main/resources/nostr_relays.csv").read_bytes(),
                         upstream("app/src/main/assets/nostr_relays.csv"))
        self.assertIn('":nostr"', (ROOT / "apps/desktop/settings.gradle.kts").read_text())
        app = ROOT / "apps/desktop/app/src/main/kotlin/org/roma/desktop"
        self.assertIn("InternetChat.create(", (app / "Main.kt").read_text(encoding="utf-8"))
        root = (app / "RomaRoot.kt").read_text(encoding="utf-8")
        self.assertIn("ChatsPane(chat", root)
        self.assertIn("ChannelsPane(radio, chat", root)
        self.assertNotIn("ComingSoon", root)

    def test_desktop_runs_the_bitchat_mesh_engine_unchanged(self):
        """Phase 4 groundwork: MeshCore and its parts are upstream bytes; only the radio below them is desktop's."""
        desktop = ROOT / ".build/desktop"
        manifest = json.loads((desktop / "roma-build.json").read_text())
        cache = ROOT / ".upstream" / manifest["upstream"]["cache"]
        revision = manifest["upstream"]["revision"]
        core = desktop / "bitchat-core/src/main/java/com/bitchat/android"
        for name in ("mesh/MeshCore.kt", "mesh/MessageHandler.kt", "mesh/SecurityManager.kt", "mesh/FragmentManager.kt",
                     "mesh/StoreForwardManager.kt", "noise/NoiseEncryptionService.kt", "crypto/EncryptionService.kt"):
            self.assertTrue((core / name).is_file(), name)
        for name in ("BluetoothMeshService.kt", "BluetoothGattServerManager.kt", "BluetoothPacketBroadcaster.kt"):
            self.assertFalse((core / "mesh" / name).exists(), name)
        # The one cut: an unused import of the Android Bluetooth broadcaster.
        gossip = (desktop / "bitchat-core/src/patched/kotlin/com/bitchat/android/sync/GossipSyncManager.kt").read_text(encoding="utf-8")
        original = subprocess.check_output(["git", "show", f"{revision}:app/src/main/java/com/bitchat/android/sync/GossipSyncManager.kt"],
                                           cwd=cache, text=True)
        self.assertEqual(gossip, original.replace("import com.bitchat.android.mesh.BluetoothPacketBroadcaster\n", "", 1))
        # Desktop ports keep the upstream names the engine calls; they must not also be copied from upstream.
        ports = ROOT / "apps/desktop/bitchat-core/src/main/kotlin/com/bitchat/android"
        for name in ("services/AppStateStore.kt", "ui/debug/DebugSettingsManager.kt", "features/file/FileUtils.kt",
                     "features/voice/PttAudioPlayer.kt"):
            self.assertTrue((ports / name).is_file(), name)
            self.assertFalse((core / name).exists(), name)
        self.assertTrue((desktop / "bitchat-core/src/test/kotlin/org/roma/desktop/core/MeshCoreLoopbackTest.kt").is_file())

    def test_desktop_settings_warn_that_tor_is_off(self):
        text = (ROOT / "apps/desktop/app/src/main/kotlin/org/roma/desktop/RomaStrings.kt").read_text(encoding="utf-8")
        self.assertIn("Tor indisponível no computador", text)


if __name__ == "__main__":
    unittest.main()
