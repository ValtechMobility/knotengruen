package io.github.valtechmobility.knotengruen.samples.service

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Minimal launcher UI (no AndroidX): start/stop the service and ask for the notification permission. */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        val padding = (PADDING_DP * resources.displayMetrics.density).toInt()
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(padding, padding, padding, padding)
                addView(
                    TextView(context).apply {
                        text =
                            "Knotengruen runs in KnotengruenService; output goes to logcat (tag KnotengruenService)."
                    }
                )
                addView(button("Start service") { KnotengruenService.start(context) })
                addView(button("Sync flows from backend") { KnotengruenService.start(context, "sync") })
                addView(button("Stop service") { stopService(Intent(context, KnotengruenService::class.java)) })
            }
        )
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { onClick() }
    }
}

private const val PADDING_DP = 16
