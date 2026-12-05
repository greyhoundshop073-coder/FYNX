package com.fynx.app.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class FynxGroupMentionTest {
    @Test
    fun composerSuggestionsExcludeAuthorAndOnlyMatchCurrentGroupMembers() {
        assertEquals(
            listOf("Alice", "Alex"),
            fynxGroupMentionSuggestions(
                listOf("@FYNXOwner", "Alice", "Alex", "Mallory"),
                "fynxowner",
                "al"
            )
        )
    }

    @Test
    fun composerSuggestionsAreCaseInsensitiveDistinctAndBounded() {
        assertEquals(
            listOf("Alice", "Alex"),
            fynxGroupMentionSuggestions(
                listOf("Alice", "ALICE", "Alex", "Allan"),
                "self",
                "a",
                limit = 2
            )
        )
    }


    @Test
    fun recognizesOnlyCurrentGroupMembersAndIgnoresCase() {
        val ranges = fynxGroupMentionRanges(
            "Hello @Ada and @BOB, welcome!",
            listOf("@ada", "bob", "carol")
        )
        assertEquals(listOf("@Ada", "@BOB"), ranges.map { sampleText.substring(it.first, it.last + 1) })
    }

    @Test
    fun ignoresEmailAddressesAndHandlesEmbeddedInsideWords() {
        val text = "mail ada@example.com or foo@ada; address @ada@example.com; mention @ada instead"
        val ranges = fynxGroupMentionRanges(text, listOf("ada"))
        assertEquals(listOf("@ada"), ranges.map { text.substring(it.first, it.last + 1) })
    }

    @Test
    fun ignoresUnknownUsersAndDoesNotMatchPartialHandles() {
        val text = "@adam @ada.test @nobody"
        val ranges = fynxGroupMentionRanges(text, listOf("ada", "adam"))
        assertEquals(listOf("@adam"), ranges.map { text.substring(it.first, it.last + 1) })
    }

    @Test
    fun preservesMultipleMentionsInOrder() {
        val text = "Thanks @ada, @bob and @ada!"
        val ranges = fynxGroupMentionRanges(text, listOf("ada", "bob"))
        assertEquals(listOf("@ada", "@bob", "@ada"), ranges.map { text.substring(it.first, it.last + 1) })
    }

    @Test
    fun mentionFollowedBySentencePunctuationStillMatchesMember() {
        val text = "Thanks @ada. Please reply, @ada-smith!"
        val ranges = fynxGroupMentionRanges(text, listOf("ada", "ada-smith"))
        assertEquals(
            listOf("@ada", "@ada-smith"),
            ranges.map { text.substring(it.first, it.last + 1) }
        )
    }

    @Test
    fun validMentionCarriesProfileNavigationAnnotation() {
        val annotated = buildFynxGroupMentionAnnotatedString("Hello @Ada!", listOf("ada"), Color.Blue)
        val annotations = annotated.getStringAnnotations("fynx_group_mention", 0, annotated.length)
        assertEquals(listOf("Ada"), annotations.map { it.item })
    }

    private val sampleText = "Hello @Ada and @BOB, welcome!"
}
