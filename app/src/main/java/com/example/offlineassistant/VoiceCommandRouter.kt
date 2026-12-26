package com.example.offlineassistant

import java.util.Locale

/** Deterministic, local-only command classifier. Actions are intentionally emitted as typed
 * requests; the corresponding helper managers should perform the actual platform operation. */
class VoiceCommandRouter(private val onResult: (Result) -> Unit) {
    enum class Kind { INFO, CALL, SMS, MEDIA, VOLUME, ALARM, TIMER, NOTE, MATH, APP, DEVICE,
        SETTINGS, FLASHLIGHT, BRIGHTNESS, DND, LOCK, REBOOT, POWER_OFF, WIPE, DISABLE_APP, UNKNOWN }

    data class Result(
        val kind: Kind,
        val message: String,
        val spokenResponse: String = message,
        val argument: String? = null,
        val requiresConfirmation: Boolean = false,
        internal val originalText: String = ""
    )

    private var awaiting: Result? = null

    fun route(utterance: String) {
        val text = normalize(utterance)
        if (text.isBlank()) return
        val candidate = parse(text)
        if (candidate.requiresConfirmation) {
            // Destructive actions require a separate spoken confirmation first. A matching
            // confirmation phrase only arms the UI dialog; it never executes the operation.
            if (isConfirm(text) && awaiting != null) {
                val armed = awaiting!!.copy(requiresConfirmation = true)
                awaiting = null
                onResult(armed)
            } else if (candidate.kind in destructiveKinds) {
                awaiting = candidate
                onResult(candidate.copy(message = "Say ‘confirm’ to request the on-screen confirmation: ${candidate.message}"))
            } else onResult(candidate)
            return
        }
        if (isConfirm(text)) {
            val item = awaiting
            if (item == null) onResult(Result(Kind.UNKNOWN, "There is no pending sensitive action."))
            else {
                awaiting = null
                onResult(item.copy(message = "${item.message} — on-screen confirmation required", requiresConfirmation = true))
            }
            return
        }
        onResult(candidate)
    }

    /** Call only after the user presses Confirm in the visible timed dialog. */
    fun confirm(result: Result) {
        if (result.kind !in destructiveKinds) return
        onResult(result.copy(message = "Confirmed request: ${result.message}", requiresConfirmation = false))
    }

    private fun parse(s: String): Result {
        fun result(kind: Kind, msg: String, arg: String? = null) = Result(kind, msg, msg, arg, kind in destructiveKinds, s)
        return when {
            Regex("\\b(what time|current time|tell me the time)\\b").containsMatchIn(s) -> result(Kind.INFO, "Read current time")
            Regex("\\b(what date|today's date|current date)\\b").containsMatchIn(s) -> result(Kind.INFO, "Read today's date")
            Regex("\\b(battery|battery level)\\b").containsMatchIn(s) -> result(Kind.INFO, "Read battery level")
            Regex("\\b(call|dial)\\s+(.+)$").find(s) != null -> result(Kind.CALL, "Place a call", Regex("\\b(?:call|dial)\\s+(.+)$").find(s)!!.groupValues[1])
            Regex("\\b(send|text)\\s+(.+?)\\s+(?:saying|message)\\s+(.+)$").find(s) != null -> {
                val m = Regex("\\b(?:send|text)\\s+(.+?)\\s+(?:saying|message)\\s+(.+)$").find(s)!!
                result(Kind.SMS, "Send SMS to ${m.groupValues[1]}", "${m.groupValues[1]}|${m.groupValues[2]}")
            }
            Regex("\\b(play|pause|resume|next|skip|previous)\\b").containsMatchIn(s) -> result(Kind.MEDIA, "Media command", s)
            Regex("\\b(volume)\\b.*\\b(\\d{1,3})\\s*(percent|%)?\\b").find(s) != null -> result(Kind.VOLUME, "Set volume", s)
            Regex("\\b(set|create)\\s+(an? )?alarm\\b.*").containsMatchIn(s) -> result(Kind.ALARM, "Set alarm", s)
            Regex("\\b(set|start)\\s+(an? )?timer\\b.*").containsMatchIn(s) -> result(Kind.TIMER, "Set timer", s)
            Regex("\\b(note|remember)\\s+(.+)$").find(s) != null -> result(Kind.NOTE, "Save voice note", s.substringAfter(' '))
            Regex("\\bwhat is\\s+([0-9+*/(). -]+)").find(s) != null -> result(Kind.MATH, "Calculate expression", Regex("\\bwhat is\\s+(.+)$").find(s)!!.groupValues[1])
            Regex("\\b(open|launch)\\s+(.+)$").find(s) != null -> result(Kind.APP, "Open app", Regex("\\b(?:open|launch)\\s+(.+)$").find(s)!!.groupValues[1])
            Regex("\\b(flashlight|torch)\\b").containsMatchIn(s) -> result(Kind.FLASHLIGHT, "Toggle flashlight", s)
            Regex("\\b(brightness)\\b").containsMatchIn(s) -> result(Kind.BRIGHTNESS, "Set screen brightness", s)
            Regex("\\b(do not disturb|dnd)\\b").containsMatchIn(s) -> result(Kind.DND, "Toggle Do Not Disturb", s)
            Regex("\\b(wi-fi|wifi|bluetooth|hotspot) settings\\b").containsMatchIn(s) -> result(Kind.SETTINGS, "Open connectivity settings", s)
            Regex("\\b(lock (?:the )?screen)\\b").containsMatchIn(s) -> result(Kind.LOCK, "Lock screen")
            Regex("\\b(reboot|restart) (?:the )?(?:phone|device)\\b").containsMatchIn(s) -> result(Kind.REBOOT, "Reboot device")
            Regex("\\b(power off|shut down) (?:the )?(?:phone|device)\\b").containsMatchIn(s) -> result(Kind.POWER_OFF, "Power off device")
            Regex("\\bwipe (?:the )?(?:phone|device|data)\\b").containsMatchIn(s) -> result(Kind.WIPE, "Wipe device data")
            Regex("\\bdisable app\\s+(.+)$").find(s) != null -> result(Kind.DISABLE_APP, "Disable app", s.substringAfter("disable app").trim())
            else -> Result(Kind.UNKNOWN, "I didn’t recognize that command.", "Please try a supported command.", originalText = s)
        }
    }

    private fun isConfirm(text: String) = text.matches(Regex("^(please )?confirm( it)?$"))
    private fun normalize(text: String) = text.lowercase(Locale.ROOT).trim().replace(Regex("\\s+"), " ")

    companion object {
        private val destructiveKinds = setOf(Kind.REBOOT, Kind.POWER_OFF, Kind.WIPE, Kind.DISABLE_APP)
    }
}
