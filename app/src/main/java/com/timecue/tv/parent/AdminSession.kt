package com.timecue.tv.parent

class AdminSession(private val elapsedNow: () -> Long) {
    private var open = false
    private var lastTouchMs = 0L

    fun open() {
        open = true
        lastTouchMs = elapsedNow()
    }

    fun touch() {
        if (isValid()) lastTouchMs = elapsedNow()
    }

    fun isValid(): Boolean {
        if (open && elapsedNow() - lastTouchMs > IDLE_LIMIT_MS) open = false
        return open
    }

    fun remainingMs(): Long = if (isValid()) IDLE_LIMIT_MS - (elapsedNow() - lastTouchMs) else 0

    fun close() {
        open = false
    }

    companion object {
        const val IDLE_LIMIT_MS = 5 * 60_000L
    }
}
