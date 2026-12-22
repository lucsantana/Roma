#!/usr/bin/env python3
"""Materialize pinned upstream sources and apply reviewable Roma integration changes."""
# SPDX-License-Identifier: GPL-3.0-or-later
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import plistlib
import re
import shutil
import subprocess
import tarfile
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]
APP_ID = "org.roma.messenger.dev"


def git(*args: str, cwd: Path | None = None) -> str:
    return subprocess.check_output(["git", *args], cwd=cwd, text=True).strip()


def has_commit(cache: Path, revision: str) -> bool:
    return subprocess.run(["git", "cat-file", "-e", f"{revision}^{{commit}}"], cwd=cache,
                          stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0


FETCH_ATTEMPTS = 3
FETCH_TIMEOUT = 180


def fetch_revision(cache: Path, revision: str) -> None:
    """Fetch one pinned commit, retrying network failures; a stalled transfer is cut off instead of hanging."""
    env = {**os.environ, "GIT_HTTP_LOW_SPEED_LIMIT": "1000", "GIT_HTTP_LOW_SPEED_TIME": "30", "GIT_TERMINAL_PROMPT": "0"}
    for attempt in range(1, FETCH_ATTEMPTS + 1):
        try:
            subprocess.run(["git", "fetch", "--depth=1", "origin", revision], cwd=cache, env=env,
                           check=True, timeout=FETCH_TIMEOUT)
            return
        except (subprocess.CalledProcessError, subprocess.TimeoutExpired) as error:
            if attempt == FETCH_ATTEMPTS:
                raise
            print(f"Fetching {revision[:12]} failed ({error}); retrying ({attempt + 1}/{FETCH_ATTEMPTS})")
            time.sleep(5 * attempt)


# With --refresh, these survive regeneration: build outputs and caches (Gradle, Kotlin, CMake, IDE) and
# local machine settings that are never generated (Android SDK path, personal Apple signing).
KEPT_DIRECTORIES = {"build", ".gradle", ".kotlin", ".cxx", ".idea"}
KEPT_FILES = ("local.properties", "Configs/Local.xcconfig")


def kept_paths(previous: Path, stage: Path) -> list[Path]:
    """Paths of a previous output to carry into a fresh one, relative to the output root."""
    kept = [Path(name) for name in KEPT_FILES if (previous / name).is_file() and not (stage / name).exists()]
    for folder, directories, _files in os.walk(previous):
        relative = Path(folder).relative_to(previous)
        for name in list(directories):
            if name in KEPT_DIRECTORIES:
                directories.remove(name)
                if not (stage / relative / name).exists():
                    kept.append(relative / name)
    return kept


def replace_exact(path: Path, old: str, new: str, count: int = 1) -> None:
    text = path.read_text()
    actual = text.count(old)
    if actual != count:
        raise ValueError(f"Upstream drift in {path.name}: expected {count} matches, got {actual}")
    path.write_text(text.replace(old, new))


# Roma's user-facing name. Only text people read is rebranded: bitchat:// links, signing contexts,
# BLE UUIDs, "bitchat1:" Nostr payloads, storage keys and code identifiers keep the upstream
# spelling so Roma still talks to Bitchat peers and keeps existing data. See docs/rebrand.md.
BRAND = "ROMA"
UPSTREAM_BRAND = re.compile(r"(?:(?<=\\n)|(?<![A-Za-z0-9_./@:]))[Bb]it[Cc]hat[a-z]*(?![A-Za-z0-9_]|://|\.[A-Za-z]|-[a-z]+-)")
STRING_LITERAL = re.compile(r'"(?:[^"\\\n]|\\.)*"')


def rebrand_text(text: str) -> str:
    """Replace the upstream product name in prose, leaving links, domains and identifiers intact."""
    return UPSTREAM_BRAND.sub(BRAND, text)


def rebrand_literals(path: Path) -> None:
    """Rebrand only the string literals of a source file that shows them to people."""
    text = path.read_text()
    # A literal that is only the name is a URL scheme or identifier, never prose.
    result = STRING_LITERAL.sub(lambda m: m.group() if m.group().lower() == '"bitchat"' else rebrand_text(m.group()), text)
    if result == text:
        raise ValueError(f"Upstream drift in {path.name}: no user-facing product name left to rebrand")
    path.write_text(result)


def rebrand_android(tree: Path) -> None:
    res = tree / "app/src/main/res"
    for path in sorted(res.glob("values*/strings.xml")):
        text = path.read_text()
        path.write_text(re.sub(r">([^<]*)<", lambda m: ">" + rebrand_text(m.group(1)) + "<", text))
    replace_exact(res / "values/strings.xml", ">ROMA nearby!<", ">ROMA users nearby!<")
    replace_exact(res / "values-pt/strings.xml", ">ROMA por perto!<", ">pessoas do ROMA por perto!<")
    manifest = tree / "app/src/main/AndroidManifest.xml"
    replace_exact(manifest, 'android:label="Share BitChat"', f'android:label="Share {BRAND}"')
    code = tree / "app/src/main/java/com/bitchat/android"
    for name in ("hotspot/HotspotActivity.kt", "onboarding/BluetoothStatusManager.kt",
                 "onboarding/OnboardingCoordinator.kt", "onboarding/PermissionManager.kt",
                 "util/UniversalApkManager.kt"):
        rebrand_literals(code / name)
    server = code / "hotspot/ApkWebServer.kt"
    replace_exact(server, '/bitchat.apk"', '/roma.apk"', 2)
    replace_exact(server, 'filename=\\"bitchat-${appVersion}.apk\\"', 'filename=\\"roma-${appVersion}.apk\\"')
    for old in ("<title>Download BitChat</title>", "<h1>BitChat</h1>", "📥 Download BitChat",
                "If you already have BitChat installed"):
        replace_exact(server, old, old.replace("BitChat", BRAND))


def rebrand_ios(tree: Path) -> None:
    for path in (tree / "bitchat/Localizable.xcstrings", tree / "bitchatShareExtension/Localization/Localizable.xcstrings"):
        catalog = json.loads(path.read_text())

        def walk(node):
            if isinstance(node, dict):
                return {k: (rebrand_text(v) if k == "value" and isinstance(v, str) else walk(v)) for k, v in node.items()}
            if isinstance(node, list):
                return [walk(v) for v in node]
            return node
        catalog["strings"] = {key: walk(entry) for key, entry in catalog["strings"].items()}
        if "notification.nearby.title" in catalog["strings"]:
            nearby = catalog["strings"]["notification.nearby.title"]["localizations"]
            nearby["en"]["stringUnit"]["value"] = "👥 ROMA users nearby!"
            for lang in ("pt", "pt-BR"):
                nearby[lang]["stringUnit"]["value"] = "👥 pessoas do ROMA por perto!"
        path.write_text(json.dumps(catalog, indent=2, ensure_ascii=False, separators=(",", " : ")) + "\n")
    views = tree / "bitchat"
    for name in ("Views/ContentHeaderView.swift", "Views/AppInfoView.swift", "Views/LocationChannelsSheet.swift",
                 "Views/Components/PanicWipeBlockedBanner.swift", "Services/NotificationService.swift",
                 "Services/ChannelShare.swift"):
        rebrand_literals(views / name)
    # Channel invites must point newcomers to Roma, never to the original application's store page.
    replace_exact(views / "Services/ChannelShare.swift",
                  '"https://apps.apple.com/us/app/bitchat-mesh/id6748219622"', '"https://github.com/lucsantana/Roma"')
    # The built bundle, its menu-bar name (About/Hide/Quit) and the macOS .app are named ROMA.
    # The Swift module keeps its upstream name so sources and tests compile unchanged.
    project = tree / "bitchat.xcodeproj/project.pbxproj"
    replace_exact(project, "\t\t\t\tPRODUCT_NAME = bitchat;\n",
                  f"\t\t\t\tPRODUCT_MODULE_NAME = bitchat;\n\t\t\t\tPRODUCT_NAME = {BRAND};\n", 4)
    replace_exact(project, "path = bitchat.app;", f"path = {BRAND}.app;", 2)
    replace_exact(project, "bitchat.app/$(BUNDLE_EXECUTABLE_FOLDER_PATH)/bitchat",
                  f"{BRAND}.app/$(BUNDLE_EXECUTABLE_FOLDER_PATH)/{BRAND}", 2)
    replace_exact(project, "bitchat.app/Contents/MacOS/bitchat", f"{BRAND}.app/Contents/MacOS/{BRAND}", 2)
    schemes = tree / "bitchat.xcodeproj/xcshareddata/xcschemes"
    replace_exact(schemes / "bitchat (iOS).xcscheme", 'BuildableName = "bitchat.app"', f'BuildableName = "{BRAND}.app"', 5)
    replace_exact(schemes / "bitchat (macOS).xcscheme", 'BuildableName = "bitchat.app"', f'BuildableName = "{BRAND}.app"', 4)


def kotlin_palette(tokens: dict) -> str:
    """Palette tokens as Compose colors; Android and desktop get the same declarations."""
    source = "import androidx.compose.ui.graphics.Color\n\n" \
             "data class RomaColors(\n" + "".join(f"    val {role}: Color,\n" for role in tokens["light"]) + ")\n\n" \
             "object RomaPalette {\n    val brand = Color(0xFF%s)\n" % tokens["brand"][1:]
    for mode in ("light", "dark"):
        source += f"    val {mode} = RomaColors(\n" + "".join(
            f"        {role} = Color(0xFF{value[1:]}),\n" for role, value in tokens[mode].items()) + "    )\n"
    return source + "}\n"


def configure_palette(tree: Path, platform: str) -> None:
    tokens = json.loads((ROOT / "design/palette.json").read_text())
    if platform == "ios":
        source = "// Generated from design/palette.json by scripts/prepare.py.\nimport SwiftUI\n\nenum RomaPalette {\n"
        brand = [int(tokens["brand"][i:i+2], 16) / 255 for i in (1, 3, 5)]
        source += "    static let brand = Color(red: %.6f, green: %.6f, blue: %.6f)\n" % tuple(brand)
        for role in tokens["light"]:
            values = []
            for mode in ("dark", "light"):
                color = tokens[mode][role].lstrip("#")
                rgb = [int(color[i:i+2], 16) / 255 for i in (0, 2, 4)]
                values.append("Color(red: %.6f, green: %.6f, blue: %.6f)" % tuple(rgb))
            source += f"    static func {role}(_ scheme: ColorScheme) -> Color {{ scheme == .dark ? {values[0]} : {values[1]} }}\n"
        path = tree / "bitchat/Roma/RomaPalette.swift"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(source + "}\n")
        colors = []
        for mode in ("light", "dark"):
            rgb = [int(tokens[mode]["background"][i:i+2], 16) / 255 for i in (1, 3, 5)]
            entry = {"idiom": "universal", "color": {"color-space": "srgb", "components":
                     dict(zip(("red", "green", "blue", "alpha"), [f"{c:.6f}" for c in rgb] + ["1.000"]))}}
            if mode == "dark":
                entry["appearances"] = [{"appearance": "luminosity", "value": "dark"}]
            colors.append(entry)
        asset = tree / "bitchat/Assets.xcassets/RomaLaunchBackground.colorset"
        asset.mkdir(parents=True, exist_ok=True)
        (asset / "Contents.json").write_text(json.dumps({"colors": colors, "info": {"author": "xcode", "version": 1}}, indent=2) + "\n")
    else:
        # Every token is also exposed to Roma's Compose code, mirroring the SwiftUI RomaPalette.
        kotlin_path = tree / "app/src/main/java/org/roma/messenger/RomaPalette.kt"
        kotlin_path.parent.mkdir(parents=True, exist_ok=True)
        kotlin_path.write_text("// Generated from design/palette.json by scripts/prepare.py.\npackage org.roma.messenger\n\n"
                               + kotlin_palette(tokens))
        for mode, folder in (("light", "values"), ("dark", "values-night")):
            colors = tree / "app/src/main/res" / folder / "roma_launch.xml"
            colors.parent.mkdir(parents=True, exist_ok=True)
            colors.write_text(f'<resources><color name="roma_launch_background">{tokens[mode]["background"]}</color></resources>\n')
        path = tree / "app/src/main/java/com/bitchat/android/ui/theme/Theme.kt"
        text = path.read_text()
        for mode in ("dark", "light"):
            start = text.index(f"internal val {mode.title()}BitchatColorScheme")
            end = text.index("\n)", start)
            section = text[start:end]
            roles = {"primary": "accent", "background": "background", "onBackground": "text", "surface": "surface",
                     "onSurface": "text", "surfaceVariant": "surfaceVariant", "onSurfaceVariant": "muted", "outlineVariant": "divider"}
            for field, role in roles.items():
                section, count = re.subn(rf"(    {field} = )Color\(0xFF[A-Fa-f0-9]{{6}}\)",
                                        rf"\g<1>Color(0xFF{tokens[mode][role][1:]})", section)
                if count != 1:
                    raise ValueError(f"Upstream palette drift: {mode}/{field}")
            text = text[:start] + section + text[end:]
        path.write_text(text)
        test = tree / "app/src/test/java/com/bitchat/android/ui/ChatUIUtilsTest.kt"
        replace_exact(test, "assertEquals(Color(0xFFF5F5F5), DarkBitchatColorScheme.onSurface)",
                      f"assertEquals(Color(0xFF{tokens['dark']['text'][1:]}), DarkBitchatColorScheme.onSurface)")
        palette = tree / "app/src/main/java/com/bitchat/android/ui/theme/BitchatPalette.kt"
        replace_exact(palette, "accentOrange = Color(0xFFFF9F0A)", f"accentOrange = Color(0xFF{tokens['dark']['accent'][1:]})")
        replace_exact(palette, "accentOrange = Color(0xFFFF9500)", f"accentOrange = Color(0xFF{tokens['light']['accent'][1:]})")


def configure_android(tree: Path) -> None:
    replace_exact(tree / "app/build.gradle.kts", "    compileSdk = libs.versions.compileSdk.get().toInt()",
                  '    compileSdk = libs.versions.compileSdk.get().toInt()\n'
                  '    ndkVersion = "28.2.13676358"\n'
                  '    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }')
    mesh = json.loads((ROOT / "meshtastic.lock.json").read_text())["android"]
    replace_exact(tree / "app/build.gradle.kts", "dependencies {",
                  f'dependencies {{\n    implementation("{mesh["artifact"]}:{mesh["version"]}")')
    configure_palette(tree, "android")
    for path in (tree / "app/src/main/res").glob("values*/themes.xml"):
        replace_exact(path, '        <!-- Ensure smooth transitions -->',
                      '        <item name="android:windowBackground">@color/roma_launch_background</item>\n'
                      '        <item name="android:windowSplashScreenBackground" tools:targetApi="31">@color/roma_launch_background</item>\n'
                      '        <item name="android:windowSplashScreenAnimatedIcon" tools:targetApi="31">@drawable/ic_launcher_foreground</item>\n'
                      '        <item name="android:windowSplashScreenIconBackgroundColor" tools:targetApi="31">@color/roma_launch_background</item>\n'
                      '        <!-- Ensure smooth transitions -->')
    model = tree / "app/src/main/java/com/bitchat/android/ui/ChatViewModel.kt"
    replace_exact(model, '        val conversationsCleared =',
                  '        val audioHistoryCleared = org.roma.messenger.audio.AudioViewModel.clearForPanic(getApplication())\n'
                  '        val radioHistoryCleared = org.roma.messenger.radio.MeshtasticViewModel.clearForPanic(getApplication())\n        val conversationsCleared =')
    replace_exact(model, '        if (!conversationsCleared) {', '        if (!conversationsCleared || !radioHistoryCleared || !audioHistoryCleared) {')
    replace_exact(model, '        recreateMeshServiceAfterPanic()\n',
                  '        org.roma.messenger.audio.AudioViewModel.resumeAfterPanic()\n        org.roma.messenger.radio.MeshtasticViewModel.resumeAfterPanic()\n        recreateMeshServiceAfterPanic()\n')
    replace_exact(tree / "app/build.gradle.kts", 'applicationId = "com.bitchat.droid"', f'applicationId = "{APP_ID}"')
    replace_exact(tree / "app/build.gradle.kts", 'versionName = "2.0.3"', 'versionName = "0.1.0-dev"')
    replace_exact(tree / "app/build.gradle.kts", "versionCode = 40", "versionCode = 41")
    main = tree / "app/src/main"
    replace_exact(main / "java/com/bitchat/android/MainActivity.kt",
                  "ChatScreen(viewModel = chatViewModel)",
                  "org.roma.messenger.RomaRoot(viewModel = chatViewModel) { ChatScreen(viewModel = chatViewModel) }")
    replace_exact(main / "AndroidManifest.xml", '    <uses-permission android:name="android.permission.CAMERA" />',
                  '    <uses-permission android:name="android.permission.CAMERA" />\n'
                  '    <uses-permission android:name="android.permission.WRITE_EXTERNAL_STORAGE" android:maxSdkVersion="28" />')
    # Reuse the existing QR renderer/scanner for audio-key pairing, without identity verification.
    verification = main / "java/com/bitchat/android/ui/VerificationSheet.kt"
    replace_exact(verification, 'private fun QRCodeImage(data: String, size: Dp)', 'internal fun QRCodeImage(data: String, size: Dp)')
    replace_exact(verification, 'private fun ScannerView(\n    onScan: (String) -> Unit\n)',
                  'internal fun ScannerView(\n    onScan: (String) -> Unit,\n    onUnavailable: () -> Unit = {}\n)')
    replace_exact(verification, '    val onCodeState = rememberUpdatedState(onScan)',
                  '    val unavailableState = rememberUpdatedState(onUnavailable)\n    val onCodeState = rememberUpdatedState(onScan)')
    replace_exact(verification, 'Log.w("VerificationSheet", "Failed to bind camera: ${it.message}")',
                  'Log.w("VerificationSheet", "Failed to bind camera: ${it.message}")\n                    unavailableState.value()')
    replace_exact(verification, '            cameraExecutor.shutdown()', '            cameraExecutor.shutdown()\n            analyzer.close()')
    replace_exact(verification, '    @ExperimentalGetImage\n    override fun analyze',
                  '    fun close() { scanner.close() }\n\n    @ExperimentalGetImage\n    override fun analyze')
    preference = main / "java/com/bitchat/android/ui/theme/ThemePreference.kt"
    replace_exact(preference, "ThemePreference.System", "ThemePreference.Light", 3)
    for path in (main / "res").glob("values*/strings.xml"):
        text = path.read_text()
        text = re.sub(r'(<string name="app_name"[^>]*>).*?(</string>)', r'\g<1>ROMA Dev\2', text)
        path.write_text(text)
    permission = "com.bitchat.android.permission.FORCE_FINISH"
    replace_exact(main / "AndroidManifest.xml", permission, f"{APP_ID}.permission.FORCE_FINISH", 2)
    constants = main / "java/com/bitchat/android/util/AppConstants.kt"
    replace_exact(constants, permission, f"{APP_ID}.permission.FORCE_FINISH")
    replace_exact(constants, "com.bitchat.android.ACTION_FORCE_FINISH", f"{APP_ID}.ACTION_FORCE_FINISH")
    # Download/update endpoints must never offer the original application's APK as Roma.
    for filename in ("GitHubReleaseClient.kt", "ApkDownloadSource.kt"):
        path = main / "java/com/bitchat/android/util" / filename
        text = path.read_text()
        if "permissionlesstech/bitchat-android" not in text:
            raise ValueError(f"Upstream download configuration changed: {filename}")
        path.write_text(text.replace("permissionlesstech/bitchat-android", "lucsantana/Roma")
                        .replace("bitchat-android-universal.apk", "roma-android-universal.apk"))
    # Preserve the upstream download-contract assertions with Roma's intentional endpoint.
    download_test = tree / "app/src/test/kotlin/com/bitchat/android/util/ApkDownloadSourceTest.kt"
    replace_exact(download_test, "permissionlesstech/bitchat-android", "lucsantana/Roma", 2)
    replace_exact(download_test, "bitchat-android-universal.apk", "roma-android-universal.apk")
    rebrand_android(tree)


def configure_ios_ble_discovery(tree: Path) -> None:
    # Android uses the public Bitchat service in both Debug and Release.
    # Upstream iOS Debug selects an isolated testnet and cannot discover it.
    replace_exact(tree / "bitchat/Services/BLE/BLEService.swift",
                  '    #if DEBUG\n'
                  '    static let serviceUUID = CBUUID(string: "F47B5E2D-4A9E-4C5A-9B3F-8E1D2C3A4B5A") // testnet\n'
                  '    #else\n'
                  '    static let serviceUUID = CBUUID(string: "F47B5E2D-4A9E-4C5A-9B3F-8E1D2C3A4B5C") // mainnet\n'
                  '    #endif\n',
                  '    static let serviceUUID = CBUUID(string: "F47B5E2D-4A9E-4C5A-9B3F-8E1D2C3A4B5C") // mainnet\n')


def configure_ios_links(tree: Path) -> None:
    # Links Roma creates for itself (chat mentions, location channels, notification taps, share handoff)
    # use roma://, so iOS never hands them to the original Bitchat app when both are installed.
    # bitchat:// stays registered and accepted for links and QR codes that come from Bitchat peers.
    app = tree / "bitchat"
    replace_exact(app / "App/AppRuntime.swift", 'if url.scheme == "bitchat", url.host == "share" {',
                  'if url.scheme == "roma" || url.scheme == "bitchat", url.host == "share" {')
    replace_exact(app / "Views/MessageListView.swift", 'guard url.scheme == "bitchat" else { return }',
                  'guard url.scheme == "roma" || url.scheme == "bitchat" else { return }')
    replace_exact(app / "Services/NotificationService.swift", '"bitchat://geohash/\\(geohash)"', '"roma://geohash/\\(geohash)"')
    formatter = app / "ViewModels/ChatMessageFormatter.swift"
    replace_exact(formatter, 'URL(string: "bitchat://user/', 'URL(string: "roma://user/', 3)
    replace_exact(formatter, 'URL(string: "bitchat://geohash/', 'URL(string: "roma://geohash/')
    for name, old in (("Services/NotificationServiceTests.swift", '"bitchat://geohash/87yv"'),
                      ("Services/NotificationRedactionTests.swift", '"bitchat://geohash/u4pruyd"')):
        replace_exact(tree / "bitchatTests" / name, old, old.replace("bitchat://", "roma://"))


def configure_ios_presentation(tree: Path) -> None:
    theme = tree / "bitchat/Utils/Theme.swift"
    replace_exact(theme, 'case .liquidGlass: return "app_info.appearance.liquid_glass"',
                  'case .liquidGlass: return "ROMA"')
    replace_exact(theme, 'self == .liquidGlass', 'false')
    replace_exact(theme, 'background: systemBackground,',
                  'background: RomaPalette.background(colorScheme),')
    replace_exact(theme, '            accent: .blue,',
                  '            accent: RomaPalette.accent(colorScheme),')
    replace_exact(theme, '            primary: .primary,', '            primary: RomaPalette.text(colorScheme),')
    replace_exact(theme, '            secondary: .secondary,', '            secondary: RomaPalette.muted(colorScheme),')
    replace_exact(theme, '            divider: separator', '            divider: RomaPalette.divider(colorScheme)')
    # Resolve flat surfaces for both appearances rather than using the glass gradient.
    replace_exact(theme, 'static func liquidGlass(_: ColorScheme)', 'static func liquidGlass(_ colorScheme: ColorScheme)')
    formatter = tree / "bitchat/ViewModels/ChatMessageFormatter.swift"
    replace_exact(formatter, 'func formatMessageAsText(_ message: BitchatMessage, colorScheme: ColorScheme, theme: AppTheme = .matrix) -> AttributedString {\n        let design = theme.bodyFontDesign\n        let isSelf:',
                  'func formatMessageAsText(_ message: BitchatMessage, colorScheme: ColorScheme, theme: AppTheme = .matrix) -> AttributedString {\n        let bubble = message.isPrivate && theme == .liquidGlass\n'
                  '        let design = theme.bodyFontDesign\n        let isSelf:')
    replace_exact(formatter, 'let cacheVariant = theme.formatCacheVariant + (isVerifiedSender ? "-vf" : "")',
                  'let cacheVariant = theme.formatCacheVariant + (bubble ? "bubble:" : "") + (isVerifiedSender ? "-vf" : "")')
    replace_exact(formatter, 'var result = AttributedString()\n        let baseColor: Color = isSelf ? .orange : peerColor(for: message, isDark: isDark)',
                  'var result = AttributedString()\n        let baseColor: Color = bubble ? .primary : (isSelf ? .orange : peerColor(for: message, isDark: isDark))')
    replace_exact(formatter, '            let (baseName, suffix) = message.sender.splitSuffix()',
                  '            if !bubble {\n            let (baseName, suffix) = message.sender.splitSuffix()')
    replace_exact(formatter, '            let content = message.content\n            let nsContent',
                  '            }\n            let content = message.content\n            let nsContent')
    old = '            result.append(timestamp.mergingAttributes(timestampStyle))\n        } else {'
    replace_exact(formatter, old,
                  '            if !bubble { result.append(timestamp.mergingAttributes(timestampStyle)) }\n        } else {')
    # Text styling stays in the upstream parser, including links, mentions and payment tokens.
    replace_exact(formatter, 'plainStyle.font = isSelf\n', 'plainStyle.font = isSelf && !bubble\n')
    replace_exact(formatter, 'remainingStyle.font = isSelf\n', 'remainingStyle.font = isSelf && !bubble\n')
    # Private messages in the ROMA theme are drawn as chat bubbles around the unchanged upstream message content.
    replace_exact(tree / "bitchat/Views/Components/TextMessageView.swift",
                  '        self.deliveryStatus = message.deliveryStatus\n    }\n\n'
                  '    var body: some View {\n        VStack(alignment: .leading, spacing: 0) {\n',
                  '        self.deliveryStatus = message.deliveryStatus\n    }\n\n'
                  '    private var bubbles: Bool { message.isPrivate && theme == .liquidGlass }\n'
                  '    private var outgoing: Bool { conversationUIModel.isSentByCurrentUser(message) }\n\n'
                  '    var body: some View {\n'
                  '        if bubbles {\n'
                  '            HStack(alignment: .bottom, spacing: 0) {\n'
                  '                if outgoing { Spacer(minLength: 44) }\n'
                  '                VStack(alignment: .leading, spacing: 6) {\n'
                  '                    if !outgoing {\n'
                  '                        Text(message.sender).font(.subheadline.weight(.semibold)).foregroundStyle(palette.accent)\n'
                  '                    }\n'
                  '                    messageContent\n'
                  '                    Text(message.timestamp, style: .time).font(.caption2).foregroundStyle(.secondary)\n'
                  '                        .frame(maxWidth: .infinity, alignment: .trailing)\n'
                  '                }\n'
                  '                .padding(.horizontal, 14).padding(.vertical, 10)\n'
                  '                .background(bubbleColor, in: RoundedRectangle(cornerRadius: 18))\n'
                  '                if !outgoing { Spacer(minLength: 44) }\n'
                  '            }.padding(.vertical, 5)\n'
                  '        } else {\n'
                  '            messageContent\n'
                  '        }\n'
                  '    }\n\n'
                  '    private var bubbleColor: Color {\n'
                  '        outgoing ? RomaPalette.outgoing(colorScheme) : RomaPalette.surface(colorScheme)\n'
                  '    }\n\n'
                  '    private var messageContent: some View {\n        VStack(alignment: .leading, spacing: 0) {\n')


def configure_macos(tree: Path) -> None:
    # The upstream universal project already ships a sandboxed macOS target built from the same sources.
    # Roma adds only what the desktop radio and audio stations need: USB serial radios and audio input.
    path = tree / "bitchat/bitchat-macOS.entitlements"
    data = plistlib.loads(path.read_bytes())
    for key in ("com.apple.security.device.serial", "com.apple.security.device.audio-input"):
        if key in data:
            raise ValueError(f"Upstream macOS entitlements changed: {key}")
        data[key] = True
    path.write_bytes(plistlib.dumps(data, sort_keys=False))


def configure_ios(tree: Path) -> None:
    foundation = tree / "localPackages/BitFoundation/Package.swift"
    replace_exact(foundation, '.package(path: "../BitLogger")',
                  '.package(path: "../BitLogger"),\n        .package(path: "../MeshtasticProtobufs"),\n        .package(path: "../RomaAudioDSP")')
    replace_exact(foundation, '.product(name: "BitLogger", package: "BitLogger")',
                  '.product(name: "BitLogger", package: "BitLogger"),\n                .product(name: "MeshtasticProtobufs", package: "MeshtasticProtobufs"),\n                .product(name: "RomaAudioDSP", package: "RomaAudioDSP")')
    model = tree / "bitchat/ViewModels/ChatViewModel.swift"
    replace_exact(model, '            wipeMedia: livePanicRecoveryOperations.wipeMedia,',
                  '            wipeMedia: { intent in\n                try livePanicRecoveryOperations.wipeMedia(intent)\n                try RadioArchive.erase(defaults: .standard)\n                try AudioArchive.shared.erase()\n            },')
    replace_exact(model, '            complete: livePanicRecoveryOperations.complete',
                  '            complete: {\n                try livePanicRecoveryOperations.complete()\n                AudioSession.resumeAfterPanic()\n                MeshtasticSession.resumeAfterPanic()\n            }')
    replace_exact(model, '        let recoveryIntent = panicRecoveryOperations.begin()',
                  '        let recoveryIntent = panicRecoveryOperations.begin()\n        AudioSession.stopForPanic()\n        MeshtasticSession.stopForPanic()')
    configure_ios_ble_discovery(tree)
    configure_ios_links(tree)
    replace_exact(tree / "bitchat/BitchatApp.swift", "            ContentView()",
                  "            RomaRootView(runtime: runtime) { ContentView() }")
    replace_exact(tree / "bitchat/BitchatApp.swift", "private var appThemeRawValue = AppTheme.matrix.rawValue",
                  "private var appThemeRawValue = AppTheme.liquidGlass.rawValue")
    replace_exact(tree / "bitchat/BitchatApp.swift", "AppTheme(rawValue: appThemeRawValue) ?? .matrix",
                  "AppTheme(rawValue: appThemeRawValue) ?? .liquidGlass")
    configure_ios_presentation(tree)
    configure_palette(tree, "ios")
    config = tree / "Configs/Release.xcconfig"
    replace_exact(config, "PRODUCT_BUNDLE_IDENTIFIER = chat.bitchat", f"PRODUCT_BUNDLE_IDENTIFIER = {APP_ID}")
    replace_exact(config, "APP_GROUP_ID = group.chat.bitchat", f"APP_GROUP_ID = group.{APP_ID}")
    replace_exact(config, "DEVELOPMENT_TEAM = L3N5LHJD5Y", "DEVELOPMENT_TEAM =")
    replace_exact(config, "MARKETING_VERSION = 1.8.0", "MARKETING_VERSION = 0.1.0")
    replace_exact(config, "CURRENT_PROJECT_VERSION = 1", "CURRENT_PROJECT_VERSION = 3")
    for path in (tree / "bitchat/Info.plist", tree / "bitchatShareExtension/Info.plist"):
        data = plistlib.loads(path.read_bytes())
        data["CFBundleDisplayName"] = "ROMA Dev"
        if path.name == "Info.plist" and path.parent.name == "bitchat":
            data["NSPhotoLibraryAddUsageDescription"] = "ROMA saves SSTV images to Photos only when you choose Save to Photos."
            if data.get("CFBundleURLTypes") != [{"CFBundleURLSchemes": ["bitchat"]}]:
                raise ValueError("Upstream URL schemes changed")
            data["CFBundleURLTypes"] = [{"CFBundleURLSchemes": ["roma", "bitchat"]}]
            data["NSMicrophoneUsageDescription"] = "ROMA uses the microphone to receive SSTV images and audio text, record voice notes and use live push-to-talk."
        for key, value in data.items():
            if key.startswith("NS") and key.endswith("UsageDescription") and isinstance(value, str):
                data[key] = rebrand_text(value)
        path.write_bytes(plistlib.dumps(data, sort_keys=False))
    configure_macos(tree)
    rebrand_ios(tree)
    privacy = tree / "bitchat/App/PrivacyScreen.swift"
    replace_exact(privacy, '        view.backgroundColor = .systemBackground',
                  '        view.backgroundColor = (UIColor(named: "RomaLaunchBackground") ?? .systemBackground).withAlphaComponent(1)')
    start = '        let label = UILabel()\n'
    end = '            label.centerYAnchor.constraint(equalTo: view.centerYAnchor)\n        ])'
    text = privacy.read_text()
    old = text[text.index(start):text.index(end) + len(end)]
    replace_exact(privacy, old,
                  '        let logo = UIImageView(image: UIImage(named: "RomaLogo"))\n'
                  '        logo.contentMode = .scaleAspectFit\n'
                  '        logo.accessibilityLabel = "ROMA"\n'
                  '        logo.isAccessibilityElement = true\n'
                  '        logo.translatesAutoresizingMaskIntoConstraints = false\n'
                  '        view.addSubview(logo)\n'
                  '        NSLayoutConstraint.activate([\n'
                  '            logo.centerXAnchor.constraint(equalTo: view.centerXAnchor),\n'
                  '            logo.centerYAnchor.constraint(equalTo: view.centerYAnchor),\n'
                  '            logo.widthAnchor.constraint(equalToConstant: 128),\n'
                  '            logo.heightAnchor.constraint(equalToConstant: 128)\n'
                  '        ])')
    project = tree / "bitchat.xcodeproj/project.pbxproj"
    replace_exact(project, 'ASSETCATALOG_COMPILER_APPICON_NAME = AppIconDebug;',
                  'ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon;', 2)
    replace_exact(project, "INFOPLIST_KEY_CFBundleDisplayName = bitchat;",
                  'INFOPLIST_KEY_CFBundleDisplayName = "ROMA Dev";', 6)
    (tree / "Configs/Local.xcconfig.example").write_text(
        "// Copy to Local.xcconfig; never commit signing credentials.\n"
        "DEVELOPMENT_TEAM = YOUR_TEAM_ID\n"
        f"PRODUCT_BUNDLE_IDENTIFIER = {APP_ID}.$(DEVELOPMENT_TEAM)\n"
        f"APP_GROUP_ID = group.{APP_ID}.$(DEVELOPMENT_TEAM)\n")


# Bitchat Android sources that already run on a plain JVM. They are copied unchanged into the
# desktop :bitchat-core module; :android-shims supplies the few Android names they mention
# (Log, Parcelable, @Parcelize). Files that need Android services are left out until ported.
DESKTOP_CORE_DIRS = {
    "protocol": (),
    "noise": (),
    "model": ("FileSharingManager.kt",),
    "sync": ("GossipSyncManager.kt",),
    "services/meshgraph": (),
}
DESKTOP_CORE_FILES = ("util/AppConstants.kt", "util/BinaryEncodingUtils.kt",
                      "util/ByteArrayExtensions.kt", "util/ByteArrayWrapper.kt",
                      # Phase 3: the Nostr protocol (events, filters, NIP-17 gift wraps, NIP-44, proof of work),
                      # the `bitchat1:` packet embedding used by geohash DMs, and geohash math.
                      "nostr/Bech32.kt", "nostr/NostrCrypto.kt", "nostr/NostrEvent.kt", "nostr/NostrFilter.kt",
                      "nostr/NostrRequest.kt", "nostr/NostrProofOfWork.kt", "nostr/NostrEventDeduplicator.kt",
                      "nostr/NostrProtocol.kt", "nostr/NostrEmbeddedBitChat.kt",
                      "mesh/MeshPacketUtils.kt", "services/ContactIdentityResolver.kt", "favorites/FavoriteControlMessage.kt",
                      "geohash/Geohash.kt", "geohash/LocationChannel.kt",
                      # Phase 4: the Bluetooth mesh engine above the radio (MeshCore and everything it drives:
                      # fragments, relay, store-and-forward, Noise sessions, peers, gossip sync). Only the
                      # Bluetooth transport, service lifecycle and Android UI stay out; desktop ports those.
                      *(f"mesh/{name}.kt" for name in (
                          "AnnouncementIdentityValidator", "AuthenticatedPeerStateCoordinator", "BLEPacketPaddingPolicy",
                          "DirectLinkAnnouncementPolicy", "FragmentManager", "FragmentingPacketSender",
                          "MeshConnectionTracker", "MeshCore", "MeshDelegate", "MeshService", "MeshTransport",
                          "MessageHandler", "PacketProcessor", "PacketRelayManager", "PeerFingerprintManager", "PeerManager",
                          "PrivateMediaSecurity", "PrivateMediaTransfer", "RetryingControlPacketSender", "SecurityManager",
                          "StoreForwardManager", "TransferProgressManager")),
                      "crypto/EncryptionService.kt", "identity/SecureIdentityStateManager.kt",
                      "favorites/FavoritesPersistenceService.kt", "features/voice/VoiceBurstPacket.kt",
                      # What MeshCore reports to and reads from: contacts, seen-message and verification services,
                      # the transport bridge and live voice assembly. AppStateStore, DebugSettingsManager,
                      # FileUtils and PttAudioPlayer are desktop ports in apps/desktop/bitchat-core/src/main/kotlin.
                      "services/ContactDirectory.kt", "services/SeenMessageStore.kt", "services/PrivateMessageArrivalOrder.kt",
                      "services/VerificationService.kt", "service/TransportBridgeService.kt", "nostr/GeohashAliasRegistry.kt",
                      "features/voice/LiveVoiceManager.kt", "features/voice/LiveVoicePreferences.kt")
# Upstream files used with one documented cut, written to bitchat-core/src/patched (never to src/main/java,
# which holds only byte-for-byte upstream files). NostrIdentity.kt keeps the NostrIdentity class; its
# NostrIdentityBridge object needs Android storage and favorites, and desktop ports it (GeohashIdentities).
NOSTR_IDENTITY = "nostr/NostrIdentity.kt"
NOSTR_IDENTITY_IMPORTS = ("import android.content.Context\n",
                          "import com.bitchat.android.favorites.FavoritesPersistenceService\n",
                          "import com.bitchat.android.identity.SecureIdentityStateManager\n")
NOSTR_IDENTITY_BRIDGE = ("/**\n * Bridge between Noise and Nostr identities", "// Extension functions for data conversion")
# Upstream files whose only change is dropping exact lines (each must occur once), also under src/patched.
DESKTOP_CORE_CUTS = {
    # An unused import of the Android Bluetooth broadcaster, which desktop replaces with its own transport.
    "sync/GossipSyncManager.kt": ("import com.bitchat.android.mesh.BluetoothPacketBroadcaster\n",),
}
# The pinned relay coordinates, so desktop picks the same 5 nearest relays for a geohash as the phones.
NOSTR_RELAYS_ASSET = "app/src/main/assets/nostr_relays.csv"
# Upstream unit tests for those sources, run unchanged on the desktop JVM.
DESKTOP_CORE_TESTS = ("model/IdentityAnnouncementTest.kt", "model/AuthenticatedPeerStateTest.kt",
                      "noise/NoiseExternalVectorTest.kt", "noise/NoiseSessionManagerHandshakeTimeoutTest.kt",
                      "noise/NoiseSessionManagerIdentityBindingTest.kt",
                      "sync/GCSFilterTest.kt", "sync/GCSFilterParameterTest.kt",
                      "nostr/NostrProtocolTest.kt", "nostr/NostrEventDeduplicatorTest.kt",
                      # Phase 4: the mesh engine's own tests (Bluetooth transport and power tests stay on Android).
                      "mesh/AuthenticatedPeerStateCoordinatorTest.kt", "mesh/DirectLinkAnnouncementPolicyTest.kt",
                      "mesh/MessageHandlerTest.kt", "mesh/PacketProcessorAnnounceSideEffectTest.kt",
                      "mesh/PacketProcessorLoadTest.kt", "mesh/PacketRelayManagerTest.kt", "mesh/PrivateMediaSecurityTest.kt",
                      "mesh/PrivateMediaTransferPreparerTest.kt", "mesh/RetryingControlPacketSenderTest.kt",
                      "mesh/SecurityManagerTest.kt", "services/meshgraph/MeshGraphServiceTest.kt", "sync/GossipSyncLoadTest.kt")
DESKTOP_CORE_JAVA_TESTS = ("nostr/Bech32PaddingTest.kt", "crypto/EncryptionServiceTest.kt", "favorites/FavoriteRelationshipTest.kt",
                           "mesh/BLEPacketPaddingPolicyTest.kt", "mesh/FragmentManagerTest.kt", "mesh/FragmentingPacketSenderTest.kt")
# Roma's own Android overlay files that are plain JVM code, shared unchanged with desktop.
ANDROID_OVERLAY = ROOT / "apps/android/overlay/app/src"
DESKTOP_SHARED = ("main/java/org/roma/messenger/audio/AudioEnvelope.kt", "main/java/org/roma/messenger/audio/AudioModels.kt",
                  "main/java/org/roma/messenger/audio/AudioArchive.kt",
                  "test/java/org/roma/messenger/audio/AudioEnvelopeTest.kt",
                  "main/java/org/roma/messenger/radio/RadioModels.kt", "test/java/org/roma/messenger/radio/RadioCodecTest.kt",
                  "main/java/org/roma/messenger/radio/RadioProtocol.kt", "main/java/org/roma/messenger/radio/RadioArchive.kt",
                  "main/java/org/roma/messenger/radio/RadioHistoryWriter.kt",
                  "test/java/org/roma/messenger/radio/RadioProtocolTest.kt", "test/java/org/roma/messenger/SharedVectorsTest.kt")
# Shared tests that need Robolectric on Android (for org.json or the archive port); desktop drops only the runner.
ROBOLECTRIC_SHARED = ("test/java/org/roma/messenger/audio/AudioArchiveTest.kt", "test/java/org/roma/messenger/radio/RadioHistoryTest.kt")
ROBOLECTRIC_RUNNER = ("import org.junit.runner.RunWith\nimport org.robolectric.RobolectricTestRunner\nimport org.robolectric.annotation.Config\n",
                      "@RunWith(RobolectricTestRunner::class)\n@Config(sdk=[28], manifest=Config.NONE)\n")
DESKTOP_PACKAGE = "org.roma.desktop"
ANDROID_STRING = re.compile(r'<string name="(roma_[a-z0-9_]+)">(.*?)</string>', re.S)


VECTORS = ROOT / "shared/vectors/roma-vectors.json"
HEX = re.compile(r"(?:[0-9a-f]{2})+")
UINT32 = range(0, 2**32)


def swift_string(value: str) -> str:
    return '"' + value.replace("\\", "\\\\").replace('"', '\\"').replace("\n", "\\n") + '"'


def load_vectors() -> dict:
    """Read the cross-platform vectors and check their shape before any platform test is generated from them."""
    data = json.loads(VECTORS.read_text(encoding="utf-8"))
    for item in data["audio_envelopes"]:
        if set(item) != {"key", "packet", "text", "encrypted"} or not isinstance(item["encrypted"], bool):
            raise ValueError(f"Bad audio envelope vector: {item}")
    for item in data["audio_envelopes_rejected"]:
        if set(item) != {"key", "packet"}:
            raise ValueError(f"Bad rejected audio envelope vector: {item}")
    for item in data["audio_pairings"]:
        if not isinstance(item["qr"], bool) or len({"key", "error"} & set(item)) != 1 or set(item) - {"input", "qr", "key", "error"}:
            raise ValueError(f"Bad audio pairing vector: {item}")
    for item in data["radio_configs"]:
        if set(item) != {"id", "hex"} or item["id"] not in UINT32 or not HEX.fullmatch(item["hex"]):
            raise ValueError(f"Bad radio config vector: {item}")
    for item in data["radio_texts"]:
        if (set(item) != {"text", "to", "channel", "id", "hop_limit", "want_ack", "hex"} or item["to"] not in UINT32
                or item["id"] not in UINT32 or item["channel"] not in range(8) or item["hop_limit"] not in range(8)
                or not isinstance(item["want_ack"], bool) or not HEX.fullmatch(item["hex"])):
            raise ValueError(f"Bad radio text vector: {item}")
    return data


def kotlin_vectors(data: dict) -> str:
    s, b = kotlin_string, lambda value: "true" if value else "false"
    optional = lambda value: "null" if value is None else s(value)
    rows = lambda items, render: "".join(f"        {render(item)},\n" for item in items)
    return ("// Generated by scripts/prepare.py from shared/vectors/roma-vectors.json. Do not edit.\n"
            "package org.roma.messenger\n\ninternal object RomaVectors {\n"
            "    data class Envelope(val key: String, val packet: String, val text: String, val encrypted: Boolean)\n"
            "    data class Rejected(val key: String, val packet: String)\n"
            "    data class Pairing(val input: String, val qr: Boolean, val key: String?, val error: String?)\n"
            "    data class RadioConfig(val id: Long, val hex: String)\n"
            "    data class RadioText(val text: String, val to: Long, val channel: Int, val id: Long, val hopLimit: Int,"
            " val wantAck: Boolean, val hex: String)\n\n"
            "    val audioEnvelopes = listOf(\n" + rows(data["audio_envelopes"], lambda v:
                f"Envelope({s(v['key'])}, {s(v['packet'])}, {s(v['text'])}, {b(v['encrypted'])})") + "    )\n"
            "    val audioEnvelopesRejected = listOf(\n" + rows(data["audio_envelopes_rejected"], lambda v:
                f"Rejected({s(v['key'])}, {s(v['packet'])})") + "    )\n"
            "    val audioPairings = listOf(\n" + rows(data["audio_pairings"], lambda v:
                f"Pairing({s(v['input'])}, {b(v['qr'])}, {optional(v.get('key'))}, {optional(v.get('error'))})") + "    )\n"
            "    val radioConfigs = listOf(\n" + rows(data["radio_configs"], lambda v:
                f"RadioConfig({v['id']}L, {s(v['hex'])})") + "    )\n"
            "    val radioTexts = listOf(\n" + rows(data["radio_texts"], lambda v:
                f"RadioText({s(v['text'])}, {v['to']}L, {v['channel']}, {v['id']}L, {v['hop_limit']}, {b(v['want_ack'])}, {s(v['hex'])})")
            + "    )\n}\n")


def swift_vectors(data: dict) -> str:
    s, b = swift_string, lambda value: "true" if value else "false"
    optional = lambda value: "nil" if value is None else s(value)
    rows = lambda items, render: "".join(f"        {render(item)},\n" for item in items)
    return ("// Generated by scripts/prepare.py from shared/vectors/roma-vectors.json. Do not edit.\n"
            "import Foundation\n\nenum RomaVectors {\n"
            "    struct Envelope { let key: String; let packet: String; let text: String; let encrypted: Bool }\n"
            "    struct Rejected { let key: String; let packet: String }\n"
            "    struct Pairing { let input: String; let qr: Bool; let key: String?; let error: String? }\n"
            "    struct RadioConfig { let id: UInt32; let hex: String }\n"
            "    struct RadioText { let text: String; let to: UInt32; let channel: UInt32; let id: UInt32; let hopLimit: UInt32;"
            " let wantAck: Bool; let hex: String }\n\n"
            "    static let audioEnvelopes: [Envelope] = [\n" + rows(data["audio_envelopes"], lambda v:
                f"Envelope(key: {s(v['key'])}, packet: {s(v['packet'])}, text: {s(v['text'])}, encrypted: {b(v['encrypted'])})") + "    ]\n"
            "    static let audioEnvelopesRejected: [Rejected] = [\n" + rows(data["audio_envelopes_rejected"], lambda v:
                f"Rejected(key: {s(v['key'])}, packet: {s(v['packet'])})") + "    ]\n"
            "    static let audioPairings: [Pairing] = [\n" + rows(data["audio_pairings"], lambda v:
                f"Pairing(input: {s(v['input'])}, qr: {b(v['qr'])}, key: {optional(v.get('key'))}, error: {optional(v.get('error'))})")
            + "    ]\n"
            "    static let radioConfigs: [RadioConfig] = [\n" + rows(data["radio_configs"], lambda v:
                f"RadioConfig(id: {v['id']}, hex: {s(v['hex'])})") + "    ]\n"
            "    static let radioTexts: [RadioText] = [\n" + rows(data["radio_texts"], lambda v:
                f"RadioText(text: {s(v['text'])}, to: {v['to']}, channel: {v['channel']}, id: {v['id']}, hopLimit: {v['hop_limit']}, "
                f"wantAck: {b(v['want_ack'])}, hex: {s(v['hex'])})") + "    ]\n}\n")


def write_vectors(tree: Path, platform: str) -> None:
    data = load_vectors()
    if platform == "ios":
        (tree / "bitchatTests/RomaVectors.swift").write_text(swift_vectors(data), encoding="utf-8")
        return
    target = tree / ("app/src/test/java" if platform == "android" else "app/src/test/kotlin") / "org/roma/messenger/RomaVectors.kt"
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(kotlin_vectors(data), encoding="utf-8")


def kotlin_string(value: str) -> str:
    return '"' + value.replace("\\", "\\\\").replace('"', '\\"').replace("$", "\\$").replace("\n", "\\n") + '"'


def android_strings(folder: str) -> dict[str, str]:
    """Read Roma's Android strings so desktop shows the very same wording."""
    text = (ROOT / "apps/android/overlay/app/src/main/res" / folder / "roma.xml").read_text(encoding="utf-8")
    result = {}
    for name, value in ANDROID_STRING.findall(text):
        value = value.replace("\\'", "'").replace('\\"', '"').replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        result[name] = re.sub(r"%(\d+)\$[ds]", r"%\1$s", value)
    return result


ANDROID_IMPORT = re.compile(r"^import ((?:android|androidx)\.[\w.*]+)", re.M)
SHIM_DECLARATION = re.compile(r"^(?:(?:inline|open|abstract|data|enum|annotation|fun|internal)\s+)*"
                              r"(?:class|object|interface|fun)\s+(?:[\w<>, ]+\.)?(\w+)", re.M)


def shimmed_names(shims: Path) -> set[str]:
    """Fully qualified top-level names that :android-shims declares, e.g. android.content.Context."""
    names = set()
    for path in shims.rglob("*.kt"):
        text = path.read_text(encoding="utf-8")
        package = re.search(r"^package ([\w.]+)", text, re.M).group(1)
        names.update(f"{package}.{name}" for name in SHIM_DECLARATION.findall(text))
    return names


def configure_desktop(upstream: Path, tree: Path) -> None:
    source = upstream / "app/src/main/java/com/bitchat/android"
    core = tree / "bitchat-core/src/main/java/com/bitchat/android"
    for folder, excluded in DESKTOP_CORE_DIRS.items():
        missing = [name for name in excluded if not (source / folder / name).is_file()]
        if missing:
            raise ValueError(f"Upstream drift in {folder}: expected excluded files {missing}")
        shutil.copytree(source / folder, core / folder, ignore=lambda _dir, names, skip=excluded: [n for n in names if n in skip])
    for name in DESKTOP_CORE_FILES:
        (core / name).parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source / name, core / name)
    for folder, names in (("kotlin", DESKTOP_CORE_TESTS), ("java", DESKTOP_CORE_JAVA_TESTS)):
        tests = upstream / "app/src/test" / folder / "com/bitchat/android"
        for name in names:
            target = tree / "bitchat-core/src/test/kotlin/com/bitchat/android" / name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(tests / name, target)
    identity = (source / NOSTR_IDENTITY).read_text(encoding="utf-8")
    for line in NOSTR_IDENTITY_IMPORTS:
        if identity.count(line) != 1:
            raise ValueError(f"Upstream drift in {NOSTR_IDENTITY}: {line.strip()}")
        identity = identity.replace(line, "")
    start, end = (identity.find(marker) for marker in NOSTR_IDENTITY_BRIDGE)
    if start < 0 or end < start or identity.count("object NostrIdentityBridge") != 1 \
            or not start < identity.find("object NostrIdentityBridge") < end:
        raise ValueError(f"Upstream drift in {NOSTR_IDENTITY}: NostrIdentityBridge moved")
    patched = tree / "bitchat-core/src/patched/kotlin/com/bitchat/android" / NOSTR_IDENTITY
    patched.parent.mkdir(parents=True, exist_ok=True)
    patched.write_text(identity[:start] + identity[end:], encoding="utf-8")
    patched_files = [patched]
    for name, cuts in DESKTOP_CORE_CUTS.items():
        text = (source / name).read_text(encoding="utf-8")
        for cut in cuts:
            if text.count(cut) != 1:
                raise ValueError(f"Upstream drift in {name}: {cut.strip()}")
            text = text.replace(cut, "")
        target = tree / "bitchat-core/src/patched/kotlin/com/bitchat/android" / name
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text, encoding="utf-8")
        patched_files.append(target)
    resources = tree / "nostr/src/main/resources"
    resources.mkdir(parents=True, exist_ok=True)
    shutil.copy2(upstream / NOSTR_RELAYS_ASSET, resources / "nostr_relays.csv")
    shutil.copy2(upstream / "LICENSE.md", tree / "bitchat-core/LICENSE.md")
    provided = shimmed_names(tree / "android-shims/src/main/kotlin")
    android_only = sorted({f"{path.relative_to(tree)}: {name}" for path in sorted(core.rglob("*.kt")) + patched_files
                           for name in ANDROID_IMPORT.findall(path.read_text(encoding="utf-8")) if name not in provided})
    if android_only:
        raise ValueError(f"Upstream drift: desktop core files now need Android APIs that :android-shims lacks: {android_only}")

    for name in DESKTOP_SHARED:
        target = tree / "app/src" / name.replace("/java/", "/kotlin/", 1)
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(ANDROID_OVERLAY / name, target)
    for name in ROBOLECTRIC_SHARED:
        target = tree / "app/src" / name.replace("/java/", "/kotlin/", 1)
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(ANDROID_OVERLAY / name, target)
        for text in ROBOLECTRIC_RUNNER:
            replace_exact(target, text, "")
    shutil.copy2(ANDROID_OVERLAY / "main/cpp/AudioJni.cpp", tree / "native/AudioJni.cpp")

    generated = tree / "app/src/main/kotlin" / DESKTOP_PACKAGE.replace(".", "/") / "generated"
    generated.mkdir(parents=True, exist_ok=True)
    header = f"// Generated by scripts/prepare.py. Do not edit.\npackage {DESKTOP_PACKAGE}.generated\n\n"

    tokens = json.loads((ROOT / "design/palette.json").read_text(encoding="utf-8"))
    (generated / "RomaPalette.kt").write_text(header + kotlin_palette(tokens), encoding="utf-8")

    # Same Phosphor glyphs as Android and iOS, as Compose vectors (no runtime SVG loading).
    icons = header + ("import androidx.compose.ui.graphics.Color\nimport androidx.compose.ui.graphics.SolidColor\n"
                      "import androidx.compose.ui.graphics.vector.ImageVector\nimport androidx.compose.ui.graphics.vector.addPathNodes\n"
                      "import androidx.compose.ui.unit.dp\n\n"
                      "private fun glyph(name: String, vararg data: String): ImageVector =\n"
                      "    ImageVector.Builder(name, 24.dp, 24.dp, 256f, 256f).apply {\n"
                      "        data.forEach { addPath(addPathNodes(it), fill = SolidColor(Color.Black)) }\n"
                      "    }.build()\n\nobject RomaIcons {\n")
    for svg in sorted((ROOT / "design/icons/svg").glob("*.svg")):
        name = svg.stem
        if not re.fullmatch(r"[a-z][a-z0-9_]*", name):
            raise ValueError(f"Unexpected icon name {name}")
        camel = re.sub(r"_([a-z0-9])", lambda m: m.group(1).upper(), name)
        data = ", ".join(kotlin_string(d) for d in re.findall(r'<path[^>]*\sd="([^"]+)"', svg.read_text(encoding="utf-8")))
        icons += f"    val {camel}: ImageVector by lazy {{ glyph({kotlin_string(name)}, {data}) }}\n"
    (generated / "RomaIcons.kt").write_text(icons + "}\n", encoding="utf-8")

    english, portuguese = android_strings("values"), android_strings("values-pt")
    if set(english) != set(portuguese):
        raise ValueError("Android Roma strings differ between English and Portuguese")
    strings = header + "internal val englishStrings: Map<String, String> = mapOf(\n" + "".join(
        f"    {kotlin_string(k)} to {kotlin_string(v)},\n" for k, v in sorted(english.items())) + ")\n\n"
    strings += "internal val portugueseStrings: Map<String, String> = mapOf(\n" + "".join(
        f"    {kotlin_string(k)} to {kotlin_string(v)},\n" for k, v in sorted(portuguese.items())) + ")\n"
    (generated / "RomaStrings.kt").write_text(strings, encoding="utf-8")


