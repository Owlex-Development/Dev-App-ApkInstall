package com.owlex.apkinstall

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.util.Log

/**
 * Entry points for pairing without typing the code.
 *
 * The work is done by [AutoPairService], an accessibility service restricted to the Settings
 * app. This object switches that service on, and sends the user to the Developer options
 * screen it then takes over from.
 */
object AutoPairing {
    private const val TAG = "AutoPairing"
    private const val SERVICES = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES

    private fun component(context: Context) =
        ComponentName(context, AutoPairService::class.java)

    fun isServiceEnabled(context: Context): Boolean {
        val raw = Settings.Secure.getString(context.contentResolver, SERVICES) ?: return false
        val ours = component(context)
        return raw.split(':').any { ComponentName.unflattenFromString(it) == ours }
    }

    /**
     * Switches the service on without the user going through Accessibility settings. That is
     * only possible once ApkInstall holds WRITE_SECURE_SETTINGS, so it is how later pairings
     * go; the very first one needs the user to flip the switch once.
     */
    fun tryEnableService(context: Context): Boolean {
        if (isServiceEnabled(context)) return true
        if (!WirelessDebugging.canToggle(context)) return false

        val ours = component(context).flattenToString()
        val current = Settings.Secure.getString(context.contentResolver, SERVICES)
            ?.split(':')?.filter { it.isNotBlank() }.orEmpty()
        return runCatching {
            Settings.Secure.putString(context.contentResolver, SERVICES, (current + ours).joinToString(":"))
            Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        }.onFailure { Log.w(TAG, "Could not enable the pairing service", it) }
            .getOrDefault(false) && isServiceEnabled(context)
    }

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure { Log.w(TAG, "Could not open Accessibility settings", it) }
    }

    /**
     * Opens Developer options and tells the service to start. Wireless debugging is switched
     * on directly when the permission allows it; otherwise the service flips the switch.
     */
    suspend fun start(context: Context) {
        if (WirelessDebugging.canToggle(context)) WirelessDebugging.enable(context)

        val intent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure { Log.w(TAG, "Could not open Developer options", it) }
        AutoPairService.drive()
    }
}
