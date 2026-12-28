package com.timecue.tv.ui

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.timecue.tv.BuildConfig
import com.timecue.tv.R
import com.timecue.tv.graph
import com.timecue.tv.usage.UsageConfig
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.DayOfWeek

private val STEP_MIN = if (BuildConfig.SHORT_LIMIT_MODE) 1 else 5
private const val MAX_LIMIT_MIN = 24 * 60

class AdminActivity : ListActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHeader(getString(R.string.main_admin), getString(R.string.admin_subtitle))
        val entries = listOf(
            R.string.limits_title to LimitsActivity::class.java,
            R.string.menu_reminders to RemindersActivity::class.java,
            R.string.apps_title to AppsActivity::class.java,
            R.string.source_title to SourceActivity::class.java,
            R.string.menu_stats to StatsActivity::class.java,
            R.string.change_pin_title to ChangePinActivity::class.java,
            R.string.diag_title to DiagnosticsActivity::class.java,
        )
        for ((label, target) in entries) {
            val button = tvButton(this, getString(label)) { startActivity(Intent(this, target)) }
            list.listContainer.addSpaced(button, gapDp = 8)
        }
        list.listContainer.getChildAt(0).requestFocus()
    }
}

private fun stepperRow(
    container: LinearLayout,
    label: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    extra: (LinearLayout) -> Unit = {},
): TextView {
    val context = container.context
    val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    row.addSpaced(styledText(context, label).apply { minWidth = context.dp(220) })
    row.addSpaced(tvButton(context, context.getString(R.string.stepper_minus)) { onMinus() })
    val value = styledText(context, "", R.style.Text_Heading).apply {
        minWidth = context.dp(200)
        textAlignment = View.TEXT_ALIGNMENT_CENTER
    }
    row.addSpaced(value)
    row.addSpaced(tvButton(context, context.getString(R.string.stepper_plus)) { onPlus() })
    extra(row)
    container.addSpaced(row, gapDp = 8)
    return value
}

class LimitsActivity : ListActivity() {
    private var config = UsageConfig()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHeader(getString(R.string.limits_title), getString(R.string.limits_subtitle))
        lifecycleScope.launch {
            config = graph.settings.usageConfig.first()
            build()
        }
    }

    private fun build() {
        val container = list.listContainer
        container.removeAllViews()

        lateinit var generalValue: TextView
        val weekdayValues = mutableMapOf<DayOfWeek, TextView>()
        fun render() {
            generalValue.text = Texts.minutes(this, config.dailyLimitMin)
            for ((day, view) in weekdayValues) {
                view.text = config.weekdayLimitMin[day]?.let { Texts.minutes(this, it) }
                    ?: getString(R.string.limits_follow_general)
            }
        }
        fun change(next: UsageConfig) {
            config = next
            render()
            lifecycleScope.launch {
                graph.settings.updateUsageConfig {
                    it.copy(dailyLimitMin = next.dailyLimitMin, weekdayLimitMin = next.weekdayLimitMin)
                }
            }
        }
        fun clamp(minutes: Int) = minutes.coerceIn(0, MAX_LIMIT_MIN)

        generalValue = stepperRow(
            container, getString(R.string.limits_general),
            onMinus = { change(config.copy(dailyLimitMin = clamp(config.dailyLimitMin - STEP_MIN))) },
            onPlus = { change(config.copy(dailyLimitMin = clamp(config.dailyLimitMin + STEP_MIN))) },
        )
        for (day in DayOfWeek.entries) {
            fun step(delta: Int) {
                val current = config.weekdayLimitMin[day] ?: config.dailyLimitMin
                change(config.copy(weekdayLimitMin = config.weekdayLimitMin + (day to clamp(current + delta))))
            }
            weekdayValues[day] = stepperRow(
                container, Texts.weekday(this, day),
                onMinus = { step(-STEP_MIN) },
                onPlus = { step(STEP_MIN) },
            ) { row ->
                row.addSpaced(
                    tvButton(this, getString(R.string.limits_follow_general)) {
                        change(config.copy(weekdayLimitMin = config.weekdayLimitMin - day))
                    },
                )
            }
        }
        render()
    }
}

