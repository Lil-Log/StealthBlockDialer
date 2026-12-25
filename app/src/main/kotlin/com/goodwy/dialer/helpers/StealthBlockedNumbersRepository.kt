package com.goodwy.dialer.helpers

import android.content.Context
import android.telephony.PhoneNumberUtils
import com.goodwy.dialer.databases.StealthBlockedNumber
import com.goodwy.dialer.databases.StealthBlockedNumberEntry
import com.goodwy.dialer.databases.StealthBlockedSchedule
import com.goodwy.dialer.databases.StealthBlockedNumbersDatabase
import com.goodwy.dialer.databases.StealthScheduleRange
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

    fun getStealthBlockedNumbersWithSchedules(context: Context): List<StealthBlockedNumberEntry> =
        read(context) { database ->
            val schedulesByNumber = database.stealthBlockedScheduleDao()
                .getAll()
                .groupBy { it.number }
            database.stealthBlockedNumberDao().getAll().map { number ->
                StealthBlockedNumberEntry(number, schedulesByNumber[number.number].orEmpty())
            }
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
            val numberEntry = database.stealthBlockedNumberDao().get(normalized) ?: return@read false
            if (!numberEntry.scheduleEnabled) return@read true
            val schedules = database.stealthBlockedScheduleDao().getForNumber(normalized)
            if (schedules.isEmpty()) return@read true

            val calendar = Calendar.getInstance().apply { timeInMillis = timeMillis }
            val dayOfWeek = calendar.get(Calendar.DAY_OF_WEEK)
            val minuteOfDay =
                calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
            schedules.any { schedule ->
                val nextDay = schedule.dayOfWeek % Calendar.SATURDAY + 1
                when {
                    schedule.startMinute == schedule.endMinute ->
                        dayOfWeek == schedule.dayOfWeek
                    schedule.startMinute < schedule.endMinute ->
                        dayOfWeek == schedule.dayOfWeek &&
                            minuteOfDay in schedule.startMinute..schedule.endMinute
                    dayOfWeek == schedule.dayOfWeek ->
                        minuteOfDay >= schedule.startMinute
                    dayOfWeek == nextDay ->
                        minuteOfDay <= schedule.endMinute
                    else -> false
                }
            }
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
        val ranges = if (scheduleEnabled) {
            listOf(StealthScheduleRange(daysOfWeekMask, startMinute, endMinute))
        } else {
            emptyList()
        }
        updateScheduleRanges(context, number, ranges)
    }

    fun updateScheduleRanges(
        context: Context,
        number: String,
        ranges: List<StealthScheduleRange>
    ) {
        val normalized = normalize(number)
        if (normalized.isBlank()) return
        withDatabase(context) { database ->
            val dao = database.stealthBlockedNumberDao()
            val existing = dao.get(normalized) ?: return@withDatabase
            val schedules = ranges.flatMap { range ->
                (Calendar.SUNDAY..Calendar.SATURDAY).mapNotNull { dayOfWeek ->
                    val dayBit = 1 shl (dayOfWeek - 1)
                    if (range.daysOfWeekMask and dayBit == 0) {
                        null
                    } else {
                        StealthBlockedSchedule(
                            number = normalized,
                            dayOfWeek = dayOfWeek,
                            startMinute = range.startMinute,
                            endMinute = range.endMinute
                        )
                    }
                }
            }.distinctBy { listOf(it.dayOfWeek, it.startMinute, it.endMinute) }
            val combinedDaysMask = schedules.fold(0) { mask, schedule ->
                mask or (1 shl (schedule.dayOfWeek - 1))
            }
            val firstSchedule = schedules.firstOrNull()
            database.runInTransaction {
                dao.insertOrReplace(
                    existing.copy(
                        scheduleEnabled = schedules.isNotEmpty(),
                        daysOfWeekMask = combinedDaysMask.takeIf { it != 0 }
                            ?: StealthBlockedNumber.ALL_DAYS_MASK,
                        startMinute = firstSchedule?.startMinute ?: 0,
                        endMinute = firstSchedule?.endMinute ?: StealthBlockedNumber.MINUTES_PER_DAY - 1
                    )
                )
                database.stealthBlockedScheduleDao().apply {
                    deleteForNumber(normalized)
                    if (schedules.isNotEmpty()) insertAll(schedules)
                }
            }
        }
    }

    fun removeStealthBlockedNumber(context: Context, number: String) {
        val normalized = normalize(number)
        if (normalized.isBlank()) return
        withDatabase(context) { database ->
            database.runInTransaction {
                database.stealthBlockedScheduleDao().deleteForNumber(normalized)
                database.stealthBlockedNumberDao().delete(normalized)
            }
        }
    }
}
