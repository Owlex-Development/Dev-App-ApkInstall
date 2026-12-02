package com.owlex.apkinstall

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.view.MenuItem
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shows the whole log and copies all of it. */
class LogActivity : AppCompatActivity() {

    private lateinit var logText: TextView
    private lateinit var scroll: ScrollView
    private lateinit var copyButton: Button
    private lateinit var refreshButton: Button
    private lateinit var clearButton: Button

    /** The complete report, kept so "Copy all" copies what is on screen and more, not a slice. */
    private var fullReport: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_log)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = "Log"

        logText = findViewById(R.id.logText)
        scroll = findViewById(R.id.logScroll)
        copyButton = findViewById(R.id.copyButton)
        refreshButton = findViewById(R.id.refreshButton)
        clearButton = findViewById(R.id.clearButton)

        copyButton.setOnClickListener { copyAll() }
        refreshButton.setOnClickListener { load() }
        clearButton.setOnClickListener {
            AppLog.clear()
            load()
        }
        load()
    }

    private fun load() {
        logText.text = "Loading…"
        lifecycleScope.launch {
            val report = withContext(Dispatchers.IO) { AppLog.buildReport(this@LogActivity) }
            fullReport = report
            // A very long text makes the view slow, so only the end is drawn; copying takes it all.
            logText.text = if (report.length > SHOWN_CHARS) {
                "… (showing the last ${SHOWN_CHARS / 1000}k characters; \"Copy all\" copies everything)\n" +
                    report.takeLast(SHOWN_CHARS)
            } else {
                report
            }
            scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
        }
    }

    private fun copyAll() {
        val clipboard = getSystemService(ClipboardManager::class.java)
        val lines = fullReport.count { it == '\n' }
        try {
            clipboard.setPrimaryClip(ClipData.newPlainText("ApkInstall log", fullReport))
            Toast.makeText(this, "Copied $lines lines", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            // The clipboard has a size limit; the newest part is the one that matters.
            AppLog.w(TAG, "Full log was too large for the clipboard", e)
            clipboard.setPrimaryClip(ClipData.newPlainText("ApkInstall log", fullReport.takeLast(FALLBACK_CHARS)))
            Toast.makeText(this, "Too large: copied the last part", Toast.LENGTH_LONG).show()
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    companion object {
        private const val TAG = "LogActivity"
        private const val SHOWN_CHARS = 200_000
        private const val FALLBACK_CHARS = 400_000
    }
}
