#!/usr/bin/env python3
"""Say which platform builds a change needs, as GitHub Actions outputs (android=true, ...)."""
# SPDX-License-Identifier: GPL-3.0-or-later
from __future__ import annotations

import subprocess
import sys

# Everything that feeds every generated project: preparation, shared audio core, design tokens, pins and CI itself.
COMMON = ("scripts/", "shared/", "design/", ".github/", "upstream.lock.json", "meshtastic.lock.json", "audio.lock.json")
AREAS = {
    "android": COMMON + ("apps/android/",),
    "apple": COMMON + ("apps/ios/",),
    # Desktop copies Roma's Android overlay files (audio, radio models, strings) and their tests.
    "desktop": COMMON + ("apps/desktop/", "apps/android/"),
}


def areas(changed: list[str] | None) -> dict[str, bool]:
    """None means the changed files are unknown (a push or a manual run): build everything."""
    if changed is None:
        return {area: True for area in AREAS}
    return {area: any(path.startswith(prefixes) for path in changed) for area, prefixes in AREAS.items()}


def changed_files(base: str) -> list[str] | None:
    if not base:
        return None
    try:
        output = subprocess.check_output(["git", "diff", "--name-only", base, "HEAD"], text=True)
    except subprocess.CalledProcessError:
        return None
    return [line for line in output.splitlines() if line]


if __name__ == "__main__":
    for area, needed in areas(changed_files(sys.argv[1] if len(sys.argv) > 1 else "")).items():
        print(f"{area}={'true' if needed else 'false'}")
