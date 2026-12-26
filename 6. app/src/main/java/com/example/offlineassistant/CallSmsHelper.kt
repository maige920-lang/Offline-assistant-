package com.example.offlineassistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.telephony.SmsManager
import androidx.core.content.ContextCompat

/** Call and SMS helpers. Call/SMS permissions must be requested at runtime where applicable. */
class CallSmsHelper(private val context: Context) {
    fun dial(number: String): Result<Unit> = runCatching {
        val normalized = normalizePhone(number)
        val intent = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", normalized, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        check(intent.resolveActivity(context.packageManager) != null) { "No dialer app is available." }
        context.startActivity(intent)
    }

    /** Places a call directly; Android may still enforce role, permission, or device policy. */
    fun call(number: String): Result<Unit> = runCatching {
        check(ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED) { "Grant the Phone permission first." }
        val normalized = normalizePhone(number)
        val intent = Intent(Intent.ACTION_CALL, Uri.fromParts("tel", normalized, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun sendSms(number: String, message: String): Result<Unit> = runCatching {
        check(ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED) { "Grant the SMS permission first." }
        val normalized = normalizePhone(number)
        require(message.isNotBlank()) { "Message cannot be empty." }
        val manager = if (android.os.Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION")
            SmsManager.getDefault()
        }
        val parts = manager.divideMessage(message)
        if (parts.size > 1) manager.sendMultipartTextMessage(normalized, null, parts, null, null)
        else manager.sendTextMessage(normalized, null, message, null, null)
    }

    private fun normalizePhone(input: String): String {
        val value = input.trim()
        require(value.isNotEmpty()) { "A phone number is required." }
        require(value.matches(Regex("[+0-9(). -]{3,32}"))) { "Use a phone number, not arbitrary text." }
        return value
    }
}
