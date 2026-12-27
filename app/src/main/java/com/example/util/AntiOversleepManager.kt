package com.example.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.ActiveAlarmActivity
import com.example.MainActivity
import com.example.R
import com.example.alarm.AlarmScheduler
import com.example.alarm.AlarmService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persists the active anti-oversleep session, manages app lock state, schedules follow-up
 * alarms, coordinates system settings/uninstall tamper protections, and displays an ongoing
 * status notification while waiting for the next ring.
 */
object AntiOversleepManager {

  private const val TAG = "AntiOversleepManager"
  private const val PREFS_NAME = "mathwake_anti_oversleep"
  private const val NOTIFICATION_CHANNEL_ID = "mathwake_anti_oversleep_channel"
  private const val NOTIFICATION_ID = 1002
  private const val OVERDUE_GRACE_MS = 1_500L
  private const val AUTO_RESUME_COOLDOWN_MS = 2_500L
  private const val BOOT_IMMEDIATE_DELAY_MS = 3_000L

  private const val KEY_ACTIVE = "active"
  private const val KEY_SESSION_ID = "session_id"
  private const val KEY_SOURCE_ALARM_ID = "source_alarm_id"
  private const val KEY_LABEL = "label"
  private const val KEY_DIFFICULTY = "difficulty"
  private const val KEY_REQUIRED_COUNT = "required_count"
  private const val KEY_USE_DEVICE_VOLUME = "use_device_volume"
  private const val KEY_VOLUME_PERCENT = "volume_percent"
  private const val KEY_VIBRATE = "vibrate"
  private const val KEY_QR_REQUIRED = "qr_required"
  private const val KEY_INTERVAL_MINUTES = "interval_minutes"
  private const val KEY_TOTAL_REPEATS = "total_repeats"
  private const val KEY_CURRENT_STEP = "current_step"
  private const val KEY_PHASE = "phase"
  private const val KEY_NEXT_TRIGGER_AT = "next_trigger_at"
  private const val KEY_STARTED_AT = "started_at"
  private const val KEY_BOOT_COUNT = "boot_count"
  private const val KEY_STAGE = "stage"
  private const val KEY_THIRD_SLEEP_ENABLED = "third_sleep_enabled"
  private const val KEY_THIRD_SLEEP_INTERVAL_MINUTES = "third_sleep_interval_minutes"
  private const val KEY_THIRD_SLEEP_REPEAT_COUNT = "third_sleep_repeat_count"
  private const val KEY_V2_ENABLED = "v2_enabled"
  private const val KEY_V2_INACTIVITY_MINUTES = "v2_inactivity_minutes"
  private const val KEY_V2_CONFIRM_SECONDS = "v2_confirm_seconds"
  private const val KEY_V2_MONITOR_MINUTES = "v2_monitor_minutes"

  private val stateLock = Any()

  @Volatile
  private var cachedActiveFlag: Boolean? = null

  @Volatile
  private var cachedRingingFlag: Boolean? = null

  @Volatile
  private var lastAutoResumeAttemptAtElapsedMs: Long = 0L

  fun getActiveSession(context: Context): AntiOversleepSession? {
    val appContext = context.applicationContext
    var staleSessionClearKeyguard: Boolean? = null
    val active = synchronized(stateLock) {
      val session = readStoredSession(appContext)
      if (session == null) {
        cachedActiveFlag = false
        cachedRingingFlag = false
        return@synchronized null
      }
      val currentBoot = RebootRecoveryManager.currentBootCount(appContext)
      val resumeEnabled = RebootRecoveryManager.isResumeAfterRebootEnabled(appContext)
      if (AntiOversleepStateMachine.shouldDiscardStaleSession(session, currentBoot, resumeEnabled)) {
        clearSessionLocked(appContext)
        staleSessionClearKeyguard = session.isRinging
        return@synchronized null
      }
      cachedActiveFlag = true
      cachedRingingFlag = session.isRinging
      session
    }
    val clearKeyguard = staleSessionClearKeyguard
    if (clearKeyguard != null) {
      cleanupAfterRebootDiscard(appContext, clearKeyguardLock = clearKeyguard)
      return null
    }
    return active
  }