class RemindersActivity : ListActivity() {
    private var config = UsageConfig()
    private var newMark = 30

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHeader(getString(R.string.reminders_title), getString(R.string.reminders_subtitle))
        lifecycleScope.launch {
            config = graph.settings.usageConfig.first()
            build()
        }
        list.listActions.addSpaced(
            tvButton(this, getString(R.string.preview_reminder)) {
                startActivity(PreviewActivity.intent(this, PreviewActivity.KIND_REMINDER))
            },
        )
        list.listActions.addSpaced(
            tvButton(this, getString(R.string.preview_time_up)) {
                startActivity(PreviewActivity.intent(this, PreviewActivity.KIND_TIME_UP))
            },
        )
    }

    private fun save(next: UsageConfig, rebuild: Boolean) {
        config = next
        lifecycleScope.launch {
            graph.settings.updateUsageConfig {
                it.copy(milestonesMin = next.milestonesMin, nearEndWarningMin = next.nearEndWarningMin)
            }
        }
        if (rebuild) build()
    }

    private fun build() {
        val container = list.listContainer
        container.removeAllViews()

        lateinit var warning: TextView
        fun renderWarning() {
            warning.text = if (config.nearEndWarningMin == 0) getString(R.string.value_off)
            else Texts.minutes(this, config.nearEndWarningMin)
        }
        fun stepWarning(delta: Int) {
            save(config.copy(nearEndWarningMin = (config.nearEndWarningMin + delta).coerceIn(0, 30)), rebuild = false)
            renderWarning()
        }
        warning = stepperRow(container, getString(R.string.reminders_warning_label), { stepWarning(-1) }, { stepWarning(1) })
        renderWarning()

        container.addSpaced(styledText(this, getString(R.string.reminders_marks_heading), R.style.Text_Heading), gapDp = 24)
        if (config.milestonesMin.isEmpty()) {
            container.addSpaced(styledText(this, getString(R.string.reminders_no_marks)), gapDp = 8)
        }
        for (mark in config.milestonesMin.sorted()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val label = getString(
                if (mark >= config.dailyLimitMin) R.string.reminders_mark_inactive else R.string.reminders_mark_item,
                Texts.minutes(this, mark),
            )
            row.addSpaced(styledText(this, label).apply { minWidth = dp(420) })
            row.addSpaced(
                tvButton(this, getString(R.string.action_delete)) {
                    save(config.copy(milestonesMin = config.milestonesMin - mark), rebuild = true)
                },
            )
            container.addSpaced(row, gapDp = 8)
        }

        lateinit var markValue: TextView
        fun stepMark(delta: Int) {
            newMark = (newMark + delta).coerceIn(1, MAX_LIMIT_MIN)
            markValue.text = Texts.minutes(this, newMark)
        }
        markValue = stepperRow(container, getString(R.string.reminders_new_mark), { stepMark(-STEP_MIN) }, { stepMark(STEP_MIN) }) { row ->
            row.addSpaced(
                tvButton(this, getString(R.string.action_add)) {
                    if (newMark !in config.milestonesMin) {
                        save(config.copy(milestonesMin = (config.milestonesMin + newMark).sorted()), rebuild = true)
                    }
                },
            )
        }
        markValue.text = Texts.minutes(this, newMark)
    }
}

class AppsActivity : ListActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHeader(getString(R.string.apps_title), getString(R.string.apps_subtitle))
        lifecycleScope.launch {
            val selected = graph.settings.usageConfig.first().trackedPackages
            buildAppChecklist(list.listContainer, selected) { next ->
                lifecycleScope.launch { graph.settings.updateUsageConfig { it.copy(trackedPackages = next) } }
            }
            list.listContainer.getChildAt(0)?.requestFocus()
        }
    }
}

class StatsActivity : ListActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHeader(getString(R.string.stats_title), getString(R.string.stats_subtitle))
        list.listScroll.isFocusable = true
        list.listScroll.setBackgroundResource(R.drawable.scroll_focus_bg)
        list.listScroll.requestFocus()
        lifecycleScope.launch {
            val today = graph.clock.now().date()
            val rows = graph.database.usageDao()
                .totalsBetween(today.minusDays(6).toString(), today.toString())
                .groupBy { it.date }
            for (offset in 0L..6L) {
                val date = today.minusDays(offset)
                val apps = rows[date.toString()].orEmpty().sortedByDescending { it.totalMs }
                val lines = mutableListOf(
                    getString(
                        R.string.stats_day,
                        Texts.dayLabel(this@StatsActivity, date),
                        Texts.duration(this@StatsActivity, apps.sumOf { it.totalMs }),
                    ),
                )
                for (app in apps.filter { it.totalMs >= 60_000 }) {
                    lines += getString(
                        R.string.stats_app,
                        InstalledApps.label(this@StatsActivity, app.pkg),
                        Texts.duration(this@StatsActivity, app.totalMs),
                    )
                }
                list.listContainer.addSpaced(styledText(this@StatsActivity, lines.joinToString("\n")), gapDp = 12)
            }
        }
    }
}
