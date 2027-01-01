package com.beenm.bnm.plugins.bnm_keyauth

import android.content.Context
import android.system.Os
import android.util.Log
import androidx.annotation.Keep
import com.beenm.bnm.core.shizuku.IBnmShellService
import java.util.concurrent.TimeUnit

class BnmShellUserService() : IBnmShellService.Stub() {

    @Keep
    constructor(context: Context) : this() {
        Log.w(TAG, "constructed with context=$context")
    }

    override fun sendKeyEvent(keyCode: Int): Boolean {
        Log.w(
            TAG,
            "sendKeyEvent start keyCode=$keyCode uid=${Os.getuid()} pid=${Os.getpid()}"
        )
        val commands = BnmShizukuKeyEventSupport.commandCandidatesFor(keyCode)
        var lastFailure: Throwable? = null
        commands.forEachIndexed { index, command ->
            val result = runCatching { runShellCommandInternal(command) }
            result.onSuccess {
                Log.w(
                    TAG,
                    "sendKeyEvent done keyCode=$keyCode commandIndex=${index + 1}/${commands.size} cmd=$command"
                )
                return true
            }
            result.onFailure { error ->
                lastFailure = error
                Log.w(
                    TAG,
                    "sendKeyEvent candidate failed keyCode=$keyCode commandIndex=${index + 1}/${commands.size} cmd=$command reason=${error.message.orEmpty()}",
                    error
                )
            }
        }
        throw IllegalStateException(
            "all keyevent commands failed for keyCode=$keyCode: ${lastFailure?.message.orEmpty()}",
            lastFailure
        )
        return true
    }

    override fun runShellCommand(command: String): Boolean {
        Log.w(
            TAG,
            "runShellCommand(remote) start uid=${Os.getuid()} pid=${Os.getpid()} cmd=$command"
        )
        runShellCommandInternal(command)
        Log.w(TAG, "runShellCommand(remote) done cmd=$command")
        return true
    }

    override fun destroy() {
        Log.w(TAG, "destroy")
        System.exit(0)
    }

    private fun runShellCommandInternal(command: String) {
        val process = ProcessBuilder("/system/bin/sh", "-c", command)
            .redirectErrorStream(true)
            .start()
        val finished = process.waitFor(SHELL_COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        if (!finished) {
            runCatching { process.destroy() }
            if (!process.waitFor(500, TimeUnit.MILLISECONDS)) {
                runCatching { process.destroyForcibly() }
            }
            val output = runCatching {
                process.inputStream.bufferedReader().use { it.readText() }.trim()
            }.getOrDefault("")
            Log.e(
                TAG,
                "runShellCommand timeout timeoutMs=$SHELL_COMMAND_TIMEOUT_MS output=${output.ifBlank { "<empty>" }} cmd=$command"
            )
            throw IllegalStateException(
                "shell command timeout(${SHELL_COMMAND_TIMEOUT_MS}ms): ${output.ifBlank { command }}"
            )
        }
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        val exitCode = process.exitValue()
        Log.w(
            TAG,
            "runShellCommand exitCode=$exitCode output=${if (output.isBlank()) "<empty>" else output}"
        )
        if (exitCode != 0) {
            throw IllegalStateException(
                "shell command failed(code=$exitCode): ${output.ifBlank { command }}"
            )
        }
    }

    private companion object {
        private const val TAG = "BNM_ShizukuSvc"
        private const val SHELL_COMMAND_TIMEOUT_MS = 12_000L
    }
}
