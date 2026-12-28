package com.timecue.tv.parent

import com.timecue.tv.usage.Clock
import com.timecue.tv.usage.TimePoint
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinManagerTest {

    private class Fixture {
        var state = PinState()
        var elapsedMs = 10_000L
        var wallMs = 1_700_000_000_000L
        var boot = 7
        val storage = object : PinStorage {
            override suspend fun readPin() = state
            override suspend fun writePin(state: PinState) {
                this@Fixture.state = state
            }
        }
        val manager = PinManager(storage, Clock { TimePoint(elapsedMs, wallMs) }) { boot }

        fun advance(ms: Long) {
            elapsedMs += ms
            wallMs += ms
        }

        suspend fun lockOut() {
            repeat(PinManager.MAX_ATTEMPTS) { manager.verify("0000") }
        }
    }

    @Test
    fun `only four to eight digits are a valid pin`() = runTest {
        val f = Fixture()
        for (bad in listOf("", "123", "123456789", "12a4", "12 4", "١٢٣٤")) {
            assertEquals(bad, PinResult.InvalidFormat, f.manager.setInitial(bad))
        }
        assertFalse(f.manager.hasPin())
        assertEquals(PinResult.Ok, f.manager.setInitial("1234"))
        assertEquals(PinResult.Ok, Fixture().manager.setInitial("12345678"))
    }

    @Test
    fun `the pin is stored only as a salted derived value`() = runTest {
        val first = Fixture().also { it.manager.setInitial("246810") }
        val second = Fixture().also { it.manager.setInitial("246810") }
        assertFalse(first.state.toString().contains("246810"))
        assertEquals(PinHasher.ITERATIONS, first.state.iterations)
        assertEquals(32, first.state.saltHex!!.length)
        assertEquals(64, first.state.hashHex!!.length)
        assertNotEquals(first.state.saltHex, second.state.saltHex)
        assertNotEquals(first.state.hashHex, second.state.hashHex)
    }

    @Test
    fun `a second initial pin is refused`() = runTest {
        val f = Fixture()
        f.manager.setInitial("1234")
        assertEquals(PinResult.Wrong(0), f.manager.setInitial("5678"))
        assertEquals(PinResult.Ok, f.manager.verify("1234"))
    }

    @Test
    fun `five wrong entries lock for sixty seconds and a right entry resets the count`() = runTest {
        val f = Fixture()
        f.manager.setInitial("1234")
        assertEquals(PinResult.Wrong(4), f.manager.verify("0000"))
        assertEquals(PinResult.InvalidFormat, f.manager.verify("abcd"))
        assertEquals(PinResult.InvalidFormat, f.manager.verify(""))
        assertEquals(PinResult.Ok, f.manager.verify("1234"))
        for (left in 4 downTo 1) assertEquals(PinResult.Wrong(left), f.manager.verify("0000"))
        assertEquals(PinResult.Locked(60_000), f.manager.verify("0000"))

        f.advance(20_000)
        assertEquals(PinResult.Locked(40_000), f.manager.verify("1234"))
        f.advance(40_000)
        assertEquals(PinResult.Ok, f.manager.verify("1234"))
        assertEquals(0L, f.manager.lockRemainingMs())
    }

    @Test
    fun `a new attempt window starts after the lock ends`() = runTest {
        val f = Fixture()
        f.manager.setInitial("1234")
        f.lockOut()
        f.advance(60_000)
        assertEquals(PinResult.Wrong(4), f.manager.verify("0000"))
    }

    @Test
    fun `changing the system clock cannot skip the wait`() = runTest {
        val f = Fixture()
        f.manager.setInitial("1234")
        f.lockOut()
        f.wallMs += 3_600_000
        f.elapsedMs += 1_000
        assertEquals(PinResult.Locked(59_000), f.manager.verify("1234"))
        f.wallMs -= 10 * 3_600_000L
        assertEquals(59_000L, f.manager.lockRemainingMs())
    }

    @Test
    fun `the lock survives a restart and never exceeds one full wait`() = runTest {
        val f = Fixture()
        f.manager.setInitial("1234")
        f.lockOut()

        f.boot = 8
        f.elapsedMs = 500
        f.wallMs += 15_000
        assertEquals(PinResult.Locked(45_000), f.manager.verify("1234"))

        f.wallMs -= 5 * 3_600_000L
        assertEquals(60_000L, f.manager.lockRemainingMs())

        f.wallMs += 5 * 3_600_000L + 45_000
        assertEquals(PinResult.Ok, f.manager.verify("1234"))
    }

    @Test
    fun `changing the pin needs the old one and a valid new one`() = runTest {
        val f = Fixture()
        f.manager.setInitial("1234")
        assertEquals(PinResult.InvalidFormat, f.manager.change("1234", "12"))
        assertEquals(PinResult.Wrong(4), f.manager.change("9999", "567890"))
        assertEquals(PinResult.Ok, f.manager.verify("1234"))
        assertEquals(PinResult.Ok, f.manager.change("1234", "567890"))
        assertTrue(f.manager.verify("1234") is PinResult.Wrong)
        assertEquals(PinResult.Ok, f.manager.verify("567890"))
    }

    @Test
    fun `nothing can be verified before a pin exists`() = runTest {
        assertEquals(PinResult.Wrong(0), Fixture().manager.verify("1234"))
    }
}

class AdminSessionTest {

    private var now = 0L
    private val session = AdminSession { now }

    @Test
    fun `a session is closed until opened and after closing`() {
        assertFalse(session.isValid())
        session.open()
        assertTrue(session.isValid())
        session.close()
        assertFalse(session.isValid())
        assertEquals(0L, session.remainingMs())
    }

    @Test
    fun `five idle minutes end the session and activity extends it`() {
        session.open()
        now += AdminSession.IDLE_LIMIT_MS
        assertTrue(session.isValid())
        session.touch()
        now += AdminSession.IDLE_LIMIT_MS - 1000
        assertEquals(1000L, session.remainingMs())
        now += 1001
        assertFalse(session.isValid())
    }

    @Test
    fun `activity after the session ended does not reopen it`() {
        session.open()
        now += AdminSession.IDLE_LIMIT_MS + 1
        session.touch()
        assertFalse(session.isValid())
    }
}
