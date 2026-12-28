package com.timecue.tv.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.timecue.tv.R
import com.timecue.tv.databinding.ActivityMainBinding
import com.timecue.tv.graph
import com.timecue.tv.schedule.ScheduleSyncWorker
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.mainAdmin.setOnClickListener {
            lifecycleScope.launch {
                val next = if (graph.pinManager.hasPin()) PinActivity::class.java else SetupActivity::class.java
                startActivity(Intent(this@MainActivity, next))
            }
        }
        binding.mainSetup.setOnClickListener {
            startActivity(Intent(this, DiagnosticsActivity::class.java))
        }
        binding.mainAdmin.requestFocus()

        lifecycleScope.launch {
            if (!graph.settings.setupDone.first()) {
                startActivity(Intent(this@MainActivity, SetupActivity::class.java))
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                var beat = 0
                while (true) {
                    renderUsage()
                    if (beat++ % SCHEDULE_EVERY_BEATS == 0) renderSchedule()
                    delay(1000)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        ScheduleSyncWorker.enqueueOnce(this, onlyIfDue = true)
    }

    private suspend fun renderUsage() {
        val usage = graph.todayUsage()
        val used = Texts.duration(this, usage.usedMs)
        val limit = Texts.duration(this, usage.limitMs)
        binding.mainUsed.text = getString(R.string.main_used, used)
        binding.mainRemaining.text = getString(R.string.main_remaining, Texts.duration(this, usage.remainingMs))
        binding.mainProgress.progress = progressPermille(usage.usedMs, usage.limitMs)
        binding.mainProgressText.text =
            if (usage.bonusMs > 0) getString(R.string.main_progress_bonus, used, limit, Texts.duration(this, usage.bonusMs))
            else getString(R.string.main_progress, used, limit)
        binding.mainBreakdown.text = usage.usedMsByPkg.entries
            .filter { it.value >= 60_000 }
            .sortedByDescending { it.value }
            .joinToString(getString(R.string.list_separator_dot)) {
                getString(R.string.app_usage_item, InstalledApps.label(this, it.key), Texts.duration(this, it.value))
            }

        val monitor = graph.monitor
        val tracked = graph.settings.usageConfig.first().trackedPackages
        binding.mainMonitorStatus.text = when {
            !monitor.connected.value -> getString(R.string.monitor_interrupted)
            tracked.isEmpty() -> getString(R.string.monitor_no_apps)
            !monitor.usageAccess.value -> getString(R.string.monitor_limited)
            else -> resources.getQuantityString(R.plurals.monitor_active, tracked.size, tracked.size)
        }
    }

    private suspend fun renderSchedule() {
        val today = graph.clock.now().date()
        binding.mainSchedule.text = Texts.tomorrow(this, graph.scheduleRepository.tomorrow(today))
    }

    private companion object {
        const val SCHEDULE_EVERY_BEATS = 15
    }
}
