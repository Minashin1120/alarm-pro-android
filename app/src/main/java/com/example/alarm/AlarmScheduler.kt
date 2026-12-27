package com.example.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.MainActivity
import com.example.data.model.AlarmEntity
import com.example.util.AntiOversleepSession
import com.example.util.RingingAlarmSnapshot
import java.util.Calendar
import java.util.concurrent.atomic.AtomicLong

object AlarmScheduler {

  const val ACTION_ALARM_TRIGGER = "com.aistudio.mathwake.ACTION_ALARM_TRIGGER"
  const val EXTRA_ALARM_ID = "extra_alarm_id"
  const val EXTRA_ALARM_LABEL = "extra_alarm_label"
  const val EXTRA_DIFFICULTY = "extra_difficulty"
  const val EXTRA_REQUIRED_COUNT = "extra_required_count"
  const val EXTRA_USE_DEVICE_VOLUME = "extra_use_device_volume"
  const val EXTRA_VOLUME_PERCENT = "extra_volume_percent"
  const val EXTRA_VIBRATE = "extra_vibrate"
  const val EXTRA_QR_REQUIRED = "extra_qr_required"
  const val EXTRA_ANTI_OVERSLEEP_ENABLED = "extra_anti_oversleep_enabled"
  const val EXTRA_ANTI_OVERSLEEP_INTERVAL_MINUTES = "extra_anti_oversleep_interval_minutes"
  const val EXTRA_ANTI_OVERSLEEP_REPEAT_COUNT = "extra_anti_oversleep_repeat_count"
  const val EXTRA_ANTI_OVERSLEEP_SESSION_ID = "extra_anti_oversleep_session_id"
  const val EXTRA_ANTI_OVERSLEEP_STEP = "extra_anti_oversleep_step"
  const val EXTRA_ANTI_OVERSLEEP_TOTAL = "extra_anti_oversleep_total"
  const val EXTRA_ANTI_OVERSLEEP_STAGE = "extra_anti_oversleep_stage"
  const val EXTRA_THIRD_SLEEP_ENABLED = "extra_third_sleep_enabled"
  const val EXTRA_THIRD_SLEEP_INTERVAL_MINUTES = "extra_third_sleep_interval_minutes"
  const val EXTRA_THIRD_SLEEP_REPEAT_COUNT = "extra_third_sleep_repeat_count"
  const val EXTRA_ANTI_OVERSLEEP_V2_ENABLED = "extra_anti_oversleep_v2_enabled"
  const val EXTRA_ANTI_OVERSLEEP_V2_INACTIVITY_MINUTES = "extra_anti_oversleep_v2_inactivity_minutes"
  const val EXTRA_ANTI_OVERSLEEP_V2_CONFIRM_SECONDS = "extra_anti_oversleep_v2_confirm_seconds"
  const val EXTRA_ANTI_OVERSLEEP_V2_MONITOR_MINUTES = "extra_anti_oversleep_v2_monitor_minutes"
  const val EXTRA_ANTI_OVERSLEEP_V2_SESSION_ID = "extra_anti_oversleep_v2_session_id"
  const val EXTRA_ANTI_OVERSLEEP_V2_RETRIGGER_COUNT = "extra_anti_oversleep_v2_retrigger_count"
  const val EXTRA_IS_ANTI_DOZE = "extra_is_anti_doze"
  const val EXTRA_MONITOR_MODE = "extra_monitor_mode"
  const val EXTRA_TRIGGER_ID = "extra_trigger_id"
  const val EXTRA_IS_FOCUS_RECLAIM = "extra_is_focus_reclaim"
  const val EXTRA_IS_TEST_ALARM = "extra_is_test_alarm"
  const val EXTRA_IS_BOOT_RECOVERY = "extra_is_boot_recovery"

  const val LOCK_SCREEN_TEST_ALARM_ID = 999999L
  const val IMMEDIATE_TEST_ALARM_ID = 999998L
  private const val FOLLOWUP_REQUEST_CODE = 888888
  private const val BOOT_RECOVERY_REQUEST_CODE = 888889
  private const val ALARM_CLOCK_SHOW_REQUEST_CODE = 888890
  private val triggerIdCounter = AtomicLong(0L)

  fun nextTriggerId(): Long {
    val now = System.currentTimeMillis().coerceAtLeast(1L)
    return triggerIdCounter.updateAndGet { prev ->
      if (now > prev) now else prev + 1L
    }
  }

