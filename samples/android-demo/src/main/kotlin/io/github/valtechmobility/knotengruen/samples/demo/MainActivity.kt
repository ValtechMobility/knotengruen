package io.github.valtechmobility.knotengruen.samples.demo

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.WebView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Minimal UI (no AndroidX): the editor in a WebView, plus "open in browser" and "stop". No `Dispatchers.Main` (that
 * needs kotlinx-coroutines-android): the URL is awaited on a background dispatcher and handed over with runOnUiThread.
 */
class MainActivity : Activity() {
    private val scope = CoroutineScope(Dispatchers.Default)
    private lateinit var webView: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        EditorService.start(this)
        val status = TextView(this).apply { text = "Starting Knotengruen…" }
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true // the editor keeps its state in localStorage
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val weighted = { LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
            addView(button("Open in browser") { openInBrowser() }, weighted())
            addView(
                button("Stop") {
                    stopService(Intent(context, EditorService::class.java))
                    finish()
                },
                weighted()
            )
        }
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(status)
                addView(bar)
                addView(webView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            }
        )
        if (savedInstanceState != null) webView.restoreState(savedInstanceState)
        scope.launch {
            val url = EditorService.editorUrl.filterNotNull().first()
            runOnUiThread {
                status.text = url
                if (savedInstanceState == null && !isDestroyed) webView.loadUrl(url)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onDestroy() {
        scope.cancel()
        webView.destroy()
        super.onDestroy()
    }

    private fun openInBrowser() {
        val url = EditorService.editorUrl.value ?: return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "No browser installed", Toast.LENGTH_SHORT).show()
        }
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { onClick() }
    }
}