  /**
   * Lock-free, zero-IPC check for latency-sensitive paths such as accessibility event dispatch.
   * Hydrates from storage on first call after process start.
   */
  fun isLockedFast(context: Context): Boolean {
    val cached = cachedActiveFlag
    if (cached != null) return cached
    return isLocked(context)
  }

  /**
   * Lock-free check indicating whether an anti-oversleep v1 session is currently in a ringing
   * phase ([AntiOversleepPhase.INITIAL_RINGING] or [AntiOversleepPhase.FOLLOWUP_RINGING]).
   */
  fun isRingingFast(context: Context): Boolean {
    val cached = cachedRingingFlag
    if (cached != null) return cached
    return getActiveSession(context)?.isRinging == true
  }

  private fun readStoredSession(context: Context): AntiOversleepSession? {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    if (!prefs.getBoolean(KEY_ACTIVE, false)) return null

    val sessionId = prefs.getLong(KEY_SESSION_ID, 0L)
    if (sessionId <= 0L) return null

    val phaseName = prefs.getString(KEY_PHASE, AntiOversleepPhase.INITIAL_RINGING.name)
    val phase = try {
      AntiOversleepPhase.valueOf(phaseName ?: AntiOversleepPhase.INITIAL_RINGING.name)
    } catch (_: IllegalArgumentException) {
      AntiOversleepPhase.INITIAL_RINGING
    }

    val stageName = prefs.getString(KEY_STAGE, AntiOversleepStage.SECOND_SLEEP.name)
    val stage = try {
      AntiOversleepStage.valueOf(stageName ?: AntiOversleepStage.SECOND_SLEEP.name)
    } catch (_: IllegalArgumentException) {
      AntiOversleepStage.SECOND_SLEEP
    }

    return AntiOversleepSession(
      sessionId = sessionId,
      sourceAlarmId = prefs.getLong(KEY_SOURCE_ALARM_ID, -1L),
      label = prefs.getString(KEY_LABEL, "アラーム") ?: "アラーム",
      difficulty = prefs.getString(KEY_DIFFICULTY, "MEDIUM") ?: "MEDIUM",
      requiredCorrectCount = prefs.getInt(KEY_REQUIRED_COUNT, 3).coerceAtLeast(1),
      useDeviceVolume = prefs.getBoolean(KEY_USE_DEVICE_VOLUME, false),
      volumePercent = prefs.getInt(KEY_VOLUME_PERCENT, 85).coerceIn(0, 100),
      vibrate = prefs.getBoolean(KEY_VIBRATE, true),
      qrRequired = prefs.getBoolean(KEY_QR_REQUIRED, false),
      intervalMinutes = AntiOversleepStateMachine.clampIntervalMinutes(
        prefs.getInt(KEY_INTERVAL_MINUTES, AntiOversleepStateMachine.DEFAULT_INTERVAL_MINUTES)
      ),
      totalRepeats = AntiOversleepStateMachine.clampRepeatCount(
        prefs.getInt(KEY_TOTAL_REPEATS, AntiOversleepStateMachine.DEFAULT_REPEAT_COUNT)
      ),
      currentStep = prefs.getInt(KEY_CURRENT_STEP, 0).coerceAtLeast(0),
      phase = phase,
      nextTriggerAtMillis = prefs.getLong(KEY_NEXT_TRIGGER_AT, 0L),
      startedAtMillis = prefs.getLong(KEY_STARTED_AT, 0L),
      bootCount = prefs.getInt(KEY_BOOT_COUNT, -1),
      stage = stage,
      thirdSleepEnabled = prefs.getBoolean(KEY_THIRD_SLEEP_ENABLED, false),
      thirdSleepIntervalMinutes = AntiOversleepStateMachine.clampIntervalMinutes(
        prefs.getInt(KEY_THIRD_SLEEP_INTERVAL_MINUTES, AntiOversleepStateMachine.DEFAULT_INTERVAL_MINUTES)
      ),
      thirdSleepRepeatCount = AntiOversleepStateMachine.clampRepeatCount(
        prefs.getInt(KEY_THIRD_SLEEP_REPEAT_COUNT, AntiOversleepStateMachine.DEFAULT_REPEAT_COUNT)
      ),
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

  fun isLocked(context: Context): Boolean = getActiveSession(context) != null

  /**
   * Starts a new locked session when an alarm with anti-oversleep enabled fires for the first
   * time. Returns the created session, or null if another session is already active.
   */
  fun startFromInitialTrigger(
    context: Context,
    sourceAlarmId: Long,
    label: String,
    difficulty: String,
    requiredCorrectCount: Int,
    useDeviceVolume: Boolean,
    volumePercent: Int,
    vibrate: Boolean,
    qrRequired: Boolean,
    intervalMinutes: Int,
    repeatCount: Int,
    thirdSleepEnabled: Boolean = false,
    thirdSleepIntervalMinutes: Int = AntiOversleepStateMachine.DEFAULT_INTERVAL_MINUTES,
    thirdSleepRepeatCount: Int = AntiOversleepStateMachine.DEFAULT_REPEAT_COUNT,
    antiOversleepV2Enabled: Boolean = false,
    antiOversleepV2InactivityMinutes: Int = AntiOversleepV2StateMachine.DEFAULT_INACTIVITY_MINUTES,
    antiOversleepV2ConfirmSeconds: Int = AntiOversleepV2StateMachine.DEFAULT_CONFIRM_SECONDS,
    antiOversleepV2MonitorMinutes: Int = AntiOversleepV2StateMachine.DEFAULT_MONITOR_MINUTES,
  ): AntiOversleepSession? {
    val appContext = context.applicationContext
    val created = synchronized(stateLock) {
      val existing = readActiveCurrentBootSessionLocked(appContext)
      val now = System.currentTimeMillis()
      val session = AntiOversleepStateMachine.startInitialSession(
        existing = existing,
        sessionId = now.coerceAtLeast(1L),
        sourceAlarmId = sourceAlarmId,
        label = label,
        difficulty = difficulty,
        requiredCorrectCount = requiredCorrectCount,
        useDeviceVolume = useDeviceVolume,
        volumePercent = volumePercent,
        vibrate = vibrate,
        qrRequired = qrRequired,
        intervalMinutes = intervalMinutes,
        repeatCount = repeatCount,
        nowMillis = now,
        bootCount = RebootRecoveryManager.currentBootCount(appContext),
        thirdSleepEnabled = thirdSleepEnabled,
        thirdSleepIntervalMinutes = thirdSleepIntervalMinutes,
        thirdSleepRepeatCount = thirdSleepRepeatCount,
        antiOversleepV2Enabled = antiOversleepV2Enabled,
        antiOversleepV2InactivityMinutes = antiOversleepV2InactivityMinutes,
        antiOversleepV2ConfirmSeconds = antiOversleepV2ConfirmSeconds,
        antiOversleepV2MonitorMinutes = antiOversleepV2MonitorMinutes,
      ) ?: return null
      persistSessionLocked(appContext, session)
      session
    }

    AntiOversleepV2Manager.cancelTestWakeCheckAlarm(appContext)
    AntiOversleepLockdownController.syncWithSession(appContext)
    cancelWaitingNotification(appContext)
    return created
  }

  /**
   * Transitions the session to [AntiOversleepPhase.FOLLOWUP_RINGING] when a follow-up triggers.
   */
  fun markFollowupRinging(
    context: Context,
    sessionId: Long,
    step: Int,
  ): AntiOversleepSession? {
    val appContext = context.applicationContext
    val updated = synchronized(stateLock) {
      val current = readActiveCurrentBootSessionLocked(appContext)
      val next = AntiOversleepStateMachine.onFollowupTriggered(current, sessionId, step)
        ?: return null
      persistSessionLocked(appContext, next)
      next
    }
    AntiOversleepLockdownController.syncWithSession(appContext)
    cancelWaitingNotification(appContext)
    return updated
  }

  /**
   * Handles dismissal of an alarm belonging to an anti-oversleep session.
   *
   * Schedules the next follow-up if repetitions remain, or unlocks the app if the final
   * follow-up alarm was just dismissed.
   */
  fun handleAlarmDismissed(
    context: Context,
    sessionId: Long,
    dismissedStep: Int,
  ): AntiOversleepSession? {
    val appContext = context.applicationContext
    var completedSession: AntiOversleepSession? = null
    var nextSession: AntiOversleepSession? = null
    var unchangedSession: AntiOversleepSession? = null

    synchronized(stateLock) {
      val current = readActiveCurrentBootSessionLocked(appContext) ?: return null
      if (current.sessionId != sessionId) {
        unchangedSession = current
        return@synchronized
      }
      val next = AntiOversleepStateMachine.onAlarmDismissed(
        current = current,
        dismissedSessionId = sessionId,
        dismissedStep = dismissedStep,
        nowMillis = System.currentTimeMillis(),
      )
      if (next == null) {
        clearSessionLocked(appContext)
        completedSession = current
      } else {
        persistSessionLocked(appContext, next)
        nextSession = next
      }
    }

    unchangedSession?.let { return it }

    val finished = completedSession
    if (finished != null) {
      AlarmScheduler.cancelAntiOversleepFollowup(appContext)
      cancelWaitingNotification(appContext)
      if (finished.antiOversleepV2Enabled) {
        AntiOversleepV2Manager.startFromAlarmDismissal(
          context = appContext,
          sourceAlarmId = finished.sourceAlarmId,
          label = finished.label,
          difficulty = finished.difficulty,
          requiredCorrectCount = finished.requiredCorrectCount,
          useDeviceVolume = finished.useDeviceVolume,
          volumePercent = finished.volumePercent,
          vibrate = finished.vibrate,
          qrRequired = finished.qrRequired,
          inactivityMinutes = finished.antiOversleepV2InactivityMinutes,
          confirmSeconds = finished.antiOversleepV2ConfirmSeconds,
          monitorMinutes = finished.antiOversleepV2MonitorMinutes,
        )
      } else {
        AntiOversleepLockdownController.syncWithSession(appContext)
      }
      return null
    }

    val next = nextSession ?: return null
    AntiOversleepLockdownController.syncWithSession(appContext)
    AlarmScheduler.scheduleAntiOversleepFollowup(appContext, next)
    showWaitingNotification(appContext, next)
    return next
  }

  /**
   * Handles an active anti-oversleep session after a device reboot.
   *
   * Unless the user explicitly enabled reboot recovery in settings, any interrupted session is
   * discarded and all lock/tamper protections are cleared without retrying.
   */
  fun recoverAfterBoot(context: Context) {
    val appContext = context.applicationContext
    val currentBoot = RebootRecoveryManager.currentBootCount(appContext)
    var actionToExecute: AntiOversleepBootAction? = null
    var clearKeyguardOnDiscard = false
    var currentBootSession: AntiOversleepSession? = null

    synchronized(stateLock) {
      val session = readStoredSession(appContext)
      if (session == null) {
        cachedActiveFlag = false
        cachedRingingFlag = false
        return@synchronized
      }
      // Delayed ACTION_BOOT_COMPLETED can arrive after a new session already started on this boot.
      // Never discard or restart a session that belongs to the current boot.
      if (session.bootCount >= 0 && currentBoot >= 0 && session.bootCount == currentBoot) {
        cachedActiveFlag = true
        cachedRingingFlag = session.isRinging
        currentBootSession = session
        return@synchronized
      }
      val now = System.currentTimeMillis()
      val resumeEnabled = RebootRecoveryManager.isResumeAfterRebootEnabled(appContext)
      val action = AntiOversleepStateMachine.resolveBootAction(session, now, resumeEnabled)
      actionToExecute = action
      clearKeyguardOnDiscard = session.isRinging
      when (action) {
        AntiOversleepBootAction.None -> Unit
        AntiOversleepBootAction.ClearSession -> clearSessionLocked(appContext)
        is AntiOversleepBootAction.ScheduleFollowup -> {
          persistSessionLocked(appContext, action.session.copy(bootCount = currentBoot))
        }
        is AntiOversleepBootAction.TriggerImmediately -> {
          persistSessionLocked(appContext, action.session.copy(bootCount = currentBoot))
        }
      }
    }

    currentBootSession?.let { active ->
      AntiOversleepLockdownController.syncWithSession(appContext)
      if (active.phase == AntiOversleepPhase.WAITING_NEXT && active.nextTriggerAtMillis > 0L) {
        AlarmScheduler.scheduleAntiOversleepFollowup(appContext, active, active.nextTriggerAtMillis)
      }
      return
    }

    when (val action = actionToExecute) {
      null, AntiOversleepBootAction.None -> {
        AntiOversleepLockdownController.syncWithSession(appContext)
      }
      AntiOversleepBootAction.ClearSession -> {
        cleanupAfterRebootDiscard(appContext, clearKeyguardLock = clearKeyguardOnDiscard)
      }
      is AntiOversleepBootAction.ScheduleFollowup -> {
        val refreshed = action.session.copy(bootCount = currentBoot)
        AntiOversleepLockdownController.syncWithSession(appContext)
        AlarmScheduler.scheduleAntiOversleepFollowup(appContext, refreshed, action.triggerAtMillis)
        showWaitingNotification(appContext, refreshed)
      }
      is AntiOversleepBootAction.TriggerImmediately -> {
        val refreshed = action.session.copy(bootCount = currentBoot)
        AntiOversleepLockdownController.syncWithSession(appContext)
        // Schedule a few seconds out so the system finishes boot dispatch cleanly.
        val triggerStep = if (refreshed.currentStep <= 0) 0 else refreshed.currentStep
        val target = refreshed.copy(currentStep = triggerStep)
        AlarmScheduler.scheduleAntiOversleepFollowup(
          context = appContext,
          session = target,
          triggerAtMillis = System.currentTimeMillis() + BOOT_IMMEDIATE_DELAY_MS,
        )
        if (triggerStep > 0) {
          showWaitingNotification(appContext, refreshed)
        }
      }
    }
  }

  /**
   * Re-arms any pending follow-up alarm after an app update, clock/timezone adjustment, or
   * exact-alarm permission grant without modifying session state.
   */
  fun reschedulePendingFollowupIfNeeded(context: Context) {
    val appContext = context.applicationContext
    val session = getActiveSession(appContext) ?: return
    if (session.phase == AntiOversleepPhase.WAITING_NEXT) {
      val triggerAt = if (session.nextTriggerAtMillis > 0L) {
        session.nextTriggerAtMillis
      } else {
        System.currentTimeMillis() + session.intervalMinutes * AntiOversleepStateMachine.MILLIS_PER_MINUTE
      }
      AlarmScheduler.scheduleAntiOversleepFollowup(appContext, session, triggerAt)
      showWaitingNotification(appContext, session)
    }
  }

  private fun readActiveCurrentBootSessionLocked(appContext: Context): AntiOversleepSession? {
    val session = readStoredSession(appContext) ?: return null
    val currentBoot = RebootRecoveryManager.currentBootCount(appContext)
    val resumeEnabled = RebootRecoveryManager.isResumeAfterRebootEnabled(appContext)
    if (AntiOversleepStateMachine.shouldDiscardStaleSession(session, currentBoot, resumeEnabled)) {
      clearSessionLocked(appContext)
      return null
    }
    return session
  }

  private fun cleanupAfterRebootDiscard(context: Context, clearKeyguardLock: Boolean) {
    AlarmScheduler.cancelAntiOversleepFollowup(context)
    cancelWaitingNotification(context)
    AntiOversleepLockdownController.clearProtections(context)
    RebootRecoveryManager.cleanupInterruptedAlarmArtifacts(
      context = context,
      clearKeyguardLock = clearKeyguardLock,
    )
  }

  /**
   * Safety net called from the lock screen:
   * - If the session is in a ringing phase (`INITIAL_RINGING` / `FOLLOWUP_RINGING`) but
   *   [AlarmService.isAlarmActive] is false (e.g. service died or failed to start), immediately
   *   re-launches the ringing alarm instead of leaving the user stuck on the lock screen.
   * - If the scheduled follow-up time has already passed (e.g. delayed by OEM restrictions) or
   *   was missing, repairs/triggers it now so the anti-oversleep sequence never stalls.
   */
  fun ensureOverdueFollowupTriggered(context: Context) {
    val appContext = context.applicationContext
    val session = getActiveSession(appContext) ?: return
    if (AlarmService.isStartingOrActive()) return

    val nowWall = System.currentTimeMillis()
    val nowElapsed = SystemClock.elapsedRealtime()
    if (session.isRinging) {
      if (nowElapsed - lastAutoResumeAttemptAtElapsedMs >= AUTO_RESUME_COOLDOWN_MS) {
        lastAutoResumeAttemptAtElapsedMs = nowElapsed
        launchRingingAlarm(appContext, session, bringToFrontIfAlreadyForeground = false)
      }
      return
    }

    if (session.phase == AntiOversleepPhase.WAITING_NEXT) {
      if (session.nextTriggerAtMillis <= 0L) {
        val repairedTrigger = nowWall + session.intervalMinutes * AntiOversleepStateMachine.MILLIS_PER_MINUTE
        val repaired = synchronized(stateLock) {
          val latest = readActiveCurrentBootSessionLocked(appContext) ?: return
          if (latest.sessionId != session.sessionId || latest.phase != AntiOversleepPhase.WAITING_NEXT) {
            return
          }
          val updated = latest.copy(nextTriggerAtMillis = repairedTrigger)
          persistSessionLocked(appContext, updated)
          updated
        }
        AlarmScheduler.scheduleAntiOversleepFollowup(appContext, repaired, repairedTrigger)
        showWaitingNotification(appContext, repaired)
        return
      }
      if (nowWall >= session.nextTriggerAtMillis + OVERDUE_GRACE_MS) {
        lastAutoResumeAttemptAtElapsedMs = nowElapsed
        val ringing = markFollowupRinging(appContext, session.sessionId, session.currentStep) ?: session
        launchRingingAlarm(appContext, ringing, bringToFrontIfAlreadyForeground = true)
      }
    }
  }

  /**
   * Brings the ringing alarm screen back (or restarts AlarmService if it was killed while
   * ringing) when the user opens the app during an active ring phase.
   */
  fun resumeRingingAlarm(context: Context) {
    val appContext = context.applicationContext
    val session = getActiveSession(appContext) ?: return
    if (session.isRinging) {
      lastAutoResumeAttemptAtElapsedMs = SystemClock.elapsedRealtime()
      launchRingingAlarm(appContext, session, bringToFrontIfAlreadyForeground = true)
    }
  }

  private fun launchRingingAlarm(
    context: Context,
    session: AntiOversleepSession,
    bringToFrontIfAlreadyForeground: Boolean = true,
  ) {
    val appContext = context.applicationContext
    val serviceMatchesSession = AlarmService.isAlarmActive &&
      AlarmService.currentAntiOversleepSessionId == session.sessionId &&
      AlarmService.currentAntiOversleepStep == session.currentStep &&
      AlarmService.currentAntiOversleepStage == session.stage &&
      AlarmService.currentQrRequired == session.qrRequired
    val triggerId = if (serviceMatchesSession && AlarmService.currentTriggerId > 0L) {
      AlarmService.currentTriggerId
    } else {
      AlarmScheduler.nextTriggerId()
    }
    if (!serviceMatchesSession) {
      AlarmService.markStartRequested(
        triggerId = triggerId,
        alarmId = session.sourceAlarmId,
        qrRequired = session.qrRequired,
        isTestAlarm = false,
      )
      val serviceIntent = Intent(appContext, AlarmService::class.java).apply {
        action = AlarmService.ACTION_START_ALARM
        putExtra(AlarmScheduler.EXTRA_TRIGGER_ID, triggerId)
        putExtra(AlarmScheduler.EXTRA_ALARM_ID, session.sourceAlarmId)
        putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, session.label)
        putExtra(AlarmScheduler.EXTRA_DIFFICULTY, session.difficulty)
        putExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, session.requiredCorrectCount)
        putExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, session.useDeviceVolume)
        putExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, session.volumePercent)
        putExtra(AlarmScheduler.EXTRA_VIBRATE, session.vibrate)
        putExtra(AlarmScheduler.EXTRA_QR_REQUIRED, session.qrRequired)
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_SESSION_ID, session.sessionId)
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STEP, session.currentStep)
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_TOTAL, session.totalRepeats)
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_INTERVAL_MINUTES, session.intervalMinutes)
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STAGE, session.stage.name)
        putExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_ENABLED, session.thirdSleepEnabled)
        putExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_INTERVAL_MINUTES, session.thirdSleepIntervalMinutes)
        putExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_REPEAT_COUNT, session.thirdSleepRepeatCount)
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_ENABLED, session.antiOversleepV2Enabled)
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_INACTIVITY_MINUTES, session.antiOversleepV2InactivityMinutes)
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_CONFIRM_SECONDS, session.antiOversleepV2ConfirmSeconds)
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_MONITOR_MINUTES, session.antiOversleepV2MonitorMinutes)
      }
      var serviceStarted = false
      try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          appContext.startForegroundService(serviceIntent)
        } else {
          appContext.startService(serviceIntent)
        }
        serviceStarted = true
      } catch (e: Exception) {
        Log.w(TAG, "Could not start AlarmService for anti-oversleep recovery", e)
      }
      if (!serviceStarted) {
        AlarmService.clearStartRequested(triggerId)
        // Fallback: schedule an immediate AlarmClock trigger so AlarmReceiver gets an OS FGS exemption.
        AlarmScheduler.scheduleAntiOversleepFollowup(
          context = appContext,
          session = session,
          triggerAtMillis = System.currentTimeMillis() + 1_000L,
        )
      }
    }

    if (serviceMatchesSession && AlarmService.isActivityForeground && !bringToFrontIfAlreadyForeground) {
      return
    }

    val activityIntent = Intent(appContext, ActiveAlarmActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or
        Intent.FLAG_ACTIVITY_CLEAR_TOP or
        Intent.FLAG_ACTIVITY_SINGLE_TOP or
        if (serviceMatchesSession) Intent.FLAG_ACTIVITY_NO_ANIMATION else 0
      putExtra(AlarmScheduler.EXTRA_TRIGGER_ID, triggerId)
      putExtra(AlarmScheduler.EXTRA_IS_FOCUS_RECLAIM, false)
      putExtra(AlarmScheduler.EXTRA_ALARM_ID, session.sourceAlarmId)
      putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, session.label)
      putExtra(AlarmScheduler.EXTRA_DIFFICULTY, session.difficulty)
      putExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, session.requiredCorrectCount)
      putExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, session.useDeviceVolume)
      putExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, session.volumePercent)
      putExtra(AlarmScheduler.EXTRA_VIBRATE, session.vibrate)
      putExtra(AlarmScheduler.EXTRA_QR_REQUIRED, session.qrRequired)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_SESSION_ID, session.sessionId)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STEP, session.currentStep)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_TOTAL, session.totalRepeats)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_INTERVAL_MINUTES, session.intervalMinutes)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STAGE, session.stage.name)
      putExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_ENABLED, session.thirdSleepEnabled)
      putExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_INTERVAL_MINUTES, session.thirdSleepIntervalMinutes)
      putExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_REPEAT_COUNT, session.thirdSleepRepeatCount)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_ENABLED, session.antiOversleepV2Enabled)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_INACTIVITY_MINUTES, session.antiOversleepV2InactivityMinutes)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_CONFIRM_SECONDS, session.antiOversleepV2ConfirmSeconds)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_MONITOR_MINUTES, session.antiOversleepV2MonitorMinutes)
    }
    try {
      appContext.startActivity(activityIntent)
    } catch (e: Exception) {
      Log.w(TAG, "Could not launch ActiveAlarmActivity for anti-oversleep recovery", e)
    }
  }

  private fun persistSessionLocked(context: Context, session: AntiOversleepSession) {
    context.applicationContext
      .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      .edit()
      .putBoolean(KEY_ACTIVE, true)
      .putLong(KEY_SESSION_ID, session.sessionId)
      .putLong(KEY_SOURCE_ALARM_ID, session.sourceAlarmId)
      .putString(KEY_LABEL, session.label)
      .putString(KEY_DIFFICULTY, session.difficulty)
      .putInt(KEY_REQUIRED_COUNT, session.requiredCorrectCount)
      .putBoolean(KEY_USE_DEVICE_VOLUME, session.useDeviceVolume)
      .putInt(KEY_VOLUME_PERCENT, session.volumePercent)
      .putBoolean(KEY_VIBRATE, session.vibrate)
      .putBoolean(KEY_QR_REQUIRED, session.qrRequired)
      .putInt(KEY_INTERVAL_MINUTES, session.intervalMinutes)
      .putInt(KEY_TOTAL_REPEATS, session.totalRepeats)
      .putInt(KEY_CURRENT_STEP, session.currentStep)
      .putString(KEY_PHASE, session.phase.name)
      .putLong(KEY_NEXT_TRIGGER_AT, session.nextTriggerAtMillis)
      .putLong(KEY_STARTED_AT, session.startedAtMillis)
      .putInt(KEY_BOOT_COUNT, session.bootCount)
      .putString(KEY_STAGE, session.stage.name)
      .putBoolean(KEY_THIRD_SLEEP_ENABLED, session.thirdSleepEnabled)
      .putInt(KEY_THIRD_SLEEP_INTERVAL_MINUTES, session.thirdSleepIntervalMinutes)
      .putInt(KEY_THIRD_SLEEP_REPEAT_COUNT, session.thirdSleepRepeatCount)
      .putBoolean(KEY_V2_ENABLED, session.antiOversleepV2Enabled)
      .putInt(KEY_V2_INACTIVITY_MINUTES, session.antiOversleepV2InactivityMinutes)
      .putInt(KEY_V2_CONFIRM_SECONDS, session.antiOversleepV2ConfirmSeconds)
      .putInt(KEY_V2_MONITOR_MINUTES, session.antiOversleepV2MonitorMinutes)
      .commit()
    cachedActiveFlag = true
    cachedRingingFlag = session.isRinging
  }

  private fun clearSessionLocked(context: Context) {
    context.applicationContext
      .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      .edit()
      .clear()
      .commit()
    cachedActiveFlag = false
    cachedRingingFlag = false
    lastAutoResumeAttemptAtElapsedMs = 0L
  }

  private fun showWaitingNotification(context: Context, session: AntiOversleepSession) {
    val appContext = context.applicationContext
    val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      ?: return

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel = NotificationChannel(
        NOTIFICATION_CHANNEL_ID,
        "二度寝対策ロック状態",
        NotificationManager.IMPORTANCE_LOW,
      ).apply {
        description = "二度寝対策の再鳴動待機中に、残り回数と次回予定時刻を表示します"
        setSound(null, null)
        enableVibration(false)
      }
      manager.createNotificationChannel(channel)
    }

    val openAppIntent = Intent(appContext, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
    }
    val contentIntent = PendingIntent.getActivity(
      appContext,
      NOTIFICATION_ID,
      openAppIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    val timeText = if (session.nextTriggerAtMillis > 0L) {
      SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(session.nextTriggerAtMillis))
    } else {
      "まもなく"
    }

    val nowMillis = System.currentTimeMillis()
    val stageLabel = session.stage.displayName
    val completedSteps = (session.totalRepeats - session.remainingRepeats).coerceAtLeast(0)
    val progress = LiveUpdatesHelper.computeStepProgress(completedSteps, session.totalRepeats)
    val chipText = "${session.remainingRepeats}/${session.totalRepeats}回"
    val targetWhenMillis = session.nextTriggerAtMillis.takeIf { it > nowMillis }

    val builder = NotificationCompat.Builder(appContext, NOTIFICATION_CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle("${stageLabel}ロック中（残り ${session.remainingRepeats}/${session.totalRepeats} 回）")
      .setContentText("次回 $timeText に「${session.label}」が再鳴動します。完了まで設定・アンインストールを制限中です。")
      .setOngoing(true)
      .setAutoCancel(false)
      .setPriority(NotificationCompat.PRIORITY_LOW)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setContentIntent(contentIntent)

    LiveUpdatesHelper.applyPromotedOngoing(
      builder = builder,
      shortCriticalText = chipText,
      targetWhenMillis = targetWhenMillis,
      useCountdownChronometer = targetWhenMillis != null,
      onlyAlertOnce = true,
      nowMillis = nowMillis,
    )
    LiveUpdatesHelper.applyProgressStyle(
      builder = builder,
      progress = progress,
      segmentCount = session.totalRepeats,
    )
    val notification = builder.build()

    try {
      manager.notify(NOTIFICATION_ID, notification)
    } catch (e: SecurityException) {
      Log.w(TAG, "Notification permission not granted for anti-oversleep status", e)
    } catch (e: Exception) {
      Log.w(TAG, "Could not show anti-oversleep waiting notification", e)
    }
  }

  fun cancelWaitingNotification(context: Context) {
    val manager = context.applicationContext
      .getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      ?: return
    try {
      manager.cancel(NOTIFICATION_ID)
    } catch (_: Exception) {
    }
  }
}
