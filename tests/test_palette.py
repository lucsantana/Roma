# SPDX-License-Identifier: GPL-3.0-or-later
import json
from pathlib import Path
import unittest

PALETTE = json.loads((Path(__file__).resolve().parents[1] / "design/palette.json").read_text())


def luminance(color):
    rgb = [int(color[i:i + 2], 16) / 255 for i in (1, 3, 5)]
    linear = [c / 12.92 if c <= .04045 else ((c + .055) / 1.055) ** 2.4 for c in rgb]
    return sum(c * weight for c, weight in zip(linear, (.2126, .7152, .0722)))


def contrast(a, b):
    high, low = sorted((luminance(a), luminance(b)), reverse=True)
    return (high + .05) / (low + .05)


class PaletteContrastTests(unittest.TestCase):
    def test_text_and_controls_remain_readable_on_both_themes(self):
        for appearance in ("light", "dark"):
            palette = PALETTE[appearance]
            for foreground in ("text", "muted", "accent"):
                for background in ("background", "surface", "surfaceVariant", "outgoing"):
                    with self.subTest(appearance=appearance, foreground=foreground, background=background):
                        self.assertGreaterEqual(contrast(palette[foreground], palette[background]), 4.5)

    def test_filled_controls_and_status_badges_remain_readable(self):
        for appearance in ("light", "dark"):
            palette = PALETTE[appearance]
            with self.subTest(appearance=appearance, pair="onAccent/accent"):
                self.assertGreaterEqual(contrast(palette["onAccent"], palette["accent"]), 4.5)
            for foreground in ("status", "text"):
                with self.subTest(appearance=appearance, pair=f"{foreground}/statusContainer"):
                    self.assertGreaterEqual(contrast(palette[foreground], palette["statusContainer"]), 4.5)

    def test_both_platforms_receive_every_token(self):
        self.assertEqual(set(PALETTE["light"]), set(PALETTE["dark"]))

    def test_ios_launch_alpha_is_a_normalized_decimal(self):
        # CoreUI treats integer strings as 8-bit values: "1" becomes 1/255.
        asset = Path(__file__).resolve().parents[1] / ".build/ios/bitchat/Assets.xcassets/RomaLaunchBackground.colorset/Contents.json"
        for color in json.loads(asset.read_text())["colors"]:
            alpha = color["color"]["components"]["alpha"]
            self.assertIn(".", alpha)
            self.assertEqual(float(alpha), 1.0)
