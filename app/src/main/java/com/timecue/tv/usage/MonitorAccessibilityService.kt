package com.timecue.tv.usage

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import androidx.core.content.ContextCompat
import com.timecue.tv.AppGraph
import com.timecue.tv.graph
import com.timecue.tv.parent.PinResult
import com.timecue.tv.schedule.ScheduleSyncWorker
import com.timecue.tv.R
import com.timecue.tv.ui.Texts
import com.timecue.tv.ui.ReminderData
import com.timecue.tv.ui.TimeUpData
import com.timecue.tv.ui.TimeUpHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MonitorAccessibilityService : AccessibilityService(), UsageEngine.Host, TimeUpHost {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var appGraph: AppGraph
    private lateinit var overlay: OverlayController
    private lateinit var usageSource: UsageStatsSource
    private lateinit var powerManager: PowerManager
    private lateinit var audioManager: AudioManager
    private var engine: UsageEngine? = null
    private var engineScope: CoroutineScope? = null
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @Volatile
    private var dreaming = false
    private var imePackages: Set<String> = emptySet()
    private val activityCache = HashMap<String, Boolean>()

    private var overlayGeneration = 0
    private var audioFocusRequest: AudioFocusRequest? = null
    private var homeFallbackTried = false
    private var homeCheckPending = false

    private val displayReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> engine?.onDisplay(Display.OFF)
                Intent.ACTION_DREAMING_STARTED -> {
                    dreaming = true
                    engine?.onDisplay(Display.DREAMING)
                }
                Intent.ACTION_DREAMING_STOPPED, Intent.ACTION_SCREEN_ON -> {
                    dreaming = false
                    engine?.onDisplay(if (powerManager.isInteractive) Display.INTERACTIVE else Display.OFF)
                    if (intent.action == Intent.ACTION_SCREEN_ON) {
                        ScheduleSyncWorker.enqueueOnce(context, onlyIfDue = true)
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onServiceConnected() {
        super.onServiceConnected()
        appGraph = graph
        overlay = OverlayController(this)
        usageSource = UsageStatsSource(this)
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        imePackages = (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .enabledInputMethodList.map { it.packageName }.toSet()

        ContextCompat.registerReceiver(
            this,
            displayReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_DREAMING_STARTED)
                addAction(Intent.ACTION_DREAMING_STOPPED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
        engineScope = scope
        engine = UsageEngine(
            store = appGraph.usageStore,
            clock = appGraph.clock,
            configFlow = appGraph.settings.usageConfig,
            host = this,
            monitor = appGraph.monitor,
            scope = scope,
            ignoredPackages = { imePackages },
        ).also { it.start() }
        appGraph.monitor.host = this
        appGraph.monitor.connected.value = true
        ScheduleSyncWorker.enqueueOnce(this, onlyIfDue = true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val className = event.className?.toString() ?: return
        engine?.onWindowChanged(pkg, isActivity(pkg, className))
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        shutDown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutDown()
        uiScope.cancel()
        super.onDestroy()
    }

    private fun shutDown() {
        val running = engine ?: return
        engine = null
        appGraph.monitor.connected.value = false
        appGraph.monitor.host = null
        runCatching { unregisterReceiver(displayReceiver) }
        overlayGeneration++
        overlay.hide()
        releaseAudioFocus()
        val scope = engineScope
        appGraph.appScope.launch {
            running.stop()
            scope?.cancel()
        }
    }

    private fun isActivity(pkg: String, className: String): Boolean =
        activityCache.getOrPut("$pkg/$className") {
            try {
                packageManager.getActivityInfo(ComponentName(pkg, className), 0)
                true
            } catch (e: PackageManager.NameNotFoundException) {
                false
            }
        }

    override fun readDisplay(): Display {
        if (!powerManager.isInteractive) return Display.OFF
        if (dreaming) return Display.DREAMING
        val offSince = usageSource.screenOffSinceMs
        if (offSince != null && System.currentTimeMillis() - offSince in 0..USAGE_SCREEN_OFF_TRUST_MS) {
            return Display.OFF
        }
        return Display.INTERACTIVE
    }

    override fun readUsageEvidence(): ForegroundResolver.UsageEvidence? =
        usageSource.poll(System.currentTimeMillis())

    override fun hasUsageAccess(): Boolean = usageSource.hasAccess()

    override fun showReminder(effect: UsageEffect.ShowReminder) = showAfterSchedule { text ->
        val data = ReminderData(effect.kind, effect.usedMs, effect.limitMs, text)
        overlay.showReminder(data) { engine?.onReminderClosed() }
    }

    override fun showTimeUp(effect: UsageEffect.ShowTimeUp) = showAfterSchedule { text ->
        homeFallbackTried = false
        val shown = overlay.showTimeUp(
            TimeUpData(effect.usedMs, effect.limitMs, effect.baseLimitMs, text),
            this,
        )
        if (shown) stopPlayback()
        shown
    }

    override fun hideOverlay() {
        main.post {
            overlayGeneration++
            overlay.hide()
            releaseAudioFocus()
        }
    }

    override fun showOverlaySelfTest() {
        main.post {
            overlayGeneration++
            val data = ReminderData(
                kind = ReminderKind.MILESTONE,
                usedMs = 60 * MS_PER_MIN,
                limitMs = 120 * MS_PER_MIN,
                scheduleText = getString(R.string.preview_schedule_sample),
                preview = true,
            )
            overlay.showReminder(data) {}
        }
    }

    private fun showAfterSchedule(show: (String) -> Boolean) {
        main.post {
            val generation = ++overlayGeneration
            uiScope.launch {
                val text = runCatching {
                    Texts.tomorrow(
                        this@MonitorAccessibilityService,
                        appGraph.scheduleRepository.tomorrow(appGraph.clock.now().date()),
                    )
                }.getOrDefault(getString(R.string.schedule_never_loaded))
                if (generation != overlayGeneration) return@launch
                if (!show(text)) engine?.onOverlayFailed()
            }
        }
    }

    private fun stopPlayback() {
        runCatching {
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE))
            audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE))
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build(),
                )
                .build()
            audioManager.requestAudioFocus(request)
            audioFocusRequest = request
        }
    }

    private fun releaseAudioFocus() {
        audioFocusRequest?.let { runCatching { audioManager.abandonAudioFocusRequest(it) } }
        audioFocusRequest = null
    }

    override fun goHome() {
        if (homeCheckPending) return
        val accepted = performGlobalAction(GLOBAL_ACTION_HOME)
        afterHomeCheck(if (accepted) HOME_CHECK_DELAY_MS else 0) {
            if (homeFallbackTried) {
                reportHomeFailed()
                return@afterHomeCheck
            }
            homeFallbackTried = true
            runCatching {
                startActivity(
                    Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            afterHomeCheck(HOME_CHECK_DELAY_MS) { reportHomeFailed() }
        }
    }

    private fun afterHomeCheck(delayMs: Long, stillCovered: () -> Unit) {
        val generation = overlayGeneration
        homeCheckPending = true
        main.postDelayed({
            homeCheckPending = false
            if (generation == overlayGeneration && overlay.timeUpShowing) stillCovered()
        }, delayMs)
    }

    private fun reportHomeFailed() {
        overlay.showTimeUpMessage(getString(R.string.timeup_home_failed))
        appGraph.appScope.launch {
            runCatching { appGraph.usageStore.addDiag(DiagKind.HOME_FAILED, System.currentTimeMillis()) }
        }
    }

    override fun verifyPin(pin: String, result: (PinResult) -> Unit) {
        uiScope.launch {
            result(withContext(Dispatchers.Default) { appGraph.pinManager.verify(pin) })
        }
    }

    override fun grantBonus(minutes: Int, requestId: String, done: (Boolean) -> Unit) {
        uiScope.launch {
            done(engine?.grantBonus(minutes, requestId) ?: false)
        }
    }

    private companion object {
        const val HOME_CHECK_DELAY_MS = 2_000L
        const val USAGE_SCREEN_OFF_TRUST_MS = 10_000L
    }
}
