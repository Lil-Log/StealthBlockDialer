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

@Database(entities = [StealthBlockedNumber::class], version = 1, exportSchema = true)
abstract class StealthBlockedNumbersDatabase : RoomDatabase() {
    abstract fun stealthBlockedNumberDao(): StealthBlockedNumberDao

    companion object {
        @Volatile
        private var instance: StealthBlockedNumbersDatabase? = null

        fun getInstance(context: Context): StealthBlockedNumbersDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    StealthBlockedNumbersDatabase::class.java,
                    "stealth_blocked_numbers.db"
                ).build().also { instance = it }
            }
    }
}
