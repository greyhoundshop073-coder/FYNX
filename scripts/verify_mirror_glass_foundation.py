#!/usr/bin/env python3
"""Static contract checks for the FYNX mirror-glass foundation."""
from pathlib import Path
ROOT = Path(__file__).resolve().parents[1]
def read(path: str) -> str:
    return (ROOT / path).read_text(encoding="utf-8")
gradle = read("app/build.gradle.kts")
background = read("app/src/main/java/com/fynx/app/ui/FynxCustomizationBackground.kt")
mirror = read("app/src/main/java/com/fynx/app/ui/FynxMirrorGlass.kt")
header = read("app/src/main/java/com/fynx/app/ui/FynxGlassHeader.kt")
bottom = read("app/src/main/java/com/fynx/app/ui/FynxGlassBottomBar.kt")
assert "dev.chrisbanes.haze:haze:1.6.10" in gradle
assert "rememberHazeState()" in background
assert "hazeSource(hazeState)" in background
assert "LocalFynxHazeState provides hazeState" in background
assert "hazeEffect(state = state)" in mirror
assert "FynxMirrorGlassPanel" in mirror
assert ".fynxMirrorGlass()" in header
assert ".fynxMirrorGlass()" in bottom
assert "copy(alpha = 0.42f)" in bottom
assert "copy(alpha = 0.42f)" in header
print("FYNX mirror-glass foundation source contract: PASS")