  fun scheduleAlarm(
    context: Context,
    alarm: AlarmEntity,
    minTriggerAtMillis: Long? = null,
  ) {
    // Anti-doze rules are activated immediately on add/start and never scheduled in advance.
    if (!alarm.isEnabled || alarm.isAntiDoze) {
      cancelAlarmById(context, alarm.id)
      return
    }

    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return

    // Cancel any existing PendingIntent for this alarm ID before scheduling so stale extras
    // or OEM-cached alarm entries cannot survive an edit.
    cancelAlarmById(context, alarm.id)

    val intent = Intent(context, AlarmReceiver::class.java).apply {
      action = ACTION_ALARM_TRIGGER
      putExtra(EXTRA_ALARM_ID, alarm.id)
      putExtra(EXTRA_ALARM_LABEL, alarm.label)
      putExtra(EXTRA_DIFFICULTY, alarm.difficulty)
      putExtra(EXTRA_REQUIRED_COUNT, alarm.requiredCorrectCount)
      putExtra(EXTRA_USE_DEVICE_VOLUME, alarm.useDeviceVolume)
      putExtra(EXTRA_VOLUME_PERCENT, alarm.volumePercent)
      putExtra(EXTRA_VIBRATE, alarm.vibrate)
      putExtra(EXTRA_QR_REQUIRED, alarm.qrRequired)
      putExtra(EXTRA_ANTI_OVERSLEEP_ENABLED, alarm.antiOversleepEnabled)
      putExtra(EXTRA_ANTI_OVERSLEEP_INTERVAL_MINUTES, alarm.antiOversleepIntervalMinutes)
      putExtra(EXTRA_ANTI_OVERSLEEP_REPEAT_COUNT, alarm.antiOversleepRepeatCount)
      putExtra(EXTRA_THIRD_SLEEP_ENABLED, alarm.antiOversleepEnabled && alarm.thirdSleepEnabled)
      putExtra(EXTRA_THIRD_SLEEP_INTERVAL_MINUTES, alarm.thirdSleepIntervalMinutes)
      putExtra(EXTRA_THIRD_SLEEP_REPEAT_COUNT, alarm.thirdSleepRepeatCount)
      putExtra(EXTRA_ANTI_OVERSLEEP_V2_ENABLED, alarm.antiOversleepV2Enabled)
      putExtra(EXTRA_ANTI_OVERSLEEP_V2_INACTIVITY_MINUTES, alarm.antiOversleepV2InactivityMinutes)
      putExtra(EXTRA_ANTI_OVERSLEEP_V2_CONFIRM_SECONDS, alarm.antiOversleepV2ConfirmSeconds)
      putExtra(EXTRA_ANTI_OVERSLEEP_V2_MONITOR_MINUTES, alarm.antiOversleepV2MonitorMinutes)
      putExtra(EXTRA_IS_ANTI_DOZE, alarm.isAntiDoze)
    }

    val pendingIntent = PendingIntent.getBroadcast(
      context,
      alarm.id.toInt(),
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val now = Calendar.getInstance()
    val triggerAtMillis = calculateNextTriggerTime(
      alarm = alarm,
      now = now,
      minTriggerAtMillis = minTriggerAtMillis ?: now.timeInMillis,
    )
    scheduleExactOrFallback(context, alarmManager, triggerAtMillis, pendingIntent)
  }

  fun scheduleAntiOversleepFollowup(
    context: Context,
    session: AntiOversleepSession,
    triggerAtMillis: Long = session.nextTriggerAtMillis
  ) {
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return

    cancelAntiOversleepFollowup(context)

    val intent = Intent(context, AlarmReceiver::class.java).apply {
      action = ACTION_ALARM_TRIGGER
      putExtra(EXTRA_ALARM_ID, session.sourceAlarmId)
      putExtra(EXTRA_ALARM_LABEL, session.label)
      putExtra(EXTRA_DIFFICULTY, session.difficulty)
      putExtra(EXTRA_REQUIRED_COUNT, session.requiredCorrectCount)
      putExtra(EXTRA_USE_DEVICE_VOLUME, session.useDeviceVolume)
      putExtra(EXTRA_VOLUME_PERCENT, session.volumePercent)
      putExtra(EXTRA_VIBRATE, session.vibrate)
      putExtra(EXTRA_QR_REQUIRED, session.qrRequired)
      putExtra(EXTRA_ANTI_OVERSLEEP_ENABLED, true)
      putExtra(EXTRA_ANTI_OVERSLEEP_INTERVAL_MINUTES, session.intervalMinutes)
      putExtra(EXTRA_ANTI_OVERSLEEP_REPEAT_COUNT, session.totalRepeats)
      putExtra(EXTRA_ANTI_OVERSLEEP_SESSION_ID, session.sessionId)
      putExtra(EXTRA_ANTI_OVERSLEEP_STEP, session.currentStep)
      putExtra(EXTRA_ANTI_OVERSLEEP_TOTAL, session.totalRepeats)
      putExtra(EXTRA_ANTI_OVERSLEEP_STAGE, session.stage.name)
      putExtra(EXTRA_THIRD_SLEEP_ENABLED, session.thirdSleepEnabled)
      putExtra(EXTRA_THIRD_SLEEP_INTERVAL_MINUTES, session.thirdSleepIntervalMinutes)
      putExtra(EXTRA_THIRD_SLEEP_REPEAT_COUNT, session.thirdSleepRepeatCount)
      putExtra(EXTRA_ANTI_OVERSLEEP_V2_ENABLED, session.antiOversleepV2Enabled)
      putExtra(EXTRA_ANTI_OVERSLEEP_V2_INACTIVITY_MINUTES, session.antiOversleepV2InactivityMinutes)
      putExtra(EXTRA_ANTI_OVERSLEEP_V2_CONFIRM_SECONDS, session.antiOversleepV2ConfirmSeconds)
      putExtra(EXTRA_ANTI_OVERSLEEP_V2_MONITOR_MINUTES, session.antiOversleepV2MonitorMinutes)
    }

    val pendingIntent = PendingIntent.getBroadcast(
      context,
      FOLLOWUP_REQUEST_CODE,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    scheduleExactOrFallback(context, alarmManager, triggerAtMillis, pendingIntent)
  }

  fun cancelAntiOversleepFollowup(context: Context) {
    cancelPendingBroadcast(context, FOLLOWUP_REQUEST_CODE)
  }

  fun scheduleBootRecoveryAlarm(
    context: Context,
    snapshot: RingingAlarmSnapshot,
    triggerAtMillis: Long,
  ) {
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return

    cancelBootRecoveryAlarm(context)

    val intent = Intent(context, AlarmReceiver::class.java).apply {
      action = ACTION_ALARM_TRIGGER
      putExtra(EXTRA_ALARM_ID, snapshot.alarmId)
      putExtra(EXTRA_ALARM_LABEL, snapshot.label)
      putExtra(EXTRA_DIFFICULTY, snapshot.difficulty)
      putExtra(EXTRA_REQUIRED_COUNT, snapshot.requiredCorrectCount)
      putExtra(EXTRA_USE_DEVICE_VOLUME, snapshot.useDeviceVolume)
      putExtra(EXTRA_VOLUME_PERCENT, snapshot.volumePercent)
      putExtra(EXTRA_VIBRATE, snapshot.vibrate)
      putExtra(EXTRA_QR_REQUIRED, snapshot.qrRequired)
      putExtra(EXTRA_ANTI_OVERSLEEP_ENABLED, false)
      putExtra(EXTRA_ANTI_OVERSLEEP_V2_ENABLED, snapshot.antiOversleepV2Enabled)
      putExtra(EXTRA_ANTI_OVERSLEEP_V2_INACTIVITY_MINUTES, snapshot.antiOversleepV2InactivityMinutes)
      putExtra(EXTRA_ANTI_OVERSLEEP_V2_CONFIRM_SECONDS, snapshot.antiOversleepV2ConfirmSeconds)
      putExtra(EXTRA_ANTI_OVERSLEEP_V2_MONITOR_MINUTES, snapshot.antiOversleepV2MonitorMinutes)
      putExtra(EXTRA_IS_BOOT_RECOVERY, true)
    }

    val pendingIntent = PendingIntent.getBroadcast(
      context,
      BOOT_RECOVERY_REQUEST_CODE,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    scheduleExactOrFallback(context, alarmManager, triggerAtMillis, pendingIntent)
  }

  fun cancelBootRecoveryAlarm(context: Context) {
    cancelPendingBroadcast(context, BOOT_RECOVERY_REQUEST_CODE)
  }

  private fun scheduleExactOrFallback(
    context: Context,
    alarmManager: AlarmManager,
    triggerAtMillis: Long,
    pendingIntent: PendingIntent
  ) {
    val safeTrigger = triggerAtMillis.coerceAtLeast(System.currentTimeMillis() + 500L)
    val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
    if (canExact) {
      // Use setAlarmClock so Doze mode never throttles 1-5 minute anti-oversleep follow-ups
      // and Android 12-16 grants full background foreground-service launch exemptions.
      try {
        val showIntent = PendingIntent.getActivity(
          context.applicationContext,
          ALARM_CLOCK_SHOW_REQUEST_CODE,
          Intent(context.applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
          },
          PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        alarmManager.setAlarmClock(
          AlarmManager.AlarmClockInfo(safeTrigger, showIntent),
          pendingIntent,
        )
        return
      } catch (_: SecurityException) {
        // Fallback below
      } catch (_: Exception) {
        // Fallback below
      }
      try {
        alarmManager.setExactAndAllowWhileIdle(
          AlarmManager.RTC_WAKEUP,
          safeTrigger,
          pendingIntent
        )
        return
      } catch (_: SecurityException) {
        // Fallback below
      }
    }
    alarmManager.setAndAllowWhileIdle(
      AlarmManager.RTC_WAKEUP,
      safeTrigger,
      pendingIntent
    )
  }

  fun cancelAlarm(context: Context, alarm: AlarmEntity) {
    cancelAlarmById(context, alarm.id)
  }

  fun cancelAlarmById(context: Context, alarmId: Long) {
    cancelPendingBroadcast(context, alarmId.toInt())
  }

  private fun cancelPendingBroadcast(context: Context, requestCode: Int) {
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
    val intent = Intent(context, AlarmReceiver::class.java).apply {
      action = ACTION_ALARM_TRIGGER
    }
    val pendingIntent = PendingIntent.getBroadcast(
      context,
      requestCode,
      intent,
      PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
    ) ?: return
    alarmManager.cancel(pendingIntent)
    pendingIntent.cancel()
  }

  fun calculateNextTriggerTime(
    alarm: AlarmEntity,
    now: Calendar = Calendar.getInstance(),
    minTriggerAtMillis: Long = now.timeInMillis,
  ): Long {
    val effectiveMinMillis = maxOf(now.timeInMillis, minTriggerAtMillis)

    fun buildCandidateForDayOffset(dayOffset: Int): Calendar {
      // Advance the calendar day BEFORE setting wall-clock hour/minute so DST spring-forward
      // normalization on day 0 cannot carry a +1h shift onto day 1+.
      return (now.clone() as Calendar).apply {
        add(Calendar.DAY_OF_YEAR, dayOffset)
        set(Calendar.HOUR_OF_DAY, alarm.hour)
        set(Calendar.MINUTE, alarm.minute)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
      }
    }

    // One-time alarm
    if (alarm.daysOfWeek == 0) {
      val today = buildCandidateForDayOffset(0)
      if (today.timeInMillis > effectiveMinMillis) {
        return today.timeInMillis
      }
      return buildCandidateForDayOffset(1).timeInMillis
    }

    // Repeating alarm
    // In Java Calendar, SUNDAY=1, MONDAY=2, ... SATURDAY=7
    // In our bitmask: 0: Mon, 1: Tue, 2: Wed, 3: Thu, 4: Fri, 5: Sat, 6: Sun
    for (dayOffset in 0..8) {
      val candidate = buildCandidateForDayOffset(dayOffset)
      if (candidate.timeInMillis > effectiveMinMillis) {
        val calDay = candidate.get(Calendar.DAY_OF_WEEK)
        val bitIndex = when (calDay) {
          Calendar.MONDAY -> 0
          Calendar.TUESDAY -> 1
          Calendar.WEDNESDAY -> 2
          Calendar.THURSDAY -> 3
          Calendar.FRIDAY -> 4
          Calendar.SATURDAY -> 5
          Calendar.SUNDAY -> 6
          else -> 0
        }
        if (alarm.isDaySelected(bitIndex)) {
          return candidate.timeInMillis
        }
      }
    }

    // Fallback: next day at the configured hour:minute
    return buildCandidateForDayOffset(1).timeInMillis
  }

  fun scheduleLockScreenTest(context: Context, alarm: AlarmEntity, delaySeconds: Int = 5) {
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
    cancelPendingBroadcast(context, LOCK_SCREEN_TEST_ALARM_ID.toInt())
    val intent = Intent(context, AlarmReceiver::class.java).apply {
      action = ACTION_ALARM_TRIGGER
      putExtra(EXTRA_ALARM_ID, LOCK_SCREEN_TEST_ALARM_ID)
      putExtra(EXTRA_ALARM_LABEL, "${alarm.label} (ロック画面テスト)")
      putExtra(EXTRA_DIFFICULTY, alarm.difficulty)
      putExtra(EXTRA_REQUIRED_COUNT, alarm.requiredCorrectCount)
      putExtra(EXTRA_USE_DEVICE_VOLUME, alarm.useDeviceVolume)
      putExtra(EXTRA_VOLUME_PERCENT, alarm.volumePercent)
      putExtra(EXTRA_VIBRATE, alarm.vibrate)
      putExtra(EXTRA_QR_REQUIRED, alarm.qrRequired)
      // Do not trigger anti-oversleep lock during a manual test run.
      putExtra(EXTRA_ANTI_OVERSLEEP_ENABLED, false)
      putExtra(EXTRA_ANTI_OVERSLEEP_V2_ENABLED, false)
      putExtra(EXTRA_IS_TEST_ALARM, true)
    }

    val pendingIntent = PendingIntent.getBroadcast(
      context,
      LOCK_SCREEN_TEST_ALARM_ID.toInt(),
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val triggerAtMillis = System.currentTimeMillis() + (delaySeconds * 1000L)
    scheduleExactOrFallback(context, alarmManager, triggerAtMillis, pendingIntent)
  }
}
