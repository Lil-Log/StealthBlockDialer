package com.goodwy.dialer.helpers

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.goodwy.dialer.receivers.StealthMissedCallReminderReceiver

object StealthMissedCallReminder {
    private const val PREFS_NAME = "stealth_missed_call_reminders"
    private const val DUE_PREFIX = "due:"
    private const val REMINDER_DELAY_MS = 5 * 60 * 1000L

    fun schedule(context: Context, number: String) {
        val normalized = StealthCallPolicy.normalizedNumber(number)
        if (normalized.isBlank()) return
        val dueAt = System.currentTimeMillis() + REMINDER_DELAY_MS
        preferences(context).edit().putLong(DUE_PREFIX + normalized, dueAt).commit()
        scheduleAlarm(context, normalized, dueAt)
    }

    fun acknowledge(context: Context, number: String) {
        val normalized = StealthCallPolicy.normalizedNumber(number)
        if (normalized.isBlank()) return
        preferences(context).edit().remove(DUE_PREFIX + normalized).commit()
        alarmManager(context).cancel(pendingIntent(context, normalized))
    }

    fun reschedulePending(context: Context) {
        val prefs = preferences(context)
        prefs.all.keys.filter { it.startsWith(DUE_PREFIX) }.forEach { key ->
            val number = key.removePrefix(DUE_PREFIX)
            val dueAt = prefs.getLong(key, 0L)
            if (number.isNotBlank() && dueAt > 0L) scheduleAlarm(context, number, dueAt)
        }
    }

    fun consumeIfDue(context: Context, number: String): Boolean {
        val normalized = StealthCallPolicy.normalizedNumber(number)
        if (normalized.isBlank()) return false
        val prefs = preferences(context)
        val key = DUE_PREFIX + normalized
        val dueAt = prefs.getLong(key, 0L)
        if (dueAt == 0L) return false
        if (System.currentTimeMillis() < dueAt) {
            scheduleAlarm(context, normalized, dueAt)
            return false
        }
        return prefs.edit().remove(key).commit()
    }

    private fun scheduleAlarm(context: Context, number: String, dueAt: Long) {
        val alarmManager = alarmManager(context)
        val intent = pendingIntent(context, number)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, dueAt, intent)
        } else {
            alarmManager.set(AlarmManager.RTC_WAKEUP, dueAt, intent)
        }
    }

    private fun pendingIntent(context: Context, number: String): PendingIntent {
        val intent = Intent(context, StealthMissedCallReminderReceiver::class.java).apply {
            action = StealthMissedCallReminderReceiver.ACTION_REMIND
            data = Uri.parse("stealth-reminder://${Uri.encode(number)}")
            putExtra(StealthMissedCallReminderReceiver.EXTRA_NUMBER, number)
        }
        return PendingIntent.getBroadcast(
            context,
            number.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun alarmManager(context: Context): AlarmManager =
        context.getSystemService(AlarmManager::class.java)

    private fun preferences(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
