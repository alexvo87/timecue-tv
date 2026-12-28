package com.timecue.tv.ui

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.timecue.tv.R
import com.timecue.tv.databinding.ActivitySetupBinding
import com.timecue.tv.graph
import com.timecue.tv.parent.PinManager
import com.timecue.tv.parent.PinResult
import com.timecue.tv.schedule.FetchOutcome
import com.timecue.tv.schedule.FormatMode
import com.timecue.tv.schedule.ScheduleSyncWorker
import com.timecue.tv.schedule.ScheduleUrlValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SetupActivity : AppCompatActivity() {

    private enum class Step { WELCOME, ACCESSIBILITY, USAGE, PIN, APPS, SOURCE, DONE }

    private lateinit var binding: ActivitySetupBinding
    private var step = Step.WELCOME
    private var firstPin: String? = null
    private var pinPassed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySetupBinding.inflate(layoutInflater)
        setContentView(binding.root)
        savedInstanceState?.getString(KEY_STEP)?.let { step = Step.valueOf(it) }
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (step == Step.WELCOME) finishAffinity() else show(Step.entries[step.ordinal - 1])
                }
            },
        )
    }

    override fun onResume() {
        super.onResume()
        show(step)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_STEP, step.name)
    }

    private fun next(from: Step) {
        if (step == from && from != Step.DONE) show(Step.entries[from.ordinal + 1])
    }

    private fun show(requested: Step) {
        val target = if (requested > Step.PIN && !pinPassed) Step.PIN else requested
        step = target
        binding.setupStep.text = getString(R.string.setup_step, target.ordinal + 1, Step.entries.size)
        binding.setupStatus.text = ""
        binding.setupContent.removeAllViews()
        binding.setupActions.removeAllViews()
        when (target) {
            Step.WELCOME -> welcome()
            Step.ACCESSIBILITY -> permission(
                titleRes = R.string.setup_accessibility_title,
                purposeRes = R.string.permission_accessibility_purpose,
                howRes = R.string.setup_accessibility_how,
                granted = Permissions.accessibilityEnabled(this),
                settings = Permissions.accessibilitySettings(this),
                openRes = R.string.diag_open_accessibility,
                missingRes = R.string.setup_accessibility_missing,
            )
            Step.USAGE -> permission(
                titleRes = R.string.setup_usage_title,
                purposeRes = R.string.permission_usage_purpose,
                howRes = R.string.setup_usage_how,
                granted = Permissions.usageAccessGranted(this),
                settings = Permissions.usageAccessSettings(this),
                openRes = R.string.diag_open_usage,
                missingRes = R.string.permission_usage_adb_hint,
            )
            Step.PIN -> pin()
            Step.APPS -> apps()
            Step.SOURCE -> source()
            Step.DONE -> done()
        }
    }

    private fun action(labelRes: Int, focus: Boolean = false, onClick: () -> Unit) {
        val button = tvButton(this, getString(labelRes)) { onClick() }
        binding.setupActions.addSpaced(button)
        if (focus) button.requestFocus()
    }

    private fun paragraphs(vararg resIds: Int): String = resIds.joinToString("\n\n") { getString(it) }

    private fun welcome() {
        binding.setupTitle.setText(R.string.app_name)
        binding.setupBody.setText(R.string.setup_welcome_body)
        action(R.string.action_start, focus = true) { next(Step.WELCOME) }
    }

    private fun permission(
        titleRes: Int,
        purposeRes: Int,
        howRes: Int,
        granted: Boolean,
        settings: Intent?,
        openRes: Int,
        missingRes: Int,
    ) {
        val here = step
        binding.setupTitle.setText(titleRes)
        binding.setupBody.text =
            if (settings == null && !granted) paragraphs(purposeRes, missingRes) else paragraphs(purposeRes, howRes)
        binding.setupStatus.setText(if (granted) R.string.permission_granted else R.string.permission_not_granted)
        if (!granted && settings != null) action(openRes, focus = true) { startActivity(settings) }
        if (!granted) action(R.string.action_recheck) { show(step) }
        action(
            if (granted) R.string.action_continue else R.string.action_later,
            focus = granted || settings == null,
        ) { next(here) }
    }

    private fun pin() {
        binding.setupTitle.setText(R.string.setup_pin_title)
        binding.setupBody.text = paragraphs(R.string.setup_pin_body, R.string.pin_forgot_note)
        lifecycleScope.launch {
            val pad = PinPadView(this@SetupActivity)
            binding.setupContent.addSpaced(pad)
            if (graph.pinManager.hasPin()) {
                binding.setupStatus.setText(R.string.setup_pin_exists)
                pad.prompt = getString(R.string.pin_prompt_parent)
                pad.onSubmit = { entered ->
                    pad.message = getString(R.string.pin_checking)
                    lifecycleScope.launch {
                        val result = withContext(Dispatchers.Default) { graph.pinManager.verify(entered) }
                        if (result == PinResult.Ok) {
                            pinPassed = true
                            next(Step.PIN)
                        } else {
                            pad.message = Texts.pin(this@SetupActivity, result)
                        }
                    }
                }
                pad.focusFirstKey()
                return@launch
            }
            pad.prompt = getString(R.string.pin_prompt_new)
            firstPin = null
            pad.onSubmit = { entered ->
                val first = firstPin
                when {
                    first == null ->
                        if (PinManager.isValidFormat(entered)) {
                            firstPin = entered
                            pad.message = ""
                            pad.prompt = getString(R.string.pin_prompt_repeat)
                        } else {
                            pad.message = Texts.pin(this@SetupActivity, PinResult.InvalidFormat)
                        }
                    entered != first -> {
                        firstPin = null
                        pad.prompt = getString(R.string.pin_prompt_new)
                        pad.message = getString(R.string.pin_mismatch)
                    }
                    else -> lifecycleScope.launch {
                        withContext(Dispatchers.Default) { graph.pinManager.setInitial(entered) }
                        pinPassed = true
                        next(Step.PIN)
                    }
                }
            }
            pad.focusFirstKey()
        }
    }

    private fun apps() {
        binding.setupTitle.setText(R.string.apps_title)
        binding.setupBody.setText(R.string.setup_apps_body)
        lifecycleScope.launch {
            var selected = graph.settings.usageConfig.first().trackedPackages
            if (selected.isEmpty()) {
                val installed = InstalledApps.launchable(this@SetupActivity).map { it.pkg }.toSet()
                selected = InstalledApps.SUGGESTED intersect installed
            }
            buildAppChecklist(binding.setupContent, selected) { selected = it }
            action(R.string.action_continue, focus = true) {
                lifecycleScope.launch {
                    graph.settings.updateUsageConfig { it.copy(trackedPackages = selected) }
                    next(Step.APPS)
                }
            }
        }
    }

    private fun source() {
        binding.setupTitle.setText(R.string.source_title)
        binding.setupBody.text = paragraphs(R.string.source_hint, R.string.setup_source_later)
        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_DONE
            hint = getString(R.string.source_url_hint)
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            setBackgroundResource(R.drawable.scroll_focus_bg)
            val pad = dp(12)
            setPadding(pad, pad, pad, pad)
        }
        binding.setupContent.addSpaced(field)
        action(R.string.setup_source_check_save) {
            val url = field.text.toString().trim()
            val problem = ScheduleUrlValidator.problem(url)
            if (problem != null) {
                binding.setupStatus.text = Texts.urlProblem(this, problem)
                return@action
            }
            binding.setupStatus.setText(R.string.source_checking)
            lifecycleScope.launch {
                val repository = graph.scheduleRepository
                when (val outcome = repository.check(url, FormatMode.AUTO)) {
                    is FetchOutcome.Fresh -> {
                        if (step != Step.SOURCE) return@launch
                        repository.saveSource(url, FormatMode.AUTO, outcome)
                        next(Step.SOURCE)
                    }
                    is FetchOutcome.Failed -> binding.setupStatus.text = getString(
                        R.string.setup_source_retry,
                        Texts.syncError(this@SetupActivity, outcome.error),
                    )
                    FetchOutcome.NotModified -> Unit
                }
            }
        }
        action(R.string.action_skip, focus = true) { next(Step.SOURCE) }
    }

    private fun done() {
        binding.setupTitle.setText(R.string.setup_done_title)
        binding.setupBody.setText(R.string.setup_done_body)
        action(R.string.preview_reminder) {
            startActivity(PreviewActivity.intent(this, PreviewActivity.KIND_REMINDER))
        }
        action(R.string.preview_time_up) {
            startActivity(PreviewActivity.intent(this, PreviewActivity.KIND_TIME_UP))
        }
        action(R.string.diag_self_test) { DiagnosticsActivity.runSelfTest(this, binding.setupStatus) }
        action(R.string.action_finish, focus = true) {
            lifecycleScope.launch {
                graph.settings.setSetupDone()
                ScheduleSyncWorker.enqueueOnce(this@SetupActivity, onlyIfDue = true)
                finish()
            }
        }
    }

    private companion object {
        const val KEY_STEP = "step"
    }
}
