package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.dao.AlarmDao
import com.example.data.model.AlarmEntity
import com.example.util.DirectBootStorage

@Database(entities = [AlarmEntity::class], version = 6, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
  abstract fun alarmDao(): AlarmDao

  companion object {
    /**
     * v2 adds the printed-QR unlock flag. Existing alarms keep working with math only.
     */
    private val MIGRATION_1_2 = object : Migration(1, 2) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          "ALTER TABLE alarms ADD COLUMN qrRequired INTEGER NOT NULL DEFAULT 0"
        )
      }
    }

    /**
     * v3 adds anti-oversleep follow-up settings (enabled flag, interval in minutes, repeat count).
     */
    private val MIGRATION_2_3 = object : Migration(2, 3) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          "ALTER TABLE alarms ADD COLUMN antiOversleepEnabled INTEGER NOT NULL DEFAULT 0"
        )
        db.execSQL(
          "ALTER TABLE alarms ADD COLUMN antiOversleepIntervalMinutes INTEGER NOT NULL DEFAULT 5"
        )
        db.execSQL(
          "ALTER TABLE alarms ADD COLUMN antiOversleepRepeatCount INTEGER NOT NULL DEFAULT 3"
        )
      }
    }

    /**
     * v4 adds third-sleep prevention settings (enabled flag, interval in minutes, repeat count)
     * that run after the anti-oversleep follow-ups finish.
     */
    private val MIGRATION_3_4 = object : Migration(3, 4) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          "ALTER TABLE alarms ADD COLUMN thirdSleepEnabled INTEGER NOT NULL DEFAULT 0"
        )
        db.execSQL(
          "ALTER TABLE alarms ADD COLUMN thirdSleepIntervalMinutes INTEGER NOT NULL DEFAULT 5"
        )
        db.execSQL(
          "ALTER TABLE alarms ADD COLUMN thirdSleepRepeatCount INTEGER NOT NULL DEFAULT 3"
        )
      }
    }

    /**
     * v5 adds anti-oversleep v2 settings (physical + software inactivity wake-check monitoring).
     */
    private val MIGRATION_4_5 = object : Migration(4, 5) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          "ALTER TABLE alarms ADD COLUMN antiOversleepV2Enabled INTEGER NOT NULL DEFAULT 0"
        )
        db.execSQL(
          "ALTER TABLE alarms ADD COLUMN antiOversleepV2InactivityMinutes INTEGER NOT NULL DEFAULT 5"
        )
        db.execSQL(
          "ALTER TABLE alarms ADD COLUMN antiOversleepV2ConfirmSeconds INTEGER NOT NULL DEFAULT 30"
        )
        db.execSQL(
          "ALTER TABLE alarms ADD COLUMN antiOversleepV2MonitorMinutes INTEGER NOT NULL DEFAULT 30"
        )
      }
    }

    /**
     * v6 adds the anti-doze mode flag so scheduled inactivity-monitoring rules live alongside
     * regular alarms while reusing the same alarm/math/QR/volume/v2 duration columns.
     */
    private val MIGRATION_5_6 = object : Migration(5, 6) {
      override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
          "ALTER TABLE alarms ADD COLUMN isAntiDoze INTEGER NOT NULL DEFAULT 0"
        )
      }
    }

    @Volatile
    private var INSTANCE: AppDatabase? = null

    fun getDatabase(context: Context): AppDatabase {
      return INSTANCE ?: synchronized(this) {
        INSTANCE?.let { return it }
        DirectBootStorage.migrateDatabaseIfNeeded(context)
        val instance = Room.databaseBuilder(
          DirectBootStorage.storageContext(context),
          AppDatabase::class.java,
          DirectBootStorage.DATABASE_NAME
        )
          .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
          .build()
        INSTANCE = instance
        instance
      }
    }
  }
}
