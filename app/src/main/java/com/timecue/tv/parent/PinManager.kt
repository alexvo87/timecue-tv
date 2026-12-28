package com.timecue.tv.parent

import com.timecue.tv.usage.Clock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class PinState(
    val saltHex: String? = null,
    val hashHex: String? = null,
    val iterations: Int = 0,
    val failCount: Int = 0,
    val lockStartElapsedMs: Long = 0,
    val lockUntilWallMs: Long = 0,
    val lockBootCount: Int = 0,
) {
    val hasPin: Boolean get() = saltHex != null && hashHex != null
}

interface PinStorage {
    suspend fun readPin(): PinState
    suspend fun writePin(state: PinState)
}

sealed interface PinResult {
    data object Ok : PinResult
    data class Wrong(val attemptsLeft: Int) : PinResult
    data class Locked(val remainingMs: Long) : PinResult
    data object InvalidFormat : PinResult
}

object PinHasher {
    const val ITERATIONS = 50_000
    private const val KEY_BITS = 256

    fun newSalt(): ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }

    fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_BITS)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun matches(pin: String, salt: ByteArray, iterations: Int, expected: ByteArray): Boolean =
        MessageDigest.isEqual(derive(pin, salt, iterations), expected)

    fun toHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun fromHex(hex: String): ByteArray =
        ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

class PinManager(
    private val storage: PinStorage,
    private val clock: Clock,
    private val bootCount: () -> Int,
) {
    private val lock = Mutex()

    suspend fun hasPin(): Boolean = storage.readPin().hasPin

    suspend fun setInitial(pin: String): PinResult = lock.withLock {
        if (!isValidFormat(pin)) return@withLock PinResult.InvalidFormat
        val state = storage.readPin()
        if (state.hasPin) return@withLock PinResult.Wrong(0)
        storage.writePin(withNewPin(PinState(), pin))
        return@withLock PinResult.Ok
    }

    suspend fun verify(pin: String): PinResult = lock.withLock { check(pin) }

    private suspend fun check(pin: String): PinResult {
        var state = storage.readPin()
        if (!state.hasPin) return PinResult.Wrong(0)
        val remaining = lockRemainingMs(state)
        if (remaining > 0) return PinResult.Locked(remaining)
        if (!isValidFormat(pin)) return PinResult.InvalidFormat
        if (state.lockUntilWallMs != 0L) state = state.unlocked()

        val ok = PinHasher.matches(
            pin,
            PinHasher.fromHex(state.saltHex!!),
            state.iterations,
            PinHasher.fromHex(state.hashHex!!),
        )
        if (ok) {
            storage.writePin(state.unlocked())
            return PinResult.Ok
        }
        val fails = state.failCount + 1
        if (fails >= MAX_ATTEMPTS) {
            val now = clock.now()
            storage.writePin(
                state.copy(
                    failCount = 0,
                    lockStartElapsedMs = now.elapsedMs,
                    lockUntilWallMs = now.wallMs + LOCK_MS,
                    lockBootCount = bootCount(),
                ),
            )
            return PinResult.Locked(LOCK_MS)
        }
        storage.writePin(state.copy(failCount = fails))
        return PinResult.Wrong(MAX_ATTEMPTS - fails)
    }

    suspend fun change(oldPin: String, newPin: String): PinResult = lock.withLock {
        if (!isValidFormat(newPin)) return@withLock PinResult.InvalidFormat
        val checked = check(oldPin)
        if (checked != PinResult.Ok) return@withLock checked
        storage.writePin(withNewPin(storage.readPin(), newPin))
        return@withLock PinResult.Ok
    }

    suspend fun lockRemainingMs(): Long = lockRemainingMs(storage.readPin())

    private fun lockRemainingMs(state: PinState): Long {
        if (state.lockUntilWallMs == 0L) return 0
        val now = clock.now()
        val sameBoot = state.lockBootCount == bootCount() && now.elapsedMs >= state.lockStartElapsedMs
        val remaining = if (sameBoot) LOCK_MS - (now.elapsedMs - state.lockStartElapsedMs)
        else state.lockUntilWallMs - now.wallMs
        return remaining.coerceIn(0, LOCK_MS)
    }

    private fun PinState.unlocked() =
        copy(failCount = 0, lockStartElapsedMs = 0, lockUntilWallMs = 0, lockBootCount = 0)

    private fun withNewPin(state: PinState, pin: String): PinState {
        val salt = PinHasher.newSalt()
        return state.unlocked().copy(
            saltHex = PinHasher.toHex(salt),
            hashHex = PinHasher.toHex(PinHasher.derive(pin, salt, PinHasher.ITERATIONS)),
            iterations = PinHasher.ITERATIONS,
        )
    }

    companion object {
        const val MAX_ATTEMPTS = 5
        const val LOCK_MS = 60_000L

        fun isValidFormat(pin: String): Boolean = pin.length in 4..8 && pin.all { it in '0'..'9' }
    }
}
