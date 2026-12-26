package com.example.offlineassistant

import android.content.Context
import rikka.shizuku.Shizuku
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Optional Shizuku shell bridge. Commands are fixed allow-listed strings; never pass raw speech
 * into a shell. Shizuku authorization does not guarantee that a particular command is allowed. */
class ShizukuHelper(private val context: Context) {
    fun isAvailable(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun requestPermission(requestCode: Int) {
        if (Shizuku.isPreV11()) return
        if (Shizuku.checkSelfPermission() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(requestCode)
        }
    }

    /** Runs one hard-coded command on a worker thread. Returns stdout/stderr and exit status. */
    fun runAllowed(command: AllowedCommand, timeoutSeconds: Long = 8): Result<ShellResult> = runCatching {
        check(isAvailable()) { "Shizuku is unavailable or permission has not been granted." }
        val argv = when (command) {
            AllowedCommand.ENABLE_MOBILE_DATA -> arrayOf("svc", "data", "enable")
            AllowedCommand.DISABLE_MOBILE_DATA -> arrayOf("svc", "data", "disable")
            AllowedCommand.ENABLE_AIRPLANE_MODE -> arrayOf("settings", "put", "global", " airplane_mode_on", "1")
            AllowedCommand.DISABLE_AIRPLANE_MODE -> arrayOf("settings", "put", "global", "airplane_mode_on", "0")
            AllowedCommand.POWER_OFF -> arrayOf("reboot", "-p")
        }.also {
            // Guard against accidental malformed command arguments.
            require(it.all { arg -> arg.matches(Regex("[A-Za-z0-9_-]+")) }) { "Invalid allow-listed command." }
        }
        val process = Shizuku.newProcess(argv, null, null)
        val completed = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
        if (!completed) {
            process.destroyForcibly()
            throw IOException("Shell command timed out.")
        }
        val stdout = process.inputStream.bufferedReader().use { it.readText() }
        val stderr = process.errorStream.bufferedReader().use { it.readText() }
        ShellResult(process.exitValue(), stdout, stderr)
    }

    enum class AllowedCommand {
        ENABLE_MOBILE_DATA, DISABLE_MOBILE_DATA,
        ENABLE_AIRPLANE_MODE, DISABLE_AIRPLANE_MODE,
        POWER_OFF
    }

    data class ShellResult(val exitCode: Int, val stdout: String, val stderr: String) {
        val succeeded: Boolean get() = exitCode == 0
    }
}
