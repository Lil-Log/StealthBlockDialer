package com.goodwy.dialer.databases

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "stealth_blocked_numbers")
data class StealthBlockedNumber(
    @PrimaryKey val number: String,
    val scheduleEnabled: Boolean = false,
    val daysOfWeekMask: Int = ALL_DAYS_MASK,
    val startMinute: Int = 0,
    val endMinute: Int = MINUTES_PER_DAY - 1
) {
    fun isActiveAt(dayOfWeek: Int, minuteOfDay: Int): Boolean {
        if (!scheduleEnabled) return true

        val todayBit = 1 shl (dayOfWeek - 1)
        val previousDayBit = 1 shl ((dayOfWeek + 5) % 7)
        return when {
            startMinute == endMinute -> daysOfWeekMask and todayBit != 0
            startMinute < endMinute ->
                daysOfWeekMask and todayBit != 0 &&
                    minuteOfDay >= startMinute &&
                    minuteOfDay <= endMinute
            minuteOfDay >= startMinute -> daysOfWeekMask and todayBit != 0
            minuteOfDay <= endMinute -> daysOfWeekMask and previousDayBit != 0
            else -> false
        }
    }

    companion object {
        const val ALL_DAYS_MASK = 0b1111111
        const val MINUTES_PER_DAY = 24 * 60
    }
}

@Entity(tableName = "stealth_blocked_schedules")
data class StealthBlockedSchedule(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val number: String,
    val dayOfWeek: Int,
    val startMinute: Int,
    val endMinute: Int
)

data class StealthBlockedNumberEntry(
    val number: StealthBlockedNumber,
    val schedules: List<StealthBlockedSchedule>
)

data class StealthScheduleRange(
    val daysOfWeekMask: Int,
    val startMinute: Int,
    val endMinute: Int
)

@Dao
interface StealthBlockedNumberDao {
    @Query("SELECT * FROM stealth_blocked_numbers ORDER BY number")
    fun getAll(): List<StealthBlockedNumber>

    @Query("SELECT * FROM stealth_blocked_numbers WHERE number = :number LIMIT 1")
    fun get(number: String): StealthBlockedNumber?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertOrReplace(number: StealthBlockedNumber)

    @Query("DELETE FROM stealth_blocked_numbers WHERE number = :number")
    fun delete(number: String)
}

@Dao
interface StealthBlockedScheduleDao {
    @Query("SELECT * FROM stealth_blocked_schedules WHERE number = :number ORDER BY dayOfWeek, startMinute")
    fun getForNumber(number: String): List<StealthBlockedSchedule>

    @Query("SELECT * FROM stealth_blocked_schedules ORDER BY number, dayOfWeek, startMinute")
    fun getAll(): List<StealthBlockedSchedule>

    @Query("DELETE FROM stealth_blocked_schedules WHERE number = :number")
    fun deleteForNumber(number: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertAll(schedules: List<StealthBlockedSchedule>)
}

@Database(
    entities = [StealthBlockedNumber::class, StealthBlockedSchedule::class],
    version = 2,
    exportSchema = true
)
abstract class StealthBlockedNumbersDatabase : RoomDatabase() {
    abstract fun stealthBlockedNumberDao(): StealthBlockedNumberDao
    abstract fun stealthBlockedScheduleDao(): StealthBlockedScheduleDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `stealth_blocked_schedules` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `number` TEXT NOT NULL,
                        `dayOfWeek` INTEGER NOT NULL,
                        `startMinute` INTEGER NOT NULL,
                        `endMinute` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                database.execSQL(
                    """
                    INSERT INTO `stealth_blocked_schedules`
                        (`number`, `dayOfWeek`, `startMinute`, `endMinute`)
                    SELECT numbers.`number`, days.`dayOfWeek`, numbers.`startMinute`, numbers.`endMinute`
                    FROM `stealth_blocked_numbers` AS numbers
                    JOIN (
                        SELECT 1 AS `dayOfWeek` UNION ALL SELECT 2 UNION ALL SELECT 3
                        UNION ALL SELECT 4 UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7
                    ) AS days
                    WHERE numbers.`scheduleEnabled` = 1
                        AND (numbers.`daysOfWeekMask` & (1 << (days.`dayOfWeek` - 1))) != 0
                    """.trimIndent()
                )
            }
        }

        @Volatile
        private var instance: StealthBlockedNumbersDatabase? = null

        fun getInstance(context: Context): StealthBlockedNumbersDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    StealthBlockedNumbersDatabase::class.java,
                    "stealth_blocked_numbers.db"
                ).addMigrations(MIGRATION_1_2).build().also { instance = it }
            }
    }
}
