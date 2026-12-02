package com.owlex.apkinstall

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Pairs wireless debugging without typing the code, by reading it out of the system dialog.
 *
 * From Developer options it opens "Wireless debugging", switches it on if it is off (and
 * accepts the "allow on this network" prompt), opens "Pair device with pairing code", reads
 * the code and port, pairs, and brings the app back. The idea and the approach come from
 * Shizuku's pairing accessibility service (see NOTICE).
 *
 * It is declared for the Settings app only, and every window it walks is checked again, so it
 * never reads anything else on screen. It switches itself off as soon as pairing succeeds.
 */
class AutoPairService : AccessibilityService() {

    private data class PairingDialog(val code: String, val port: Int?)

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var pairing = false
    private var paired = false
    private var lastAttempt: String? = null
    private var readsLeft = 0
    private var driveAttempts = 0
    private var driveDone = false
    private var wirelessOpened = false
    private var lastClickTarget: String? = null
    private var lastClickAt = 0L
    private var lastDialogShape: String = ""

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        resetDrive()
        paired = false
        // A start requested before the system bound the service is picked up here.
        if (driveRequested) handler.postDelayed(driveAgain, DRIVE_INITIAL_DELAY_MS)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (pairing || paired || event == null) return
        if (!isSettings(event.packageName?.toString())) return