def prepare(platform: str, offline: bool = False, refresh: bool = False) -> Path:
    lock_bytes = (ROOT / "upstream.lock.json").read_bytes()
    lock = json.loads(lock_bytes)
    entry = lock["android" if platform == "desktop" else platform]
    revision = entry["revision"]
    if not re.fullmatch(r"[a-f0-9]{40}", revision):
        raise ValueError("An exact upstream commit is required")
    cache = ROOT / ".upstream" / entry["cache"]
    output_root = ROOT / ".build"
    destination = output_root / platform
    if destination.is_symlink() or (destination.exists() and not refresh):
        raise FileExistsError(f"{destination.relative_to(ROOT)} already exists; preserve any work before removing it, "
                              "or use --refresh to regenerate it while keeping build outputs and caches")
    if destination.exists():
        previous = json.loads((destination / "roma-build.json").read_text()) if (destination / "roma-build.json").is_file() else {}
        if previous.get("platform") != platform:
            raise FileExistsError(f"{destination.relative_to(ROOT)} was not made by scripts/prepare.py; it is left untouched")
    if not cache.exists():
        if offline:
            raise FileNotFoundError(f"Missing cached upstream: {platform}")
        cache.mkdir(parents=True)
        git("init", cwd=cache)
        git("remote", "add", "origin", entry["repository"], cwd=cache)
    if git("remote", "get-url", "origin", cwd=cache) != entry["repository"]:
        raise ValueError("Upstream cache origin does not match the lockfile")
    if not has_commit(cache, revision):
        if offline:
            raise FileNotFoundError(f"Missing cached upstream revision: {platform}")
        fetch_revision(cache, revision)
    if git("rev-parse", f"{revision}^{{commit}}", cwd=cache) != revision:
        raise ValueError("Upstream revision verification failed")
    output_root.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="roma-prepare-", dir=output_root) as temp:
        stage = Path(temp) / "source"
        stage.mkdir()
        archive = Path(temp) / "source.tar"
        subprocess.run(["git", "archive", "--format=tar", f"--output={archive}", revision], cwd=cache, check=True)
        with tarfile.open(archive) as source:
            source.extractall(stage, filter="data")
        license_hash = hashlib.sha256((stage / entry["license_file"]).read_bytes()).hexdigest()
        audio = ROOT / "shared/audio"
        if platform == "desktop":
            # The desktop project is Roma's own; only the JVM-ready Bitchat core is taken from upstream.
            upstream, stage = stage, Path(temp) / "desktop"
            overlay = ROOT / "apps/desktop"
            shutil.copytree(overlay, stage, ignore=shutil.ignore_patterns("build", ".gradle", ".kotlin"))
            configure_desktop(upstream, stage)
            native = stage / "native/roma"
            license_path = stage / "bitchat-core/LICENSE.md"
        else:
            (configure_android if platform == "android" else configure_ios)(stage)
            overlay = ROOT / "apps" / platform / "overlay"
            shutil.copytree(overlay, stage, dirs_exist_ok=True)
            native = (stage / "app/src/main/cpp/roma" if platform == "android" else
                      stage / "localPackages/RomaAudioDSP/Sources")
            license_path = stage / entry["license_file"]
        shutil.copytree(audio, native, dirs_exist_ok=True)
        write_vectors(stage, platform)
        if hashlib.sha256(license_path.read_bytes()).hexdigest() != license_hash:
            raise ValueError("Upstream license was modified")
        manifest = {
            "schema": 1, "platform": platform, "upstream": entry,
            "lock_sha256": hashlib.sha256(lock_bytes).hexdigest(),
            "palette_sha256": hashlib.sha256((ROOT / "design/palette.json").read_bytes()).hexdigest(),
            "vectors_sha256": hashlib.sha256(VECTORS.read_bytes()).hexdigest(),
            "meshtastic_lock_sha256": hashlib.sha256((ROOT / "meshtastic.lock.json").read_bytes()).hexdigest(),
            "audio_lock_sha256": hashlib.sha256((ROOT / "audio.lock.json").read_bytes()).hexdigest(),
            "audio_sha256": {str(p.relative_to(audio)): hashlib.sha256(p.read_bytes()).hexdigest()
                             for p in sorted(audio.rglob("*")) if p.is_file()},
            "prepare_sha256": hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
            "overlay_sha256": {
                str(path.relative_to(overlay)): hashlib.sha256(path.read_bytes()).hexdigest()
                for path in sorted(overlay.rglob("*")) if path.is_file()
                and not {"build", ".gradle", ".kotlin"} & set(path.relative_to(overlay).parts)
            },
        }
        (stage / "roma-build.json").write_text(json.dumps(manifest, indent=2) + "\n")
        if destination.exists():
            # Refresh: generated sources are replaced; build outputs, caches and local settings move across.
            for path in kept_paths(destination, stage):
                (stage / path).parent.mkdir(parents=True, exist_ok=True)
                os.replace(destination / path, stage / path)
            os.replace(destination, Path(temp) / "previous")
        os.replace(stage, destination)
    return destination


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("platform", choices=("android", "ios", "desktop", "all"))
    parser.add_argument("--offline", action="store_true", help="Use existing cached Git objects only")
    parser.add_argument("--refresh", action="store_true",
                        help="Regenerate an existing output; edits to generated sources are discarded, while build outputs, "
                             "Gradle/Kotlin/CMake caches, local.properties and Configs/Local.xcconfig are kept")
    args = parser.parse_args()
    for platform in (("android", "ios", "desktop") if args.platform == "all" else (args.platform,)):
        print(f"Prepared {prepare(platform, args.offline, args.refresh).relative_to(ROOT)}")
