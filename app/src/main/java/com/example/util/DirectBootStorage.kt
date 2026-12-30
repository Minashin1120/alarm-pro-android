package com.example.util

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.UserManager
import android.util.Log
import java.io.File

enum class BootEventKind {
  LOCKED_BOOT,
  UNLOCKED_BOOT,
  RESCHEDULE_ONLY,
  IGNORE,
}

enum class PrefsMigrationStrategy {
  SKIP,
  COPY_MISSING_AND_CLEAN_CE,
}

/**
 * Pure decision logic for Direct Boot event classification and CE -> DE storage migration so
 * every edge case can be verified in JVM unit tests.
 */
object DirectBootPolicy {

  const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
  const val ACTION_HTC_QUICKBOOT_POWERON = "com.htc.intent.action.QUICKBOOT_POWERON"

  fun resolveBootEvent(action: String?, sdkInt: Int = Build.VERSION.SDK_INT): BootEventKind {
    if (action.isNullOrBlank()) return BootEventKind.IGNORE
    return when (action) {
      Intent.ACTION_LOCKED_BOOT_COMPLETED -> BootEventKind.LOCKED_BOOT
      Intent.ACTION_BOOT_COMPLETED,
      ACTION_QUICKBOOT_POWERON,
      ACTION_HTC_QUICKBOOT_POWERON -> BootEventKind.UNLOCKED_BOOT
      Intent.ACTION_MY_PACKAGE_REPLACED,
      Intent.ACTION_TIME_CHANGED,
      Intent.ACTION_TIMEZONE_CHANGED -> BootEventKind.RESCHEDULE_ONLY
      else -> {
        if (sdkInt >= Build.VERSION_CODES.S &&
          action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        ) {
          BootEventKind.RESCHEDULE_ONLY
        } else {
          BootEventKind.IGNORE
        }
      }
    }
  }

  fun shouldRunBootRecovery(eventKind: BootEventKind): Boolean {
    return eventKind == BootEventKind.LOCKED_BOOT || eventKind == BootEventKind.UNLOCKED_BOOT
  }

  /**
   * Avoids creating a hollow empty Room DB in Device Protected Storage during BFU if an existing
   * user upgraded from a pre-Direct-Boot build and rebooted before their first unlocked migration.
   */
  fun shouldOpenDatabase(
    isUserUnlocked: Boolean,
    hasDeviceProtectedDatabase: Boolean,
  ): Boolean {
    return isUserUnlocked || hasDeviceProtectedDatabase
  }

  fun resolvePrefsMigrationStrategy(
    isUserUnlocked: Boolean,
    alreadyMigrated: Boolean,
    ceIsDistinctFromDe: Boolean,
  ): PrefsMigrationStrategy {
    if (!isUserUnlocked || alreadyMigrated || !ceIsDistinctFromDe) {
      return PrefsMigrationStrategy.SKIP
    }
    return PrefsMigrationStrategy.COPY_MISSING_AND_CLEAN_CE
  }

  fun shouldMigrateDatabase(
    isUserUnlocked: Boolean,
    alreadyMigrated: Boolean,
    ceIsDistinctFromDe: Boolean,
  ): Boolean {
    return isUserUnlocked && !alreadyMigrated && ceIsDistinctFromDe
  }
}

/**
 * Centralizes Device Protected Storage (Direct Boot) access and one-time CE -> DE migration for
 * MathWake's Room database and SharedPreferences.
 *
 * All alarm definitions, reboot recovery state, anti-oversleep sessions, QR unlock tokens, audio
 * restore snapshots, and accessibility toggle baselines live in Device Protected Storage so
 * alarms and reboot recovery work seamlessly on Pixel and other Android devices even before the
 * user enters their PIN/password after a reboot (BFU / Direct Boot state).
 */
object DirectBootStorage {

  private const val TAG = "DirectBootStorage"

  const val DATABASE_NAME = "mathwake_database"
  private const val MIGRATION_PREFS_NAME = "mathwake_direct_boot_migration"
  private const val KEY_DB_MIGRATED = "db_migrated"
  private const val KEY_PREFS_MIGRATED_PREFIX = "prefs_migrated_"

  val ALL_SHARED_PREFS_NAMES: List<String> = listOf(
    "mathwake_reboot_recovery_settings",
    "mathwake_active_ringing_alarm",
    "mathwake_anti_oversleep",
    "mathwake_anti_oversleep_v2",
    "mathwake_anti_oversleep_lockdown",
    "mathwake_audio_restore",
    "mathwake_active_alarm_progress",
    "mathwake_qr_unlock",
    "mathwake_accessibility",
    "mathwake_accessibility_watchdog",
    "mathwake_app_prefs",
  )

