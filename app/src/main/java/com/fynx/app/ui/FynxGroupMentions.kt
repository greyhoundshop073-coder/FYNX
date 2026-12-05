package com.fynx.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

private fun normalizeFynxMentionUsername(value: String): String =
    value.trim().removePrefix("@").lowercase()

/**
 * Finds only complete @mentions of current group members. Email addresses,
 * embedded handles and non-member lookalikes are deliberately not treated as mentions.
 */
internal fun fynxGroupMentionRanges(
    text: String,
    memberUsernames: Collection<String>
): List<IntRange> {
    val members = memberUsernames.map(::normalizeFynxMentionUsername).filter { it.isNotBlank() }.toSet()
    if (members.isEmpty() || text.isBlank()) return emptyList()
    return Regex("""(?<![A-Za-z0-9_.-])@([A-Za-z0-9_.-]{1,80})(?![A-Za-z0-9_.-])""")
        .findAll(text)
        .filter { normalizeFynxMentionUsername(it.groupValues[1]) in members }
        .map { it.range }
        .toList()
}

internal fun buildFynxGroupMentionAnnotatedString(
    text: String,
    memberUsernames: Collection<String>,
    mentionColor: Color
): AnnotatedString {
    val members = memberUsernames.map(::normalizeFynxMentionUsername).filter { it.isNotBlank() }.toSet()
    val matches = Regex("""(?<![A-Za-z0-9_.-])@([A-Za-z0-9_.-]{1,80})(?![A-Za-z0-9_.-])""")
        .findAll(text)
        .filter { normalizeFynxMentionUsername(it.groupValues[1]) in members }
        .toList()
    if (matches.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        var cursor = 0
        matches.forEach { match ->
            if (match.range.first > cursor) append(text.substring(cursor, match.range.first))
            withStyle(SpanStyle(color = mentionColor, fontWeight = FontWeight.SemiBold)) {
                pushStringAnnotation(tag = "fynx_group_mention", annotation = match.groupValues[1])
                append(match.value)
                pop()
            }
            cursor = match.range.last + 1
        }
        if (cursor < text.length) append(text.substring(cursor))
    }
}
