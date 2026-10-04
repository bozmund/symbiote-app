package hr.bozmund.symbiote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserChoiceTest {
    private val reply = "Done.\n\n[USER_CHOICE]\nQuestion: Which way?\n1. Alpha\n2) Beta — with a dash\n[/USER_CHOICE]\nThanks."

    @Test
    fun parsesQuestionOptionsAndSurroundingText() {
        val c = UserChoice.parse(reply)!!
        assertEquals("Done.", c.before)
        assertEquals("Which way?", c.question)
        assertEquals(listOf("Alpha", "Beta — with a dash"), c.options)
        assertEquals("Thanks.", c.after)
    }

    @Test
    fun noBlockOrTooFewOrTooManyOptionsIsNotAChoice() {
        assertNull(UserChoice.parse("just text"))
        assertNull(UserChoice.parse("[USER_CHOICE]\nQuestion: q\n1. only\n[/USER_CHOICE]"))
        val seven = (1..7).joinToString("\n") { "$it. o$it" }
        assertNull(UserChoice.parse("[USER_CHOICE]\nQuestion: q\n$seven\n[/USER_CHOICE]"))
    }

    @Test
    fun answerIsTheSameMessageTheKonsolePickerSends() {
        assertEquals("My choice: Beta", UserChoice.answer("Beta"))
    }

    @Test
    fun anUnfinishedBlockIsHiddenWhileStreaming() {
        assertEquals("Done.", UserChoice.hideUnfinished("Done.\n\n[USER_CHOICE]\nQuestion: Wh"))
        assertEquals("plain", UserChoice.hideUnfinished("plain"))
    }

    @Test
    fun userMessageIsAddedOnceWhetherOrNotItWasEchoed() {
        // The phone showed the message already: neither start nor end adds a row.
        val echoes = arrayListOf("hello")
        val withEcho = UserMessageDedup { t -> echoes.firstOrNull() == t && echoes.removeAt(0).isNotEmpty() }
        assertFalse(withEcho.shouldAddAtStart("hello"))
        assertFalse(withEcho.shouldAddAtEnd("hello"))

        // Sent from elsewhere (Konsole, another device): exactly one row.
        val none = UserMessageDedup { false }
        assertTrue(none.shouldAddAtStart("from konsole"))
        assertFalse(none.shouldAddAtEnd("from konsole"))

        // Two identical messages in a row are two rows.
        assertTrue(none.shouldAddAtStart("ok"))
        assertFalse(none.shouldAddAtEnd("ok"))
        assertTrue(none.shouldAddAtStart("ok"))
        assertFalse(none.shouldAddAtEnd("ok"))

        // An end event without a start still adds the row.
        assertTrue(UserMessageDedup { false }.shouldAddAtEnd("only end"))
    }
}