  private val migrationLock = Any()

  @Volatile
  private var databaseMigratedInProcess: Boolean = false

  private val migratedPrefsInProcess = mutableSetOf<String>()

  /**
   * Returns true when credential-encrypted storage is unlocked (AFU), or false during Direct Boot
   * before first PIN/password entry (BFU).
   */
  fun isUserUnlocked(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return true
    val appContext = context.applicationContext ?: context
    val userManager = appContext.getSystemService(Context.USER_SERVICE) as? UserManager
      ?: return true
    return try {
      userManager.isUserUnlocked
    } catch (_: Exception) {
      true
    }
  }

  /**
   * Returns a Device Protected Storage [Context] suitable for both BFU (Direct Boot) and AFU
   * reads/writes on API 24+.
   */
  fun storageContext(context: Context): Context {
    val appContext = context.applicationContext ?: context
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return appContext
    return if (appContext.isDeviceProtectedStorage) {
      appContext
    } else {
      appContext.createDeviceProtectedStorageContext()
    }
  }

  /**
   * Returns true when it is safe to open [com.example.data.AppDatabase]: either the user is
   * unlocked (allowing migration/creation) or the database already exists in DE storage.
   */
  fun hasAccessibleDatabase(context: Context): Boolean {
    val unlocked = isUserUnlocked(context)
    val deDbExists = try {
      storageContext(context).getDatabasePath(DATABASE_NAME).exists()
    } catch (_: Exception) {
      false
    }
    return DirectBootPolicy.shouldOpenDatabase(
      isUserUnlocked = unlocked,
      hasDeviceProtectedDatabase = deDbExists,
    )
  }

  /**
   * Opens [name] from Device Protected Storage after ensuring any pre-Direct-Boot CE data has
   * been migrated when the user is unlocked.
   */
  fun getSharedPreferences(context: Context, name: String): SharedPreferences {
    val appContext = context.applicationContext ?: context
    if (isUserUnlocked(appContext)) {
      migrateSharedPreferencesIfNeeded(appContext, name)
    }
    return storageContext(appContext).getSharedPreferences(name, Context.MODE_PRIVATE)
  }

  /**
   * Runs one-time migration of the Room database and all known SharedPreferences from CE storage
   * to Device Protected Storage if the user is currently unlocked. Safe to call repeatedly.
   */
  fun migrateIfUnlocked(context: Context) {
    val appContext = context.applicationContext ?: context
    if (!isUserUnlocked(appContext)) return
    migrateDatabaseIfNeeded(appContext)
    for (prefsName in ALL_SHARED_PREFS_NAMES) {
      migrateSharedPreferencesIfNeeded(appContext, prefsName)
    }
  }

  /**
   * Migrates the legacy CE Room database (`mathwake_database`) into Device Protected Storage
   * before [com.example.data.AppDatabase] opens it.
   */
  fun migrateDatabaseIfNeeded(context: Context) {
    if (databaseMigratedInProcess) return
    val appContext = context.applicationContext ?: context
    val unlocked = isUserUnlocked(appContext)
    val ceIsDistinct = isCredentialContextDistinct(appContext)
    if (!DirectBootPolicy.shouldMigrateDatabase(unlocked, false, ceIsDistinct)) {
      return
    }

    synchronized(migrationLock) {
      if (databaseMigratedInProcess) return
      val deContext = storageContext(appContext)
      val metaPrefs = deContext.getSharedPreferences(MIGRATION_PREFS_NAME, Context.MODE_PRIVATE)
      if (metaPrefs.getBoolean(KEY_DB_MIGRATED, false)) {
        databaseMigratedInProcess = true
        return
      }

      val ceDbFile = appContext.getDatabasePath(DATABASE_NAME)
      val deDbFile = deContext.getDatabasePath(DATABASE_NAME)

      if (!ceDbFile.exists()) {
        metaPrefs.edit().putBoolean(KEY_DB_MIGRATED, true).commit()
        databaseMigratedInProcess = true
        return
      }

      if (deDbFile.exists()) {
        // DE database already exists; do not clobber newer DE records.
        metaPrefs.edit().putBoolean(KEY_DB_MIGRATED, true).commit()
        databaseMigratedInProcess = true
        return
      }

      val moved = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
          deContext.moveDatabaseFrom(appContext, DATABASE_NAME)
        } else {
          true
        }
      } catch (e: Exception) {
        Log.w(TAG, "moveDatabaseFrom failed; attempting manual database copy", e)
        false
      }

