package com.goodwy.dialer.helpers

import android.telecom.Call
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

object StealthCallTracker {
    private data class IncomingCall(val number: String, val wasAnswered: AtomicBoolean = AtomicBoolean(false))

    private val activeCalls = ConcurrentHashMap<Call, IncomingCall>()
    private val screenedNumbers = ConcurrentHashMap<String, Long>()
    private val recentMissedNumbers = ConcurrentHashMap<String, Long>()

    fun markScreenedNumber(number: String) {
        val normalized = StealthCallPolicy.normalizedNumber(number)
        if (normalized.isNotBlank()) screenedNumbers[normalized] = System.currentTimeMillis()
    }

    fun consumeScreenedNumber(number: String): Boolean {
        val normalized = StealthCallPolicy.normalizedNumber(number)
        val timestamp = screenedNumbers.remove(normalized) ?: return false
        return System.currentTimeMillis() - timestamp <= SCREENED_CALL_WINDOW_MS
    }

    fun trackIncoming(call: Call, number: String?) {
        val normalized = StealthCallPolicy.normalizedNumber(number)
        if (normalized.isNotBlank()) activeCalls[call] = IncomingCall(normalized)
    }

    fun markAnswered(call: Call) {
        activeCalls[call]?.wasAnswered?.set(true)
    }

    fun finish(call: Call) {
        val incoming = activeCalls.remove(call) ?: return
        if (!incoming.wasAnswered.get()) {
            recentMissedNumbers[incoming.number] = System.currentTimeMillis()
        }
    }

    fun isRecentMissedNumber(number: String): Boolean {
        val normalized = StealthCallPolicy.normalizedNumber(number)
        val timestamp = recentMissedNumbers[normalized] ?: return false
        if (System.currentTimeMillis() - timestamp <= RECENT_MISSED_WINDOW_MS) return true
        recentMissedNumbers.remove(normalized, timestamp)
        return false
    }

    fun clearRecentMissedNumber(number: String) {
        recentMissedNumbers.remove(StealthCallPolicy.normalizedNumber(number))
    }

    private const val RECENT_MISSED_WINDOW_MS = 10 * 60 * 1000L
    private const val SCREENED_CALL_WINDOW_MS = 30 * 1000L
}
