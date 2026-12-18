#!/usr/bin/env python3
"""V5 design-token contrast check.

Computes WCAG 2.x contrast ratios for the unified FOT Obsidian colour roles defined in
fot-v5/06_DESIGN_SYSTEM_SPEC.md and fails if a text or control role falls below its threshold.
Planning-phase tool: it checks the specified hex values, not rendered pixels. G03 may wire it
into CI once D01 makes these values the single source of truth in code.

Usage: python3 tools/v5/contrast_check.py
"""
from __future__ import annotations

import sys

SURFACES = {
    "canvas": "#07090C",
    "surface": "#101419",
    "surfaceRaised": "#171C22",
    "surfaceOverlay": "#1E252D",
}
CHART_BACKGROUND = "#080B0F"

# role -> (hex, minimum ratio on every surface)
TEXT_ROLES = {
    "textPrimary": ("#E9EDF2", 4.5),
    "textSecondary": ("#9AA6B2", 4.5),
    "textMuted": ("#8A95A0", 4.5),
    "accent": ("#D4AF37", 4.5),
    "positive": ("#2BB673", 4.5),
    "negative": ("#F0646F", 4.5),
    "warning": ("#F08A3C", 4.5),
    "info": ("#6AA8E0", 4.5),
    "unknown": ("#93A0AD", 4.5),
    "synthetic": ("#B99CFF", 4.5),
}
CONTROL_ROLES = {
    "borderControl": ("#66727E", 3.0),
}
CHART_ROLES = {
    "bid": ("#3E8ED0", 3.0),
    "ask": ("#C9A0DC", 3.0),
    "vwap": ("#E8E2D0", 3.0),
}
# Legacy values kept here so the report shows why they were replaced (informational, not gated).
LEGACY = {
    "mutedGrey (P2.3.1)": "#68737E",
    "crimson (P2.3.1)": "#E0525E",
    "slate (P2.3.1)": "#7C8A99",
}
ON_ACCENT = ("#15120A", "#D4AF37", 4.5)
MIN_HUE_SEPARATION_ACCENT_WARNING = 15.0


def _channel(c: float) -> float:
    return c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4


def luminance(hex_colour: str) -> float:
    h = hex_colour.lstrip("#")
    r, g, b = (int(h[i:i + 2], 16) / 255 for i in (0, 2, 4))
    return 0.2126 * _channel(r) + 0.7152 * _channel(g) + 0.0722 * _channel(b)


def contrast(a: str, b: str) -> float:
    la, lb = sorted((luminance(a), luminance(b)), reverse=True)
    return (la + 0.05) / (lb + 0.05)


def hue(hex_colour: str) -> float:
    import colorsys

    h = hex_colour.lstrip("#")
    r, g, b = (int(h[i:i + 2], 16) / 255 for i in (0, 2, 4))
    return colorsys.rgb_to_hsv(r, g, b)[0] * 360.0


def main() -> int:
    failures: list[str] = []
    print(f"{'role':<18}" + "".join(f"{name:>16}" for name in SURFACES))
    for group in (TEXT_ROLES, CONTROL_ROLES):
        for role, (value, minimum) in group.items():
            ratios = [contrast(value, bg) for bg in SURFACES.values()]
            print(f"{role:<18}" + "".join(f"{r:>16.2f}" for r in ratios) + f"   min {minimum}")
            worst = min(ratios)
            if worst < minimum:
                failures.append(f"{role} {value}: worst {worst:.2f} < {minimum}")
    for role, (value, minimum) in CHART_ROLES.items():
        ratio = contrast(value, CHART_BACKGROUND)
        print(f"{role:<18}{ratio:>16.2f} on chartBackground   min {minimum}")
        if ratio < minimum:
            failures.append(f"{role} {value}: {ratio:.2f} < {minimum} on chart background")
    fg, bg, minimum = ON_ACCENT
    on_accent = contrast(fg, bg)
    print(f"{'onAccent':<18}{on_accent:>16.2f} on accent   min {minimum}")
    if on_accent < minimum:
        failures.append(f"onAccent: {on_accent:.2f} < {minimum}")
    separation = abs(hue(TEXT_ROLES["accent"][0]) - hue(TEXT_ROLES["warning"][0]))
    print(f"accent/warning hue separation: {separation:.1f} deg (min {MIN_HUE_SEPARATION_ACCENT_WARNING})")
    if separation < MIN_HUE_SEPARATION_ACCENT_WARNING:
        failures.append(f"accent and warning hues only {separation:.1f} deg apart")
    print("\nLegacy values (informational):")
    for role, value in LEGACY.items():
        worst = min(contrast(value, bg) for bg in SURFACES.values())
        print(f"  {role:<22} {value}  worst {worst:.2f}")
    if failures:
        print("\nRESULT: FAIL")
        for item in failures:
            print(f"  - {item}")
        return 1
    print("\nRESULT: PASS")
    return 0


if __name__ == "__main__":
    sys.exit(main())
