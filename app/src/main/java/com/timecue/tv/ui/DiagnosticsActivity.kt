package com.timecue.tv.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.timecue.tv.R
import com.timecue.tv.graph
import com.timecue.tv.parent.PinResult
import com.timecue.tv.usage.ReminderKind
import kotlinx.coroutines.launch

class DiagnosticsActivity : ListActivity() {
    override val requiresSession = false
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHeader(getString(R.string.diag_title))
        status = styledText(this, "")
        list.listContainer.addSpaced(status)
        list.listScroll.isFocusable = true

        val a11y = tvButton(this, getString(R.string.diag_open_accessibility)) {
            Permissions.accessibilitySettings(this)?.let(::startActivity)
        }
        val usage = tvButton(this, getString(R.string.diag_open_usage)) {
            Permissions.usageAccessSettings(this)?.let(::startActivity)
        }
        usage.isEnabled = Permissions.usageAccessSettings(this) != null
        val test = tvButton(this, getString(R.string.diag_self_test)) { runSelfTest(this, status) }
        list.listActions.addSpaced(a11y)
        list.listActions.addSpaced(usage)
        list.listActions.addSpaced(test)
        a11y.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch { status.text = describe() }
    }

    private suspend fun describe(): String {
        val a11y = Permissions.accessibilityEnabled(this)
        val connected = graph.monitor.connected.value
        val usage = Permissions.usageAccessGranted(this)
        val lines = mutableListOf(
            getString(if (a11y) R.string.diag_accessibility_on else R.string.diag_accessibility_off),
            getString(if (connected) R.string.diag_service_on else R.string.diag_service_off),
            getString(if (usage) R.string.diag_usage_on else R.string.diag_usage_off),
            "",
            getString(
                when {
                    connected && usage -> R.string.diag_state_full
                    connected -> R.string.diag_state_limited
                    a11y -> R.string.diag_state_not_running
                    else -> R.string.diag_state_interrupted
                },
            ),
            "",
            getString(R.string.permission_accessibility_purpose),
            "",
            getString(R.string.permission_usage_purpose),
        )
        if (Permissions.usageAccessSettings(this) == null) {
            lines += ""
            lines += getString(R.string.permission_usage_adb_hint)
        }
        lines += ""
        lines += getString(R.string.diag_force_stop_note)
        val events = graph.database.usageDao().recentDiag(15)
        if (events.isNotEmpty()) {
            lines += ""
            lines += getString(R.string.diag_recent_events)
            for (event in events) {
                lines += getString(R.string.diag_event_line, Texts.wall(this, event.wallMs), Texts.diag(this, event.kind))
            }
        }
        return lines.joinToString("\n")
    }

    companion object {
        fun runSelfTest(activity: AppCompatActivity, result: TextView) {
            val host = activity.graph.monitor.host
            if (host == null) {
                result.setText(R.string.diag_self_test_unavailable)
                return
            }
            host.showOverlaySelfTest()
        }
    }
}

class PreviewActivity : SessionActivity() {
    override val requiresSession = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val schedule = getString(R.string.preview_schedule_sample)
        val limitMs = 120 * 60_000L
        if (intent.getStringExtra(EXTRA_KIND) == KIND_TIME_UP) {
            val view = TimeUpView(this)
            view.show(
                TimeUpData(usedMs = limitMs, limitMs = limitMs, baseLimitMs = limitMs, scheduleText = schedule, preview = true),
                object : TimeUpHost {
                    override fun goHome() = finish()

                    override fun verifyPin(pin: String, result: (PinResult) -> Unit) = result(PinResult.Ok)

                    override fun grantBonus(minutes: Int, requestId: String, done: (Boolean) -> Unit) {
                        done(true)
                        finish()
                    }
                },
            )
            setContentView(view)
        } else {
            val view = ReminderView(this)
            view.show(
                ReminderData(
                    kind = ReminderKind.MILESTONE,
                    usedMs = limitMs / 2,
                    limitMs = limitMs,
                    scheduleText = schedule,
                    preview = true,
                ),
            )
            view.onClose = { finish() }
            setContentView(view)
        }
    }

    companion object {
        const val EXTRA_KIND = "kind"
        const val KIND_REMINDER = "reminder"
        const val KIND_TIME_UP = "time_up"

        fun intent(activity: Activity, kind: String): Intent =
            Intent(activity, PreviewActivity::class.java).putExtra(EXTRA_KIND, kind)
    }
}
