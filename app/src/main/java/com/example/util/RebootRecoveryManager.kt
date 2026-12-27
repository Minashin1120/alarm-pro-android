package com.example.util

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.example.alarm.AlarmScheduler
import com.example.alarm.AlarmService
import com.example.alarm.AlarmTriggerResolver
import com.example.alarm.MathWakeDeviceAdminReceiver

/**
 * Snapshot of a regular (non-anti-oversleep, non-test) alarm that was actively ringing.
 *
 * Used only to decide whether to retry the alarm if the device reboots while ringing.
 */
data class RingingAlarmSnapshot(
  val alarmId: Long,
  val label: String,
  val difficulty: String,
  val requiredCorrectCount: Int,
  val useDeviceVolume: Boolean,
  val volumePercent: Int,
  val vibrate: Boolean,
  val qrRequired: Boolean,
  val bootCount: Int = -1,
  val antiOversleepV2Enabled: Boolean = false,
  val antiOversleepV2InactivityMinutes: Int = AntiOversleepV2StateMachine.DEFAULT_INACTIVITY_MINUTES,
  val antiOversleepV2ConfirmSeconds: Int = AntiOversleepV2StateMachine.DEFAULT_CONFIRM_SECONDS,
  val antiOversleepV2MonitorMinutes: Int = AntiOversleepV2StateMachine.DEFAULT_MONITOR_MINUTES,
)

/**
 * Action to take after a device reboot when a regular alarm was interrupted while ringing.
 */
sealed class RingingAlarmBootAction {
  data object None : RingingAlarmBootAction()
  data object Discard : RingingAlarmBootAction()
  data class RetryImmediately(val snapshot: RingingAlarmSnapshot) : RingingAlarmBootAction()
}

/**
 * Pure decision logic for reboot recovery behavior so all edge cases can be verified in JVM tests.
 */
object RebootRecoveryPolicy {

  const val DEFAULT_RESUME_AFTER_REBOOT = false

  /**
   * Returns true when both boot counts are valid and differ, proving a device reboot occurred
   * since the state was persisted (as opposed to an in-session app process restart).
   */
  fun hasDeviceRebootedSince(recordedBootCount: Int, currentBootCount: Int): Boolean {
    return recordedBootCount >= 0 && currentBootCount >= 0 && recordedBootCount != currentBootCount
  }

  /**
   * Decides what to do on boot if a regular alarm was ringing before the device restarted.
   */
  fun resolveRingingAlarmBootAction(
    snapshot: RingingAlarmSnapshot?,
    resumeAfterReboot: Boolean,
  ): RingingAlarmBootAction {
    if (snapshot == null) return RingingAlarmBootAction.None
    return if (resumeAfterReboot) {
      RingingAlarmBootAction.RetryImmediately(snapshot)
    } else {
      RingingAlarmBootAction.Discard
    }
  }

  /**
   * Returns true when a persisted ringing snapshot survived a reboot while reboot recovery is off.
   */
  fun shouldDiscardStaleRingingAlarm(
    snapshot: RingingAlarmSnapshot?,
    currentBootCount: Int,
    resumeAfterReboot: Boolean,
  ): Boolean {
    if (snapshot == null || resumeAfterReboot) return false
    return hasDeviceRebootedSince(snapshot.bootCount, currentBootCount)
  }
}

/**
 * Stores the user's opt-in preference for resuming alarms / anti-oversleep sessions after a
 * device reboot (disabled by default) and tracks interrupted regular alarms for optional retry.
 */
object RebootRecoveryManager {

  private const val SETTINGS_PREFS_NAME = "mathwake_reboot_recovery_settings"
  private const val KEY_RESUME_AFTER_REBOOT = "resume_after_reboot"

