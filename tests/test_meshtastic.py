# SPDX-License-Identifier: GPL-3.0-or-later
import json
from pathlib import Path
import subprocess
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
NS = {"v": "https://schema.gradle.org/dependency-verification"}


class MeshtasticIntegrationTests(unittest.TestCase):
    def test_existing_dependency_hashes_and_trust_rules_are_preserved(self):
        lock = json.loads((ROOT / "upstream.lock.json").read_text())["android"]
        original = subprocess.check_output(["git", "show", lock["revision"] + ":gradle/verification-metadata.xml"], cwd=ROOT / ".upstream" / lock["cache"])
        before = ET.fromstring(original)
        after = ET.parse(ROOT / ".build/android/gradle/verification-metadata.xml").getroot()
        self.assertEqual(ET.tostring(before.find("v:configuration", NS)), ET.tostring(after.find("v:configuration", NS)))
        def components(root):
            return {(c.attrib["group"], c.attrib["name"], c.attrib["version"]): ET.tostring(c) for c in root.findall(".//v:component", NS)}
        old, new = components(before), components(after)
        for coordinate, value in old.items():
            self.assertEqual(new.get(coordinate), value, f"Existing dependency verification changed: {coordinate}")
        for coordinate in new.keys() - old.keys():
            self.assertIn(coordinate[0], {"org.meshtastic", "com.squareup.wire", "com.squareup.okio", "org.jetbrains.kotlin"})

    def test_both_platforms_include_panic_history_cleanup(self):
        android = (ROOT / ".build/android/app/src/main/java/com/bitchat/android/ui/ChatViewModel.kt").read_text()
        ios = (ROOT / ".build/ios/bitchat/ViewModels/ChatViewModel.swift").read_text()
        self.assertIn("MeshtasticViewModel.clearForPanic", android)
        self.assertIn("!conversationsCleared || !radioHistoryCleared", android)
        self.assertIn("try RadioArchive.erase(defaults: .standard)", ios)
        self.assertIn("MeshtasticSession.stopForPanic()", ios)