      val migratedSuccessfully = if (moved && deDbFile.exists()) {
        true
      } else {
        copyDatabaseFilesManually(ceDbFile, deDbFile)
      }

      if (migratedSuccessfully) {
        metaPrefs.edit().putBoolean(KEY_DB_MIGRATED, true).commit()
        databaseMigratedInProcess = true
      }
    }
  }

  private fun migrateSharedPreferencesIfNeeded(appContext: Context, prefsName: String) {
    synchronized(migrationLock) {
      if (migratedPrefsInProcess.contains(prefsName)) return
      val unlocked = isUserUnlocked(appContext)
      val ceIsDistinct = isCredentialContextDistinct(appContext)
      val deContext = storageContext(appContext)
      val metaPrefs = deContext.getSharedPreferences(MIGRATION_PREFS_NAME, Context.MODE_PRIVATE)
      val metaKey = KEY_PREFS_MIGRATED_PREFIX + prefsName
      val alreadyMigrated = metaPrefs.getBoolean(metaKey, false)

      if (alreadyMigrated) {
        migratedPrefsInProcess.add(prefsName)
        return
      }

      val strategy = DirectBootPolicy.resolvePrefsMigrationStrategy(
        isUserUnlocked = unlocked,
        alreadyMigrated = false,
        ceIsDistinctFromDe = ceIsDistinct,
      )
      if (strategy == PrefsMigrationStrategy.SKIP) {
        return
      }

      try {
        val cePrefs = appContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val ceEntries = cePrefs.all
        if (ceEntries.isNotEmpty()) {
          val dePrefs = deContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
          val deExisting = dePrefs.all
          val editor = dePrefs.edit()
          var wroteAny = false

          for ((key, value) in ceEntries) {
            if (deExisting.containsKey(key) || value == null) continue
            when (value) {
              is Boolean -> {
                editor.putBoolean(key, value)
                wroteAny = true
              }
              is Int -> {
                editor.putInt(key, value)
                wroteAny = true
              }
              is Long -> {
                editor.putLong(key, value)
                wroteAny = true
              }
              is Float -> {
                editor.putFloat(key, value)
                wroteAny = true
              }
              is String -> {
                editor.putString(key, value)
                wroteAny = true
              }
              is Set<*> -> {
                val stringSet = value.filterIsInstance<String>().toSet()
                editor.putStringSet(key, stringSet)
                wroteAny = true
              }
            }
          }

          val committed = if (wroteAny) editor.commit() else true
          if (!committed) {
            Log.w(TAG, "Failed to commit migrated SharedPreferences for $prefsName")
            return
          }

          try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
              appContext.deleteSharedPreferences(prefsName)
            } else {
              cePrefs.edit().clear().commit()
            }
          } catch (_: Exception) {
            try {
              cePrefs.edit().clear().commit()
            } catch (_: Exception) {
            }
          }
        }

        metaPrefs.edit().putBoolean(metaKey, true).commit()
        migratedPrefsInProcess.add(prefsName)
      } catch (e: Exception) {
        Log.w(TAG, "Could not migrate SharedPreferences $prefsName to DE storage", e)
      }
    }
  }

  private fun isCredentialContextDistinct(appContext: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
    return !appContext.isDeviceProtectedStorage
  }

  private fun copyDatabaseFilesManually(ceDbFile: File, deDbFile: File): Boolean {
    return try {
      val targetDir = deDbFile.parentFile ?: return false
      if (!targetDir.exists()) {
        targetDir.mkdirs()
      }
      val suffixes = listOf("", "-wal", "-shm", "-journal")
      for (suffix in suffixes) {
        val src = File(ceDbFile.path + suffix)
        val dst = File(deDbFile.path + suffix)
        if (src.exists()) {
          src.copyTo(dst, overwrite = true)
        }
      }
      val copied = deDbFile.exists()
      if (copied) {
        for (suffix in suffixes) {
          try {
            File(ceDbFile.path + suffix).delete()
          } catch (_: Exception) {
          }
        }
      }
      copied
    } catch (e: Exception) {
      Log.w(TAG, "Manual database copy to DE storage failed", e)
      false
    }
  }

  internal fun resetInMemoryCacheForTesting() {
    synchronized(migrationLock) {
      databaseMigratedInProcess = false
      migratedPrefsInProcess.clear()
    }
  }
}