  private const val RINGING_PREFS_NAME = "mathwake_active_ringing_alarm"
  private const val KEY_ACTIVE = "active"
  private const val KEY_ALARM_ID = "alarm_id"
  private const val KEY_LABEL = "label"
  private const val KEY_DIFFICULTY = "difficulty"
  private const val KEY_REQUIRED_COUNT = "required_count"
  private const val KEY_USE_DEVICE_VOLUME = "use_device_volume"
  private const val KEY_VOLUME_PERCENT = "volume_percent"
  private const val KEY_VIBRATE = "vibrate"
  private const val KEY_QR_REQUIRED = "qr_required"
  private const val KEY_BOOT_COUNT = "boot_count"
  private const val KEY_V2_ENABLED = "v2_enabled"
  private const val KEY_V2_INACTIVITY_MINUTES = "v2_inactivity_minutes"
  private const val KEY_V2_CONFIRM_SECONDS = "v2_confirm_seconds"
  private const val KEY_V2_MONITOR_MINUTES = "v2_monitor_minutes"

  private const val BOOT_IMMEDIATE_DELAY_MS = 3_000L

  @Volatile
  private var cachedBootCount: Int = -1

  fun isResumeAfterRebootEnabled(context: Context): Boolean {
    val prefs = context.applicationContext.getSharedPreferences(
      SETTINGS_PREFS_NAME,
      Context.MODE_PRIVATE
    )
    return prefs.getBoolean(
      KEY_RESUME_AFTER_REBOOT,
      RebootRecoveryPolicy.DEFAULT_RESUME_AFTER_REBOOT
    )
  }

  fun setResumeAfterRebootEnabled(context: Context, enabled: Boolean) {
    context.applicationContext
      .getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
      .edit()
      .putBoolean(KEY_RESUME_AFTER_REBOOT, enabled)
      .commit()
  }

  /**
   * Returns the system's monotonically increasing boot counter (API 24+), or -1 if unavailable.
   * Cached in memory because the boot counter cannot change while this process stays alive.
   */
  fun currentBootCount(context: Context): Int {
    val cached = cachedBootCount
    if (cached >= 0) return cached
    return try {
      val count = Settings.Global.getInt(
        context.applicationContext.contentResolver,
        Settings.Global.BOOT_COUNT,
        -1
      )
      if (count >= 0) {
        cachedBootCount = count
      }
      count
    } catch (_: Exception) {
      -1
    }
  }

  @Synchronized
  fun recordRingingAlarm(
    context: Context,
    alarmId: Long,
    label: String,
    difficulty: String,
    requiredCorrectCount: Int,
    useDeviceVolume: Boolean,
    volumePercent: Int,
    vibrate: Boolean,
    qrRequired: Boolean,
    antiOversleepV2Enabled: Boolean = false,
    antiOversleepV2InactivityMinutes: Int = AntiOversleepV2StateMachine.DEFAULT_INACTIVITY_MINUTES,
    antiOversleepV2ConfirmSeconds: Int = AntiOversleepV2StateMachine.DEFAULT_CONFIRM_SECONDS,
    antiOversleepV2MonitorMinutes: Int = AntiOversleepV2StateMachine.DEFAULT_MONITOR_MINUTES,
  ) {
    val bootCount = currentBootCount(context)
    context.applicationContext
      .getSharedPreferences(RINGING_PREFS_NAME, Context.MODE_PRIVATE)
      .edit()
      .putBoolean(KEY_ACTIVE, true)
      .putLong(KEY_ALARM_ID, alarmId)
      .putString(KEY_LABEL, label)
      .putString(KEY_DIFFICULTY, AlarmTriggerResolver.normalizeDifficulty(difficulty))
      .putInt(KEY_REQUIRED_COUNT, requiredCorrectCount.coerceAtLeast(1))
      .putBoolean(KEY_USE_DEVICE_VOLUME, useDeviceVolume)
      .putInt(KEY_VOLUME_PERCENT, volumePercent.coerceIn(0, 100))
      .putBoolean(KEY_VIBRATE, vibrate)
      .putBoolean(KEY_QR_REQUIRED, qrRequired)
      .putInt(KEY_BOOT_COUNT, bootCount)
      .putBoolean(KEY_V2_ENABLED, antiOversleepV2Enabled)
      .putInt(
        KEY_V2_INACTIVITY_MINUTES,
        AntiOversleepV2StateMachine.clampInactivityMinutes(antiOversleepV2InactivityMinutes),
      )
      .putInt(
        KEY_V2_CONFIRM_SECONDS,
        AntiOversleepV2StateMachine.clampConfirmSeconds(antiOversleepV2ConfirmSeconds),
      )
      .putInt(
        KEY_V2_MONITOR_MINUTES,
        AntiOversleepV2StateMachine.clampMonitorMinutes(antiOversleepV2MonitorMinutes),
      )
      .commit()
  }