        if (!driveDone && driveRequested) {
            handler.removeCallbacks(driveAgain)
            handler.postDelayed(driveAgain, DRIVE_EVENT_DELAY_MS)
        }
        // The dialog's code can show up a moment after the event that opened it.
        handler.removeCallbacks(readAgain)
        readsLeft = READ_ATTEMPTS
        readAgain.run()
    }

    private val readAgain = object : Runnable {
        override fun run() {
            if (pairing || paired) return
            val dialog = readPairingDialog()
            if (dialog != null) {
                val signature = "${dialog.code}:${dialog.port}"
                if (signature != lastAttempt) {
                    lastAttempt = signature
                    pair(dialog)
                }
                return
            }
            if (readsLeft-- > 0) handler.postDelayed(this, READ_INTERVAL_MS)
        }
    }

    /** Takes the taps between Developer options and the pairing dialog. */
    private val driveAgain = object : Runnable {
        override fun run() {
            if (pairing || paired || driveDone) return
            if (readPairingDialog() != null) {
                driveDone = true
                return
            }

            val root = settingsRoot()
            if (root == null) {
                if (driveAttempts % 5 == 0) AppLog.i(TAG, "Attempt $driveAttempts: no Settings window visible")
            } else {
                val pairTexts = SettingsStrings.pairWithCode(this@AutoPairService)
                val pairRow = findText(root, pairTexts) ?: findLoose(root, pairTexts)
                if (pairRow == null && driveAttempts % 5 == 0) {
                    val texts = mutableListOf<String>()
                    collectText(root, texts)
                    AppLog.i(TAG, "Attempt $driveAttempts (wirelessOpened=$wirelessOpened) screen: " +
                        texts.joinToString(" | ") { maskDigits(it) }.take(700))
                }
                when {
                    pairRow != null -> if (clickRow(pairRow, "pair")) {
                        driveDone = true
                        return
                    }
                    wirelessOpened -> {
                        // On the Wireless debugging page without a pair row: wireless debugging is
                        // off, its "allow on this network" prompt is up, or the row is off screen.
                        if (!acceptNetworkPrompt(root)) {
                            switchOnWirelessDebugging(root)
                            scrollPage(root)
                        }
                    }
                    else -> {
                        val row = findText(root, SettingsStrings.wirelessDebugging(this@AutoPairService))
                        // The title's clickable parent is the left part of the row; the switch is a
                        // sibling, so this opens the page instead of toggling it.
                        if (row != null && clickRow(row, "wireless")) wirelessOpened = true
                    }
                }
            }

            if (++driveAttempts < DRIVE_ATTEMPTS) {
                handler.postDelayed(this, DRIVE_INTERVAL_MS)
            } else {
                AppLog.w(TAG, "No pairing row found in Settings after $DRIVE_ATTEMPTS attempts")
                toast(getString(R.string.auto_pair_not_found))
                driveRequested = false
            }
        }
    }

    /** Clicks "Allow" on the "Allow wireless debugging on this network?" dialog, if it is up. */
    private fun acceptNetworkPrompt(root: AccessibilityNodeInfo): Boolean {
        val button = findById(root, "android:id/button1") ?: return false
        val texts = mutableListOf<String>()
        collectText(root, texts)
        val mentionsWireless = SettingsStrings.wirelessDebugging(this).any { phrase ->
            texts.any { it.contains(phrase, ignoreCase = true) }
        }
        if (!mentionsWireless) return false
        return clickRow(button, "allow")
    }

    /** Turns the page's main switch on when it is off. */
    private fun switchOnWirelessDebugging(root: AccessibilityNodeInfo) {
        val toggle = findNode(root) { it.isCheckable && it.isVisibleToUser && !it.isChecked } ?: return
        clickRow(toggle, "switch")
    }

    private fun settingsRoot(): AccessibilityNodeInfo? {
        for (window in runCatching { windows }.getOrNull().orEmpty()) {
            val root = window?.root ?: continue
            if (isSettings(root.packageName?.toString())) return root
        }
        return null
    }

    private fun findText(node: AccessibilityNodeInfo, texts: Set<String>): AccessibilityNodeInfo? =
        findNode(node) { it.text?.toString() in texts && it.isVisibleToUser }

    /** Same as [findText] but tolerant of extra words or case, for vendor-reworded rows. */
    private fun findLoose(node: AccessibilityNodeInfo, texts: Set<String>): AccessibilityNodeInfo? =
        findNode(node) { n ->
            val t = n.text?.toString()
            t != null && n.isVisibleToUser && texts.any { t.contains(it, ignoreCase = true) }
        }

    /** Scrolls the page one step, forward first and back when it is already at the end. */
    private fun scrollPage(root: AccessibilityNodeInfo) {
        val list = findNode(root) { it.isScrollable } ?: return
        val moved = list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        if (!moved) list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
    }

    private fun findById(node: AccessibilityNodeInfo, id: String): AccessibilityNodeInfo? =
        findNode(node) { it.viewIdResourceName == id && it.isVisibleToUser }

    private fun findNode(
        node: AccessibilityNodeInfo,
        match: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (match(node)) return node
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            findNode(child, match)?.let { return it }
        }
        return null
    }

    private fun clickRow(node: AccessibilityNodeInfo, target: String): Boolean {
        val now = System.currentTimeMillis()
        if (target == lastClickTarget && now - lastClickAt < CLICK_DEBOUNCE_MS) return false

        var clickable: AccessibilityNodeInfo? = node
        while (clickable != null && !clickable.isClickable) clickable = clickable.parent
        val clicked = runCatching {
            clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }.getOrDefault(false)
        if (clicked) {
            lastClickTarget = target
            lastClickAt = now
        }
        return clicked
    }

    private fun readPairingDialog(): PairingDialog? {
        val roots = runCatching { windows }.getOrNull().orEmpty().mapNotNull { window ->
            window?.root?.takeIf { isSettings(it.packageName?.toString()) }
        }
        for (root in roots) {
            val texts = mutableListOf<String>()
            collectText(root, texts)
            parsePairingDialog(texts)?.let { return it }
        }
        // Some skins draw the code in a popup next to the page that carries the title.
        if (roots.size > 1) {
            val texts = mutableListOf<String>()
            roots.forEach { collectText(it, texts) }
            parsePairingDialog(texts)?.let { return it }
        }
        return null
    }

    private fun parsePairingDialog(texts: List<String>): PairingDialog? {
        // The dialog itself, not the Wireless debugging page behind it, which shows another port.
        val titles = SettingsStrings.pairingDialog(this)
        if (texts.none { text -> titles.any { text.contains(it, ignoreCase = true) } }) return null

        val code = texts.firstNotNullOfOrNull { exactCode(it) }
            ?: texts.firstNotNullOfOrNull { pairingCode(it) }
            ?: return null
        lastDialogShape = texts.joinToString(" | ") { maskDigits(it) }
        val port = texts.asSequence()
            .mapNotNull { HOST_PORT_REGEX.find(it) }
            .firstOrNull()?.groupValues?.get(2)?.toIntOrNull()
        return PairingDialog(code, port)
    }

    private fun collectText(node: AccessibilityNodeInfo, out: MutableList<String>) {
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        for (index in 0 until node.childCount) node.getChild(index)?.let { collectText(it, out) }
    }

    /** A node whose whole text is the code, which is how the dialog draws it. */
    private fun exactCode(text: String): String? =
        EXACT_CODE_REGEX.matchEntire(text.trim())?.let { it.groupValues[1] + it.groupValues[2] }

    /** The dialog's layout with every digit hidden, so the log shows its shape and not the code. */
    private fun maskDigits(text: String): String = text.replace(Regex("""\d"""), "#")

    private fun pairingCode(text: String): String? {
        CODE_REGEX.find(text)?.let { return it.value }
        SPACED_CODE_REGEX.find(text)?.let { return it.groupValues[1] + it.groupValues[2] }
        return null
    }

    private fun pair(dialog: PairingDialog) {
        pairing = true
        AppLog.i(TAG, "Pairing dialog read; shape: $lastDialogShape; port in dialog: ${dialog.port}")
        scope.launch {
            // Android 17's dialog does not print the address, so the port is looked up the way
            // the notification flow does it.
            val port = dialog.port ?: discoverPairingPort()
            AppLog.i(TAG, "Pairing with port $port (${if (dialog.port != null) "from the dialog" else "from mDNS"})")
            if (port == null) {
                fail(getString(R.string.auto_pair_no_port))
                return@launch
            }
            AdbInstaller.pair(this@AutoPairService, dialog.code, port)
                .onSuccess { onPaired() }
                .onFailure { fail(it.message ?: getString(R.string.auto_pair_failed)) }
        }
    }

    private suspend fun discoverPairingPort(): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return withTimeoutOrNull(DISCOVERY_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                lateinit var mdns: AdbMdns
                mdns = AdbMdns(this@AutoPairService, AdbMdns.TLS_PAIRING) { port ->
                    if (port > 0 && continuation.isActive) {
                        mdns.stop()
                        continuation.resume(port)
                    }
                }
                continuation.invokeOnCancellation { mdns.stop() }
                mdns.start()
            }
        }
    }

    private fun onPaired() {
        paired = true
        pairing = false
        driveRequested = false
        runCatching { stopService(Intent(this, PairingInputService::class.java)) }
        toast(getString(R.string.auto_pair_done))

        // Back to the app, whose resume re-checks the connection and picks up the rest.
        val intent = Intent(this, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        )
        runCatching { startActivity(intent) }
            .onFailure { AppLog.w(TAG, "Could not bring the app back", it) }

        // Nothing left to read or tap in Settings.
        disableSelf()
    }

    private fun fail(message: String) {
        pairing = false
        AppLog.w(TAG, "Auto pairing failed: $message")
        toast(message)
    }

    private fun toast(message: String) {
        handler.post { Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show() }
    }

    private fun resetDrive() {
        driveDone = false
        wirelessOpened = false
        driveAttempts = 0
        lastClickTarget = null
        lastAttempt = null
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        handler.removeCallbacksAndMessages(null)
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        return super.onUnbind(intent)
    }

    companion object {
        private const val TAG = "AutoPairService"

        private const val READ_ATTEMPTS = 15
        private const val READ_INTERVAL_MS = 400L
        private const val DRIVE_INITIAL_DELAY_MS = 800L
        private const val DRIVE_INTERVAL_MS = 700L
        private const val DRIVE_EVENT_DELAY_MS = 350L
        private const val DRIVE_ATTEMPTS = 25
        private const val CLICK_DEBOUNCE_MS = 1_500L
        private const val DISCOVERY_TIMEOUT_MS = 8_000L

        private val CODE_REGEX = Regex("""(?<!\d)\d{6}(?!\d)""")
        private val EXACT_CODE_REGEX = Regex("""(\d{3})[ -]?(\d{3})""")
        private val SPACED_CODE_REGEX = Regex("""(?<!\d)(\d{3})[ -]?(\d{3})(?!\d)""")
        private val HOST_PORT_REGEX = Regex("""(\d{1,3}(?:\.\d{1,3}){3})\s*:\s*(\d{2,5})""")

        @Volatile
        private var instance: AutoPairService? = null

        /** Set when the app asked for a run, so a service that binds later still takes it. */
        @Volatile
        private var driveRequested = false

        /** Only the Settings app is ever looked at. */
        private fun isSettings(packageName: String?): Boolean =
            packageName?.contains("settings", ignoreCase = true) == true

        /** Asks the service to walk Settings now, whether or not it was already connected. */
        fun drive() {
            driveRequested = true
            val service = instance ?: return
            service.resetDrive()
            service.paired = false
            service.handler.removeCallbacks(service.driveAgain)
            service.handler.postDelayed(service.driveAgain, DRIVE_INITIAL_DELAY_MS)
        }
    }
}
