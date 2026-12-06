#!/usr/bin/env python3
"""Badge B — bottom/keyboard safety certification."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

def read(path):
    return (ROOT / path).read_text(encoding="utf-8")

checks = [
    ("Home feed viewport clears floating navigation and retains system inset",
     "app/src/main/java/com/fynx/app/ui/FynxRemoteHomeSocialPanel.kt",
     ("navigationBarsPadding()", ".padding(bottom = 88.dp)", "contentPadding = PaddingValues(top = 12.dp, bottom = 16.dp)")),
    ("Create Post composer is IME-aware",
     "app/src/main/java/com/fynx/app/ui/FynxHomeSocialHubPanel.kt",
     ("imePadding()",)),
    ("Conversation composer stays above keyboard and navigation",
     "app/src/main/java/com/fynx/app/ui/ConversationPanel.kt",
     ("navigationBarsPadding().imePadding()",)),
    ("Group chat composer stays above keyboard and navigation",
     "app/src/main/java/com/fynx/app/ui/GroupChatPanel.kt",
     ("navigationBarsPadding().imePadding()",)),
    ("Status reply composer stays above keyboard and navigation",
     "app/src/main/java/com/fynx/app/ui/FynxStatusTimelinePanel.kt",
     ("navigationBarsPadding()", "imePadding()")),
    ("Marketplace sell action stays above keyboard and navigation",
     "app/src/main/java/com/fynx/app/ui/FynxMarketplacePanel.kt",
     ("navigationBarsPadding().imePadding()",)),
    ("Home hides floating navigation while the keyboard is visible",
     "app/src/main/java/com/fynx/app/ui/FynxApp.kt",
     ("val isKeyboardVisible =", "if (!isKeyboardVisible")),
]

failures = []
for label, path, needles in checks:
    source = read(path)
    missing = [n for n in needles if n not in source]
    if missing:
        failures.append(f"{label}: missing {', '.join(missing)}")
    else:
        print(f"PASS: {label}")

comments = read("app/src/main/java/com/fynx/app/ui/FynxHomeCommentsPanel.kt")
if "Column(Modifier.fillMaxSize().imePadding())" in comments:
    failures.append("Home comments: parent still owns IME padding; composer positioning can drift")
elif any(container in comments for container in (
    "Row(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 10.dp, vertical = 6.dp)",
    "Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 10.dp, vertical = 6.dp)"
)):
    print("PASS: Home comments composer owns navigation + IME insets directly")
else:
    failures.append("Home comments: expected direct navigation + IME composer inset handling is missing")

for path in (
    "app/src/main/java/com/fynx/app/ui/FynxRemoteHomeSocialPanel.kt",
    "app/src/main/java/com/fynx/app/ui/FynxHomeSocialHubPanel.kt",
    "app/src/main/java/com/fynx/app/ui/ConversationPanel.kt",
    "app/src/main/java/com/fynx/app/ui/GroupChatPanel.kt",
    "app/src/main/java/com/fynx/app/ui/FynxStatusTimelinePanel.kt",
    "app/src/main/java/com/fynx/app/ui/FynxMarketplacePanel.kt",
):
    source = read(path)
    if "imePadding().imePadding()" in source or "navigationBarsPadding().navigationBarsPadding()" in source:
        failures.append(f"{path}: duplicate consecutive inset modifier chain detected")

if not failures:
    print("PASS: no duplicate consecutive IME/navigation inset modifier chains in critical surfaces")

if failures:
    print("\nBADGE B RED")
    for failure in failures:
        print(f" - {failure}")
    raise SystemExit(1)

print("\nBADGE B GREEN — bottom/keyboard safety source audit passed")
