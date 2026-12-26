package com.example.offlineassistant

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build

/** Device-admin and Device Owner operations. Destructive operations are deliberately not
 * exposed as direct voice actions; call reboot only after the app's separate safety flow. */
class AdminManager(private val context: Context) {
    private val dpm = context.getSystemService(DevicePolicyManager::class.java)
    private val admin = ComponentName(context, AssistantDeviceAdminReceiver::class.java)

    fun isAdminActive(): Boolean = dpm.isAdminActive(admin)

    fun isDeviceOwner(): Boolean = dpm.isDeviceOwnerApp(context.packageName)

    fun activationIntent(): Intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
        putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
        putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
            "Enables user-approved screen locking and, only when provisioned as Device Owner, managed-device features.")
    }

    fun lockNow(): Result<Unit> = runCatching {
        check(isAdminActive()) { "Activate Device Admin first." }
        dpm.lockNow()
    }

    /** Device Owner only. This method should only be called after explicit confirmation UI. */
    fun rebootAfterConfirmation(): Result<Unit> = runCatching {
        check(isDeviceOwner()) { "This app is not Device Owner." }
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) { "Device Owner reboot requires Android 7.0+." }
        dpm.reboot(admin)
    }

    /** Device Owner only. Hiding an app can make it inaccessible; require explicit confirmation. */
    fun setApplicationHiddenAfterConfirmation(packageName: String, hidden: Boolean): Result<Boolean> =
        runCatching {
            check(isDeviceOwner()) { "This app is not Device Owner." }
            require(packageName.isNotBlank() && packageName != context.packageName) {
                "Invalid package name."
            }
            dpm.setApplicationHidden(admin, packageName, hidden)
        }
}
