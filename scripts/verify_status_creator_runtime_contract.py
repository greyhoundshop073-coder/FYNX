#!/usr/bin/env python3
"""Guard the isolated, read-only Status creator runtime certification."""
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[1]
runtime = (ROOT / "scripts/verify_status_creator_runtime.py").read_text(encoding="utf-8")
runner = (ROOT / "scripts/run_android_runtime_certification.sh").read_text(encoding="utf-8")
workflow = (ROOT / ".github/workflows/android-build.yml").read_text(encoding="utf-8")
status_gate = (ROOT / "scripts/verify_r5b_status.py").read_text(encoding="utf-8")

checks = [
    (
        "published Text Status keeps its full content readable in a scrollable viewer",
        "verticalScroll(textScroll)" in (ROOT / "app/src/main/java/com/fynx/app/ui/FynxStatusTimelinePanel.kt").read_text(encoding="utf-8")
        and "softWrap = true" in (ROOT / "app/src/main/java/com/fynx/app/ui/FynxStatusTimelinePanel.kt").read_text(encoding="utf-8")
        and "FynxStatusType.TEXT -> (7_000L +" in (ROOT / "app/src/main/java/com/fynx/app/ui/FynxStatusTimelinePanel.kt").read_text(encoding="utf-8"),
    ),
    (
        "published Voice Status uses a message-style bubble and a real playback completion event",
        "FynxStatusVoiceWaveform()" in (ROOT / "app/src/main/java/com/fynx/app/ui/FynxStatusTimelinePanel.kt").read_text(encoding="utf-8")
        and "onPlaybackCompleted = { moveNext() }" in (ROOT / "app/src/main/java/com/fynx/app/ui/FynxStatusTimelinePanel.kt").read_text(encoding="utf-8")
        and "FynxStatusType.VOICE -> 0L" in (ROOT / "app/src/main/java/com/fynx/app/ui/FynxStatusTimelinePanel.kt").read_text(encoding="utf-8")
        and "onPlaybackCompleted?.invoke()" in (ROOT / "app/src/main/java/com/fynx/app/ui/FynxRemoteMedia.kt").read_text(encoding="utf-8"),
    ),
    (
        "local voice preview pauses in place and resumes instead of resetting playback",
        "current.pause()" in (ROOT / "app/src/main/java/com/fynx/app/ui/FynxMatureStatusComposerPanel.kt").read_text(encoding="utf-8")
        and "current.pause(); current.seekTo(0)" not in (ROOT / "app/src/main/java/com/fynx/app/ui/FynxMatureStatusComposerPanel.kt").read_text(encoding="utf-8")
        and "Pause voice preview" in (ROOT / "app/src/main/java/com/fynx/app/ui/FynxMatureStatusComposerPanel.kt").read_text(encoding="utf-8"),
    ),

    (
        "voice recordings can be played and paused in the editor and final preview",
        "private fun StatusVoicePlayback" in (ROOT / "app/src/main/java/com/fynx/app/ui/FynxStatusComposerPanel.kt").read_text(encoding="utf-8")
        and "StatusVoicePlayback(mediaUri!!" in (ROOT / "app/src/main/java/com/fynx/app/ui/FynxStatusComposerPanel.kt").read_text(encoding="utf-8")
        and "StatusVoicePlayback(it, Modifier.fillMaxWidth(), durationMs)" in (ROOT / "app/src/main/java/com/fynx/app/ui/FynxStatusComposerPanel.kt").read_text(encoding="utf-8")
        and "activePlayer.prepareAsync()" in (ROOT / "app/src/main/java/com/fynx/app/ui/FynxStatusComposerPanel.kt").read_text(encoding="utf-8")
        and "activePlayer.release()" in (ROOT / "app/src/main/java/com/fynx/app/ui/FynxStatusComposerPanel.kt").read_text(encoding="utf-8"),
    ),
    (
        "runtime check uses the live app session and does not force-stop or cold-start FYNX",
        'pidof' in runtime and 'refusing to cold-start' in runtime
        and 'force-stop' not in runtime and 'am start' not in runtime,
    ),
    (
        "runtime check navigates from Marketplace/My Shop through visible controls to Home",
        'Back to Marketplace' in runtime and 'find_click_target(current, "Home")' in runtime
        and 'Create your status' in runtime,
    ),
    (
        "Status creator entry verifies Voice and Text from the rendered UI",
        'tap("Create your status", "create", ("Voice", "Text"))' in runtime
        and 'find_click_target(creator, "Voice")' in runtime
        and 'find_click_target(creator, "Text")' in runtime,
    ),
    (
        "Status Take photo opens the shared camera in Photo mode and safely returns without publishing",
        re.search(r'tap\(\s*"Take photo"\s*,\s*"photo-camera-entry"\s*,\s*\("Take photo"\s*,\s*"Switch front/back camera"\)\s*\)', runtime)
        and 'find_click_target(photo_camera, "Take photo")' in runtime
        and 'wait_for_enabled_control("Take photo", "photo-camera-preview")' in runtime
        and 'pm", "grant", PACKAGE, "android.permission.CAMERA"' in runtime
        and 'return_to_home("photo-camera")' in runtime
        and "PASS Status Take photo opens the shared live CameraX preview in Photo mode." in runtime,
    ),
    (
        "Status Record video opens the shared camera in Video mode without starting a recording",
        re.search(r'tap\(\s*"Record video"\s*,\s*"video-camera-entry"\s*,\s*\("Record video"\s*,\s*"Switch front/back camera"\)\s*\)', runtime)
        and 'find_click_target(video_camera, "Record video")' in runtime
        and 'wait_for_enabled_control("Record video", "video-camera-preview")' in runtime
        and 'return_to_home("video-camera")' in runtime
        and "PASS Status Record video opens the shared live CameraX preview in Video mode." in runtime,
    ),
    (
        "runtime check dismisses the creator without creating or submitting content",
        'input", "keyevent", "4"' in runtime
        and 'no status, text, photo, voice recording, or media is created or submitted' in runtime
        and 'FynxStatusClient' not in runtime and '/api/statuses' not in runtime,
    ),
    (
        "runtime check records UI hierarchy, screenshots, crash/ANR evidence and an explicit result",
        'authenticated-status-home.png' in runtime
        and 'screenshot(f"authenticated-status-{stage}.png")' in runtime
        and 'tap("Create your status", "create", ("Voice", "Text"))' in runtime
        and 'FATAL EXCEPTION' in runtime and '## Result:' in runtime,
    ),
    (
        "Status runtime certification runs even when Marketplace navigation fails after green instrumentation",
        'python3 scripts/verify_status_creator_runtime.py' in runner
        and 'STATUS_EXIT=$?' in runner
        and 'if [ "${NAV_EXIT}" -ne 0 ]; then' in runner
        and 'if [ "${TEST_EXIT}" -eq 0 ]; then TEST_EXIT="${STATUS_EXIT}"; fi' in runner
        and 'if [ "${FYNX_AI_VISUALS_ONLY:-0}" != "1" ] && [ "${FYNX_MARKETPLACE_VISUALS_ONLY:-0}" != "1" ]; then' in runner
        and runner.index('if [ "${NAV_EXIT}" -ne 0 ]; then') < runner.index('python3 scripts/verify_status_creator_runtime.py', runner.index('if [ "${NAV_EXIT}" -ne 0 ]; then')) < runner.index('else\n  # A red instrumentation test must not suppress the requested real UI screenshot.'),
    ),
    (
        "combined offline app-side visual pass captures Status after Home and Camera",
        'run_local_capture "Status creator" python3 scripts/verify_status_creator_runtime.py' in runner,
    ),
    (
        "a red instrumentation run remains red even if the read-only Status check runs afterward",
        'instrumentation result remains ${TEST_EXIT}' in runner
        and runner.count('python3 scripts/verify_status_creator_runtime.py') >= 2
        and 'if [ "${FYNX_AI_VISUALS_ONLY:-0}" != "1" ] && [ "${FYNX_MARKETPLACE_VISUALS_ONLY:-0}" != "1" ]; then' in runner,
    ),
    (
        "CI runs the Status runtime certification contract",
        'python3 scripts/verify_status_creator_runtime_contract.py' in workflow,
    ),
    (
        "CI syntax-checks the new runtime and contract scripts",
        'scripts/verify_status_creator_runtime.py' in workflow
        and 'scripts/verify_status_creator_runtime_contract.py' in workflow
        and 'bash -n scripts/run_android_runtime_certification.sh' in workflow,
    ),
    (
        "existing Status source gate still verifies the Home creator callback and Voice/Text choices",
        'Home Status plus opens the full Add status hub' in status_gate
        and 'Add Status video action opens the shared camera and gallery selection remains available' in status_gate
        and 'Add status Voice opens the composer in voice mode' in status_gate,
    ),
]

failed = []
for name, ok in checks:
    print(("PASS: " if ok else "FAIL: ") + name)
    if not ok:
        failed.append(name)

if failed:
    raise SystemExit("Status runtime certification contract RED: " + "; ".join(failed))
print(f"Status creator runtime certification contract GREEN ({len(checks)} checks)")
