package com.gravityassist.app

import com.gravityassist.app.memory.ContactAlias
import com.gravityassist.app.memory.ContactMatch
import com.gravityassist.app.memory.ContactNumber
import com.gravityassist.app.memory.ContactResolver
import com.gravityassist.app.memory.PhoneContact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactResolverTest {

    private fun person(id: String, name: String, vararg nicknames: String) =
        PhoneContact(id, name, listOf(ContactNumber("555-000$id", "mobile")), nicknames.toList())

    private val mother = person("1", "Mother ❤️")
    private val jakesMom = person("2", "Jake's Mom")
    private val inLaw = person("3", "Mother-in-law")
    private val chrisA = person("4", "Chris Adams")
    private val chrisB = person("5", "Chris Brown")
    private val priya = person("6", "Priya Raman", "Pri")
    private val all = listOf(jakesMom, inLaw, mother, chrisA, chrisB, priya)

    private fun resolve(query: String, contacts: List<PhoneContact> = all, aliases: List<ContactAlias> = emptyList()) =
        ContactResolver.resolve(query, contacts, aliases)

    @Test
    fun momFindsMother_andIsWorthRemembering() {
        for (said in listOf("mom", "Mom", "my mom", "mum", "my mother", "mom's")) {
            assertEquals(said, mother, (resolve(said) as ContactMatch.Found).contact)
        }
        assertTrue((resolve("mom") as ContactMatch.Found).learnAlias)
        assertFalse((resolve("mother") as ContactMatch.Found).learnAlias)
    }

    @Test
    fun momIsNeverSilentlySomeoneElsesMom() {
        assertEquals(ContactMatch.Ambiguous(listOf(jakesMom)), resolve("mom", listOf(jakesMom, chrisA)))
        assertEquals(inLaw, (resolve("mother in law") as ContactMatch.Found).contact)
        assertEquals(ContactMatch.NotFound, resolve("dad"))
    }

    @Test
    fun whatTheUserTaughtWinsOverEverything() {
        val aliases = listOf(ContactAlias("mom", "Priya Raman", "6"), ContactAlias("boss", "Chris Brown", "5"))
        assertEquals(priya, (resolve("mom", aliases = aliases) as ContactMatch.Found).contact)
        assertEquals(chrisB, (resolve("my boss", aliases = aliases) as ContactMatch.Found).contact)
    }

    @Test
    fun aliasSurvivesAContactIdChange() {
        val aliases = listOf(ContactAlias("boss", "Chris Brown", "999"))
        assertEquals(chrisB, (resolve("boss", aliases = aliases) as ContactMatch.Found).contact)
    }

    @Test
    fun partialNamesResolveOnlyWhenUnique() {
        assertEquals(ContactMatch.Ambiguous(listOf(chrisA, chrisB)), resolve("Chris"))
        assertEquals(chrisB, (resolve("chris brown") as ContactMatch.Found).contact)
        assertEquals(priya, (resolve("Pri") as ContactMatch.Found).contact)
        assertEquals("near misses are only offered", ContactMatch.Ambiguous(listOf(priya)), resolve("Prya"))
        assertEquals(ContactMatch.NotFound, resolve("Zed"))
    }

    @Test
    fun bestNumberPrefersDefaultThenMobile() {
        val home = ContactNumber("1", "home")
        val mobile = ContactNumber("2", "mobile")
        assertEquals(mobile, PhoneContact("a", "A", listOf(home, mobile)).bestNumber())
        assertEquals(home.copy(isPrimary = true), PhoneContact("a", "A", listOf(mobile, home.copy(isPrimary = true))).bestNumber())
    }
}
