package com.example.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import com.example.ActiveAlarmActivity
import com.example.data.AppDatabase
import com.example.util.AntiOversleepManager
import com.example.util.AntiOversleepStateMachine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AlarmReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context, intent: Intent) {
    val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val wakeLock = powerManager?.newWakeLock(
      PowerManager.PARTIAL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
      "MathWake:AlarmReceiverWakeLock"
    )
    wakeLock?.acquire(60_000L) // 1 minute timeout safeguard

    val alarmId = intent.getLongExtra(AlarmScheduler.EXTRA_ALARM_ID, -1L)
    val label = intent.getStringExtra(AlarmScheduler.EXTRA_ALARM_LABEL) ?: "アラーム"
    val difficulty = intent.getStringExtra(AlarmScheduler.EXTRA_DIFFICULTY) ?: "MEDIUM"
    val requiredCount = intent.getIntExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, 3)
    val useDeviceVolume = intent.getBooleanExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, false)
    val volumePercent = intent.getIntExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, 85)
    val vibrate = intent.getBooleanExtra(AlarmScheduler.EXTRA_VIBRATE, true)
    val qrRequired = intent.getBooleanExtra(AlarmScheduler.EXTRA_QR_REQUIRED, false)

    val antiOversleepEnabled =
      intent.getBooleanExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_ENABLED, false)
    val antiOversleepIntervalMinutes = intent.getIntExtra(
      AlarmScheduler.EXTRA_ANTI_OVERSLEEP_INTERVAL_MINUTES,
      AntiOversleepStateMachine.DEFAULT_INTERVAL_MINUTES
    )
    val antiOversleepRepeatCount = intent.getIntExtra(
      AlarmScheduler.EXTRA_ANTI_OVERSLEEP_REPEAT_COUNT,
      AntiOversleepStateMachine.DEFAULT_REPEAT_COUNT
    )
    val incomingSessionId =
      intent.getLongExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_SESSION_ID, 0L)
    val incomingStep =
      intent.getIntExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STEP, -1)
    val incomingTotal =
      intent.getIntExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_TOTAL, 0)

    val isExistingSessionTrigger = incomingSessionId > 0L && incomingStep >= 0
    val isLockScreenTest = alarmId == AlarmScheduler.LOCK_SCREEN_TEST_ALARM_ID

    var activeSessionId = 0L
    var activeStep = -1
    var activeTotal = 0
    var activeIntervalMinutes = 0

    if (isExistingSessionTrigger) {
      if (incomingStep > 0) {
        AntiOversleepManager.markFollowupRinging(context, incomingSessionId, incomingStep)
      }
      activeSessionId = incomingSessionId
      activeStep = incomingStep
      activeTotal = incomingTotal.coerceAtLeast(1)
      activeIntervalMinutes = AntiOversleepStateMachine.clampIntervalMinutes(
        antiOversleepIntervalMinutes
      )
    } else if (antiOversleepEnabled && alarmId > 0L && !isLockScreenTest) {
      // Lock the app immediately as soon as the initial alarm fires.
      val started = AntiOversleepManager.startFromInitialTrigger(
        context = context,
        sourceAlarmId = alarmId,
        label = label,
        difficulty = difficulty,
        requiredCorrectCount = requiredCount,
        useDeviceVolume = useDeviceVolume,
        volumePercent = volumePercent,
        vibrate = vibrate,
        qrRequired = qrRequired,
        intervalMinutes = antiOversleepIntervalMinutes,
        repeatCount = antiOversleepRepeatCount,
      )
      if (started != null) {
        activeSessionId = started.sessionId
        activeStep = started.currentStep
        activeTotal = started.totalRepeats
        activeIntervalMinutes = started.intervalMinutes
      }
    }

    // 1. Start AlarmService (Foreground Service)
    val serviceIntent = Intent(context, AlarmService::class.java).apply {
      action = AlarmService.ACTION_START_ALARM
      putExtra(AlarmScheduler.EXTRA_ALARM_ID, alarmId)
      putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, label)
      putExtra(AlarmScheduler.EXTRA_DIFFICULTY, difficulty)
      putExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, requiredCount)
      putExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, useDeviceVolume)
      putExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, volumePercent)
      putExtra(AlarmScheduler.EXTRA_VIBRATE, vibrate)
      putExtra(AlarmScheduler.EXTRA_QR_REQUIRED, qrRequired)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_SESSION_ID, activeSessionId)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STEP, activeStep)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_TOTAL, activeTotal)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_INTERVAL_MINUTES, activeIntervalMinutes)
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      context.startForegroundService(serviceIntent)
    } else {
      context.startService(serviceIntent)
    }

    // 2. Launch ActiveAlarmActivity directly over lock screen
    val activityIntent = Intent(context, ActiveAlarmActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or
              Intent.FLAG_ACTIVITY_CLEAR_TOP or
              Intent.FLAG_ACTIVITY_SINGLE_TOP
      putExtra(AlarmScheduler.EXTRA_ALARM_ID, alarmId)
      putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, label)
      putExtra(AlarmScheduler.EXTRA_DIFFICULTY, difficulty)
      putExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, requiredCount)
      putExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, useDeviceVolume)
      putExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, volumePercent)
      putExtra(AlarmScheduler.EXTRA_QR_REQUIRED, qrRequired)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_SESSION_ID, activeSessionId)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STEP, activeStep)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_TOTAL, activeTotal)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_INTERVAL_MINUTES, activeIntervalMinutes)
    }
    context.startActivity(activityIntent)

    // 3. Reschedule repeating alarm or mark one-time alarm as disabled
    // Skip for follow-up triggers because the original alarm was already handled on initial fire.
    if (alarmId > 0L && !isLockScreenTest && !isExistingSessionTrigger) {
      CoroutineScope(Dispatchers.IO).launch {
        try {
          val db = AppDatabase.getDatabase(context)
          val alarm = db.alarmDao().getAlarmById(alarmId)
          if (alarm != null) {
            if (alarm.daysOfWeek != 0) {
              // Repeating alarm: reschedule for next occurrence
              AlarmScheduler.scheduleAlarm(context, alarm)
            } else {
              // One-time alarm: disable after firing
              db.alarmDao().updateAlarm(alarm.copy(isEnabled = false))
            }
          }
        } catch (_: Exception) {
        } finally {
          if (wakeLock?.isHeld == true) {
            wakeLock.release()
          }
        }
      }
    } else {
      if (wakeLock?.isHeld == true) {
        wakeLock.release()
      }
    }
  }
}
