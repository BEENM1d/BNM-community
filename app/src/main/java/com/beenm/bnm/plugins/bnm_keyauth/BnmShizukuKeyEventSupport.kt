package com.beenm.bnm.plugins.bnm_keyauth

import android.view.KeyEvent

internal object BnmShizukuKeyEventSupport {
    fun commandCandidatesFor(keyCode: Int): List<String> {
        val commands = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_CENTER -> listOf(
                "input dpad keyevent $keyCode",
                "input keyboard keyevent $keyCode",
                "input keyevent $keyCode"
            )

            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_ESCAPE -> listOf(
                "input keyboard keyevent $keyCode",
                "input keyevent $keyCode"
            )

            else -> listOf(
                "input keyevent $keyCode",
                "input keyboard keyevent $keyCode"
            )
        }
        return commands.distinct()
    }
}
