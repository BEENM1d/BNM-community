package com.beenm.bnm.plugins.bnm_keyauth

import com.beenm.bnm.core.VALUE_KEY_AUTH_PROVIDER_AXMANAGER
import com.beenm.bnm.core.VALUE_KEY_AUTH_PROVIDER_SHIZUKU
import com.beenm.bnm.core.engines.BnmKeyAuthState


object BnmKeyAuthRouterImpl {

    fun normalizeProvider(raw: String?): String {
        return when (raw?.trim()?.lowercase()) {
            VALUE_KEY_AUTH_PROVIDER_AXMANAGER -> VALUE_KEY_AUTH_PROVIDER_AXMANAGER
            else -> VALUE_KEY_AUTH_PROVIDER_SHIZUKU
        }
    }

    fun queryState(provider: String?): BnmKeyAuthState {
        return when (normalizeProvider(provider)) {
            VALUE_KEY_AUTH_PROVIDER_AXMANAGER -> {
                val state = BnmAxManagerManager.queryState()
                BnmKeyAuthState(available = state.available, permissionGranted = state.permissionGranted)
            }
            else -> {
                val state = BnmShizukuManager.queryState()
                BnmKeyAuthState(available = state.available, permissionGranted = state.permissionGranted)
            }
        }
    }

    fun requestPermission(provider: String?, requestCode: Int) {
        when (normalizeProvider(provider)) {
            VALUE_KEY_AUTH_PROVIDER_AXMANAGER -> BnmAxManagerManager.requestPermission(requestCode)
            else -> BnmShizukuManager.requestPermission(requestCode)
        }
    }

    fun ensureConnected(provider: String?) {
        when (normalizeProvider(provider)) {
            VALUE_KEY_AUTH_PROVIDER_AXMANAGER -> BnmAxManagerManager.ensureConnected()
            else -> BnmShizukuManager.prewarmAsync()
        }
    }

    fun shouldShowRationale(provider: String?): Boolean {
        return when (normalizeProvider(provider)) {
            VALUE_KEY_AUTH_PROVIDER_AXMANAGER -> BnmAxManagerManager.shouldShowRationale()
            else -> BnmShizukuManager.shouldShowRequestPermissionRationale()
        }
    }

    fun sendKeyEvent(provider: String?, keyCode: Int) {
        when (normalizeProvider(provider)) {
            VALUE_KEY_AUTH_PROVIDER_AXMANAGER -> BnmAxManagerManager.sendKeyEvent(keyCode)
            else -> BnmShizukuManager.sendKeyEvent(keyCode)
        }
    }

    fun runShellCommand(provider: String?, command: String) {
        when (normalizeProvider(provider)) {
            VALUE_KEY_AUTH_PROVIDER_AXMANAGER -> BnmAxManagerManager.runShellCommand(command)
            else -> BnmShizukuManager.runShellCommand(command)
        }
    }

    fun lastFailure(provider: String?): String {
        return when (normalizeProvider(provider)) {
            VALUE_KEY_AUTH_PROVIDER_AXMANAGER -> BnmAxManagerManager.lastFailure()
            else -> BnmShizukuManager.lastFailureMessage()
        }
    }

    fun unbind(provider: String?) {
        when (normalizeProvider(provider)) {
            VALUE_KEY_AUTH_PROVIDER_AXMANAGER -> BnmAxManagerManager.unbind()
            else -> BnmShizukuManager.unbind()
        }
    }
}

