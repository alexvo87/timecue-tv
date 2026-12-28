package com.timecue.tv.usage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForegroundResolverTest {

    private fun evidence(pkg: String, wallMs: Long, paused: Boolean = false) =
        ForegroundResolver.UsageEvidence(pkg, wallMs, paused)

    @Test
    fun `only a real activity moves the foreground`() {
        val resolver = ForegroundResolver()
        assertEquals("app.video", resolver.onWindowChanged("app.video", isActivity = true, wallMs = 1000))
        assertEquals("app.video", resolver.onWindowChanged("system.dialog", isActivity = false, wallMs = 2000))
        assertEquals("app.home", resolver.onWindowChanged("app.home", isActivity = true, wallMs = 3000))
    }

    @Test
    fun `ignored packages never become the foreground`() {
        val resolver = ForegroundResolver { setOf("com.timecue.tv") }
        resolver.onWindowChanged("app.video", isActivity = true, wallMs = 1000)
        assertEquals("app.video", resolver.onWindowChanged("com.timecue.tv", isActivity = true, wallMs = 2000))
    }

    @Test
    fun `the newest evidence wins and older evidence is ignored`() {
        val resolver = ForegroundResolver()
        resolver.onWindowChanged("app.video", isActivity = true, wallMs = 5000)
        assertEquals("app.video", resolver.onUsageEvidence(evidence("app.home", 4000)))
        assertEquals("app.video", resolver.onUsageEvidence(evidence("app.home", 5000)))
        assertEquals("app.home", resolver.onUsageEvidence(evidence("app.home", 6000)))
        assertEquals("app.home", resolver.onWindowChanged("app.home", isActivity = true, wallMs = 5500))
    }

    @Test
    fun `a paused app with nothing after it leaves no foreground`() {
        val resolver = ForegroundResolver()
        resolver.onWindowChanged("app.video", isActivity = true, wallMs = 1000)
        assertNull(resolver.onUsageEvidence(evidence("app.video", 2000, paused = true)))
        assertNull(resolver.onUsageEvidence(null))
    }

    @Test
    fun `usage evidence restores the foreground after a restart`() {
        val resolver = ForegroundResolver()
        assertNull(resolver.current)
        assertEquals("app.video", resolver.onUsageEvidence(evidence("app.video", 1000)))
        resolver.reset()
        assertNull(resolver.current)
        assertEquals("app.video", resolver.onUsageEvidence(evidence("app.video", 1000)))
    }
}
