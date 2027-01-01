package com.beenm.bnm.plugins.bnm_accessibility

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BnmAccessibilityAutoEnablerTest {
    @Test
    fun enableCommandPreservesExistingServicesAndAppendsOwnService() {
        val command = BnmAccessibilityAutoEnableSupport.buildEnableAccessibilityCommand(
            "com.beenm.bnm/com.beenm.bnm.core.BnmAccessibilityService"
        )

        assertTrue(command.contains("settings get secure enabled_accessibility_services"))
        assertTrue(command.contains("settings put secure enabled_accessibility_services \"${'$'}next\""))
        assertTrue(command.contains("settings put secure accessibility_enabled 1"))
        assertTrue(command.contains("next=\"${'$'}current:${'$'}component\""))
        assertFalse(command.contains("settings put secure enabled_accessibility_services '${'$'}component'"))
    }
}
