package com.goodwy.dialer.helpers

import android.content.Context
import android.telephony.PhoneNumberUtils
import com.goodwy.dialer.databases.StealthBlockedNumber
import com.goodwy.dialer.databases.StealthBlockedNumbersDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.util.Calendar

object StealthBlockedNumbersRepository {
    private const val LEGACY_PREFS_NAME = "stealth_blocked_numbers_prefs"
    private const val LEGACY_KEY_NUMBERS = "stealth_blocked_numbers"
    private const val MIGRATION_PREFS_NAME = "stealth_blocked_numbers_migration"
    private const val MIGRATION_KEY_COMPLETE = "legacy_numbers_migrated"
    private val migrationLock = Any()

    private fun normalize(number: String): String =
        PhoneNumberUtils.normalizeNumber(number.trim())

    private fun withDatabase(context: Context, action: (StealthBlockedNumbersDatabase) -> Unit) {
        runBlocking(Dispatchers.IO) {
            val database = StealthBlockedNumbersDatabase.getInstance(context)
            migrateLegacyNumbers(context, database)
            action(database)
        }
    }

    private fun <T> read(context: Context, action: (StealthBlockedNumbersDatabase) -> T): T =
        runBlocking(Dispatchers.IO) {
            val database = StealthBlockedNumbersDatabase.getInstance(context)
            migrateLegacyNumbers(context, database)
            action(database)
        }

    private fun migrateLegacyNumbers(context: Context, database: StealthBlockedNumbersDatabase) {
        val migrationPrefs = context.getSharedPreferences(MIGRATION_PREFS_NAME, Context.MODE_PRIVATE)
        if (migrationPrefs.getBoolean(MIGRATION_KEY_COMPLETE, false)) return

        synchronized(migrationLock) {
            if (migrationPrefs.getBoolean(MIGRATION_KEY_COMPLETE, false)) return
            val legacyNumbers = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
                .getStringSet(LEGACY_KEY_NUMBERS, emptySet())
                .orEmpty()
            legacyNumbers.map(::normalize).filter(String::isNotBlank).distinct().forEach { number ->
                if (database.stealthBlockedNumberDao().get(number) == null) {
                    database.stealthBlockedNumberDao().insertOrReplace(StealthBlockedNumber(number))
                }
            }
            migrationPrefs.edit().putBoolean(MIGRATION_KEY_COMPLETE, true).apply()
        }
    }

    fun getStealthBlockedNumbers(context: Context): List<String> =
        read(context) { database ->
            database.stealthBlockedNumberDao().getAll().map { it.number }
        }

    fun getStealthBlockedNumberEntries(context: Context): List<StealthBlockedNumber> =
        read(context) { database ->
            database.stealthBlockedNumberDao().getAll()
        }

    fun isRegistered(context: Context, number: String): Boolean {
        val normalized = normalize(number)
        if (normalized.isBlank()) return false
        return read(context) { database ->
            database.stealthBlockedNumberDao().get(normalized) != null
        }
    }

    fun isActive(context: Context, number: String, timeMillis: Long = System.currentTimeMillis()): Boolean {
        val normalized = normalize(number)
        if (normalized.isBlank()) return false
        return read(context) { database ->
            val entry = database.stealthBlockedNumberDao().get(normalized) ?: return@read false
            val calendar = Calendar.getInstance().apply { timeInMillis = timeMillis }
            entry.isActiveAt(
                dayOfWeek = calendar.get(Calendar.DAY_OF_WEEK),
                minuteOfDay = calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
            )
        }
    }

    fun addStealthBlockedNumber(context: Context, number: String) {
        val normalized = normalize(number)
        if (normalized.isBlank()) return
        withDatabase(context) { database ->
            database.stealthBlockedNumberDao().insertOrReplace(StealthBlockedNumber(normalized))
        }
    }

    fun updateSchedule(
        context: Context,
        number: String,
        scheduleEnabled: Boolean,
        daysOfWeekMask: Int,
        startMinute: Int,
        endMinute: Int
    ) {
        val normalized = normalize(number)
        if (normalized.isBlank()) return
        withDatabase(context) { database ->
            val existing = database.stealthBlockedNumberDao().get(normalized)
                ?: return@withDatabase
            database.stealthBlockedNumberDao().insertOrReplace(
                existing.copy(
                    scheduleEnabled = scheduleEnabled,
                    daysOfWeekMask = daysOfWeekMask,
                    startMinute = startMinute,
                    endMinute = endMinute
                )
            )
        }
    }

    fun removeStealthBlockedNumber(context: Context, number: String) {
        val normalized = normalize(number)
        if (normalized.isBlank()) return
        withDatabase(context) { database ->
            database.stealthBlockedNumberDao().delete(normalized)
        }
    }
}
