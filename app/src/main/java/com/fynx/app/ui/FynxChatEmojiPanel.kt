package com.fynx.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Gif
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.net.URLEncoder

private data class FynxGifPickerItem(val id: String, val title: String)

private val FynxEmojiCategories = linkedMapOf(
    "Recent" to listOf("😂","❤️","👍","🙏","🔥","😍","😊","🎉","😭","😮","😢","😡"),
    "Smileys" to listOf("😀","😃","😄","😁","😆","😅","😂","🤣","😊","😇","🙂","🙃","😉","😌","😍","🥰","😘","😋","😛","😝","😜","🤪","🤨","🤓","😎","🤩","🥳","😏","😒","😞","😔","😟","😕","🙁","☹️","😣","😖","😫","😩","🥺","😢","😭","😤","😠","😡","🤬","🤯","😳","🥵","🥶","😱","😨","😰","😥","😓","🤗","🤔","🫡","🤭","🤫","🤥","😶","😐","😑","😬","🙄","😯","😦","😧","😮","😲","🥱","😴","🤤","😪","😵","🤐","🥴","🤢","🤮","🤧","😷","🤒","🤕"),
    "People" to listOf("👋","🤚","🖐️","✋","👌","🤏","✌️","🤞","🤟","🤘","🤙","👈","👉","👆","👇","☝️","👍","👎","✊","👊","🤲","👏","🙌","👐","🤝","🙏","💪","🫶","👀","🧠","❤️"),
    "Animals" to listOf("🐶","🐱","🐭","🐹","🐰","🦊","🐻","🐼","🐨","🐯","🦁","🐮","🐷","🐸","🐵","🙈","🙉","🙊","🐔","🐧","🐦","🐤","🦄","🐝","🦋","🐢","🐍","🦎","🐙","🦀","🐠","🐟","🐬","🐳","🦈"),
    "Food" to listOf("🍏","🍎","🍐","🍊","🍋","🍌","🍉","🍇","🍓","🫐","🍒","🍑","🥭","🍍","🥥","🥝","🍅","🥑","🍕","🍔","🍟","🌭","🌮","🌯","🍿","🍜","🍣","🍱","🍰","🎂","🍪","🍩","☕","🧃"),
    "Travel" to listOf("🚗","🚕","🚌","🏎️","🚓","🚑","🚒","✈️","🚀","🚲","🛵","🚂","🚢","🏠","🏢","🌍","🌎","🌏","🏖️","⛺","🗺️"),
    "Objects" to listOf("📱","💻","⌚","📷","🎧","🎤","🎸","🎮","📚","💡","🔑","🎁","💰","💎","⚽","🏀","🏆","🎯","🎵","🔔","⭐","✨","💥"),
    "Symbols" to listOf("❤️","🧡","💛","💚","💙","💜","🖤","🤍","🤎","💔","❣️","💕","💞","💓","💗","💖","💘","💝","💟","☮️","✅","❌","❗","❓","‼️","⁉️","⭕","🚫","💯","♻️","⚠️")
)

