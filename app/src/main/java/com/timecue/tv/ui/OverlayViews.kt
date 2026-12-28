package com.timecue.tv.ui

import android.content.Context
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import com.timecue.tv.R
import com.timecue.tv.databinding.ViewReminderBinding
import com.timecue.tv.databinding.ViewTimeUpBinding
import com.timecue.tv.parent.PinResult
import com.timecue.tv.usage.ReminderKind
import java.util.UUID

data class ReminderData(
    val kind: ReminderKind,
    val usedMs: Long,
    val limitMs: Long,
    val scheduleText: String,
    val preview: Boolean = false,
)

class ReminderView(context: Context) : FrameLayout(context) {

    private val binding = ViewReminderBinding.inflate(LayoutInflater.from(context), this)
    private var secondsLeft = COUNTDOWN_SECONDS
    private var closed = false
    private val tick = object : Runnable {
        override fun run() {
            secondsLeft--
            if (secondsLeft <= 0) close() else {
                renderCountdown()
                postDelayed(this, 1000)
            }
        }
    }

    var onClose: (() -> Unit)? = null

    init {
        setBackgroundColor(ContextCompat.getColor(context, R.color.bg_scrim))
        binding.reminderContinue.setOnClickListener { close() }
    }

    fun show(data: ReminderData) {
        binding.reminderPreviewBadge.visibility = if (data.preview) View.VISIBLE else View.GONE
        binding.reminderTitle.setText(
            when (data.kind) {
                ReminderKind.MILESTONE -> R.string.reminder_title_milestone
                ReminderKind.NEAR_END -> R.string.reminder_title_near_end
            },
        )
        binding.reminderUsage.text = context.getString(
            R.string.reminder_usage,
            Texts.duration(context, data.usedMs),
            Texts.duration(context, data.limitMs),
        )
        binding.reminderProgress.progress = progressPermille(data.usedMs, data.limitMs)
        binding.reminderSchedule.text = Texts.tomorrowWithHeading(context, data.scheduleText)
        renderCountdown()
        binding.reminderContinue.requestFocus()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postDelayed(tick, 1000)
        binding.reminderContinue.requestFocus()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) close()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun close() {
        if (closed) return
        closed = true
        removeCallbacks(tick)
        onClose?.invoke()
    }

    private fun renderCountdown() {
        binding.reminderCountdown.text =
            resources.getQuantityString(R.plurals.reminder_countdown, secondsLeft, secondsLeft)
    }

    companion object {
        const val COUNTDOWN_SECONDS = 15
    }
}

data class TimeUpData(
    val usedMs: Long,
    val limitMs: Long,
    val baseLimitMs: Long,
    val scheduleText: String,
    val preview: Boolean = false,
)

interface TimeUpHost {
    fun goHome()
    fun verifyPin(pin: String, result: (PinResult) -> Unit)
    fun grantBonus(minutes: Int, requestId: String, done: (Boolean) -> Unit)
}

class TimeUpView(context: Context) : LinearLayout(context) {

    private enum class Stage { MAIN, PIN, BONUS }

    private val binding = ViewTimeUpBinding.inflate(LayoutInflater.from(context), this)
    private var stage = Stage.MAIN
    private var host: TimeUpHost? = null
    private var grantRequestId: String? = null

    init {
        orientation = VERTICAL
        setBackgroundColor(ContextCompat.getColor(context, R.color.bg_navy))
        val h = resources.getDimensionPixelSize(R.dimen.safe_horizontal)
        val v = resources.getDimensionPixelSize(R.dimen.safe_vertical)
        setPadding(h, v, h, v)

        binding.timeupHome.setOnClickListener { host?.goHome() }
        binding.timeupGrant.setOnClickListener { enter(Stage.PIN) }
        binding.timeupPin.prompt = context.getString(R.string.timeup_pin_prompt)
        binding.timeupPin.onSubmit = ::submitPin
        binding.timeupBonus15.setOnClickListener { grant(15) }
        binding.timeupBonus30.setOnClickListener { grant(30) }
        binding.timeupBonus60.setOnClickListener { grant(60) }
        binding.timeupBonusCancel.setOnClickListener { enter(Stage.MAIN) }
    }

    fun show(data: TimeUpData, host: TimeUpHost) {
        this.host = host
        binding.timeupPreviewBadge.visibility = if (data.preview) View.VISIBLE else View.GONE
        val bonus = data.limitMs - data.baseLimitMs
        val reason = if (data.limitMs <= 0) context.getString(R.string.timeup_no_time)
        else context.getString(
            R.string.timeup_reason,
            Texts.duration(context, data.usedMs),
            Texts.duration(context, data.limitMs),
        )
        binding.timeupReason.text = if (bonus > 0) {
            context.getString(R.string.timeup_reason_with_bonus, reason, Texts.duration(context, bonus))
        } else {
            reason
        }
        binding.timeupSchedule.text = Texts.tomorrowWithHeading(context, data.scheduleText)
        enter(Stage.MAIN)
    }

    fun showMessage(text: CharSequence?) {
        binding.timeupMessage.text = text
        binding.timeupMessage.visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        binding.timeupHome.requestFocus()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) {
                if (stage == Stage.MAIN) host?.goHome() else enter(Stage.MAIN)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun enter(next: Stage) {
        stage = next
        showMessage(null)
        binding.timeupScheduleScroll.visibility = if (next == Stage.MAIN) View.VISIBLE else View.GONE
        binding.timeupActions.visibility = if (next == Stage.MAIN) View.VISIBLE else View.GONE
        binding.timeupPin.visibility = if (next == Stage.PIN) View.VISIBLE else View.GONE
        binding.timeupBonus.visibility = if (next == Stage.BONUS) View.VISIBLE else View.GONE
        when (next) {
            Stage.MAIN -> {
                grantRequestId = null
                binding.timeupHome.requestFocus()
            }
            Stage.PIN -> {
                binding.timeupPin.clear()
                binding.timeupPin.message = ""
                binding.timeupPin.focusFirstKey()
            }
            Stage.BONUS -> {
                setBonusEnabled(true)
                binding.timeupBonus15.requestFocus()
            }
        }
    }

    private fun submitPin(pin: String) {
        binding.timeupPin.message = context.getString(R.string.pin_checking)
        host?.verifyPin(pin) { result ->
            if (stage != Stage.PIN) return@verifyPin
            if (result == PinResult.Ok) {
                grantRequestId = UUID.randomUUID().toString()
                enter(Stage.BONUS)
            } else {
                binding.timeupPin.message = Texts.pin(context, result)
            }
        }
    }

    private fun grant(minutes: Int) {
        val requestId = grantRequestId ?: return
        setBonusEnabled(false)
        host?.grantBonus(minutes, requestId) { ok ->
            if (!ok) {
                enter(Stage.MAIN)
                showMessage(context.getString(R.string.timeup_grant_failed))
            }
        }
    }

    private fun setBonusEnabled(enabled: Boolean) {
        listOf(binding.timeupBonus15, binding.timeupBonus30, binding.timeupBonus60)
            .forEach { it.isEnabled = enabled }
    }
}
