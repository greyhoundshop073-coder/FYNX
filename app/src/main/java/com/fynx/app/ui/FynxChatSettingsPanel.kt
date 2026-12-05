package com.fynx.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Slider
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

@Composable
fun FynxChatSettingsPanel(chatUsername: String, onBack: () -> Unit = {}, onClearHistory: () -> Unit = {}) {
    val context = LocalContext.current
    var notifications by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatNotifications(context, chatUsername)) }
    var sounds by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatSounds(context, chatUsername)) }
    var vibration by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatVibration(context, chatUsername)) }
    var previews by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatMessagePreviews(context, chatUsername)) }
    var readReceipts by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatReadReceipts(context, chatUsername)) }
    var saveGallery by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatSaveGallery(context, chatUsername)) }
    var showClearDialog by rememberSaveable(chatUsername) { mutableStateOf(false) }
    var showResetDialog by rememberSaveable(chatUsername) { mutableStateOf(false) }
    var wallpaper by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatWallpaper(context, chatUsername)) }
    var bubbleWidth by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatBubbleWidth(context, chatUsername)) }
    var bubbleCorners by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatBubbleCornerRadius(context, chatUsername)) }
    var nameColor by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatNameColor(context, chatUsername)) }
    var nightMode by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatNightMode(context, chatUsername)) }
    val textSizeOptions = listOf("Small" to 14f, "Medium" to 16f, "Large" to 18f, "Extra Large" to 20f)
    var textSize by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatTextSize(context, chatUsername)) }
    var bubbleTransparency by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatBubbleTransparency(context, chatUsername)) }
    var bubbleLighting by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatBubbleLighting(context, chatUsername)) }
    var bubbleGradient by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatBubbleGradient(context, chatUsername)) }
    var doodleDensity by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatDoodleDensity(context, chatUsername)) }
    var doodleScale by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatDoodleScale(context, chatUsername)) }
    var doodleIntensity by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatDoodleIntensity(context, chatUsername)) }
    var doodleLight by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatDoodleLight(context, chatUsername)) }
    var gradientRotation by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatGradientRotation(context, chatUsername)) }
    var backgroundGlow by rememberSaveable(chatUsername) { mutableStateOf(FynxConversationPreferences.chatBackgroundGlow(context, chatUsername)) }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Clear local chat history?") },
            text = { Text("This removes the saved copy of this conversation from this device. It does not delete messages from the FYNX server.") },
            confirmButton = {
                TextButton(onClick = {
                    FynxChatStore.clear(context, chatUsername)
                    onClearHistory()
                    showClearDialog = false
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { showClearDialog = false }) { Text("Cancel") } }
        )
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("Reset chat settings?") },
            text = { Text("The chat notification preference will return to its FYNX default.") },
            confirmButton = {
                TextButton(onClick = {
                    FynxConversationPreferences.setChatNotifications(context, chatUsername, true)
                    FynxConversationPreferences.chat(context, chatUsername).edit()
                        .putBoolean("sounds_" + chatUsername.removePrefix("@").lowercase(), true)
                        .putBoolean("vibration_" + chatUsername.removePrefix("@").lowercase(), true)
                        .apply()
                    notifications = true
                    sounds = true
                    vibration = true
                    previews = true
                    readReceipts = true
                    FynxConversationPreferences.setChatMessagePreviews(context, chatUsername, true)
                    FynxConversationPreferences.setChatReadReceipts(context, chatUsername, true)
                    saveGallery = false
                    FynxConversationPreferences.chat(context, chatUsername).edit()
                        .putBoolean("gallery_" + chatUsername.removePrefix("@").lowercase(), false).apply()
                    textSize = "Medium"
                    FynxConversationPreferences.setChatTextSize(context, chatUsername, "Medium")
                    bubbleTransparency = 0.90f
                    bubbleLighting = 0.58f
                    bubbleGradient = 0.70f
                    doodleDensity = 1f
                    doodleScale = 1f
                    doodleIntensity = 1f
                    doodleLight = 1f
                    gradientRotation = 45f
                    backgroundGlow = 1f
                    wallpaper = "FYNX Default"
                    bubbleWidth = 0.82f
                    bubbleCorners = 17f
                    nameColor = "FYNX Blue"
                    nightMode = false
                    FynxConversationPreferences.setChatBubbleWidth(context, chatUsername, bubbleWidth)
                    FynxConversationPreferences.setChatBubbleCornerRadius(context, chatUsername, bubbleCorners)
                    FynxConversationPreferences.setChatNameColor(context, chatUsername, nameColor)
                    FynxConversationPreferences.setChatNightMode(context, chatUsername, false)
                    FynxConversationPreferences.setChatBubbleTransparency(context, chatUsername, 0.90f)
                    FynxConversationPreferences.setChatBubbleLighting(context, chatUsername, 0.58f)
                    FynxConversationPreferences.setChatBubbleGradient(context, chatUsername, 0.70f)
                    FynxConversationPreferences.setChatDoodleDensity(context, chatUsername, 1f)
                    FynxConversationPreferences.setChatDoodleScale(context, chatUsername, 1f)
                    FynxConversationPreferences.setChatDoodleIntensity(context, chatUsername, 1f)
                    FynxConversationPreferences.setChatDoodleLight(context, chatUsername, 1f)
                    FynxConversationPreferences.setChatGradientRotation(context, chatUsername, 45f)
                    FynxConversationPreferences.setChatBackgroundGlow(context, chatUsername, 1f)
                    FynxConversationPreferences.setChatWallpaper(context, chatUsername, "FYNX Default")
                    showResetDialog = false
                }) { Text("Reset") }
            },
            dismissButton = { TextButton(onClick = { showResetDialog = false }) { Text("Cancel") } }
        )
    }

    Surface(color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            Surface(color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface, tonalElevation = 0.dp) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().height(60.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.size(52.dp)) { Icon(Icons.Default.ArrowBack, "Back", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(26.dp)) }
                Column(Modifier.weight(1f)) {
                    Text("Chat Settings", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                    Text(chatUsername, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
            }

            ChatSettingsSection("Notifications", Icons.Default.Notifications) {
            ChatSwitchRow("Chat notifications", "Show notification activity for this conversation", notifications) {
                notifications = it
                FynxConversationPreferences.setChatNotifications(context, chatUsername, it)
            }
            ChatSwitchRow("Message sound", "Play the FYNX chat tone for incoming messages", sounds) {
                sounds = it
                FynxConversationPreferences.chat(context, chatUsername).edit().putBoolean("sounds_" + chatUsername.removePrefix("@").lowercase(), it).apply()
            }
            ChatSwitchRow("Vibration", "Vibrate briefly for incoming chat messages", vibration) {
                vibration = it
                FynxConversationPreferences.chat(context, chatUsername).edit().putBoolean("vibration_" + chatUsername.removePrefix("@").lowercase(), it).apply()
            }
            ChatSwitchRow("Message previews", "Show message text in notifications for this conversation", previews) {
                previews = it
                FynxConversationPreferences.setChatMessagePreviews(context, chatUsername, it)
            }
            ChatSwitchRow("Read receipts", "Send read status when you open and receive messages", readReceipts) {
                readReceipts = it
                FynxConversationPreferences.setChatReadReceipts(context, chatUsername, it)
            }
        }

        ChatSettingsSection("Media", Icons.Default.Palette) {
            ChatSwitchRow("Save received photos and videos to gallery", "Save media received in this conversation to your device gallery", saveGallery) {
                saveGallery = it
                FynxConversationPreferences.chat(context, chatUsername).edit()
                    .putBoolean("gallery_" + chatUsername.removePrefix("@").lowercase(), it).apply()
            }
        }

        ChatSettingsSection("Appearance", Icons.Default.Palette) {
            Text("Message text size", style = MaterialTheme.typography.titleMedium)
            val selectedTextSize = textSizeOptions.firstOrNull { it.first == textSize } ?: textSizeOptions[1]
            Text(selectedTextSize.first, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Slider(
                value = selectedTextSize.second,
                onValueChange = { value ->
                    val nearest = textSizeOptions.minByOrNull { kotlin.math.abs(it.second - value) }?.first ?: "Medium"
                    textSize = nearest
                    FynxConversationPreferences.setChatTextSize(context, chatUsername, nearest)
                },
                valueRange = 14f..20f,
                steps = 2,
                modifier = Modifier.fillMaxWidth()
            )
            val selectedPreviewTheme = FynxGlassThemeId.entries.firstOrNull { it.label == wallpaper }
                ?: FynxGlassThemeId.PURE_BLACK
            val previewTheme = if (nightMode && selectedPreviewTheme == FynxGlassThemeId.LIGHT) FynxGlassThemeId.AURORA else selectedPreviewTheme
            val previewPalette = fynxGlassPalette(previewTheme)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(250.dp)
                    .clip(RoundedCornerShape(18.dp))
            ) {
                FynxChatWallpaperBackground(wallpaperOverride = if (nightMode && wallpaper == FynxGlassThemeId.LIGHT.label) FynxGlassThemeId.AURORA.label else wallpaper, settingsKey = chatUsername) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "Live preview",
                            style = MaterialTheme.typography.labelMedium,
                            color = previewPalette.doodleHighlight
                        )
                        GlassPreviewBubble(
                            text = "Hello! This is how your messages will look.",
                            fontSizeSp = selectedTextSize.second,
                            palette = previewPalette,
                            outgoing = false,
                            transparency = bubbleTransparency,
                            lighting = bubbleLighting,
                            gradient = bubbleGradient,
                            cornerRadius = bubbleCorners,
                            widthFraction = bubbleWidth
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            GlassPreviewBubble(
                                text = "Looks good.",
                                fontSizeSp = selectedTextSize.second,
                                palette = previewPalette,
                                outgoing = true,
                                transparency = bubbleTransparency,
                                lighting = bubbleLighting,
                                gradient = bubbleGradient,
                                cornerRadius = bubbleCorners,
                                widthFraction = bubbleWidth
                            )
                        }
                        Text(
                            "Preview updates instantly with text size and wallpaper.",
                            style = MaterialTheme.typography.labelSmall,
                            color = previewPalette.messageMuted
                        )
                    }
                }
            }
            Text("Bubble width", style = MaterialTheme.typography.titleMedium)
            Text("${(bubbleWidth * 100).toInt()}% of chat width", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Slider(
                value = bubbleWidth,
                onValueChange = { bubbleWidth = it; FynxConversationPreferences.setChatBubbleWidth(context, chatUsername, it) },
                valueRange = 0.55f..0.96f,
                steps = 15,
                modifier = Modifier.fillMaxWidth()
            )
            Text("Message corners", style = MaterialTheme.typography.titleMedium)
            Text("${bubbleCorners.toInt()} dp", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Slider(
                value = bubbleCorners,
                onValueChange = { bubbleCorners = it; FynxConversationPreferences.setChatBubbleCornerRadius(context, chatUsername, it) },
                valueRange = 8f..28f,
                steps = 19,
                modifier = Modifier.fillMaxWidth()
            )
            Text("Name color", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("FYNX Blue", "Violet", "Emerald", "Coral", "Gold", "Auto").forEach { option ->
                    val color = when (option) {
                        "Violet" -> androidx.compose.ui.graphics.Color(0xFF8B5CF6)
                        "Emerald" -> androidx.compose.ui.graphics.Color(0xFF059669)
                        "Coral" -> androidx.compose.ui.graphics.Color(0xFFEF647A)
                        "Gold" -> androidx.compose.ui.graphics.Color(0xFFD69A20)
                        "Auto" -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> androidx.compose.ui.graphics.Color(0xFF2695D6)
                    }
                    Surface(
                        onClick = { nameColor = option; FynxConversationPreferences.setChatNameColor(context, chatUsername, option) },
                        shape = RoundedCornerShape(14.dp),
                        color = if (nameColor == option) color.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
                        border = if (nameColor == option) androidx.compose.foundation.BorderStroke(1.dp, color) else null
                    ) { Text(option, modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp), color = color, style = MaterialTheme.typography.labelLarge) }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Night mode", style = MaterialTheme.typography.titleMedium)
                    Text("Use a darker chat appearance for this conversation", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = nightMode, onCheckedChange = { nightMode = it; FynxConversationPreferences.setChatNightMode(context, chatUsername, it) })
            }
            Text("Color theme", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FynxGlassThemeId.entries.forEach { option ->
                    val palette = fynxGlassPalette(option)
                    Surface(
                        onClick = { wallpaper = option.label; FynxConversationPreferences.setChatWallpaper(context, chatUsername, option.label) },
                        modifier = Modifier.width(116.dp).height(116.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = palette.background,
                        border = if (wallpaper == option.label) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
                    ) {
                        Column(Modifier.fillMaxSize().padding(9.dp), verticalArrangement = Arrangement.SpaceBetween) {
                            Text(option.label.replace(" Glass", ""), color = palette.messageText, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Box(Modifier.fillMaxWidth(0.76f).height(18.dp).clip(RoundedCornerShape(9.dp)).background(palette.incomingGlass))
                                Box(Modifier.fillMaxWidth(0.66f).height(18.dp).align(Alignment.End).clip(RoundedCornerShape(9.dp)).background(Brush.horizontalGradient(listOf(palette.outgoingStart, palette.outgoingEnd))))
                            }
                        }
                    }
                }
            }
            Text("Chat wallpaper", style = MaterialTheme.typography.titleMedium)
            Text("Choose a background above. Your choice is saved for this chat only.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Bubble transparency", style = MaterialTheme.typography.titleMedium)
            Text("${(bubbleTransparency * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Slider(value = bubbleTransparency, onValueChange = { bubbleTransparency = it; FynxConversationPreferences.setChatBubbleTransparency(context, chatUsername, it) }, valueRange = 0.70f..1.0f, steps = 5, modifier = Modifier.fillMaxWidth())
            Text("Bubble lighting", style = MaterialTheme.typography.titleMedium)
            Text("${(bubbleLighting * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Slider(value = bubbleLighting, onValueChange = { bubbleLighting = it; FynxConversationPreferences.setChatBubbleLighting(context, chatUsername, it) }, valueRange = 0.25f..0.90f, steps = 6, modifier = Modifier.fillMaxWidth())
            Text("Bubble gradient", style = MaterialTheme.typography.titleMedium)
            Slider(value = bubbleGradient, onValueChange = { bubbleGradient = it; FynxConversationPreferences.setChatBubbleGradient(context, chatUsername, it) }, valueRange = 0f..1f, steps = 9, modifier = Modifier.fillMaxWidth())
            Text("Wallpaper effects", style = MaterialTheme.typography.titleMedium)
            Text("Doodle density", style = MaterialTheme.typography.bodySmall)
            Slider(value = doodleDensity, onValueChange = { doodleDensity = it; FynxConversationPreferences.setChatDoodleDensity(context, chatUsername, it) }, valueRange = 0.5f..1.5f, steps = 9, modifier = Modifier.fillMaxWidth())
            Text("Doodle scale", style = MaterialTheme.typography.bodySmall)
            Slider(value = doodleScale, onValueChange = { doodleScale = it; FynxConversationPreferences.setChatDoodleScale(context, chatUsername, it) }, valueRange = 0.7f..1.3f, steps = 5, modifier = Modifier.fillMaxWidth())
        }

        ChatSettingsSection("Chat Management", Icons.Default.DeleteOutline) {
            ChatActionRow(
                "Clear local chat history",
                "Remove the saved conversation from this device; server messages remain available",
                Icons.Default.DeleteOutline
            ) { showClearDialog = true }
            ChatActionRow(
                "Reset chat settings",
                "Restore this chat's supported local settings to FYNX defaults",
                Icons.Default.RestartAlt
            ) { showResetDialog = true }
        }

            HorizontalDivider(Modifier.padding(top = 8.dp))
        }
    }
}

@Composable
private fun GlassPreviewBubble(
    text: String,
    fontSizeSp: Float,
    palette: FynxGlassThemePalette,
    outgoing: Boolean,
    transparency: Float = 0.90f,
    lighting: Float = 0.58f,
    gradient: Float = 0.70f,
    cornerRadius: Float = 17f,
    widthFraction: Float = 0.82f
) {
    val shape = RoundedCornerShape(cornerRadius.dp)
    val brush = if (outgoing) {
        Brush.horizontalGradient(listOf(palette.outgoingStart, palette.outgoingEnd.copy(alpha = gradient.coerceIn(0f, 1f))))
    } else {
        Brush.linearGradient(listOf(palette.incomingGlass.copy(alpha = transparency), palette.backgroundMid.copy(alpha = (0.55f + gradient * 0.4f).coerceIn(0.55f, 0.95f))))
    }
    Box(
        modifier = Modifier
            .fillMaxWidth((widthFraction * if (outgoing) 0.94f else 0.88f).coerceIn(0.35f, 0.96f))
            .background(brush, shape)
            .border(1.dp, palette.bubbleRim.copy(alpha = (lighting * transparency).coerceIn(0f, 1f)), shape)
    ) {
        Column(Modifier.padding(horizontal = 11.dp, vertical = 8.dp)) {
            Text(
                text,
                fontSize = fontSizeSp.sp,
                color = palette.messageText
            )
            Text(
                if (outgoing) "20:42  ✓✓" else "20:41",
                style = MaterialTheme.typography.labelSmall,
                color = palette.messageMuted,
                modifier = Modifier.align(Alignment.End)
            )
        }
    }
}

@Composable
private fun ChatSettingsSection(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable () -> Unit
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(start = 10.dp))
        }
        content()
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
}

@Composable
private fun ChatSwitchRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.semantics { contentDescription = title })
    }
}

@Composable
private fun ChatActionRow(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null)
            Column(Modifier.weight(1f).padding(start = 12.dp), horizontalAlignment = Alignment.Start) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}