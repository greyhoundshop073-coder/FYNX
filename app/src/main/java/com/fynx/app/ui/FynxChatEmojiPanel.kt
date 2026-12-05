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
fun FynxChatEmojiPanel(modifier: Modifier = Modifier, onEmojiSelected: (String) -> Unit, onAddSticker: (() -> Unit)? = null, onAddGif: (() -> Unit)? = null, onClose: (() -> Unit)? = null, onStickerSelected: ((String) -> Unit)? = null) {
    var mode by remember { mutableStateOf("Emoji") }
    var category by remember { mutableStateOf("Recent") }
    var query by remember { mutableStateOf("") }
    var recent by remember { mutableStateOf(FynxEmojiCategories["Recent"].orEmpty()) }
    val source = if (category == "Recent") recent else FynxEmojiCategories[category].orEmpty()
    val emojis = source.filter { query.isBlank() || it.contains(query, ignoreCase = true) }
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
                Text("FYNX Essentials · Tap to send", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 5.dp))
                LazyVerticalGrid(columns = GridCells.Fixed(6), modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 280.dp), contentPadding = PaddingValues(4.dp)) {
                    items(stickerPack) { sticker ->
                        Surface(
                            onClick = { onStickerSelected?.invoke(sticker.second) },
                            modifier = Modifier.padding(3.dp).aspectRatio(1f),
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(15.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
                                Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                    Text(sticker.second, style = MaterialTheme.typography.headlineMedium)
                                    Text(sticker.first, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                }
                            }
                        }
                    }
                }
                TextButton(onClick = { onAddSticker?.invoke() }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("Add a sticker image")
                }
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
