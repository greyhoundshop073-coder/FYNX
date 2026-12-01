package com.fynx.app.ui

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FynxChatDraftStoreInstrumentationTest {
    private lateinit var context: Context
    private lateinit var authPreferences: SharedPreferences
    private var originalAuthValues: Map<String, *> = emptyMap<String, Any?>()
    private lateinit var accountA: String
    private lateinit var accountB: String
    private lateinit var privateConversationKey: String
    private lateinit var groupConversationKey: String

    @Before
    fun prepareIsolatedAccounts() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        authPreferences = context.getSharedPreferences("fynx_auth", Context.MODE_PRIVATE)
        originalAuthValues = authPreferences.all
        val suffix = UUID.randomUUID().toString().replace("-", "")
        accountA = "chat-draft-a-$suffix"
        accountB = "chat-draft-b-$suffix"
        privateConversationKey = "peer-$suffix"
        groupConversationKey = "group_$suffix"
    }

    @After
    fun restoreOriginalAccount() {
        runCatching {
            activate(accountA)
            FynxChatDraftStore.clear(context, privateConversationKey)
            FynxChatDraftStore.clear(context, groupConversationKey)
            activate(accountB)
            FynxChatDraftStore.clear(context, privateConversationKey)
            FynxChatDraftStore.clear(context, groupConversationKey)
        }
        authPreferences.edit().clear().commit()
        val editor = authPreferences.edit()
        originalAuthValues.forEach { (key, value) ->
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toMutableSet())
            }
        }
        editor.commit()
    }

    @Test
    fun draftRoundTripsExactlyAndBlankTextClearsIt() {
        activate(accountA)
        val expected = "  keep this draft exactly\nincluding the second line  "

        assertTrue(FynxChatDraftStore.save(context, privateConversationKey, expected))
        assertEquals(expected, FynxChatDraftStore.load(context, privateConversationKey))
        assertTrue(FynxChatDraftStore.hasDraft(context, privateConversationKey))

        // Empty/whitespace-only composer contents must not leave a stale draft badge.
        assertTrue(FynxChatDraftStore.save(context, privateConversationKey, "  \n "))
        assertNull(FynxChatDraftStore.load(context, privateConversationKey))
        assertFalse(FynxChatDraftStore.hasDraft(context, privateConversationKey))
    }

    @Test
    fun privateAndGroupDraftsRemainSeparateAndAccountScoped() {
        activate(accountA)
        assertTrue(FynxChatDraftStore.save(context, privateConversationKey, "private draft A"))
        assertTrue(FynxChatDraftStore.save(context, groupConversationKey, "group draft A"))

        activate(accountB)
        assertNull(FynxChatDraftStore.load(context, privateConversationKey))
        assertNull(FynxChatDraftStore.load(context, groupConversationKey))
        assertTrue(FynxChatDraftStore.save(context, privateConversationKey, "private draft B"))

        activate(accountA)
        assertEquals("private draft A", FynxChatDraftStore.load(context, privateConversationKey))
        assertEquals("group draft A", FynxChatDraftStore.load(context, groupConversationKey))

        activate(accountB)
        assertEquals("private draft B", FynxChatDraftStore.load(context, privateConversationKey))
        assertNull(FynxChatDraftStore.load(context, groupConversationKey))
    }

    @Test
    fun committedDraftCanBeReadThroughAFreshApplicationContext() {
        activate(accountA)
        val expected = "persist across a fresh context"
        assertTrue(FynxChatDraftStore.save(context, privateConversationKey, expected))

        val freshContext = context.createPackageContext(context.packageName, 0)
        assertEquals(expected, FynxChatDraftStore.load(freshContext, privateConversationKey))
    }

    @Test
    fun committedDraftSurvivesTargetAppForceStopAndRelaunch() {
        activate(accountA)
        val expected = "survive an actual app process restart"
        assertTrue(FynxChatDraftStore.save(context, privateConversationKey, expected))

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrumentation)
        device.executeShellCommand("am force-stop ${context.packageName}")

        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        assertTrue("FYNX must expose a launch intent for the restart check", launchIntent != null)
        context.startActivity(launchIntent!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        device.waitForIdle(5_000)

        assertEquals(expected, FynxChatDraftStore.load(context, privateConversationKey))
    }

    @Test
    fun conversationKeysIgnoreLeadingAtAndUsernameCase() {
        activate(accountA)
        val alternateKey = "@${privateConversationKey.uppercase()}"
        assertTrue(FynxChatDraftStore.save(context, alternateKey, "normalized identity draft"))
        assertEquals("normalized identity draft", FynxChatDraftStore.load(context, privateConversationKey))
    }

    @Test
    fun rejectsBlankConversationKeysInsteadOfSharingOneDraftSlot() {
        activate(accountA)
        assertFalse(FynxChatDraftStore.save(context, "   ", "must not be stored"))
        assertNull(FynxChatDraftStore.load(context, "   "))
        assertFalse(FynxChatDraftStore.clear(context, "   "))
    }

    private fun activate(username: String) {
        assertTrue(
            authPreferences.edit()
                .putString("username", username)
                .putBoolean("signed_in", true)
                .putBoolean("account_created", true)
                .commit()
        )
        assertEquals(username.lowercase(), FynxAuthStore.accountStorageKey(context))
    }
}
