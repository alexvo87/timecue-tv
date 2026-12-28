package com.timecue.tv.usage

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.util.UUID

data class TodayUsage(
    val date: LocalDate,
    val usedMsByPkg: Map<String, Long>,
    val baseLimitMs: Long,
    val bonusMs: Long,
) {
    val usedMs: Long get() = usedMsByPkg.values.sum()
    val limitMs: Long get() = baseLimitMs + bonusMs
    val remainingMs: Long get() = (limitMs - usedMs).coerceAtLeast(0)
}

class MonitorState {
    val live = MutableStateFlow<TodayUsage?>(null)
    val connected = MutableStateFlow(false)
    val usageAccess = MutableStateFlow(false)

    @Volatile
    var host: UsageEngine.Host? = null
}

class UsageEngine(
    private val store: UsageStore,
    private val clock: Clock,
    private val configFlow: Flow<UsageConfig>,
    private val host: Host,
    private val monitor: MonitorState,
    private val scope: CoroutineScope,
    ignoredPackages: () -> Set<String> = { emptySet() },
) {
    interface Host {
        fun showReminder(effect: UsageEffect.ShowReminder)
        fun showTimeUp(effect: UsageEffect.ShowTimeUp)
        fun hideOverlay()

        fun readDisplay(): Display

        fun readUsageEvidence(): ForegroundResolver.UsageEvidence?
        fun hasUsageAccess(): Boolean

        fun showOverlaySelfTest()
    }

    private sealed interface Input {
        data class Window(val pkg: String, val isActivity: Boolean) : Input
        data class DisplayNow(val display: Display) : Input
        data object Tick : Input
        data object Poll : Input
        data class Config(val config: UsageConfig) : Input
        data class Bonus(val minutes: Int, val requestId: String, val done: CompletableDeferred<Boolean>) : Input
        data object ReminderClosed : Input
        data object OverlayFailed : Input
        data class Stop(val done: CompletableDeferred<Unit>) : Input
    }

    private val reducer = UsageReducer { UUID.randomUUID().toString() }
    private val resolver = ForegroundResolver(ignoredPackages)
    private val inputs = Channel<Input>(Channel.UNLIMITED)
    private var job: Job? = null
    private lateinit var state: EngineState

    @Volatile
    var snapshot: EngineState? = null
        private set

    fun start() {
        job = scope.launch {
            val config = configFlow.first()
            val at = clock.now()
            val day = loadDay(at.date())
            monitor.usageAccess.value = host.hasUsageAccess()
            if (!monitor.usageAccess.value) diag(DiagKind.USAGE_ACCESS_MISSING)
            diag(DiagKind.SERVICE_CONNECTED)
            runCatching { store.prune(at.date()) }
            val foreground = resolver.onUsageEvidence(host.readUsageEvidence())
            apply(reducer.start(config, day, host.readDisplay(), foreground, at))

            launch { configFlow.collect { inputs.send(Input.Config(it)) } }
            launch {
                var beat = 0
                while (isActive) {
                    delay(TICK_MS)
                    inputs.send(if (++beat % POLL_EVERY_TICKS == 0) Input.Poll else Input.Tick)
                }
            }
            for (input in inputs) {
                handle(input)
                if (input is Input.Stop) break
            }
        }
    }

    fun onWindowChanged(pkg: String, isActivity: Boolean) {
        inputs.trySend(Input.Window(pkg, isActivity))
    }

    fun onDisplay(display: Display) {
        inputs.trySend(Input.DisplayNow(display))
    }

    fun onReminderClosed() {
        inputs.trySend(Input.ReminderClosed)
    }

    fun onOverlayFailed() {
        inputs.trySend(Input.OverlayFailed)
    }

    suspend fun grantBonus(minutes: Int, requestId: String): Boolean {
        val done = CompletableDeferred<Boolean>()
        inputs.send(Input.Bonus(minutes, requestId, done))
        return done.await()
    }

    suspend fun stop() {
        val done = CompletableDeferred<Unit>()
        if (inputs.trySend(Input.Stop(done)).isSuccess) withTimeoutOrNull(STOP_TIMEOUT_MS) { done.await() }
        job?.cancel()
        monitor.live.value = null
    }

    private suspend fun handle(input: Input) {
        when (input) {
            is Input.Window -> {
                val at = clock.now()
                if (input.isActivity && state.display == Display.DREAMING) {
                    dispatch { UsageEvent.DisplayChanged(host.readDisplay(), it) }
                }
                val before = resolver.current
                val now = resolver.onWindowChanged(input.pkg, input.isActivity, at.wallMs)
                if (now != before || now != state.foreground) dispatch { UsageEvent.Foreground(now, it) }
            }
            is Input.DisplayNow -> {
                dispatch { UsageEvent.DisplayChanged(input.display, it) }
                if (input.display == Display.INTERACTIVE) reconcile()
            }
            Input.Tick -> if (state.display == Display.INTERACTIVE) dispatch { UsageEvent.Tick(it) }
            Input.Poll -> reconcile()
            is Input.Config -> dispatch { UsageEvent.ConfigChanged(input.config, it) }
            is Input.Bonus -> {
                val ok = runCatching {
                    val at = clock.now()
                    val total = store.grantBonus(at.date(), input.requestId, input.minutes, at.wallMs)
                    dispatch { UsageEvent.BonusApplied(total, it) }
                }.isSuccess
                input.done.complete(ok)
            }
            Input.ReminderClosed -> dispatch { UsageEvent.ReminderClosed(it) }
            Input.OverlayFailed -> dispatch { UsageEvent.OverlayFailed(it) }
            is Input.Stop -> {
                dispatch { UsageEvent.Stop(it) }
                diag(DiagKind.SERVICE_STOPPED)
                input.done.complete(Unit)
            }
        }
    }

    private suspend fun reconcile() {
        val evidence = host.readUsageEvidence()
        val display = host.readDisplay()
        val keepDreaming = state.display == Display.DREAMING && display == Display.INTERACTIVE
        if (display != state.display && !keepDreaming) {
            dispatch { UsageEvent.DisplayChanged(display, it) }
        } else if (state.display == Display.INTERACTIVE) {
            dispatch { UsageEvent.Tick(it) }
        }
        monitor.usageAccess.value = host.hasUsageAccess()
        val foreground = resolver.onUsageEvidence(evidence)
        if (foreground != state.foreground) dispatch { UsageEvent.Foreground(foreground, it) }
    }

    private suspend fun dispatch(make: (TimePoint) -> UsageEvent) {
        val at = clock.now()
        val date = at.date()
        if (date != state.day.date) {
            apply(reducer.reduce(state, UsageEvent.DayChanged(loadDay(date), at)))
            runCatching { store.prune(date) }
        }
        apply(reducer.reduce(state, make(at)))
    }

    private suspend fun loadDay(date: LocalDate): DaySnapshot =
        runCatching { store.loadDay(date) }.getOrElse {
            diag(DiagKind.STORE_FAILED)
            DaySnapshot(date)
        }

    private suspend fun diag(kind: DiagKind) {
        runCatching { store.addDiag(kind, clock.now().wallMs) }
    }

    private suspend fun apply(result: UsageReducer.Result) {
        state = result.state
        snapshot = result.state
        for (effect in result.effects) {
            when (effect) {
                is UsageEffect.Persist -> runCatching { store.commit(effect.segment, effect.day) }
                    .onFailure { diag(DiagKind.STORE_FAILED) }
                is UsageEffect.ShowReminder -> host.showReminder(effect)
                is UsageEffect.ShowTimeUp -> host.showTimeUp(effect)
                UsageEffect.HideOverlay -> host.hideOverlay()
                is UsageEffect.Diag -> diag(effect.kind)
            }
        }
        monitor.live.value = TodayUsage(
            date = state.day.date,
            usedMsByPkg = state.day.usedMsByPkg,
            baseLimitMs = state.baseLimitMs,
            bonusMs = state.day.bonusMs,
        )
    }

    private companion object {
        const val TICK_MS = 1_000L
        const val POLL_EVERY_TICKS = 5
        const val STOP_TIMEOUT_MS = 3_000L
    }
}
