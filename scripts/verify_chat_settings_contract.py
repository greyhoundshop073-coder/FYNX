from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "app/src/main/java/com/fynx/app/ui"

chat = (APP / "FynxChatSettingsPanel.kt").read_text(encoding="utf-8")
wallpaper = (APP / "FynxChatWallpaper.kt").read_text(encoding="utf-8")
groups = (APP / "FynxGroupsPanel.kt").read_text(encoding="utf-8")
conversation = (APP / "ConversationPanel.kt").read_text(encoding="utf-8")
emoji = (APP / "FynxChatEmojiPanel.kt").read_text(encoding="utf-8")
messaging = (APP / "FynxProductionMessaging.kt").read_text(encoding="utf-8")
group_remote = (APP / "FynxGroupRemoteClient.kt").read_text(encoding="utf-8")
group_routes = (ROOT / "backend/groupRoutes.js").read_text(encoding="utf-8")
group_tests = (ROOT / "backend/test-group-content-routes.mjs").read_text(encoding="utf-8")
server = (ROOT / "backend/server.js").read_text(encoding="utf-8")

# The production panel uses the title "Chat Settings" (title case), while
# the wallpaper implementation owns the personalization dialog title
# "Chat settings". Verify the actual UI contracts instead of requiring one
# exact capitalization in the wrong source file.
checks = {
    "chat settings": [("Chat Settings" in chat or "Chat settings" in chat), "FynxChatWallpaperBackground" in chat],
    "wallpaper foundation": ["FynxChatWallpaperBackground" in wallpaper, "wallpaper" in wallpaper],
    "group settings entry": ["Group settings" in groups],
    "per-chat bubble width and corner controls persist and apply to the live message renderer": [
        "chatBubbleWidth(context, chatUsername)" in chat and "setChatBubbleWidth(context, chatUsername, it)" in chat and
        "chatBubbleCornerRadius(context, chatUsername)" in chat and "setChatBubbleCornerRadius(context, chatUsername, it)" in chat,
        "FynxConversationPreferences.chatBubbleWidth(context, chat.username)" in conversation and
        "FynxConversationPreferences.chatBubbleCornerRadius(context, chat.username).dp" in conversation,
    ],
    "per-chat name color and night mode are exposed and applied": [
        "setChatNameColor(context, chatUsername, option)" in chat and "setChatNightMode(context, chatUsername, it)" in chat,
        "FynxConversationPreferences.chatNameColor(context, chat.username)" in conversation and
        "FynxConversationPreferences.chatNightMode(context, chat.username)" in conversation,
    ],
    "chat appearance uses horizontally browsable visual theme swatches and live preview": [
        "horizontalScroll(rememberScrollState())" in chat and "FynxGlassThemeId.entries.forEach" in chat and
        "cornerRadius = bubbleCorners" in chat and "widthFraction = bubbleWidth" in chat,
    ],
    "sticker tab contains a built-in selectable pack rather than an empty placeholder": [
        '"FYNX Essentials"' in emoji and "onStickerSelected?.invoke(sticker.second)" in emoji and "stickerPack = listOf(" in emoji,
        'onStickerSelected = { sticker ->' in conversation and 'sendStructuredMessage(' in conversation and
        'mapOf("emoji" to sticker, "pack" to "FYNX Essentials")' in conversation,
        'message.messageType == "sticker" && message.messagePayload["emoji"]' in conversation,
        'payload["emoji"].isNullOrBlank()' in messaging and "builtInSticker" in server,
    ],
    "private chat exposes searchable GIPHY stickers and sends typed sticker IDs through the authenticated backend proxy": [
        'onGiphyStickerSelected = { stickerId, title ->' in conversation and '"mediaKind" to "sticker"' in conversation,
        '"/api/stickers/media/$stickerId"' in conversation and 'message.messagePayload["mediaKind"] == "sticker"' in conversation,
        '"/api/stickers?limit=24"' in emoji and '"/api/stickers/media/${sticker.id}?preview=1"' in emoji,
        'app.get("/api/stickers/media/:id"' in (ROOT / "backend" / "giphyRoutes.js").read_text(encoding="utf-8"),
    ],
    "private chat has searchable trending GIPHY GIFs and sends provider IDs through the authenticated backend proxy": [
        'FynxBackendClient.get(context, path)' in emoji and '"/api/gifs?limit=24"' in emoji and '"/api/gifs/media/' in emoji,
        'onGifSelected = { giphyId, title ->' in conversation and 'mapOf("provider" to "giphy", "giphyId" to giphyId' in conversation,
        'registerGiphyRoutes({ app, auth, rateLimit })' in server and 'process.env.GIPHY_API_KEY' in (ROOT / "backend" / "giphyRoutes.js").read_text(encoding="utf-8"),
        'mediaPicker.launch(arrayOf("image/gif"))' in conversation,
        'autoPlay = message.messageType == "gif"' in conversation,
        'GIPHY_REQUESTS_PER_HOUR' in (ROOT / "backend" / "giphyRoutes.js").read_text(encoding="utf-8") and 'rateLimit("giphy-search", 30)' in (ROOT / "backend" / "giphyRoutes.js").read_text(encoding="utf-8") and 'rateLimit("giphy-media", 120)' in (ROOT / "backend" / "giphyRoutes.js").read_text(encoding="utf-8"),
    ],
    "Group Chat searches GIPHY, sends GIFs through the durable group message path, and renders them from authenticated media IDs": [
        'onGifSelected = { giphyId, title ->' in groups and 'shareGroupTextMessage(' in groups,
        'messageType = "gif"' in groups and 'mapOf("provider" to "giphy", "giphyId" to giphyId' in groups,
        'message.messageType == "gif" && message.messagePayload["provider"] == "giphy"' in groups and '"/api/gifs/media/$giphyId"' in groups,
        'onGiphyStickerSelected = { stickerId, title ->' in groups and 'shareGroupTextMessage(' in groups and 'messageType == "sticker" && messagePayload["provider"] == "giphy"' in groups,
        '(messageType == "text" || it.messagePayload.filterKeys { key -> key != "deliveryState" } == messagePayload)' in groups,
        'if (message.messageType in setOf("location", "contact", "gif", "sticker"))' in group_remote,
        "messageType==='gif'" in group_routes and "messagePayload.giphyId" in group_routes and "messagePayload.mediaKind==='sticker'" in group_routes,
        "GROUP_SEND_MEDIA_DISABLED" in group_routes and "messagePayload.provider==='giphy'" in group_routes,
        'groupHistory' in group_routes and 'ON CONFLICT(id) DO NOTHING' in group_routes,
        'messageType: "gif"' in group_tests and "messageType: \"sticker\"" in group_tests and "giphyStickerPayload" in group_tests and "malformed GIPHY media IDs" in group_tests,
    ],
    "Group Chat sends and renders GIPHY sticker media through the durable structured message path": [
        'onGiphyStickerSelected = { stickerId, title ->' in groups and '"mediaKind" to "sticker"' in groups,
        'message.messagePayload["mediaKind"] == "sticker"' in groups and '"/api/stickers/media/$stickerId"' in groups,
        '"mediaKind"' in group_remote and "messagePayload.mediaKind==='sticker'" in group_routes,
        'giphyStickerPayload' in group_tests and 'GIPHY stickers' in group_tests,
    ],
    "Group Chat sends and renders FYNX Essentials stickers as structured messages": [
        'messageType = "sticker"' in groups and 'messagePayload = mapOf("emoji" to sticker, "pack" to "FYNX Essentials")' in groups,
        'message.messageType == "sticker" && message.messagePayload["emoji"] != null' in groups,
        'key == "emoji"' in group_remote and 'key == "pack"' in group_remote,
        "messageType==='sticker'" in group_routes and "Untrusted Pack" in group_tests,
    ],
    "message preview preference is exposed and applied to notifications": ["chatMessagePreviews" in chat and "ChatSwitchRow(\"Message previews\"" in chat and "setChatMessagePreviews" in chat, "chatMessagePreviews(this, chatUsername)" in (ROOT / "app/src/main/java/com/fynx/app/ui/FynxFirebaseMessagingService.kt").read_text(encoding="utf-8")],
    "read receipt preference is exposed and gates remote read acknowledgements": ["chatReadReceipts" in chat and "ChatSwitchRow(\"Read receipts\"" in chat and "setChatReadReceipts" in chat, "chatReadReceipts(context, chat.username)" in (ROOT / "app/src/main/java/com/fynx/app/ui/ConversationPanel.kt").read_text(encoding="utf-8")],
}
for label, results in checks.items():
    if not all(results):
        raise SystemExit(f"SETTINGS CLOSURE RED: {label} missing expected implementation marker")

print("SETTINGS CLOSURE GREEN: existing Chat/Group settings foundations are present")
