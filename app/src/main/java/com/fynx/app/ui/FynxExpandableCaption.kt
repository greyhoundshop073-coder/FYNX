package com.fynx.app.ui

import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun FynxExpandableCaption(
    text: String,
    modifier: Modifier = Modifier,
    collapsedMaxLines: Int = 4,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    onOpenAuthorProfile: ((String) -> Unit)? = null,
    onOpenHashtag: ((String) -> Unit)? = null
) {
    if (text.isBlank()) return
    var expanded by remember(text) { mutableStateOf(false) }
    var hasOverflow by remember(text, collapsedMaxLines) { mutableStateOf(false) }
    val annotated = remember(text, onOpenAuthorProfile != null, onOpenHashtag != null) {
        val pattern = Regex("(?<![A-Za-z0-9_])(?:@([A-Za-z0-9_]{2,32})|#([A-Za-z0-9_]{1,30}))")
        buildAnnotatedString {
            var cursor = 0
            pattern.findAll(text).forEach { match ->
                append(text.substring(cursor, match.range.first))
                val username = match.groupValues.getOrNull(1).orEmpty()
                val hashtag = match.groupValues.getOrNull(2).orEmpty()
                val annotation = if (username.isNotBlank() && onOpenAuthorProfile != null) "username" to username else if (hashtag.isNotBlank() && onOpenHashtag != null) "hashtag" to hashtag else null
                if (annotation == null) append(match.value) else {
                    pushStringAnnotation(annotation.first, annotation.second)
                    withStyle(SpanStyle(color = Color(0xFF1687F8), textDecoration = TextDecoration.Underline)) { append(match.value) }
                    pop()
                }
                cursor = match.range.last + 1
            }
            append(text.substring(cursor))
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(0.dp)) {
        if (onOpenAuthorProfile == null && onOpenHashtag == null) {
            Text(text = text, style = textStyle, maxLines = if (expanded) Int.MAX_VALUE else collapsedMaxLines, overflow = TextOverflow.Ellipsis, onTextLayout = { result -> if (!expanded) hasOverflow = result.hasVisualOverflow })
        } else {
            ClickableText(text = annotated, style = textStyle, maxLines = if (expanded) Int.MAX_VALUE else collapsedMaxLines, overflow = TextOverflow.Ellipsis,
                onTextLayout = { result -> if (!expanded) hasOverflow = result.hasVisualOverflow },
                onClick = { offset ->
                    annotated.getStringAnnotations("username", offset, offset).firstOrNull()?.let { onOpenAuthorProfile?.invoke(it.item) }
                    annotated.getStringAnnotations("hashtag", offset, offset).firstOrNull()?.let { onOpenHashtag?.invoke(it.item) }
                })
        }
        if (hasOverflow || expanded) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Less" else "More") } }
    }
}
