package com.fynx.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FynxGroupMentionTest {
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
        val text = "mail ada@example.com or foo@ada; mention @ada instead"
        val ranges = fynxGroupMentionRanges(text, listOf("ada"))
        assertEquals(listOf("@ada"), ranges.map { text.substring(it.first, it.last + 1) })
    }

    @Test
    fun ignoresUnknownUsersAndDoesNotMatchPartialHandles() {
        val text = "@adam @ada.test @nobody"
        val ranges = fynxGroupMentionRanges(text, listOf("ada", "adam"))
        assertEquals(listOf("@adam", "@ada.test"), ranges.map { text.substring(it.first, it.last + 1) })
    }

    @Test
    fun preservesMultipleMentionsInOrder() {
        val text = "Thanks @ada, @bob and @ada!"
        val ranges = fynxGroupMentionRanges(text, listOf("ada", "bob"))
        assertEquals(listOf("@ada", "@bob", "@ada"), ranges.map { text.substring(it.first, it.last + 1) })
    }

    private val sampleText = "Hello @Ada and @BOB, welcome!"
}
