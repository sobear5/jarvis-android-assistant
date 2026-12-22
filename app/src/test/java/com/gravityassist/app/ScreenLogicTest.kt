package com.gravityassist.app

import com.gravityassist.app.screen.RiskGate
import com.gravityassist.app.screen.ScreenElement
import com.gravityassist.app.screen.ScreenText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenLogicTest {

    @Test
    fun riskyTapNeedsARealReplyFromTheUser() {
        val gate = RiskGate()
        assertFalse("claiming confirmation up front is not enough", gate.allow("Send", userConfirmed = true))
        gate.onUserSpoke() // Tail end of the original request, before Jarvis asked.
        assertFalse(gate.allow("Send", userConfirmed = true))

        gate.onJarvisFinishedSpeaking()
        assertFalse("nobody has answered yet", gate.allow("Send", userConfirmed = true))

        gate.onJarvisFinishedSpeaking()
        gate.onUserSpoke()
        assertTrue(gate.allow("Send", userConfirmed = true))
        assertFalse("one yes covers one action", gate.allow("Send", userConfirmed = true))
    }

    @Test
    fun approvalDoesNotCarryOverToADifferentAction() {
        val gate = RiskGate()
        gate.allow("Send", false)
        gate.onJarvisFinishedSpeaking()
        gate.onUserSpoke()
        assertFalse(gate.allow("Delete", userConfirmed = true))
    }

    @Test
    fun onlyConsequentialButtonsAreRisky() {
        for (label in listOf("Send", "btn_send", "Place order", "Buy now", "Delete chat", "Pay $12.00")) {
            assertTrue(label, RiskGate.isRisky(label))
        }
        for (label in listOf("Search", "Posts", "Settings", "Play", "Order history", "",
            "Mother / Can you please send me the photos from last weekend when you get home")) {
            assertFalse(label, RiskGate.isRisky(label))
        }
    }

    private fun element(id: Int, kind: String, label: String, l: Int, t: Int, r: Int, b: Int) =
        ScreenElement(id, kind, label, l, t, r, b)

    @Test
    fun screenRendersAndMatchesByText() {
        val screen = ScreenText(
            "com.chat",
            listOf(
                element(1, "text", "Send", 0, 0, 10, 10),
                element(2, "button", "Send", 0, 20, 100, 60),
                element(3, "button", "Send later", 0, 80, 100, 120)
            ),
            truncated = false
        )
        assertEquals("[1] text \"Send\"\n[2] button \"Send\"\n[3] button \"Send later\"", screen.render())
        assertEquals(2, screen.findByText("send")?.id)
        assertEquals(3, screen.findByText("later")?.id)
        assertNull(screen.findByText("nope"))
        val scrolled = screen.copy(elements = screen.elements.map { it.copy(top = it.top + 5) })
        assertNotEquals(screen.signature(), scrolled.signature())
    }

    @Test
    fun touchPointFindsTheInnermostElement() {
        val row = element(1, "button", "Row", 0, 0, 1000, 200)
        val icon = element(2, "button", "Delete", 900, 50, 1000, 150)
        assertEquals(icon, ScreenElement.smallestAt(listOf(row, icon), 950f, 100f))
        assertEquals(row, ScreenElement.smallestAt(listOf(row, icon), 100f, 100f))
    }
}
