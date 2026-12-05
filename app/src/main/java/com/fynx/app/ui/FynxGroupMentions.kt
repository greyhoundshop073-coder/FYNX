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
internal fun fynxGroupMentionSuggestions(
    memberUsernames: Collection<String>,
    authorUsername: String,
    query: String,
    limit: Int = 6
): List<String> {
    val author = normalizeFynxMentionUsername(authorUsername)
    val normalizedQuery = query.trim().lowercase()
    if (limit <= 0) return emptyList()
    return memberUsernames
        .map { it.trim().removePrefix("@").trim() }
        .filter { username ->
            username.isNotBlank() &&
                normalizeFynxMentionUsername(username) != author &&
                normalizeFynxMentionUsername(username).startsWith(normalizedQuery)
        }
        .distinctBy(::normalizeFynxMentionUsername)
        .take(limit)
}

internal fun fynxGroupMentionRanges(
    text: String,
    memberUsernames: Collection<String>
): List<IntRange> {
    val members = memberUsernames.map(::normalizeFynxMentionUsername).filter { it.isNotBlank() }.toSet()
    if (members.isEmpty() || text.isBlank()) return emptyList()
    return Regex("""(?<![A-Za-z0-9_.-])@([A-Za-z0-9_.-]{1,80})(?!@)""")
        .findAll(text)
        .mapNotNull { match ->
            val rawUsername = match.groupValues[1]
            val exact = normalizeFynxMentionUsername(rawUsername).takeIf { it in members }
            val punctuationTrimmed = rawUsername.trimEnd('.', '-')
            val resolved = exact ?: punctuationTrimmed
                .takeIf {
                    it.length < rawUsername.length &&
                        rawUsername.substring(it.length).all { suffix -> suffix == '.' || suffix == '-' } &&
                        normalizeFynxMentionUsername(it) in members
                }
            resolved?.let { username ->
                val start = match.range.first
                start..(start + username.length)
            }
        }
        .toList()
}

internal fun buildFynxGroupMentionAnnotatedString(
    text: String,
    memberUsernames: Collection<String>,
    mentionColor: Color
): AnnotatedString {
    val ranges = fynxGroupMentionRanges(text, memberUsernames)
    if (ranges.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        var cursor = 0
        ranges.forEach { range ->
            if (range.first > cursor) append(text.substring(cursor, range.first))
            val mention = text.substring(range.first, range.last + 1)
            withStyle(SpanStyle(color = mentionColor, fontWeight = FontWeight.SemiBold)) {
                pushStringAnnotation(
                    tag = "fynx_group_mention",
                    annotation = mention.removePrefix("@")
                )
                append(mention)
                pop()
            }
            cursor = range.last + 1
        }
        if (cursor < text.length) append(text.substring(cursor))
    }
}
