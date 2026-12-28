package com.timecue.tv.ui

import android.os.Bundle
import android.widget.Button
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import com.timecue.tv.R
import com.timecue.tv.databinding.ActivitySourceBinding
import com.timecue.tv.graph
import com.timecue.tv.schedule.FetchOutcome
import com.timecue.tv.schedule.FormatMode
import com.timecue.tv.schedule.ScheduleSyncWorker
import com.timecue.tv.schedule.ScheduleUrlValidator
import com.timecue.tv.schedule.SyncReport
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class SourceActivity : SessionActivity() {

    private lateinit var binding: ActivitySourceBinding
    private var mode = FormatMode.AUTO
    private val formatButtons = mutableMapOf<FormatMode, Button>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySourceBinding.inflate(layoutInflater)
        setContentView(binding.root)

        for (option in FormatMode.entries) {
            val button = tvButton(this, getString(option.labelRes)) {
                mode = option
                renderFormats()
            }
            formatButtons[option] = button
            binding.sourceFormats.addSpaced(button)
        }
        binding.sourceUrl.doAfterTextChanged { onUserInteraction() }
        binding.sourceCheck.setOnClickListener { check() }
        binding.sourceSave.setOnClickListener { save() }
        binding.sourceSync.setOnClickListener { sync() }
        binding.sourceCheck.requestFocus()

        lifecycleScope.launch {
            val source = graph.settings.sourceConfig.first()
            binding.sourceUrl.setText(source.url)
            mode = source.mode
            renderFormats()
            showSaved()
        }
    }

    private fun renderFormats() {
        for ((option, button) in formatButtons) {
            button.text = getString(
                if (option == mode) R.string.source_format_selected else R.string.source_format_unselected,
                getString(option.labelRes),
            )
        }
    }

    private fun url(): String = binding.sourceUrl.text.toString().trim()

    private fun busy(working: Boolean, text: String? = null) {
        listOf(binding.sourceCheck, binding.sourceSave, binding.sourceSync).forEach { it.isEnabled = !working }
        if (text != null) binding.sourceInfo.text = text
    }

    private fun check() {
        ScheduleUrlValidator.problem(url())?.let {
            binding.sourceInfo.text = Texts.urlProblem(this, it)
            return
        }
        busy(true, getString(R.string.source_checking))
        lifecycleScope.launch {
            val outcome = graph.scheduleRepository.check(url(), mode)
            busy(false, getString(R.string.source_check_result, describe(outcome)))
        }
    }

    private fun save() {
        val url = url()
        if (url.isEmpty()) {
            lifecycleScope.launch {
                graph.scheduleRepository.saveSource("", mode, null)
                showSaved(getString(R.string.source_cleared))
            }
            return
        }
        ScheduleUrlValidator.problem(url)?.let {
            binding.sourceInfo.text = Texts.urlProblem(this, it)
            return
        }
        busy(true, getString(R.string.source_checking_before_save))
        lifecycleScope.launch {
            val outcome = graph.scheduleRepository.check(url, mode)
            if (outcome is FetchOutcome.Fresh) {
                graph.scheduleRepository.saveSource(url, mode, outcome)
                busy(false)
                showSaved(getString(R.string.source_saved_loaded))
                return@launch
            }
            val problem = describe(outcome)
            busy(false, getString(R.string.source_unusable, problem))
            AlertDialog.Builder(this@SourceActivity)
                .setTitle(R.string.source_unusable_title)
                .setMessage(getString(R.string.source_save_anyway_message, problem))
                .setPositiveButton(R.string.source_save_anyway) { _, _ ->
                    lifecycleScope.launch {
                        graph.scheduleRepository.saveSource(url, mode, null)
                        ScheduleSyncWorker.enqueueOnce(this@SourceActivity, onlyIfDue = false)
                        showSaved(getString(R.string.source_saved_no_cache))
                    }
                }
                .setNegativeButton(R.string.action_cancel, null)
                .show()
        }
    }

    private fun sync() {
        busy(true, getString(R.string.source_syncing))
        lifecycleScope.launch {
            val text = when (val report = graph.scheduleRepository.sync(manual = true)) {
                SyncReport.NotConfigured -> getString(R.string.sync_not_configured)
                is SyncReport.Updated ->
                    resources.getQuantityString(R.plurals.sync_updated, report.dayCount, report.dayCount)
                SyncReport.Unchanged -> getString(R.string.sync_unchanged)
                is SyncReport.Failed -> {
                    val error = Texts.syncError(this@SourceActivity, report.error)
                    if (report.hasCache) getString(R.string.sync_failed_keeping_cache, error) else error
                }
                SyncReport.Waiting -> getString(R.string.sync_waiting)
                SyncReport.Superseded -> getString(R.string.sync_superseded)
            }
            busy(false)
            showSaved(text)
        }
    }

    private fun describe(outcome: FetchOutcome): String = when (outcome) {
        is FetchOutcome.Fresh -> {
            val days = outcome.schedule.days.size
            listOfNotNull(
                getString(
                    R.string.source_valid,
                    outcome.format.name,
                    resources.getQuantityString(R.plurals.day_count, days, days),
                ),
                outcome.schedule.updatedAt?.let { getString(R.string.source_updated_at, it) },
                getString(R.string.source_valid_empty).takeIf { days == 0 },
            ).joinToString("\n")
        }
        FetchOutcome.NotModified -> getString(R.string.sync_unchanged)
        is FetchOutcome.Failed -> Texts.syncError(this, outcome.error)
    }

    private suspend fun showSaved(headline: String? = null) {
        val repository = graph.scheduleRepository
        val source = graph.settings.sourceConfig.first()
        val cache = repository.cacheMeta()
        val status = repository.status()
        val lines = mutableListOf<String>()
        if (headline != null) {
            lines += headline
            lines += ""
        }
        if (!source.configured) {
            lines += getString(R.string.schedule_not_configured)
        } else {
            lines += getString(R.string.source_info_url, source.url)
            lines += getString(R.string.source_info_mode, getString(source.mode.labelRes))
            if (cache == null) {
                lines += getString(R.string.source_info_no_cache)
            } else {
                lines += getString(R.string.source_info_format, cache.format.name)
                lines += getString(
                    R.string.source_info_days,
                    resources.getQuantityString(R.plurals.day_count, cache.dayCount, cache.dayCount),
                )
                lines += getString(R.string.source_info_fetched, Texts.wall(this, cache.fetchedWallMs))
                cache.updatedAt?.let { lines += getString(R.string.source_updated_at, it) }
            }
            lines += getString(R.string.source_info_checked, Texts.wall(this, status?.lastCheckWallMs))
            status?.error?.let {
                lines += getString(R.string.source_info_error, Texts.syncError(this, it))
                if (cache != null) lines += getString(R.string.source_info_showing_cache)
            }
        }
        binding.sourceInfo.text = lines.joinToString("\n")
    }
}
