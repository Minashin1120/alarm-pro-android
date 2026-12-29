package com.example.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import com.example.ActiveAlarmActivity
import com.example.data.AppDatabase
import com.example.data.model.AlarmEntity
import com.example.util.ActivityMonitorMode
import com.example.util.AntiOversleepManager
import com.example.util.AntiOversleepStage
import com.example.util.AntiOversleepStateMachine
import com.example.util.AntiOversleepV2Manager
import com.example.util.AntiOversleepV2StateMachine
import com.example.util.DirectBootStorage
import com.example.util.RebootRecoveryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class AlarmReceiver : BroadcastReceiver() {

  companion object {
    private val dispatchMutex = Mutex()
    private const val REPEAT_RESCHEDULE_GUARD_MS = 65_000L
  }

  override fun onReceive(context: Context, intent: Intent) {
    val pendingResult = goAsync()
    val appContext = context.applicationContext
    val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val wakeLock = try {
      powerManager?.newWakeLock(
        PowerManager.PARTIAL_WAKE_LOCK,
        "MathWake:AlarmReceiverWakeLock"
      )?.apply {
        acquire(60_000L) // 1 minute timeout safeguard
      }
    } catch (_: Exception) {
      null
    }

    val intentPayload = extractIntentPayload(intent)
    val isBootRecovery = intent.getBooleanExtra(AlarmScheduler.EXTRA_IS_BOOT_RECOVERY, false)
    val isExistingSessionTrigger =
      intentPayload.antiOversleepSessionId > 0L && intentPayload.antiOversleepStep >= 0
    val isLockScreenTest = intentPayload.alarmId == AlarmScheduler.LOCK_SCREEN_TEST_ALARM_ID ||
      intentPayload.alarmId == AlarmScheduler.IMMEDIATE_TEST_ALARM_ID ||
      intent.getBooleanExtra(AlarmScheduler.EXTRA_IS_TEST_ALARM, false)

    CoroutineScope(Dispatchers.IO).launch {
      try {
        dispatchMutex.withLock {
          DirectBootStorage.migrateIfUnlocked(appContext)
          val db = if (DirectBootStorage.hasAccessibleDatabase(appContext)) {
            try {
              AppDatabase.getDatabase(appContext)
            } catch (_: Exception) {
              null
            }
          } else {
            null
          }

          var dbAlarm: AlarmEntity? = null
          var dbLookupSucceeded = false
          if (db != null && !isBootRecovery && !isExistingSessionTrigger && !isLockScreenTest && intentPayload.alarmId > 0L) {
            try {
              dbAlarm = db.alarmDao().getAlarmById(intentPayload.alarmId)
              dbLookupSucceeded = true
            } catch (_: Exception) {
              dbLookupSucceeded = false
            }
          }

          val activeSession = AntiOversleepManager.getActiveSession(appContext)
          val activeV2Session = AntiOversleepV2Manager.getActiveSession(appContext)
          val pendingBootRecovery = if (isBootRecovery) {
            RebootRecoveryManager.getPendingRingingAlarm(appContext)
          } else {
            null
          }
          val resumeAfterRebootEnabled = if (isBootRecovery) {
            RebootRecoveryManager.isResumeAfterRebootEnabled(appContext)
          } else {
            false
          }
          val isSameFollowupCurrentlyRinging = isExistingSessionTrigger &&
            AlarmService.isAlarmActive &&
            AlarmService.currentAntiOversleepSessionId == intentPayload.antiOversleepSessionId &&
            AlarmService.currentAntiOversleepStage == intentPayload.antiOversleepStage &&
            AlarmService.currentAntiOversleepStep == intentPayload.antiOversleepStep

          when (
            val decision = AlarmTriggerResolver.resolve(
              intentPayload = intentPayload,
              isLockScreenTest = isLockScreenTest,
              isExistingSessionTrigger = isExistingSessionTrigger,
              dbAlarm = dbAlarm,
              dbLookupSucceeded = dbLookupSucceeded,
              activeSession = activeSession,
              isBootRecovery = isBootRecovery,
              pendingBootRecovery = pendingBootRecovery,
              resumeAfterRebootEnabled = resumeAfterRebootEnabled,
              isQrAlarmCurrentlyRinging = AlarmService.isQrStartingOrRinging(),
              isSameFollowupCurrentlyRinging = isSameFollowupCurrentlyRinging,
              activeV2Session = activeV2Session,
              isAnyAlarmCurrentlyRinging = AlarmService.isStartingOrActive(),
              currentlyRingingAlarmId = AlarmService.activeOrPendingAlarmId(),
              isCurrentAlarmTest = AlarmService.isActiveOrPendingTestAlarm(),
            )
          ) {
            is AlarmTriggerDecision.IgnoreAndCancelAlarm -> {
              AlarmScheduler.cancelAlarmById(appContext, decision.alarmId)
            }

            AlarmTriggerDecision.IgnoreAndCancelFollowup -> {
              AlarmScheduler.cancelAntiOversleepFollowup(appContext)
            }

            AlarmTriggerDecision.IgnoreAndCancelBootRecovery -> {
              AlarmScheduler.cancelBootRecoveryAlarm(appContext)
              RebootRecoveryManager.clearRingingAlarm(appContext)
            }

            is AlarmTriggerDecision.IgnoreWhileAntiOversleepRinging -> {
              executePostFireDbAction(appContext, db, decision.postFireAction)
              if (!AlarmService.isStartingOrActive()) {
                if (activeSession?.isRinging == true) {
                  AntiOversleepManager.resumeRingingAlarm(appContext)
                } else if (activeV2Session?.isRinging == true) {
                  AntiOversleepV2Manager.resumeRingingAlarm(appContext)
                }
              }
            }

            is AlarmTriggerDecision.IgnoreWhileQrAlarmRinging -> {
              executePostFireDbAction(appContext, db, decision.postFireAction)
            }

            is AlarmTriggerDecision.Fire -> {
              fireAlarm(appContext, db, decision, isTestAlarm = isLockScreenTest)
            }
          }
        }
      } catch (_: Exception) {
      } finally {
        if (wakeLock?.isHeld == true) {
          wakeLock.release()
        }
        pendingResult?.finish()
      }
    }
  }

  private fun extractIntentPayload(intent: Intent): AlarmTriggerPayload {
    return AlarmTriggerPayload(
      alarmId = intent.getLongExtra(AlarmScheduler.EXTRA_ALARM_ID, -1L),
      label = intent.getStringExtra(AlarmScheduler.EXTRA_ALARM_LABEL) ?: "アラーム",
      difficulty = AlarmTriggerResolver.normalizeDifficulty(
        intent.getStringExtra(AlarmScheduler.EXTRA_DIFFICULTY)
      ),
      requiredCorrectCount = intent.getIntExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, 3)
        .coerceAtLeast(1),
      useDeviceVolume = intent.getBooleanExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, false),
      volumePercent = intent.getIntExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, 85),
      vibrate = intent.getBooleanExtra(AlarmScheduler.EXTRA_VIBRATE, true),
      qrRequired = intent.getBooleanExtra(AlarmScheduler.EXTRA_QR_REQUIRED, false),
      antiOversleepEnabled = intent.getBooleanExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_ENABLED,
        false
      ),
      antiOversleepIntervalMinutes = intent.getIntExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_INTERVAL_MINUTES,
        AntiOversleepStateMachine.DEFAULT_INTERVAL_MINUTES
      ),
      antiOversleepRepeatCount = intent.getIntExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_REPEAT_COUNT,
        AntiOversleepStateMachine.DEFAULT_REPEAT_COUNT
      ),
      antiOversleepSessionId = intent.getLongExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_SESSION_ID,
        0L
      ),
      antiOversleepStep = intent.getIntExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STEP, -1),
      antiOversleepTotal = intent.getIntExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_TOTAL, 0),
      antiOversleepStage = parseStage(intent.getStringExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STAGE)),
      thirdSleepEnabled = intent.getBooleanExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_ENABLED, false),
      thirdSleepIntervalMinutes = intent.getIntExtra(
        AlarmScheduler.EXTRA_THIRD_SLEEP_INTERVAL_MINUTES,
        AntiOversleepStateMachine.DEFAULT_INTERVAL_MINUTES
      ),
      thirdSleepRepeatCount = intent.getIntExtra(
        AlarmScheduler.EXTRA_THIRD_SLEEP_REPEAT_COUNT,
        AntiOversleepStateMachine.DEFAULT_REPEAT_COUNT
      ),
      antiOversleepV2Enabled = intent.getBooleanExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_ENABLED,
        false
      ),
      antiOversleepV2InactivityMinutes = intent.getIntExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_INACTIVITY_MINUTES,
        AntiOversleepV2StateMachine.DEFAULT_INACTIVITY_MINUTES
      ),
      antiOversleepV2ConfirmSeconds = intent.getIntExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_CONFIRM_SECONDS,
        AntiOversleepV2StateMachine.DEFAULT_CONFIRM_SECONDS
      ),
      antiOversleepV2MonitorMinutes = intent.getIntExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_MONITOR_MINUTES,
        AntiOversleepV2StateMachine.DEFAULT_MONITOR_MINUTES
      ),
      isAntiDoze = intent.getBooleanExtra(AlarmScheduler.EXTRA_IS_ANTI_DOZE, false),
      monitorMode = ActivityMonitorMode.fromName(
        intent.getStringExtra(AlarmScheduler.EXTRA_MONITOR_MODE)
      ),
    )
  }

  private fun parseStage(raw: String?): AntiOversleepStage {
    return try {
      AntiOversleepStage.valueOf(raw ?: AntiOversleepStage.SECOND_SLEEP.name)
    } catch (_: IllegalArgumentException) {
      AntiOversleepStage.SECOND_SLEEP
    }
  }

  private suspend fun fireAlarm(
    context: Context,
    db: AppDatabase?,
    decision: AlarmTriggerDecision.Fire,
    isTestAlarm: Boolean = false,
  ) {
    val payload = decision.payload
    var activeSessionId = payload.antiOversleepSessionId
    var activeStep = payload.antiOversleepStep
    var activeTotal = payload.antiOversleepTotal
    var activeStage = payload.antiOversleepStage
    var activeThirdSleepEnabled = payload.thirdSleepEnabled
    var activeThirdSleepIntervalMinutes = payload.thirdSleepIntervalMinutes
    var activeThirdSleepRepeatCount = payload.thirdSleepRepeatCount
    var activeIntervalMinutes = if (activeSessionId > 0L) {
      AntiOversleepStateMachine.clampIntervalMinutes(payload.antiOversleepIntervalMinutes)
    } else {
      0
    }

    if (decision.postFireAction is AlarmPostFireAction.MarkFollowupRinging) {
      AntiOversleepManager.markFollowupRinging(
        context,
        decision.postFireAction.sessionId,
        decision.postFireAction.step,
      )
    } else if (decision.shouldStartAntiOversleepSession && payload.alarmId > 0L) {
      // Lock the app immediately as soon as the initial alarm fires.
      val started = AntiOversleepManager.startFromInitialTrigger(
        context = context,
        sourceAlarmId = payload.alarmId,
        label = payload.label,
        difficulty = payload.difficulty,
        requiredCorrectCount = payload.requiredCorrectCount,
        useDeviceVolume = payload.useDeviceVolume,
        volumePercent = payload.volumePercent,
        vibrate = payload.vibrate,
        qrRequired = payload.qrRequired,
        intervalMinutes = payload.antiOversleepIntervalMinutes,
        repeatCount = payload.antiOversleepRepeatCount,
        thirdSleepEnabled = payload.thirdSleepEnabled,
        thirdSleepIntervalMinutes = payload.thirdSleepIntervalMinutes,
        thirdSleepRepeatCount = payload.thirdSleepRepeatCount,
        antiOversleepV2Enabled = payload.antiOversleepV2Enabled,
        antiOversleepV2InactivityMinutes = payload.antiOversleepV2InactivityMinutes,
        antiOversleepV2ConfirmSeconds = payload.antiOversleepV2ConfirmSeconds,
        antiOversleepV2MonitorMinutes = payload.antiOversleepV2MonitorMinutes,
      )
      if (started != null) {
        activeSessionId = started.sessionId
        activeStep = started.currentStep
        activeTotal = started.totalRepeats
        activeIntervalMinutes = started.intervalMinutes
        activeStage = started.stage
        activeThirdSleepEnabled = started.thirdSleepEnabled
        activeThirdSleepIntervalMinutes = started.thirdSleepIntervalMinutes
        activeThirdSleepRepeatCount = started.thirdSleepRepeatCount
      }
    }

    if (activeSessionId > 0L) {
      // Clear any leftover waiting notification (including step-0 boot recovery).
      AntiOversleepManager.cancelWaitingNotification(context)
    }

    // Re-check for a concurrent anti-oversleep or QR-required alarm that started ringing while
    // this broadcast was reading Room DB, so a secondary alarm can never overwrite it.
    if (activeSessionId <= 0L) {
      val concurrentSession = AntiOversleepManager.getActiveSession(context)
      if (concurrentSession?.isRinging == true) {
        executePostFireDbAction(context, db, decision.postFireAction)
        if (!AlarmService.isStartingOrActive()) {
          AntiOversleepManager.resumeRingingAlarm(context)
        }
        return
      }
      val concurrentV2 = AntiOversleepV2Manager.getActiveSession(context)
      if (concurrentV2?.isRinging == true) {
        executePostFireDbAction(context, db, decision.postFireAction)
        if (!AlarmService.isStartingOrActive()) {
          AntiOversleepV2Manager.resumeRingingAlarm(context)
        }
        return
      }
      if (AlarmService.isQrStartingOrRinging() && !AlarmService.isActiveOrPendingTestAlarm()) {
        executePostFireDbAction(context, db, decision.postFireAction)
        return
      }
    }

    val triggerId = AlarmScheduler.nextTriggerId()
    AlarmService.markStartRequested(
      triggerId = triggerId,
      alarmId = payload.alarmId,
      qrRequired = payload.qrRequired,
      isTestAlarm = isTestAlarm,
    )

    // 1. Start AlarmService (Foreground Service)
    val serviceIntent = Intent(context, AlarmService::class.java).apply {
      action = AlarmService.ACTION_START_ALARM
      putExtra(AlarmScheduler.EXTRA_TRIGGER_ID, triggerId)
      putExtra(AlarmScheduler.EXTRA_ALARM_ID, payload.alarmId)
      putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, payload.label)
      putExtra(AlarmScheduler.EXTRA_DIFFICULTY, payload.difficulty)
      putExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, payload.requiredCorrectCount)
      putExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, payload.useDeviceVolume)
      putExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, payload.volumePercent)
      putExtra(AlarmScheduler.EXTRA_VIBRATE, payload.vibrate)
      putExtra(AlarmScheduler.EXTRA_QR_REQUIRED, payload.qrRequired)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_SESSION_ID, activeSessionId)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STEP, activeStep)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_TOTAL, activeTotal)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_INTERVAL_MINUTES, activeIntervalMinutes)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STAGE, activeStage.name)
      putExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_ENABLED, activeThirdSleepEnabled)
      putExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_INTERVAL_MINUTES, activeThirdSleepIntervalMinutes)
      putExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_REPEAT_COUNT, activeThirdSleepRepeatCount)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_ENABLED, payload.antiOversleepV2Enabled)
      putExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_INACTIVITY_MINUTES,
        payload.antiOversleepV2InactivityMinutes
      )
      putExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_CONFIRM_SECONDS,
        payload.antiOversleepV2ConfirmSeconds
      )
      putExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_MONITOR_MINUTES,
        payload.antiOversleepV2MonitorMinutes
      )
      putExtra(AlarmScheduler.EXTRA_MONITOR_MODE, payload.monitorMode.name)
      putExtra(AlarmScheduler.EXTRA_IS_TEST_ALARM, isTestAlarm)
    }

    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(serviceIntent)
      } else {
        context.startService(serviceIntent)
      }
    } catch (_: Exception) {
      // Clear pending start grace so ActiveAlarmActivity.onResume() recovers AlarmService immediately.
      AlarmService.clearStartRequested(triggerId)
    }

    // 2. Launch ActiveAlarmActivity directly over lock screen
    val activityIntent = Intent(context, ActiveAlarmActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or
        Intent.FLAG_ACTIVITY_CLEAR_TOP or
        Intent.FLAG_ACTIVITY_SINGLE_TOP
      putExtra(AlarmScheduler.EXTRA_TRIGGER_ID, triggerId)
      putExtra(AlarmScheduler.EXTRA_IS_FOCUS_RECLAIM, false)
      putExtra(AlarmScheduler.EXTRA_ALARM_ID, payload.alarmId)
      putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, payload.label)
      putExtra(AlarmScheduler.EXTRA_DIFFICULTY, payload.difficulty)
      putExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, payload.requiredCorrectCount)
      putExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, payload.useDeviceVolume)
      putExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, payload.volumePercent)
      putExtra(AlarmScheduler.EXTRA_QR_REQUIRED, payload.qrRequired)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_SESSION_ID, activeSessionId)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STEP, activeStep)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_TOTAL, activeTotal)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_INTERVAL_MINUTES, activeIntervalMinutes)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STAGE, activeStage.name)
      putExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_ENABLED, activeThirdSleepEnabled)
      putExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_INTERVAL_MINUTES, activeThirdSleepIntervalMinutes)
      putExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_REPEAT_COUNT, activeThirdSleepRepeatCount)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_ENABLED, payload.antiOversleepV2Enabled)
      putExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_INACTIVITY_MINUTES,
        payload.antiOversleepV2InactivityMinutes
      )
      putExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_CONFIRM_SECONDS,
        payload.antiOversleepV2ConfirmSeconds
      )
      putExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_MONITOR_MINUTES,
        payload.antiOversleepV2MonitorMinutes
      )
      putExtra(AlarmScheduler.EXTRA_MONITOR_MODE, payload.monitorMode.name)
      putExtra(AlarmScheduler.EXTRA_VIBRATE, payload.vibrate)
      putExtra(AlarmScheduler.EXTRA_IS_TEST_ALARM, isTestAlarm)
    }
    try {
      context.startActivity(activityIntent)
    } catch (_: Exception) {
      // AlarmService still posts the high-priority full-screen alarm notification.
    }

    // 3. Reschedule repeating alarm or mark one-time alarm as disabled
    executePostFireDbAction(context, db, decision.postFireAction)
  }

  private suspend fun executePostFireDbAction(
    context: Context,
    db: AppDatabase?,
    action: AlarmPostFireAction,
  ) {
    try {
      when (action) {
        is AlarmPostFireAction.RescheduleRepeating -> {
          AlarmScheduler.scheduleAlarm(
            context = context,
            alarm = action.alarm,
            minTriggerAtMillis = System.currentTimeMillis() + REPEAT_RESCHEDULE_GUARD_MS,
          )
        }
        is AlarmPostFireAction.DisableOneTime -> {
          db?.alarmDao()?.updateAlarm(action.alarm.copy(isEnabled = false))
        }
        AlarmPostFireAction.None,
        is AlarmPostFireAction.MarkFollowupRinging -> Unit
      }
    } catch (_: Exception) {
    }
  }
}