  @Synchronized
  fun getPendingRingingAlarm(context: Context): RingingAlarmSnapshot? {
    val prefs = context.applicationContext.getSharedPreferences(
      RINGING_PREFS_NAME,
      Context.MODE_PRIVATE
    )
    if (!prefs.getBoolean(KEY_ACTIVE, false)) return null

    val alarmId = prefs.getLong(KEY_ALARM_ID, -1L)
    if (alarmId <= 0L) return null

    return RingingAlarmSnapshot(
      alarmId = alarmId,
      label = prefs.getString(KEY_LABEL, "アラーム") ?: "アラーム",
      difficulty = AlarmTriggerResolver.normalizeDifficulty(
        prefs.getString(KEY_DIFFICULTY, "MEDIUM")
      ),
      requiredCorrectCount = prefs.getInt(KEY_REQUIRED_COUNT, 3).coerceAtLeast(1),
      useDeviceVolume = prefs.getBoolean(KEY_USE_DEVICE_VOLUME, false),
      volumePercent = prefs.getInt(KEY_VOLUME_PERCENT, 85).coerceIn(0, 100),
      vibrate = prefs.getBoolean(KEY_VIBRATE, true),
      qrRequired = prefs.getBoolean(KEY_QR_REQUIRED, false),
      bootCount = prefs.getInt(KEY_BOOT_COUNT, -1),
      antiOversleepV2Enabled = prefs.getBoolean(KEY_V2_ENABLED, false),
      antiOversleepV2InactivityMinutes = AntiOversleepV2StateMachine.clampInactivityMinutes(
        prefs.getInt(KEY_V2_INACTIVITY_MINUTES, AntiOversleepV2StateMachine.DEFAULT_INACTIVITY_MINUTES)
      ),
      antiOversleepV2ConfirmSeconds = AntiOversleepV2StateMachine.clampConfirmSeconds(
        prefs.getInt(KEY_V2_CONFIRM_SECONDS, AntiOversleepV2StateMachine.DEFAULT_CONFIRM_SECONDS)
      ),
      antiOversleepV2MonitorMinutes = AntiOversleepV2StateMachine.clampMonitorMinutes(
        prefs.getInt(KEY_V2_MONITOR_MINUTES, AntiOversleepV2StateMachine.DEFAULT_MONITOR_MINUTES)
      ),
    )
  }

  @Synchronized
  fun clearRingingAlarm(context: Context) {
    context.applicationContext
      .getSharedPreferences(RINGING_PREFS_NAME, Context.MODE_PRIVATE)
      .edit()
      .clear()
      .commit()
  }

