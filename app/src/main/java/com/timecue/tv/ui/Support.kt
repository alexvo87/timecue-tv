package com.timecue.tv.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.appcompat.app.AppCompatActivity
import com.timecue.tv.databinding.ActivityListBinding
import com.timecue.tv.graph
import com.timecue.tv.usage.MonitorAccessibilityService
import com.timecue.tv.usage.UsageStatsSource

object Permissions {
    fun accessibilityEnabled(context: Context): Boolean {
        val expected = ComponentName(context, MonitorAccessibilityService::class.java)
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ).orEmpty()
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == expected }
    }

    fun usageAccessGranted(context: Context): Boolean = UsageStatsSource.hasAccess(context)

    fun accessibilitySettings(context: Context): Intent? = resolvable(context, Settings.ACTION_ACCESSIBILITY_SETTINGS)

    fun usageAccessSettings(context: Context): Intent? = resolvable(context, Settings.ACTION_USAGE_ACCESS_SETTINGS)

    private fun resolvable(context: Context, action: String): Intent? =
        Intent(action).takeIf { it.resolveActivity(context.packageManager) != null }

}

abstract class SessionActivity : AppCompatActivity() {
    protected open val requiresSession: Boolean = true
    private val handler = Handler(Looper.getMainLooper())
    private val idleCheck = Runnable { enforceSession() }

    override fun onStart() {
        super.onStart()
        startedCount++
    }

    override fun onResume() {
        super.onResume()
        enforceSession()
    }

    override fun onPause() {
        handler.removeCallbacks(idleCheck)
        super.onPause()
    }

    override fun onStop() {
        startedCount--
        if (startedCount == 0 && !isChangingConfigurations) graph.adminSession.close()
        super.onStop()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        graph.adminSession.touch()
        enforceSession()
    }

    private fun enforceSession() {
        handler.removeCallbacks(idleCheck)
        val session = graph.adminSession
        if (session.isValid()) {
            handler.postDelayed(idleCheck, session.remainingMs() + 500)
        } else if (requiresSession) {
            finish()
        }
    }

    private companion object {
        var startedCount = 0
    }
}

abstract class ListActivity : SessionActivity() {
    protected lateinit var list: ActivityListBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        list = ActivityListBinding.inflate(layoutInflater)
        setContentView(list.root)
    }

    protected fun setHeader(title: CharSequence, subtitle: CharSequence? = null) {
        list.listTitle.text = title
        list.listSubtitle.text = subtitle
        list.listSubtitle.visibility = if (subtitle.isNullOrEmpty()) android.view.View.GONE else android.view.View.VISIBLE
    }
}
