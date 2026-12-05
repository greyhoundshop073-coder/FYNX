from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app/src/main/java/com/fynx/app/ui"

required = {
    "private conversation": APP / "ConversationPanel.kt",
    "active group conversation": APP / "FynxGroupsPanel.kt",
    "chat settings": APP / "FynxChatSettingsPanel.kt",
    "group settings": APP / "FynxGroupSettingsPanel.kt",
    "group tools": APP / "FynxGroupSocialBatch.kt",
    "group info": APP / "FynxGroupInfoDialog.kt",
    "shared contact actions": APP / "FynxSharedContactActions.kt",
    "chat wallpaper": APP / "FynxChatWallpaper.kt",
    "chat models": APP / "ChatModels.kt",
    "chat store": APP / "FynxChatStore.kt",
}

missing = [name for name, path in required.items() if not path.exists()]
if missing:
    raise SystemExit("CHAT CLOSURE RED: missing required surfaces: " + ", ".join(missing))

checks = [
    ("private conversation", "ConversationPanel.kt", "FynxProductionMessaging"),
    ("private conversation persistence", "ConversationPanel.kt", "FynxChatStore"),
    ("active group route", "FynxApp.kt", "FynxGroupConversationPanel(groupId = openGroup!!"),
    ("active group history", "FynxGroupsPanel.kt", "FynxGroupRemoteClient.loadMessagePage"),
    ("active group realtime", "FynxGroupsPanel.kt", "FynxRealtimeClient.Event.GroupMessage"),
    ("active group search", "FynxGroupsPanel.kt", "searchQuery"),
    ("chat settings", "FynxChatSettingsPanel.kt", "Chat Settings"),
    ("group settings", "FynxGroupSettingsPanel.kt", "Group settings"),
    ("group tools", "FynxGroupSocialBatch.kt", "FynxGroupSocialDialog"),
    ("group info", "FynxGroupInfoDialog.kt", "FynxGroupInfoDialog"),
    ("shared contact actions", "FynxSharedContactActions.kt", "ACTION_INSERT_OR_EDIT"),
    ("wallpaper", "FynxChatWallpaper.kt", "FynxChatWallpaperBackground"),
    ("unread model", "ChatModels.kt", "unreadCount"),
    ("persistent chat state", "FynxChatStore.kt", "unreadCount"),
]

for label, filename, needle in checks:
    text = (APP / filename).read_text(encoding="utf-8")
    if needle not in text:
        raise SystemExit(f"CHAT CLOSURE RED: {label} missing expected implementation marker: {needle}")

# User-facing recovery surfaces must not leak raw backend/exception messages.
for label, filename in [
    ("private conversation", "ConversationPanel.kt"),
    ("active group conversation", "FynxGroupsPanel.kt"),
    ("group settings", "FynxGroupSettingsPanel.kt"),
    ("group tools", "FynxGroupSocialBatch.kt"),
    ("group info", "FynxGroupInfoDialog.kt"),
]:
    source = (APP / filename).read_text(encoding="utf-8")
    if re.search(r"\b(?:error|it|exception|throwable|e)\.message\b", source):
        raise SystemExit(f"CHAT CLOSURE RED: {label} exposes raw exception text")

print("CHAT CLOSURE GREEN: active private/group routes, foundations, settings/tools and safe recovery errors are present")
