package com.gravityassist.app

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import com.gravityassist.app.memory.ContactAlias
import com.gravityassist.app.memory.JarvisPrompt
import com.gravityassist.app.memory.LogRole
import com.gravityassist.app.memory.MemoryStore
import com.gravityassist.app.tools.PhoneToolExecutor
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MemoryStoreTest {

    private val app: Application = RuntimeEnvironment.getApplication()
    private lateinit var memory: MemoryStore

    @Before
    fun setUp() {
        memory = MemoryStore(app, name = null)
    }

    @After
    fun tearDown() = memory.close()

    @Test
    fun logKeepsOrderAndIsSearchable() {
        memory.log("a", LogRole.USER, "Book a table at Nopa for Friday", 1_000)
        memory.log("a", LogRole.JARVIS, "Nopa is booked for 7 pm.", 2_000)
        memory.log("b", LogRole.USER, "What's 100% of 5?", 3_000)
        memory.log("b", LogRole.USER, "   ", 4_000)

        assertEquals(listOf(2_000L, 3_000L), memory.recentLog(2).map { it.timestampMs })
        assertEquals("Book a table at Nopa for Friday", memory.searchLog("the Nopa table").first().text)
        assertEquals("wildcards are matched literally", 1, memory.searchLog("100%").size)
        memory.clearLog()
        assertTrue(memory.recentLog(10).isEmpty())
    }

    @Test
    fun factsAreNotDuplicated() {
        val first = memory.addFact("Is vegetarian.")
        assertEquals(first.id, memory.addFact("is vegetarian.").id)
        assertEquals(1, memory.facts().size)
        assertTrue(memory.deleteFact(first.id))
        assertFalse(memory.deleteFact(first.id))
    }

    @Test
    fun promptCarriesMemoryIntoTheNextConversation() {
        memory.addFact("Prefers Spotify.")
        memory.setAlias(ContactAlias("My Mom", "Mother", "1"))
        memory.log("a", LogRole.USER, "I land at 6 tomorrow")
        val prompt = JarvisPrompt.build(true, "Call me sir", memory.facts(), memory.aliases(), memory.recentLog(10))
        assertTrue(prompt.contains("Prefers Spotify."))
        assertTrue(prompt.contains("\"mom\" means the contact \"Mother\""))
        assertTrue(prompt.contains("User: I land at 6 tomorrow"))
        assertTrue(prompt.contains("Call me sir"))
    }

    @Test
    fun callingMomDialsMother_andRemembersIt() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CONTACTS)
        Robolectric.buildContentProvider(FakeContacts::class.java).create(ContactsContract.AUTHORITY)
        val executor = PhoneToolExecutor(app, memory)

        val result = executor.execute("find_contact", JSONObject().put("name", "my mom"))
        assertTrue(result.summary, result.success)
        assertEquals("Mother", result.payload.getString("name"))
        assertEquals(listOf(ContactAlias("mom", "Mother", "7")), memory.aliases())
    }

    @Test
    fun missingContactsPermissionIsExplained() = runBlocking {
        val result = PhoneToolExecutor(app, memory).execute("make_phone_call", JSONObject().put("contact", "mom"))
        assertFalse(result.success)
        assertTrue(result.summary.contains("Allow Contacts Access"))
    }

    class FakeContacts : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor {
            val cursor = MatrixCursor(projection!!)
            if (uri == Phone.CONTENT_URI) {
                cursor.addRow(arrayOf<Any>("7", "Mother", "555-0100", Phone.TYPE_MOBILE, 0))
                cursor.addRow(arrayOf<Any>("8", "Jake's Mom", "555-0199", Phone.TYPE_MOBILE, 0))
            }
            return cursor
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    }
}
