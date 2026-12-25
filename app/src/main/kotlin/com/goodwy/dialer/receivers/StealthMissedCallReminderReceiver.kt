package com.goodwy.dialer.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.goodwy.dialer.helpers.StealthMissedCallReminder

class StealthMissedCallReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_REMIND -> {
                val number = intent.getStringExtra(EXTRA_NUMBER) ?: return
                if (StealthMissedCallReminder.consumeIfDue(context, number)) {
                    MissedCallReceiver.showStealthReminder(context, number)
                }
            }

            Intent.ACTION_BOOT_COMPLETED -> StealthMissedCallReminder.reschedulePending(context)
        }
    }

    companion object {
        const val ACTION_REMIND = "com.goodwy.dialer.action.STEALTH_MISSED_REMINDER"
        const val EXTRA_NUMBER = "stealth_missed_reminder_number"
    }
}