@Composable
fun FynxChatEmojiPanel(modifier: Modifier = Modifier, onEmojiSelected: (String) -> Unit, onAddSticker: (() -> Unit)? = null, onAddGif: (() -> Unit)? = null, onClose: (() -> Unit)? = null, onStickerSelected: ((String) -> Unit)? = null, onGifSelected: ((String, String) -> Unit)? = null, onGiphyStickerSelected: ((String, String) -> Unit)? = null) {
    val context = LocalContext.current
    var gifResults by remember { mutableStateOf<List<FynxGifPickerItem>>(emptyList()) }
    var gifLoading by remember { mutableStateOf(false) }
    var gifError by remember { mutableStateOf<String?>(null) }
    var stickerResults by remember { mutableStateOf<List<FynxGifPickerItem>>(emptyList()) }
    var stickerLoading by remember { mutableStateOf(false) }
    var stickerError by remember { mutableStateOf<String?>(null) }
    var mode by remember { mutableStateOf("Emoji") }
    var category by remember { mutableStateOf("Recent") }
    var query by remember { mutableStateOf("") }
    var recent by remember { mutableStateOf(FynxEmojiCategories["Recent"].orEmpty()) }
    val source = if (category == "Recent") recent else FynxEmojiCategories[category].orEmpty()
    val emojis = source.filter { query.isBlank() || it.contains(query, ignoreCase = true) }
    LaunchedEffect(mode, query) {
        if (mode != "GIF" && mode != "Stickers") return@LaunchedEffect
        if (mode == "GIF" && onGifSelected == null) return@LaunchedEffect
        if (mode == "Stickers" && onGiphyStickerSelected == null) return@LaunchedEffect
        delay(350)
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val isStickerSearch = mode == "Stickers"
        if (isStickerSearch) { stickerLoading = true; stickerError = null } else { gifLoading = true; gifError = null }
        val path = (if (isStickerSearch) "/api/stickers?limit=24" else "/api/gifs?limit=24") + if (encoded.isBlank()) "" else "&q=$encoded"
        FynxBackendClient.get(context, path).onSuccess { raw ->
            val root = JSONObject(raw)
            val items = root.optJSONArray("results")
            val parsed = buildList {
                if (items != null) for (index in 0 until items.length()) {
                    val item = items.optJSONObject(index) ?: continue
                    val id = item.optString("id").trim()
                    if (id.matches(Regex("^[A-Za-z0-9_-]{1,80}$"))) add(FynxGifPickerItem(id, item.optString("title", if (isStickerSearch) "GIPHY sticker" else "GIPHY GIF")))
                }
            }
            if (isStickerSearch) { stickerResults = parsed; if (parsed.isEmpty()) stickerError = if (query.isBlank()) "No trending stickers are available right now." else "No stickers matched your search." }
            else { gifResults = parsed; if (parsed.isEmpty()) gifError = if (query.isBlank()) "No trending GIFs are available right now." else "No GIFs matched your search." }
        }.onFailure { error ->
            if (isStickerSearch) { stickerResults = emptyList(); stickerError = error.message?.take(120) ?: "Sticker search is temporarily unavailable." }
            else { gifResults = emptyList(); gifError = error.message?.take(120) ?: "GIF search is temporarily unavailable." }
        }
        if (isStickerSearch) stickerLoading = false else gifLoading = false
    }
    Surface(modifier = modifier.fillMaxWidth(), tonalElevation = 4.dp) {
        Column(Modifier.fillMaxWidth().padding(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(value = query, onValueChange = { query = it }, modifier = Modifier.weight(1f), singleLine = true, placeholder = { Text(if (mode == "Stickers") "Search stickers" else if (mode == "GIF") "Search GIFs" else "Search emoji") }, leadingIcon = { Icon(Icons.Default.Search, "Search emoji") })
                if (onClose != null) IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Close emoji panel") }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = mode == "Emoji", onClick = { mode = "Emoji" }, label = { Text("Emoji") })
                FilterChip(selected = mode == "Stickers", onClick = { mode = "Stickers" }, label = { Text("Stickers") })
                FilterChip(selected = mode == "GIF", onClick = { mode = "GIF" }, label = { Text("GIF") })
            }
            if (mode == "Emoji") {
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FynxEmojiCategories.keys.forEach { name -> FilterChip(selected = category == name, onClick = { category = name; query = "" }, label = { Text(name.take(3)) }) }
                }
                LazyVerticalGrid(columns = GridCells.Fixed(8), modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 300.dp), contentPadding = PaddingValues(4.dp)) {
                    items(emojis) { emoji ->
                        Box(Modifier.padding(2.dp).sizeIn(minWidth = 48.dp, minHeight = 48.dp).aspectRatio(1f).clickable {
                            recent = listOf(emoji) + recent.filterNot { it == emoji }.take(31)
                            onEmojiSelected(emoji)
                        }) { Text(emoji, style = MaterialTheme.typography.headlineSmall) }
                    }
                }
            } else if (mode == "Stickers") {
                val stickerPack = listOf(
                    "Laugh" to "😂", "Love" to "🥰", "Heart eyes" to "😍", "Kiss" to "😘", "Crying" to "😭", "Cool" to "😎",
                    "Thinking" to "🤔", "Party" to "🥳", "Angry" to "😡", "Sleepy" to "😴", "Hug" to "🤗", "Salute" to "🫡",
                    "Red heart" to "❤️", "Sparkle heart" to "💖", "Hundred" to "💯", "Fire" to "🔥", "Clap" to "👏", "Pray" to "🙏",
                    "Thumbs up" to "👍", "Thumbs down" to "👎", "Celebrate" to "🎉", "Sparkles" to "✨", "Broken heart" to "💔",
                    "Love hands" to "🫶", "Cat" to "🐱", "Dog" to "🐶", "Fox" to "🦊", "Panda" to "🐼", "Frog" to "🐸",
                    "Unicorn" to "🦄", "Pizza" to "🍕", "Rocket" to "🚀", "Football" to "⚽", "Gaming" to "🎮", "Rainbow" to "🌈", "Diamond" to "💎"
                ).filter { query.isBlank() || it.first.contains(query, ignoreCase = true) || it.second.contains(query) }
                Text("FYNX Essentials", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 5.dp))
                LazyVerticalGrid(columns = GridCells.Fixed(6), modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 180.dp), contentPadding = PaddingValues(4.dp)) {
                    items(stickerPack) { sticker ->
                        Surface(onClick = { onStickerSelected?.invoke(sticker.second) }, modifier = Modifier.padding(3.dp).aspectRatio(1f), shape = androidx.compose.foundation.shape.RoundedCornerShape(15.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                            Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
                                Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    Text(sticker.second, style = MaterialTheme.typography.headlineMedium)
                                    Text(sticker.first, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                }
                            }
                        }
                    }
                }
                if (onGiphyStickerSelected != null) {
                    Text("GIPHY stickers · Powered by GIPHY", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 5.dp))
                    if (stickerLoading) Box(Modifier.fillMaxWidth().height(130.dp), contentAlignment = androidx.compose.ui.Alignment.Center) { CircularProgressIndicator() }
                    else if (stickerResults.isNotEmpty()) {
                        LazyVerticalGrid(columns = GridCells.Fixed(3), modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 220.dp), contentPadding = PaddingValues(4.dp)) {
                            items(stickerResults, key = { it.id }) { sticker ->
                                Surface(onClick = { onGiphyStickerSelected(sticker.id, sticker.title) }, modifier = Modifier.padding(4.dp).aspectRatio(1f), shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)) {
                                    FynxRemoteMedia(mediaUrl = "/api/stickers/media/${sticker.id}?preview=1", type = "gif", modifier = Modifier.fillMaxSize(), autoPlay = true, allowImagePreview = false, allowVideoPreview = false)
                                }
                            }
                        }
                    } else Text(stickerError ?: "Search or browse trending stickers.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { onAddSticker?.invoke() }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("Add a sticker image")
                }
            } else if (onGifSelected != null) {
                Text("Powered by GIPHY", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 5.dp))
                if (gifLoading) {
                    Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = androidx.compose.ui.Alignment.Center) { CircularProgressIndicator() }
                } else if (gifResults.isNotEmpty()) {
                    LazyVerticalGrid(columns = GridCells.Fixed(2), modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 300.dp), contentPadding = PaddingValues(4.dp)) {
                        items(gifResults, key = { it.id }) { gif ->
                            Surface(onClick = { onGifSelected(gif.id, gif.title) }, modifier = Modifier.padding(4.dp).aspectRatio(1.25f), shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)) {
                                FynxRemoteMedia(mediaUrl = "/api/gifs/media/${gif.id}?preview=1", type = "gif", modifier = Modifier.fillMaxSize(), autoPlay = true, allowImagePreview = false, allowVideoPreview = false)
                            }
                        }
                    }
                } else {
                    Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                        Text(gifError ?: "Search or browse trending GIFs.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text("GIFs are provided by GIPHY.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Column(Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 260.dp), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Default.Gif, null, modifier = Modifier.size(44.dp))
                    Text("GIFs", style = MaterialTheme.typography.titleMedium)
                    Text("Choose an animated GIF from your device.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = { onAddGif?.invoke() }) {
                        Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("Choose GIF")
                    }
                }
            }
        }
    }
}
