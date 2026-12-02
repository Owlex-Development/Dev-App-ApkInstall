package com.owlex.apkinstall

import android.content.Context

/**
 * The texts the system Settings app uses for the rows and dialogs the auto-pairing service
 * has to recognise.
 *
 * The English wording is always accepted. On top of it the strings are read from the Settings
 * app's own resources, by name, so the match follows the device language instead of failing on
 * anything that is not English. A name an OEM build does not have is simply skipped.
 */
internal object SettingsStrings {
    private const val SETTINGS_PACKAGE = "com.android.settings"

    /** The Wireless debugging row in Developer options, and the title of its page. */
    fun wirelessDebugging(context: Context): Set<String> =
        collect(context, "adb_wireless_settings", "Wireless debugging")

    /** The row on the Wireless debugging page that opens the pairing-code dialog. */
    fun pairWithCode(context: Context): Set<String> =
        collect(context, "adb_pair_method_code_title", "Pair device with pairing code")

    /** Words in the pairing dialog's title, used to tell it apart from the page behind it. */
    fun pairingDialog(context: Context): Set<String> =
        collect(context, "adb_pairing_device_dialog_title", "Pair with device", "Pairing code")

    private fun collect(context: Context, name: String, vararg english: String): Set<String> {
        val out = english.toMutableSet()
        runCatching {
            val resources = context.packageManager.getResourcesForApplication(SETTINGS_PACKAGE)
            val id = resources.getIdentifier(name, "string", SETTINGS_PACKAGE)
            if (id != 0) resources.getString(id).takeIf { it.isNotBlank() }?.let { out.add(it) }
        }
        return out
    }
}
