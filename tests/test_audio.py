# SPDX-License-Identifier: GPL-3.0-or-later
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]


class AudioTests(unittest.TestCase):
    def test_vendored_modem_matches_reviewed_manifest(self):
        lock = json.loads((ROOT / "audio.lock.json").read_text())
        vendor = ROOT / "shared/audio/vendor/rattlegram"
        self.assertEqual({p.name for p in vendor.iterdir()}, set(lock["files"]))
        for name, digest in lock["files"].items():
            self.assertEqual(hashlib.sha256((vendor / name).read_bytes()).hexdigest(), digest, name)

    def test_streaming_codecs(self):
        compiler = shutil.which("c++")
        self.assertIsNotNone(compiler, "Install a C++17 compiler for audio codec checks")
        env = os.environ.copy()
        if sys.platform == "darwin" and Path("/Applications/Xcode.app").exists():
            env.setdefault("DEVELOPER_DIR", "/Applications/Xcode.app/Contents/Developer")
        with tempfile.TemporaryDirectory(prefix="roma-audio-") as temp:
            binary = str(Path(temp) / "codec-test")
            subprocess.run([compiler, "-std=c++17", "-O2", str(ROOT / "shared/audio/RomaAudio.cpp"),
                            str(ROOT / "tests/audio_codec_test.cpp"), "-o", binary], check=True, env=env)
            subprocess.run([binary], check=True, timeout=60, env=env)

    def test_audio_storage_and_permissions_are_integrated_without_an_open_pane(self):
        android = ROOT / ".build/android/app/src/main"
        ios = ROOT / ".build/ios/bitchat"
        panic = (android / "java/com/bitchat/android/ui/ChatViewModel.kt").read_text()
        self.assertIn("AudioViewModel.clearForPanic(getApplication())", panic)
        self.assertIn("!audioHistoryCleared", panic)
        self.assertIn("AudioViewModel.resumeAfterPanic()", panic)
        panic_ios = (ios / "ViewModels/ChatViewModel.swift").read_text()
        self.assertIn("try AudioArchive.shared.erase()", panic_ios)
        self.assertIn("AudioSession.resumeAfterPanic()", panic_ios)
        import plistlib
        self.assertIn("NSPhotoLibraryAddUsageDescription", plistlib.loads((ios / "Info.plist").read_bytes()))
        manifest = (android / "AndroidManifest.xml").read_text()
        self.assertIn('android.permission.WRITE_EXTERNAL_STORAGE" android:maxSdkVersion="28"', manifest)
        self.assertIn('android:allowBackup="false"', manifest)

    def test_generated_platforms_use_the_same_audio_core(self):
        for platform, relative in (("android", "app/src/main/cpp/roma"),
                                   ("ios", "localPackages/RomaAudioDSP/Sources"),
                                   ("desktop", "native/roma")):
            generated = ROOT / ".build" / platform / relative
            for source in (ROOT / "shared/audio").rglob("*"):
                if source.is_file():
                    self.assertEqual(source.read_bytes(), (generated / source.relative_to(ROOT / "shared/audio")).read_bytes())
