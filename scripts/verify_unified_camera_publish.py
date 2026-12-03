from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

def read(path):
    return (ROOT / path).read_text(encoding="utf-8")

home = read("app/src/main/java/com/fynx/app/ui/FynxHomeSocialHubPanel.kt")
hub = read("app/src/main/java/com/fynx/app/ui/FynxStatusHubPanel.kt")
app = read("app/src/main/java/com/fynx/app/ui/FynxApp.kt")
camera = read("app/src/main/java/com/fynx/app/ui/FynxCameraCapturePanel.kt")
status_composer = read("app/src/main/java/com/fynx/app/ui/FynxStatusComposerPanel.kt")

checks = [
    ("new camera media exposes a separate Status — Your Story action", "showYourStoryAction = cameraEditingMediaUri == null" in home and "onShareToStatus = { uri, type ->" in home),
    ("camera Status action closes camera and hands media to the existing Status composer", "onOpenStatusWithMedia(uri, type)" in home and "statusInitialMediaUri = uri" in app and "statusInitialMediaType = if (type == \"video\") FynxStatusType.VIDEO else FynxStatusType.PHOTO" in app),
    ("Status composer accepts handed-off media without publishing automatically", "Accept media handed off from the Home camera" in hub and "selectedInitialMedia = FynxRecentMedia(" in hub and "selectedInitialType = mediaType" in hub and "composing = true" in hub),
    ("existing Status composer continues to use authenticated upload and create APIs", "FynxStatusClient.uploadMedia" in status_composer and "FynxStatusClient.create" in status_composer),
    ("Status hub Add Status camera opens the shared Home camera", "onCamera = { onOpenUnifiedCamera(CameraMode.PHOTO) }" in hub and "onRecordVideo = { onOpenUnifiedCamera(CameraMode.VIDEO) }" in hub),
    ("Status timeline camera opens the shared Home camera", "onCameraClick = { onOpenUnifiedCamera(CameraMode.PHOTO) }" in hub),
    ("Status hub does not create a second CameraX panel", "FynxCameraCapturePanel(" not in hub),
    ("Home receives the shared camera request and its initial mode", "cameraInitialMode = homeCameraInitialMode" in app and "initialMode = activeCameraInitialMode" in home and "activeCameraInitialMode = cameraInitialMode" in home),
    ("Status creator is dismissed before the shared camera dialog opens", "pendingStatusCameraMode = mode" in app and "withFrameNanos { }" in app and "homeCameraRequest += 1" in app),
    ("Home camera is disposed before the Status composer dialog opens", "LaunchedEffect(statusInitialMediaUri, statusInitialMediaType)" in app and "withFrameNanos { }" in app and "statusCreatorRequested = true" in app),
    ("the post composer preserves Home Feed, Status and Both publishing destinations", "FynxMultiMediaPostClient.createPost" in home and all(f'Text("{label}")' in home for label in ("Home Feed", "Status", "Both")) and 'publishDestination == "BOTH" -> "Publish to both"' in home),
    ("the camera editor retains Next as a separate Home Feed handoff", 'Text("Next")' in camera and 'onClick = { finishCameraMedia(toStatus = false) }' in camera and "onCaptured(finalUri, mediaType)" in camera),
    ("gallery selection preserves existing media and enforces four items", "uris.distinct().filterNot { it in capturedUris }" in home and "selected.take(availableSlots)" in home and "val nextUris = (capturedUris + accepted).take(4)" in home),
    ("camera editor tools and effect tiles expose merged accessible labels", "contentDescription = label" in camera and 'CameraEditorRailAction("Text"' in camera and "CameraEffectTile(" in camera),
    ("Status handoff transfers ownership of imported media before the camera dialog is disposed",
     "releaseUnneededInitialMediaCopies(setOf(finalUri))" in camera
     and "initialMediaHandedOff = true" in camera
     and camera.index("releaseUnneededInitialMediaCopies(setOf(finalUri))") < camera.index("onShareToStatus(finalUri")
     and camera.index("initialMediaHandedOff = true", camera.index("releaseUnneededInitialMediaCopies(setOf(finalUri))")) < camera.index("onShareToStatus(finalUri")),
]
failed = [name for name, ok in checks if not ok]
for name, ok in checks:
    print(("PASS: " if ok else "FAIL: ") + name)
if failed:
    raise SystemExit(f"{len(failed)} unified camera/publishing checks failed")
print(f"Unified camera publishing contract GREEN: {len(checks)} checks passed")