  /**
   * Handles any regular alarm that was interrupted by a device reboot.
   *
   * When reboot recovery is disabled (the default), clears the snapshot and cleans up any
   * leftover audio/keyguard state without retrying the alarm.
   */
  @Synchronized
  fun recoverRingingAlarmAfterBoot(context: Context) {
    val appContext = context.applicationContext
    // Delayed ACTION_BOOT_COMPLETED can arrive after the user already started or triggered an
    // alarm on this boot; never touch live ringing audio, keyguard lock, or snapshots.
    if (AlarmService.isStartingOrActive()) {
      return
    }
    // If an anti-oversleep v1 or v2 session was resumed on boot, let it own the ring lifecycle.
    if (AntiOversleepManager.isLocked(appContext) || AntiOversleepV2Manager.isActive(appContext)) {
      clearRingingAlarm(appContext)
      AlarmScheduler.cancelBootRecoveryAlarm(appContext)
      return
    }

    val snapshot = getPendingRingingAlarm(appContext)
    val currentBoot = currentBootCount(appContext)
    if (snapshot != null && snapshot.bootCount >= 0 && currentBoot >= 0 && snapshot.bootCount == currentBoot) {
      // Snapshot belongs to the current boot (e.g., delayed BOOT_COMPLETED); leave untouched.
      return
    }
    val resumeEnabled = isResumeAfterRebootEnabled(appContext)
    when (
      val action = RebootRecoveryPolicy.resolveRingingAlarmBootAction(snapshot, resumeEnabled)
    ) {
      RingingAlarmBootAction.None -> {
        AlarmScheduler.cancelBootRecoveryAlarm(appContext)
        // Clear both leftover audio overrides and any Device Admin keyguard lock (e.g. test-alarm reboot).
        cleanupInterruptedAlarmArtifacts(appContext, clearKeyguardLock = true)
      }
      RingingAlarmBootAction.Discard -> {
        clearRingingAlarm(appContext)
        AlarmScheduler.cancelBootRecoveryAlarm(appContext)
        cleanupInterruptedAlarmArtifacts(appContext, clearKeyguardLock = true)
      }
      is RingingAlarmBootAction.RetryImmediately -> {
        val refreshed = action.snapshot.copy(bootCount = currentBoot)
        recordRingingAlarm(
          context = appContext,
          alarmId = refreshed.alarmId,
          label = refreshed.label,
          difficulty = refreshed.difficulty,
          requiredCorrectCount = refreshed.requiredCorrectCount,
          useDeviceVolume = refreshed.useDeviceVolume,
          volumePercent = refreshed.volumePercent,
          vibrate = refreshed.vibrate,
          qrRequired = refreshed.qrRequired,
          antiOversleepV2Enabled = refreshed.antiOversleepV2Enabled,
          antiOversleepV2InactivityMinutes = refreshed.antiOversleepV2InactivityMinutes,
          antiOversleepV2ConfirmSeconds = refreshed.antiOversleepV2ConfirmSeconds,
          antiOversleepV2MonitorMinutes = refreshed.antiOversleepV2MonitorMinutes,
        )
        AlarmScheduler.scheduleBootRecoveryAlarm(
          context = appContext,
          snapshot = refreshed,
          triggerAtMillis = System.currentTimeMillis() + BOOT_IMMEDIATE_DELAY_MS,
        )
      }
    }
  }

  /**
   * Safety net if the app opens before ACTION_BOOT_COMPLETED is delivered after a reboot.
   */
  @Synchronized
  fun pruneAfterRebootIfDisabled(context: Context) {
    val appContext = context.applicationContext
    if (AlarmService.isStartingOrActive()) return
    val snapshot = getPendingRingingAlarm(appContext) ?: return
    val currentBoot = currentBootCount(appContext)
    val resumeEnabled = isResumeAfterRebootEnabled(appContext)
    if (RebootRecoveryPolicy.shouldDiscardStaleRingingAlarm(snapshot, currentBoot, resumeEnabled)) {
      clearRingingAlarm(appContext)
      AlarmScheduler.cancelBootRecoveryAlarm(appContext)
      cleanupInterruptedAlarmArtifacts(appContext, clearKeyguardLock = true)
    }
  }

  /**
   * Restores device audio overrides and (when an active ring was interrupted) clears the
   * Device Admin keyguard restriction so the device returns to a normal state after reboot.
   */
  fun cleanupInterruptedAlarmArtifacts(context: Context, clearKeyguardLock: Boolean) {
    val appContext = context.applicationContext
    AlarmService.restoreSystemAudioState(appContext)
    if (clearKeyguardLock) {
      clearDeviceAdminKeyguardLock(appContext)
    }
  }

  fun clearDeviceAdminKeyguardLock(context: Context) {
    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
      ?: return
    val comp = ComponentName(context, MathWakeDeviceAdminReceiver::class.java)
    if (dpm.isAdminActive(comp)) {
      try {
        dpm.setKeyguardDisabledFeatures(
          comp,
          DevicePolicyManager.KEYGUARD_DISABLE_FEATURES_NONE
        )
      } catch (_: Exception) {
      }
    }
  }
}
