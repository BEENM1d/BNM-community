package com.beenm.bnm.plugins.bnm_keyauth

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BnmShizukuKeyEventSupportTest {
    @Test
    fun dpadLeftPrefersDpadSource() {
        val commands = BnmShizukuKeyEventSupport.commandCandidatesFor(KeyEvent.KEYCODE_DPAD_LEFT)

        assertEquals("input dpad keyevent 21", commands.first())
        assertTrue(commands.contains("input keyboard keyevent 21"))
        assertTrue(commands.contains("input keyevent 21"))
    }

    @Test
    fun enterPrefersKeyboardSource() {
        val commands = BnmShizukuKeyEventSupport.commandCandidatesFor(KeyEvent.KEYCODE_ENTER)

        assertEquals("input keyboard keyevent 66", commands.first())
        assertTrue(commands.contains("input keyevent 66"))
    }

    @Test
    fun genericKeyFallsBackToPlainInputFirst() {
        val commands = BnmShizukuKeyEventSupport.commandCandidatesFor(KeyEvent.KEYCODE_A)

        assertEquals("input keyevent 29", commands.first())
        assertTrue(commands.contains("input keyboard keyevent 29"))
    }
}
