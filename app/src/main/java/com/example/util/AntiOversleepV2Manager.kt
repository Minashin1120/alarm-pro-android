package com.example.util

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.ActiveAlarmActivity
import com.example.MainActivity
import com.example.R
import com.example.WakeCheckActivity
import com.example.alarm.AlarmScheduler
import com.example.alarm.AlarmService
import com.example.alarm.AntiOversleepV2MonitorService
import com.example.alarm.AntiOversleepV2Receiver
import com.example.data.model.AlarmEntity
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Coordinates persistence, scheduling, lock-screen wake-check warnings, single buzz vibration,
 * and re-alarm triggering for Anti-Oversleep v2 (physical + software inactivity detection).
 */
object AntiOversleepV2Manager {

  private const val TAG = "AntiOversleepV2Manager"
  private const val PREFS_NAME = "mathwake_anti_oversleep_v2"

  const val WAKE_CHECK_CHANNEL_ID = "mathwake_v2_wake_check_channel"
  const val WAKE_CHECK_NOTIFICATION_ID = 1004
  const val WAKE_CHECK_WARNING_TITLE = "起きてますか？"
  const val WAKE_CHECK_WARNING_BODY = "画面をご確認して操作しない場合、再度アラームがなります。"
  const val WAKE_CHECK_WARNING_MESSAGE = "起きてますか？画面をご確認して操作しない場合、再度アラームがなります。"

  private const val HEADPHONE_ALERT_SAMPLE_RATE = 44_100
  private const val HEADPHONE_ALERT_PEAK_AMPLITUDE = 0.25f

  private val alertSoundGeneration = AtomicInteger(0)
  @Volatile
  private var activeAlertTrack: AudioTrack? = null

  private const val EVALUATE_TICK_REQUEST_CODE = 889101
  private const val CONFIRM_TIMEOUT_REQUEST_CODE = 889102
  private const val TEST_WAKE_CHECK_REQUEST_CODE = 889103
  private const val V2_ALARM_CLOCK_SHOW_REQUEST_CODE = 889104
  private const val BOOT_RETRIGGER_DELAY_MS = 3_000L
  private const val ALARM_RESCHEDULE_MIN_DELTA_MS = 20_000L
  private const val MONITOR_RESTART_COOLDOWN_MS = 5_000L
  private const val RETRIGGER_RESUME_COOLDOWN_MS = 2_500L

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
  private const val KEY_INACTIVITY_MINUTES = "inactivity_minutes"
  private const val KEY_CONFIRM_SECONDS = "confirm_seconds"
  private const val KEY_MONITOR_MINUTES = "monitor_minutes"
  private const val KEY_PHASE = "phase"
  private const val KEY_STARTED_AT = "started_at"
  private const val KEY_MONITOR_ENDS_AT = "monitor_ends_at"
  private const val KEY_LAST_PHYSICAL_AT = "last_physical_at"
  private const val KEY_LAST_SOFTWARE_AT = "last_software_at"
  private const val KEY_LAST_VERIFIED_AT = "last_verified_at"
  private const val KEY_CONFIRM_DEADLINE_AT = "confirm_deadline_at"
  private const val KEY_WAKE_CHECK_COUNT = "wake_check_count"
  private const val KEY_CONFIRMED_CHECK_COUNT = "confirmed_check_count"
  private const val KEY_RETRIGGER_COUNT = "retrigger_count"
  private const val KEY_BOOT_COUNT = "boot_count"
  private const val KEY_MODE = "mode"

  @Volatile
  var lastVibrationAtMillis: Long = 0L
    private set

  @Volatile
  private var lastScheduledEvaluateAtMillis: Long = 0L

  @Volatile
  private var cachedActiveFlag: Boolean? = null

  @Volatile
  private var cachedRingingFlag: Boolean? = null

  @Volatile
  private var lastMonitorRestartAtMillis: Long = 0L

  @Volatile
  private var lastRetriggerResumeAtMillis: Long = 0L

  @Synchronized
  fun getActiveSession(context: Context): AntiOversleepV2Session? {
    val appContext = context.applicationContext
    val session = readStoredSession(appContext)
    if (session == null) {
      cachedActiveFlag = false
      cachedRingingFlag = false
      return null
    }
    val currentBoot = RebootRecoveryManager.currentBootCount(appContext)
    val resumeEnabled = RebootRecoveryManager.isResumeAfterRebootEnabled(appContext)
    if (AntiOversleepV2StateMachine.shouldDiscardStaleSession(session, currentBoot, resumeEnabled)) {
      abortSessionAfterReboot(appContext, clearKeyguardLock = session.isRinging)
      return null
    }
    cachedActiveFlag = true
    cachedRingingFlag = session.isRinging
    return session
  }

  /**
   * Lock-free, zero-IPC check for latency-sensitive paths such as accessibility event dispatch.
   * Hydrates from storage on first call after process start.
   */
  fun isActiveFast(context: Context): Boolean {
    val cached = cachedActiveFlag
    if (cached != null) return cached
    return isActive(context)
  }

  /**
   * Lock-free check indicating whether an Anti-Oversleep v2 / Anti-Doze session is currently in
   * the [AntiOversleepV2Phase.RETRIGGER_RINGING] phase.
   */
  fun isRingingFast(context: Context): Boolean {
    val cached = cachedRingingFlag
    if (cached != null) return cached
    return isRinging(context)
  }

  fun isActive(context: Context): Boolean = getActiveSession(context) != null

  fun isRinging(context: Context): Boolean = getActiveSession(context)?.isRinging == true

  @Synchronized
  fun startFromAlarmDismissal(
    context: Context,
    sourceAlarmId: Long,
    label: String,
    difficulty: String,
    requiredCorrectCount: Int,
    useDeviceVolume: Boolean,
    volumePercent: Int,
    vibrate: Boolean,
    qrRequired: Boolean,
    inactivityMinutes: Int,
    confirmSeconds: Int,
    monitorMinutes: Int,
  ): AntiOversleepV2Session {
    return startSessionInternal(
      context = context,
      sourceAlarmId = sourceAlarmId,
      label = label,
      difficulty = difficulty,
      requiredCorrectCount = requiredCorrectCount,
      useDeviceVolume = useDeviceVolume,
      volumePercent = volumePercent,
      vibrate = vibrate,
      qrRequired = qrRequired,
      inactivityMinutes = inactivityMinutes,
      confirmSeconds = confirmSeconds,
      monitorMinutes = monitorMinutes,
      mode = ActivityMonitorMode.ANTI_OVERSLEEP_V2,
    )
  }

  /**
   * Starts a standalone anti-doze monitoring session without ringing an initial alarm.
   * Reuses the exact same monitoring service, wake-check warning, and alarm trigger pipeline
   * as Anti-Oversleep v2.
   */
  @Synchronized
  fun startFromAntiDozeTrigger(
    context: Context,
    alarm: AlarmEntity,
  ): AntiOversleepV2Session {
    return startSessionInternal(
      context = context,
      sourceAlarmId = alarm.id,
      label = alarm.label,
      difficulty = alarm.difficulty,
      requiredCorrectCount = alarm.requiredCorrectCount,
      useDeviceVolume = alarm.useDeviceVolume,
      volumePercent = alarm.volumePercent,
      vibrate = alarm.vibrate,
      qrRequired = alarm.qrRequired,
      inactivityMinutes = alarm.antiOversleepV2InactivityMinutes,
      confirmSeconds = alarm.antiOversleepV2ConfirmSeconds,
      monitorMinutes = alarm.antiOversleepV2MonitorMinutes,
      mode = ActivityMonitorMode.ANTI_DOZE,
    )
  }

  @Synchronized
  fun startFromAntiDozeTrigger(
    context: Context,
    sourceAlarmId: Long,
    label: String,
    difficulty: String,
    requiredCorrectCount: Int,
    useDeviceVolume: Boolean,
    volumePercent: Int,
    vibrate: Boolean,
    qrRequired: Boolean,
    inactivityMinutes: Int,
    confirmSeconds: Int,
    monitorMinutes: Int,
  ): AntiOversleepV2Session {
    return startSessionInternal(
      context = context,
      sourceAlarmId = sourceAlarmId,
      label = label,
      difficulty = difficulty,
      requiredCorrectCount = requiredCorrectCount,
      useDeviceVolume = useDeviceVolume,
      volumePercent = volumePercent,
      vibrate = vibrate,
      qrRequired = qrRequired,
      inactivityMinutes = inactivityMinutes,
      confirmSeconds = confirmSeconds,
      monitorMinutes = monitorMinutes,
      mode = ActivityMonitorMode.ANTI_DOZE,
    )
  }

  private fun startSessionInternal(
    context: Context,
    sourceAlarmId: Long,
    label: String,
    difficulty: String,
    requiredCorrectCount: Int,
    useDeviceVolume: Boolean,
    volumePercent: Int,
    vibrate: Boolean,
    qrRequired: Boolean,
    inactivityMinutes: Int,
    confirmSeconds: Int,
    monitorMinutes: Int,
    mode: ActivityMonitorMode,
  ): AntiOversleepV2Session {
    val appContext = context.applicationContext
    val now = System.currentTimeMillis()
    val session = AntiOversleepV2StateMachine.startSession(
      sessionId = now.coerceAtLeast(1L),
      sourceAlarmId = sourceAlarmId,
      label = label,
      difficulty = difficulty,
      requiredCorrectCount = requiredCorrectCount,
      useDeviceVolume = useDeviceVolume,
      volumePercent = volumePercent,
      vibrate = vibrate,
      qrRequired = qrRequired,
      inactivityMinutes = inactivityMinutes,
      confirmSeconds = confirmSeconds,
      monitorMinutes = monitorMinutes,
      nowMillis = now,
      bootCount = RebootRecoveryManager.currentBootCount(appContext),
      mode = mode,
    )
    persistSession(appContext, session)
    cancelWakeCheckNotification(appContext)
    cancelConfirmTimeoutAlarm(appContext)
    scheduleEvaluateTickAlarm(appContext, session.nextWakeCheckAtMillis, force = true)
    AntiOversleepLockdownController.syncWithSession(appContext)
    startMonitorService(appContext)
    return session
  }

  @Synchronized
  fun recordPhysicalActivity(
    context: Context,
    isSoftwareCurrentlyInteractiveUnlocked: Boolean,
    nowMillis: Long = System.currentTimeMillis(),
  ): AntiOversleepV2Session? {
    val appContext = context.applicationContext
    val current = getActiveSession(appContext) ?: return null
    if (current.phase != AntiOversleepV2Phase.MONITORING) return current

    val updated = AntiOversleepV2StateMachine.recordPhysicalActivity(
      current = current,
      nowMillis = nowMillis,
      isSoftwareCurrentlyInteractiveUnlocked = isSoftwareCurrentlyInteractiveUnlocked,
    ) ?: return null

    if (updated != current) {
      persistSession(appContext, updated)
      if (updated.lastVerifiedActivityAtMillis != current.lastVerifiedActivityAtMillis) {
        scheduleEvaluateTickAlarm(appContext, updated.nextWakeCheckAtMillis, force = false)
        AntiOversleepV2MonitorService.requestNotificationRefresh(immediate = false)
      }
    }
    return updated
  }

  @Synchronized
  fun recordSoftwareActivity(
    context: Context,
    nowMillis: Long = System.currentTimeMillis(),
  ): AntiOversleepV2Session? {
    val appContext = context.applicationContext
    val current = getActiveSession(appContext) ?: return null
    if (current.phase != AntiOversleepV2Phase.MONITORING) return current

    val updated = AntiOversleepV2StateMachine.recordSoftwareActivity(
      current = current,
      nowMillis = nowMillis,
    ) ?: return null

    if (updated != current) {
      persistSession(appContext, updated)
      if (updated.lastVerifiedActivityAtMillis != current.lastVerifiedActivityAtMillis) {
        scheduleEvaluateTickAlarm(appContext, updated.nextWakeCheckAtMillis, force = false)
        AntiOversleepV2MonitorService.requestNotificationRefresh(immediate = false)
      }
    }
    return updated
  }

  /**
   * Called by [AntiOversleepV2Receiver] when `ACTION_V2_EVALUATE_TICK` fires.
   * Clears [lastScheduledEvaluateAtMillis] first because the OS alarm has just been consumed,
   * guaranteeing that [evaluateAndAdvance] will reschedule the next tick if still monitoring.
   */
  @Synchronized
  fun onEvaluateTickAlarmFired(
    context: Context,
    nowMillis: Long = System.currentTimeMillis(),
  ): AntiOversleepV2TickResult {
    lastScheduledEvaluateAtMillis = 0L
    return evaluateAndAdvance(context, nowMillis)
  }

  /**
   * Evaluates the current v2 session against wall-clock time and performs any state transition
   * (wake check warning, re-alarm trigger, or clean completion).
   */
  @Synchronized
  fun evaluateAndAdvance(
    context: Context,
    nowMillis: Long = System.currentTimeMillis(),
  ): AntiOversleepV2TickResult {
    val appContext = context.applicationContext
    val current = getActiveSession(appContext)
    if (current == null) {
      stopMonitorService(appContext)
      return AntiOversleepV2TickResult.Completed
    }

    val result = AntiOversleepV2StateMachine.evaluateTick(current, nowMillis)
    when (result) {
      is AntiOversleepV2TickResult.Continue -> {
        when (current.phase) {
          AntiOversleepV2Phase.MONITORING -> {
            scheduleEvaluateTickAlarm(appContext, current.nextWakeCheckAtMillis, force = false)
            ensureMonitorServiceAlive(appContext, nowMillis)
          }

          AntiOversleepV2Phase.WAKE_CHECK_PENDING -> {
            ensureMonitorServiceAlive(appContext, nowMillis)
          }

          AntiOversleepV2Phase.RETRIGGER_RINGING -> {
            // Self-heal if AlarmService died or failed to start while in RETRIGGER_RINGING.
            if (!AlarmService.isStartingOrActive(nowMillis) &&
              nowMillis - lastRetriggerResumeAtMillis >= RETRIGGER_RESUME_COOLDOWN_MS
            ) {
              lastRetriggerResumeAtMillis = nowMillis
              launchRetriggerAlarm(appContext, current, bringToFrontIfAlreadyForeground = false)
            }
          }
        }
      }

      is AntiOversleepV2TickResult.TriggerWakeCheck -> {
        persistSession(appContext, result.session)
        cancelEvaluateTickAlarm(appContext)
        scheduleConfirmTimeoutAlarm(appContext, result.session.confirmDeadlineAtMillis)
        ensureMonitorServiceAlive(appContext, nowMillis)
        AntiOversleepV2MonitorService.requestNotificationRefresh(immediate = true)
        dispatchWakeCheckWarning(appContext, result.session, isTest = false)
      }

      is AntiOversleepV2TickResult.TriggerReAlarm -> {
        persistSession(appContext, result.session)
        cancelEvaluateTickAlarm(appContext)
        cancelConfirmTimeoutAlarm(appContext)
        cancelWakeCheckNotification(appContext)
        AntiOversleepV2MonitorService.requestNotificationRefresh(immediate = true)
        lastRetriggerResumeAtMillis = nowMillis
        launchRetriggerAlarm(appContext, result.session)
      }

      AntiOversleepV2TickResult.Completed -> {
        finishAndClearSession(appContext)
      }
    }
    return result
  }

  private fun ensureMonitorServiceAlive(appContext: Context, nowMillis: Long) {
    if (AntiOversleepV2MonitorService.isRunning) return
    if (nowMillis - lastMonitorRestartAtMillis < MONITOR_RESTART_COOLDOWN_MS) return
    lastMonitorRestartAtMillis = nowMillis
    startMonitorService(appContext)
  }

  /**
   * Called when the user taps the confirmation button on [WakeCheckActivity] in time.
   */
  @Synchronized
  fun confirmAwake(
    context: Context,
    sessionId: Long? = null,
    nowMillis: Long = System.currentTimeMillis(),
  ): AntiOversleepV2Session? {
    val appContext = context.applicationContext
    val current = getActiveSession(appContext) ?: return null
    if (sessionId != null && sessionId > 0L && current.sessionId != sessionId) return current

    val next = AntiOversleepV2StateMachine.onWakeCheckConfirmed(current, nowMillis)
    cancelConfirmTimeoutAlarm(appContext)
    cancelWakeCheckNotification(appContext)

    if (next == null) {
      finishAndClearSession(appContext)
      return null
    }

    persistSession(appContext, next)
    scheduleEvaluateTickAlarm(appContext, next.nextWakeCheckAtMillis, force = true)
    AntiOversleepV2MonitorService.requestNotificationRefresh(immediate = true)
    startMonitorService(appContext)
    return next
  }

  /**
   * Called when the confirmation deadline expires without a tap (either from [WakeCheckActivity],
   * [AntiOversleepV2MonitorService], or [AntiOversleepV2Receiver]).
   */
  @Synchronized
  fun triggerReAlarmNow(
    context: Context,
    sessionId: Long? = null,
  ) {
    val appContext = context.applicationContext
    val current = getActiveSession(appContext) ?: return
    if (sessionId != null && sessionId > 0L && current.sessionId != sessionId) return

    when (current.phase) {
      AntiOversleepV2Phase.WAKE_CHECK_PENDING -> {
        val ringing = current.copy(
          phase = AntiOversleepV2Phase.RETRIGGER_RINGING,
          confirmDeadlineAtMillis = 0L,
          retriggerCount = current.retriggerCount + 1,
        )
        persistSession(appContext, ringing)
        cancelEvaluateTickAlarm(appContext)
        cancelConfirmTimeoutAlarm(appContext)
        cancelWakeCheckNotification(appContext)
        AntiOversleepV2MonitorService.requestNotificationRefresh(immediate = true)
        launchRetriggerAlarm(appContext, ringing)
      }

      AntiOversleepV2Phase.RETRIGGER_RINGING -> {
        if (!AlarmService.isStartingOrActive()) {
          launchRetriggerAlarm(appContext, current, bringToFrontIfAlreadyForeground = false)
        }
      }

      AntiOversleepV2Phase.MONITORING -> Unit
    }
  }

  /**
   * Called from [ActiveAlarmActivity] when the user completes math (+ QR) and dismisses a
   * v2 re-triggered alarm. Resumes active physical + software monitoring.
   */
  @Synchronized
  fun handleRetriggerAlarmDismissed(
    context: Context,
    sessionId: Long,
    nowMillis: Long = System.currentTimeMillis(),
  ): AntiOversleepV2Session? {
    val appContext = context.applicationContext
    val current = getActiveSession(appContext) ?: return null
    val resumed = AntiOversleepV2StateMachine.onRetriggerAlarmDismissed(
      current = current,
      dismissedSessionId = sessionId,
      nowMillis = nowMillis,
    )
    if (resumed == null) {
      finishAndClearSession(appContext)
      return null
    }
    persistSession(appContext, resumed)
    cancelConfirmTimeoutAlarm(appContext)
    cancelWakeCheckNotification(appContext)
    scheduleEvaluateTickAlarm(appContext, resumed.nextWakeCheckAtMillis, force = true)
    AntiOversleepLockdownController.syncWithSession(appContext)
    startMonitorService(appContext)
    return resumed
  }

  @Synchronized
  fun resumePendingWakeCheck(context: Context) {
    val appContext = context.applicationContext
    val session = getActiveSession(appContext) ?: return
    if (session.phase == AntiOversleepV2Phase.WAKE_CHECK_PENDING) {
      val now = System.currentTimeMillis()
      if (session.confirmDeadlineAtMillis in 1L..now) {
        triggerReAlarmNow(appContext, session.sessionId)
      } else {
        launchWakeCheckActivity(appContext, session, isTest = false, triggerVibration = false)
      }
    }
  }

  @Synchronized
  fun resumeRingingAlarm(context: Context) {
    val appContext = context.applicationContext
    val session = getActiveSession(appContext) ?: return
    if (session.isRinging) {
      launchRetriggerAlarm(appContext, session, bringToFrontIfAlreadyForeground = true)
    }
  }

  @Synchronized
  fun recoverAfterBoot(context: Context) {
    val appContext = context.applicationContext
    val session = readStoredSession(appContext)
    if (session == null) {
      AntiOversleepLockdownController.syncWithSession(appContext)
      return
    }
    val now = System.currentTimeMillis()
    val resumeEnabled = RebootRecoveryManager.isResumeAfterRebootEnabled(appContext)
    when (val action = AntiOversleepV2StateMachine.resolveBootAction(session, now, resumeEnabled)) {
      AntiOversleepV2BootAction.None -> {
        AntiOversleepLockdownController.syncWithSession(appContext)
      }

      AntiOversleepV2BootAction.ClearSession -> {
        abortSessionAfterReboot(appContext, clearKeyguardLock = session.isRinging)
      }

      is AntiOversleepV2BootAction.ResumeMonitoring -> {
        val refreshed = action.session.copy(bootCount = RebootRecoveryManager.currentBootCount(appContext))
        persistSession(appContext, refreshed)
        AntiOversleepLockdownController.syncWithSession(appContext)
        if (refreshed.phase == AntiOversleepV2Phase.WAKE_CHECK_PENDING) {
          scheduleConfirmTimeoutAlarm(appContext, refreshed.confirmDeadlineAtMillis)
          dispatchWakeCheckWarning(appContext, refreshed, isTest = false)
        } else {
          scheduleEvaluateTickAlarm(appContext, refreshed.nextWakeCheckAtMillis, force = true)
          startMonitorService(appContext)
        }
      }

      is AntiOversleepV2BootAction.TriggerReAlarmImmediately -> {
        val refreshed = action.session.copy(bootCount = RebootRecoveryManager.currentBootCount(appContext))
        persistSession(appContext, refreshed)
        AntiOversleepLockdownController.syncWithSession(appContext)
        scheduleConfirmTimeoutAlarm(appContext, now + BOOT_RETRIGGER_DELAY_MS)
      }
    }
  }

  /**
   * Schedules a 5-second lock-screen test of the v2 "起きてますか？" warning + single "ブーブー" buzz.
   * Does NOT lock the app; if unconfirmed in time, launches a normal test alarm.
   */
  fun scheduleTestWakeCheck(context: Context, alarm: AlarmEntity, delaySeconds: Int = 5) {
    val appContext = context.applicationContext
    val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
    cancelPendingV2Broadcast(appContext, TEST_WAKE_CHECK_REQUEST_CODE, AntiOversleepV2Receiver.ACTION_V2_TEST_WAKE_CHECK)

    val mode = if (alarm.isAntiDoze) {
      ActivityMonitorMode.ANTI_DOZE
    } else {
      ActivityMonitorMode.ANTI_OVERSLEEP_V2
    }
    val intent = Intent(appContext, AntiOversleepV2Receiver::class.java).apply {
      action = AntiOversleepV2Receiver.ACTION_V2_TEST_WAKE_CHECK
      putExtra(AlarmScheduler.EXTRA_ALARM_ID, alarm.id)
      putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, alarm.label)
      putExtra(AlarmScheduler.EXTRA_DIFFICULTY, alarm.difficulty)
      putExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, alarm.requiredCorrectCount)
      putExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, alarm.useDeviceVolume)
      putExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, alarm.volumePercent)
      putExtra(AlarmScheduler.EXTRA_VIBRATE, alarm.vibrate)
      putExtra(AlarmScheduler.EXTRA_QR_REQUIRED, alarm.qrRequired)
      putExtra(AlarmScheduler.EXTRA_MONITOR_MODE, mode.name)
      putExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_CONFIRM_SECONDS,
        AntiOversleepV2StateMachine.clampConfirmSeconds(alarm.antiOversleepV2ConfirmSeconds)
      )
    }

    val pendingIntent = PendingIntent.getBroadcast(
      appContext,
      TEST_WAKE_CHECK_REQUEST_CODE,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    scheduleExactOrFallback(
      appContext,
      alarmManager,
      System.currentTimeMillis() + delaySeconds * 1_000L,
      pendingIntent,
    )
  }

  /**
   * Dispatches a non-locking test wake-check warning over the lock screen.
   */
  fun dispatchTestWakeCheck(
    context: Context,
    alarmId: Long,
    label: String,
    difficulty: String,
    requiredCorrectCount: Int,
    useDeviceVolume: Boolean,
    volumePercent: Int,
    vibrate: Boolean,
    qrRequired: Boolean,
    confirmSeconds: Int,
    mode: ActivityMonitorMode = ActivityMonitorMode.ANTI_OVERSLEEP_V2,
  ) {
    val appContext = context.applicationContext
    val now = System.currentTimeMillis()
    val safeConfirm = AntiOversleepV2StateMachine.clampConfirmSeconds(confirmSeconds)
    val suffix = if (mode == ActivityMonitorMode.ANTI_DOZE) "寝落ち確認テスト" else "v2確認テスト"
    val dummySession = AntiOversleepV2Session(
      sessionId = 0L,
      sourceAlarmId = alarmId,
      label = "$label ($suffix)",
      difficulty = difficulty,
      requiredCorrectCount = requiredCorrectCount.coerceAtLeast(1),
      useDeviceVolume = useDeviceVolume,
      volumePercent = volumePercent.coerceIn(0, 100),
      vibrate = vibrate,
      qrRequired = qrRequired,
      inactivityMinutes = AntiOversleepV2StateMachine.DEFAULT_INACTIVITY_MINUTES,
      confirmSeconds = safeConfirm,
      monitorMinutes = AntiOversleepV2StateMachine.DEFAULT_MONITOR_MINUTES,
      phase = AntiOversleepV2Phase.WAKE_CHECK_PENDING,
      startedAtMillis = now,
      monitorEndsAtMillis = now + 60_000L,
      lastPhysicalActivityAtMillis = now,
      lastSoftwareActivityAtMillis = now,
      lastVerifiedActivityAtMillis = now,
      confirmDeadlineAtMillis = now + safeConfirm * 1_000L,
      mode = mode,
    )
    dispatchWakeCheckWarning(appContext, dummySession, isTest = true)
  }

  /**
   * Fires a single double-pulse "ブーブー" warning vibration (non-looping) using ALARM usage
   * so it reliably triggers over the lock screen and in Do Not Disturb mode.
   */
  fun triggerSingleBuzzVibration(context: Context) {
    val appContext = context.applicationContext
    lastVibrationAtMillis = System.currentTimeMillis()
    try {
      val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val manager = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        manager?.defaultVibrator
      } else {
        @Suppress("DEPRECATION")
        appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
      } ?: return
      if (!vibrator.hasVibrator()) return

      val pattern = AntiOversleepV2StateMachine.WAKE_CHECK_VIBRATION_PATTERN
      val amplitudes = AntiOversleepV2StateMachine.WAKE_CHECK_VIBRATION_AMPLITUDES
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val effect = if (vibrator.hasAmplitudeControl()) {
          VibrationEffect.createWaveform(pattern, amplitudes, -1)
        } else {
          VibrationEffect.createWaveform(pattern, -1)
        }
        val attrs = VibrationAttributes.Builder()
          .setUsage(VibrationAttributes.USAGE_ALARM)
          .build()
        vibrator.vibrate(effect, attrs)
      } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val effect = if (vibrator.hasAmplitudeControl()) {
          VibrationEffect.createWaveform(pattern, amplitudes, -1)
        } else {
          VibrationEffect.createWaveform(pattern, -1)
        }
        val audioAttrs = AudioAttributes.Builder()
          .setUsage(AudioAttributes.USAGE_ALARM)
          .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
          .build()
        @Suppress("DEPRECATION")
        vibrator.vibrate(effect, audioAttrs)
      } else {
        @Suppress("DEPRECATION")
        vibrator.vibrate(pattern, -1)
      }
    } catch (e: Exception) {
      Log.w(TAG, "Could not fire single buzz vibration", e)
    }
  }

  /**
   * Returns true if wired, Bluetooth, USB, or BLE headphones/headsets are currently connected.
   */
  fun isHeadphonesConnected(context: Context): Boolean {
    val audioManager = context.applicationContext
      .getSystemService(Context.AUDIO_SERVICE) as? AudioManager
      ?: return false
    val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    return outputs.any { isHeadphoneOutputType(it.type) }
  }

  internal fun isHeadphoneOutputType(type: Int): Boolean {
    return when (type) {
      AudioDeviceInfo.TYPE_WIRED_HEADSET,
      AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
      AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
      AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
      AudioDeviceInfo.TYPE_USB_HEADSET -> true
      else -> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
          type == AudioDeviceInfo.TYPE_HEARING_AID
        ) {
          true
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
          type == AudioDeviceInfo.TYPE_BLE_HEADSET
        ) {
          true
        } else {
          false
        }
      }
    }
  }

  /**
   * Plays a gentle, non-scary 3-note chime (C5 -> E5 -> G5) when headphones are connected.
   * Does nothing when no headphone/earphone output device is attached.
   */
  fun playGentleHeadphoneAlertSoundIfConnected(context: Context) {
    val appContext = context.applicationContext
    if (!isHeadphonesConnected(appContext)) return

    stopHeadphoneAlertSound()
    val gen = alertSoundGeneration.incrementAndGet()

    Thread({
      var track: AudioTrack? = null
      try {
        val pcm = buildGentleChimePcm()
        if (alertSoundGeneration.get() != gen) return@Thread

        val audioAttrs = AudioAttributes.Builder()
          .setUsage(AudioAttributes.USAGE_ALARM)
          .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
          .build()
        val format = AudioFormat.Builder()
          .setSampleRate(HEADPHONE_ALERT_SAMPLE_RATE)
          .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
          .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
          .build()

        val byteSize = pcm.size * 2
        val minBuf = AudioTrack.getMinBufferSize(
          HEADPHONE_ALERT_SAMPLE_RATE,
          AudioFormat.CHANNEL_OUT_MONO,
          AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(byteSize)

        track = AudioTrack.Builder()
          .setAudioAttributes(audioAttrs)
          .setAudioFormat(format)
          .setBufferSizeInBytes(maxOf(byteSize, minBuf))
          .setTransferMode(AudioTrack.MODE_STATIC)
          .build()

        if (track.state != AudioTrack.STATE_INITIALIZED) {
          track.release()
          return@Thread
        }
        if (alertSoundGeneration.get() != gen) {
          track.release()
          return@Thread
        }

        track.write(pcm, 0, pcm.size)
        track.setVolume(1.0f)
        activeAlertTrack = track
        track.play()

        val durationMs = (pcm.size * 1_000L) / HEADPHONE_ALERT_SAMPLE_RATE + 150L
        val started = System.currentTimeMillis()
        while (alertSoundGeneration.get() == gen &&
          System.currentTimeMillis() - started < durationMs
        ) {
          Thread.sleep(50L)
        }
      } catch (e: Exception) {
        Log.w(TAG, "Could not play gentle headphone alert sound", e)
      } finally {
        if (activeAlertTrack === track) {
          activeAlertTrack = null
        }
        try {
          track?.stop()
        } catch (_: Exception) {
        }
        try {
          track?.release()
        } catch (_: Exception) {
        }
      }
    }, "MathWake-GentleAlert").start()
  }

  /**
   * Stops any currently playing gentle headphone alert chime immediately.
   */
  fun stopHeadphoneAlertSound() {
    alertSoundGeneration.incrementAndGet()
    val track = activeAlertTrack
    activeAlertTrack = null
    if (track != null) {
      try {
        track.stop()
      } catch (_: Exception) {
      }
      try {
        track.release()
      } catch (_: Exception) {
      }
    }
  }

  private fun buildGentleChimePcm(): ShortArray {
    // Soft C5 -> E5 -> G5 ascending chime with gentle fade-in and exponential decay.
    val notesHz = doubleArrayOf(523.25, 659.25, 783.99)
    val noteStepSamples = (HEADPHONE_ALERT_SAMPLE_RATE * 0.22).toInt()
    val noteDecaySamples = (HEADPHONE_ALERT_SAMPLE_RATE * 0.90).toInt()
    val totalSamples = noteStepSamples * (notesHz.size - 1) + noteDecaySamples
    val fadeInSamples = (HEADPHONE_ALERT_SAMPLE_RATE * 0.025).toInt()
    val mix = FloatArray(totalSamples)

    for ((idx, freq) in notesHz.withIndex()) {
      val offset = idx * noteStepSamples
      for (i in 0 until noteDecaySamples) {
        val sampleIndex = offset + i
        if (sampleIndex >= totalSamples) break
        val t = i.toDouble() / HEADPHONE_ALERT_SAMPLE_RATE
        val attack = if (i < fadeInSamples) i.toDouble() / fadeInSamples else 1.0
        val decay = exp(-t * 3.8)
        val fundamental = sin(2.0 * PI * freq * t)
        val softOvertone = 0.15 * sin(2.0 * PI * (freq * 2.0) * t) * exp(-t * 7.0)
        val value = (fundamental + softOvertone) * attack * decay * HEADPHONE_ALERT_PEAK_AMPLITUDE
        mix[sampleIndex] += value.toFloat()
      }
    }

    val pcm = ShortArray(totalSamples)
    for (i in 0 until totalSamples) {
      val clamped = mix[i].coerceIn(-1f, 1f)
      pcm[i] = (clamped * Short.MAX_VALUE).toInt().toShort()
    }
    return pcm
  }

  fun cancelWakeCheckNotification(context: Context) {
    stopHeadphoneAlertSound()
    WakeCheckOverlayController.dismiss(context)
    val manager = context.applicationContext
      .getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      ?: return
    try {
      manager.cancel(WAKE_CHECK_NOTIFICATION_ID)
    } catch (_: Exception) {
    }
  }

  @Synchronized
  fun finishAndClearSession(context: Context) {
    val appContext = context.applicationContext
    clearStoredSession(appContext)
    lastScheduledEvaluateAtMillis = 0L
    cancelEvaluateTickAlarm(appContext)
    cancelConfirmTimeoutAlarm(appContext)
    cancelWakeCheckNotification(appContext)
    stopMonitorService(appContext)
    AntiOversleepLockdownController.syncWithSession(appContext)
  }

  private fun abortSessionAfterReboot(context: Context, clearKeyguardLock: Boolean) {
    finishAndClearSession(context)
    RebootRecoveryManager.cleanupInterruptedAlarmArtifacts(
      context = context,
      clearKeyguardLock = clearKeyguardLock,
    )
  }

  private fun isOnLockScreenOrScreenOff(context: Context): Boolean {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    if (pm != null && !pm.isInteractive) return true
    val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
    return km?.isKeyguardLocked == true
  }

  private fun dispatchWakeCheckWarning(
    context: Context,
    session: AntiOversleepV2Session,
    isTest: Boolean,
  ) {
    // 1. Fire the strong triple-pulse vibration burst once.
    triggerSingleBuzzVibration(context)
    // 1b. If headphones are connected, play a gentle non-scary chime alert.
    playGentleHeadphoneAlertSoundIfConnected(context)

    // 2. When the user is already unlocked and using the phone (not on lock screen),
    //    show a floating overlay card instead of taking over the whole screen.
    if (!isOnLockScreenOrScreenOff(context) &&
      WakeCheckOverlayController.show(context, session, isTest = isTest)
    ) {
      showWakeCheckFullScreenNotification(
        context,
        session,
        isTest = isTest,
        useFullScreenIntent = false,
      )
      return
    }

    // 3. On the lock screen (or if overlay is unavailable), fall back to full-screen activity.
    WakeCheckOverlayController.dismiss(context)
    showWakeCheckFullScreenNotification(
      context,
      session,
      isTest = isTest,
      useFullScreenIntent = true,
    )
    launchWakeCheckActivity(context, session, isTest = isTest, triggerVibration = false)
  }

  fun launchTestReAlarmFromSession(context: Context, session: AntiOversleepV2Session) {
    val appContext = context.applicationContext
    val triggerId = AlarmScheduler.nextTriggerId()
    val alarmLabel = "${session.label} (${session.mode.alarmLabelSuffix})"
    AlarmService.markStartRequested(triggerId)
    val serviceIntent = Intent(appContext, AlarmService::class.java).apply {
      action = AlarmService.ACTION_START_ALARM
      putExtra(AlarmScheduler.EXTRA_TRIGGER_ID, triggerId)
      putExtra(AlarmScheduler.EXTRA_ALARM_ID, AlarmScheduler.LOCK_SCREEN_TEST_ALARM_ID)
      putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, alarmLabel)
      putExtra(AlarmScheduler.EXTRA_DIFFICULTY, session.difficulty)
      putExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, session.requiredCorrectCount)
      putExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, session.useDeviceVolume)
      putExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, session.volumePercent)
      putExtra(AlarmScheduler.EXTRA_VIBRATE, session.vibrate)
      putExtra(AlarmScheduler.EXTRA_QR_REQUIRED, session.qrRequired)
      putExtra(AlarmScheduler.EXTRA_MONITOR_MODE, session.mode.name)
      putExtra(AlarmScheduler.EXTRA_IS_TEST_ALARM, true)
    }
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        appContext.startForegroundService(serviceIntent)
      } else {
        appContext.startService(serviceIntent)
      }
    } catch (_: Exception) {
    }

    val activityIntent = Intent(appContext, ActiveAlarmActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or
        Intent.FLAG_ACTIVITY_CLEAR_TOP or
        Intent.FLAG_ACTIVITY_SINGLE_TOP
      putExtra(AlarmScheduler.EXTRA_TRIGGER_ID, triggerId)
      putExtra(AlarmScheduler.EXTRA_IS_FOCUS_RECLAIM, false)
      putExtra(AlarmScheduler.EXTRA_ALARM_ID, AlarmScheduler.LOCK_SCREEN_TEST_ALARM_ID)
      putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, alarmLabel)
      putExtra(AlarmScheduler.EXTRA_DIFFICULTY, session.difficulty)
      putExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, session.requiredCorrectCount)
      putExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, session.useDeviceVolume)
      putExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, session.volumePercent)
      putExtra(AlarmScheduler.EXTRA_QR_REQUIRED, session.qrRequired)
      putExtra(AlarmScheduler.EXTRA_MONITOR_MODE, session.mode.name)
      putExtra(AlarmScheduler.EXTRA_IS_TEST_ALARM, true)
    }
    try {
      appContext.startActivity(activityIntent)
    } catch (_: Exception) {
    }
  }

  private fun buildWakeCheckIntent(
    context: Context,
    session: AntiOversleepV2Session,
    isTest: Boolean,
    triggerVibration: Boolean,
  ): Intent {
    return Intent(context, WakeCheckActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or
        Intent.FLAG_ACTIVITY_CLEAR_TOP or
        Intent.FLAG_ACTIVITY_SINGLE_TOP
      putExtra(WakeCheckActivity.EXTRA_SESSION_ID, session.sessionId)
      putExtra(WakeCheckActivity.EXTRA_DEADLINE_AT_MILLIS, session.confirmDeadlineAtMillis)
      putExtra(WakeCheckActivity.EXTRA_CONFIRM_SECONDS, session.confirmSeconds)
      putExtra(WakeCheckActivity.EXTRA_INACTIVITY_MINUTES, session.inactivityMinutes)
      putExtra(WakeCheckActivity.EXTRA_IS_TEST, isTest)
      putExtra(WakeCheckActivity.EXTRA_TRIGGER_VIBRATION, triggerVibration)
      putExtra(AlarmScheduler.EXTRA_ALARM_ID, session.sourceAlarmId)
      putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, session.label)
      putExtra(AlarmScheduler.EXTRA_DIFFICULTY, session.difficulty)
      putExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, session.requiredCorrectCount)
      putExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, session.useDeviceVolume)
      putExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, session.volumePercent)
      putExtra(AlarmScheduler.EXTRA_VIBRATE, session.vibrate)
      putExtra(AlarmScheduler.EXTRA_QR_REQUIRED, session.qrRequired)
      putExtra(AlarmScheduler.EXTRA_MONITOR_MODE, session.mode.name)
    }
  }

  private fun launchWakeCheckActivity(
    context: Context,
    session: AntiOversleepV2Session,
    isTest: Boolean,
    triggerVibration: Boolean,
  ) {
    try {
      val intent = buildWakeCheckIntent(context, session, isTest, triggerVibration)
      context.startActivity(intent)
    } catch (e: Exception) {
      Log.w(TAG, "Direct launch of WakeCheckActivity failed; full-screen notification will handle", e)
    }
  }

  private fun showWakeCheckFullScreenNotification(
    context: Context,
    session: AntiOversleepV2Session,
    isTest: Boolean,
    useFullScreenIntent: Boolean = true,
  ) {
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      ?: return

    val mode = session.mode
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel = NotificationChannel(
        WAKE_CHECK_CHANNEL_ID,
        mode.wakeCheckChannelTitle,
        NotificationManager.IMPORTANCE_HIGH,
      ).apply {
        description = "一定時間操作がないときにロック画面越しで警告します"
        setSound(null, null)
        enableVibration(false)
        lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
      }
      manager.createNotificationChannel(channel)
    }

    val fullScreenIntent = buildWakeCheckIntent(context, session, isTest, triggerVibration = false).apply {
      addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION)
    }
    val pendingIntent = PendingIntent.getActivity(
      context,
      WAKE_CHECK_NOTIFICATION_ID,
      fullScreenIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    val builder = NotificationCompat.Builder(context, WAKE_CHECK_CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle(mode.warningTitle)
      .setContentText(mode.warningBody)
      .setPriority(
        if (useFullScreenIntent) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_HIGH
      )
      .setCategory(NotificationCompat.CATEGORY_ALARM)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setOngoing(true)
      .setAutoCancel(false)
      .setContentIntent(pendingIntent)

    val nowMillis = System.currentTimeMillis()
    val targetWhenMillis = session.confirmDeadlineAtMillis.takeIf { it > nowMillis }
    LiveUpdatesHelper.applyPromotedOngoing(
      builder = builder,
      shortCriticalText = "確認待ち",
      targetWhenMillis = targetWhenMillis,
      useCountdownChronometer = targetWhenMillis != null,
      nowMillis = nowMillis,
    )

    if (useFullScreenIntent) {
      builder.setFullScreenIntent(pendingIntent, true)
    }
    val notification = builder.build()

    try {
      manager.notify(WAKE_CHECK_NOTIFICATION_ID, notification)
    } catch (e: SecurityException) {
      Log.w(TAG, "Notification permission not granted for wake check", e)
    } catch (e: Exception) {
      Log.w(TAG, "Could not show wake check notification", e)
    }
  }

  fun launchRetriggerAlarm(
    context: Context,
    session: AntiOversleepV2Session,
    bringToFrontIfAlreadyForeground: Boolean = true,
  ) {
    val appContext = context.applicationContext
    val serviceMatchesSession = AlarmService.isAlarmActive &&
      AlarmService.currentAntiOversleepV2SessionId == session.sessionId &&
      AlarmService.currentAntiOversleepV2RetriggerCount == session.retriggerCount &&
      AlarmService.currentQrRequired == session.qrRequired
    val triggerId = if (serviceMatchesSession && AlarmService.currentTriggerId > 0L) {
      AlarmService.currentTriggerId
    } else {
      AlarmScheduler.nextTriggerId()
    }

    if (!serviceMatchesSession) {
      AlarmService.markStartRequested(triggerId)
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
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_ENABLED, true)
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_SESSION_ID, session.sessionId)
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_INACTIVITY_MINUTES, session.inactivityMinutes)
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_CONFIRM_SECONDS, session.confirmSeconds)
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_MONITOR_MINUTES, session.monitorMinutes)
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_RETRIGGER_COUNT, session.retriggerCount)
        putExtra(AlarmScheduler.EXTRA_MONITOR_MODE, session.mode.name)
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
        Log.w(TAG, "Failed to start AlarmService for v2 re-trigger", e)
      }
      if (!serviceStarted) {
        // Fallback: schedule a 1s AlarmClock broadcast so AntiOversleepV2Receiver gets an OS FGS exemption.
        scheduleConfirmTimeoutAlarm(appContext, System.currentTimeMillis() + 1_000L)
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
      putExtra(AlarmScheduler.EXTRA_QR_REQUIRED, session.qrRequired)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_ENABLED, true)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_SESSION_ID, session.sessionId)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_INACTIVITY_MINUTES, session.inactivityMinutes)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_CONFIRM_SECONDS, session.confirmSeconds)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_MONITOR_MINUTES, session.monitorMinutes)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_RETRIGGER_COUNT, session.retriggerCount)
      putExtra(AlarmScheduler.EXTRA_MONITOR_MODE, session.mode.name)
    }
    try {
      appContext.startActivity(activityIntent)
    } catch (e: Exception) {
      Log.w(TAG, "Failed to launch ActiveAlarmActivity for v2 re-trigger", e)
    }
  }

  fun startMonitorService(context: Context) {
    val appContext = context.applicationContext
    val intent = Intent(appContext, AntiOversleepV2MonitorService::class.java).apply {
      action = AntiOversleepV2MonitorService.ACTION_START_MONITORING
    }
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        appContext.startForegroundService(intent)
      } else {
        appContext.startService(intent)
      }
    } catch (e: Exception) {
      Log.w(TAG, "Could not start AntiOversleepV2MonitorService", e)
    }
  }

  private fun stopMonitorService(context: Context) {
    val appContext = context.applicationContext
    try {
      appContext.stopService(Intent(appContext, AntiOversleepV2MonitorService::class.java))
    } catch (_: Exception) {
    }
  }

  private fun scheduleEvaluateTickAlarm(context: Context, triggerAtMillis: Long, force: Boolean) {
    val nowMillis = System.currentTimeMillis()
    if (
      !AntiOversleepV2StateMachine.shouldScheduleEvaluateAlarm(
        triggerAtMillis = triggerAtMillis,
        lastScheduledAtMillis = lastScheduledEvaluateAtMillis,
        nowMillis = nowMillis,
        force = force,
        minDeltaMs = ALARM_RESCHEDULE_MIN_DELTA_MS,
      )
    ) {
      return
    }
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
    val intent = Intent(context, AntiOversleepV2Receiver::class.java).apply {
      action = AntiOversleepV2Receiver.ACTION_V2_EVALUATE_TICK
    }
    val pendingIntent = PendingIntent.getBroadcast(
      context,
      EVALUATE_TICK_REQUEST_CODE,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    lastScheduledEvaluateAtMillis = triggerAtMillis
    scheduleExactOrFallback(context, alarmManager, triggerAtMillis, pendingIntent)
  }

  private fun cancelEvaluateTickAlarm(context: Context) {
    lastScheduledEvaluateAtMillis = 0L
    cancelPendingV2Broadcast(
      context,
      EVALUATE_TICK_REQUEST_CODE,
      AntiOversleepV2Receiver.ACTION_V2_EVALUATE_TICK,
    )
  }

  private fun scheduleConfirmTimeoutAlarm(context: Context, triggerAtMillis: Long) {
    if (triggerAtMillis <= 0L) return
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
    val intent = Intent(context, AntiOversleepV2Receiver::class.java).apply {
      action = AntiOversleepV2Receiver.ACTION_V2_CONFIRM_TIMEOUT
    }
    val pendingIntent = PendingIntent.getBroadcast(
      context,
      CONFIRM_TIMEOUT_REQUEST_CODE,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    scheduleExactOrFallback(context, alarmManager, triggerAtMillis, pendingIntent)
  }

  private fun cancelConfirmTimeoutAlarm(context: Context) {
    cancelPendingV2Broadcast(
      context,
      CONFIRM_TIMEOUT_REQUEST_CODE,
      AntiOversleepV2Receiver.ACTION_V2_CONFIRM_TIMEOUT,
    )
  }

  private fun cancelPendingV2Broadcast(context: Context, requestCode: Int, actionName: String) {
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
    val intent = Intent(context, AntiOversleepV2Receiver::class.java).apply {
      action = actionName
    }
    val pendingIntent = PendingIntent.getBroadcast(
      context,
      requestCode,
      intent,
      PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
    ) ?: return
    alarmManager.cancel(pendingIntent)
    pendingIntent.cancel()
  }

  private fun scheduleExactOrFallback(
    context: Context,
    alarmManager: AlarmManager,
    triggerAtMillis: Long,
    pendingIntent: PendingIntent,
  ) {
    val safeTrigger = triggerAtMillis.coerceAtLeast(System.currentTimeMillis() + 500L)
    val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
    if (canExact) {
      // Use setAlarmClock so Doze mode never throttles inactivity wake-checks or confirm timeouts,
      // and Android 12-16 grants full background FGS exemptions when launching AlarmService.
      try {
        val showIntent = PendingIntent.getActivity(
          context.applicationContext,
          V2_ALARM_CLOCK_SHOW_REQUEST_CODE,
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
        alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTrigger, pendingIntent)
        return
      } catch (_: SecurityException) {
        // Fallback below
      }
    }
    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTrigger, pendingIntent)
  }

  private fun readStoredSession(context: Context): AntiOversleepV2Session? {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    if (!prefs.getBoolean(KEY_ACTIVE, false)) return null

    val sessionId = prefs.getLong(KEY_SESSION_ID, 0L)
    if (sessionId <= 0L) return null

    val phaseName = prefs.getString(KEY_PHASE, AntiOversleepV2Phase.MONITORING.name)
    val phase = try {
      AntiOversleepV2Phase.valueOf(phaseName ?: AntiOversleepV2Phase.MONITORING.name)
    } catch (_: IllegalArgumentException) {
      AntiOversleepV2Phase.MONITORING
    }

    return AntiOversleepV2Session(
      sessionId = sessionId,
      sourceAlarmId = prefs.getLong(KEY_SOURCE_ALARM_ID, -1L),
      label = prefs.getString(KEY_LABEL, "アラーム") ?: "アラーム",
      difficulty = prefs.getString(KEY_DIFFICULTY, "MEDIUM") ?: "MEDIUM",
      requiredCorrectCount = prefs.getInt(KEY_REQUIRED_COUNT, 3).coerceAtLeast(1),
      useDeviceVolume = prefs.getBoolean(KEY_USE_DEVICE_VOLUME, false),
      volumePercent = prefs.getInt(KEY_VOLUME_PERCENT, 85).coerceIn(0, 100),
      vibrate = prefs.getBoolean(KEY_VIBRATE, true),
      qrRequired = prefs.getBoolean(KEY_QR_REQUIRED, false),
      inactivityMinutes = AntiOversleepV2StateMachine.clampInactivityMinutes(
        prefs.getInt(KEY_INACTIVITY_MINUTES, AntiOversleepV2StateMachine.DEFAULT_INACTIVITY_MINUTES)
      ),
      confirmSeconds = AntiOversleepV2StateMachine.clampConfirmSeconds(
        prefs.getInt(KEY_CONFIRM_SECONDS, AntiOversleepV2StateMachine.DEFAULT_CONFIRM_SECONDS)
      ),
      monitorMinutes = AntiOversleepV2StateMachine.clampMonitorMinutes(
        prefs.getInt(KEY_MONITOR_MINUTES, AntiOversleepV2StateMachine.DEFAULT_MONITOR_MINUTES)
      ),
      phase = phase,
      startedAtMillis = prefs.getLong(KEY_STARTED_AT, 0L),
      monitorEndsAtMillis = prefs.getLong(KEY_MONITOR_ENDS_AT, 0L),
      lastPhysicalActivityAtMillis = prefs.getLong(KEY_LAST_PHYSICAL_AT, 0L),
      lastSoftwareActivityAtMillis = prefs.getLong(KEY_LAST_SOFTWARE_AT, 0L),
      lastVerifiedActivityAtMillis = prefs.getLong(KEY_LAST_VERIFIED_AT, 0L),
      confirmDeadlineAtMillis = prefs.getLong(KEY_CONFIRM_DEADLINE_AT, 0L),
      wakeCheckCount = prefs.getInt(KEY_WAKE_CHECK_COUNT, 0).coerceAtLeast(0),
      confirmedCheckCount = prefs.getInt(KEY_CONFIRMED_CHECK_COUNT, 0).coerceAtLeast(0),
      retriggerCount = prefs.getInt(KEY_RETRIGGER_COUNT, 0).coerceAtLeast(0),
      bootCount = prefs.getInt(KEY_BOOT_COUNT, -1),
      mode = ActivityMonitorMode.fromName(prefs.getString(KEY_MODE, null)),
    )
  }

  private fun persistSession(context: Context, session: AntiOversleepV2Session) {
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
      .putInt(KEY_INACTIVITY_MINUTES, session.inactivityMinutes)
      .putInt(KEY_CONFIRM_SECONDS, session.confirmSeconds)
      .putInt(KEY_MONITOR_MINUTES, session.monitorMinutes)
      .putString(KEY_PHASE, session.phase.name)
      .putLong(KEY_STARTED_AT, session.startedAtMillis)
      .putLong(KEY_MONITOR_ENDS_AT, session.monitorEndsAtMillis)
      .putLong(KEY_LAST_PHYSICAL_AT, session.lastPhysicalActivityAtMillis)
      .putLong(KEY_LAST_SOFTWARE_AT, session.lastSoftwareActivityAtMillis)
      .putLong(KEY_LAST_VERIFIED_AT, session.lastVerifiedActivityAtMillis)
      .putLong(KEY_CONFIRM_DEADLINE_AT, session.confirmDeadlineAtMillis)
      .putInt(KEY_WAKE_CHECK_COUNT, session.wakeCheckCount)
      .putInt(KEY_CONFIRMED_CHECK_COUNT, session.confirmedCheckCount)
      .putInt(KEY_RETRIGGER_COUNT, session.retriggerCount)
      .putInt(KEY_BOOT_COUNT, session.bootCount)
      .putString(KEY_MODE, session.mode.name)
      .commit()
    cachedActiveFlag = true
    cachedRingingFlag = session.isRinging
  }

  private fun clearStoredSession(context: Context) {
    context.applicationContext
      .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      .edit()
      .clear()
      .commit()
    cachedActiveFlag = false
    cachedRingingFlag = false
    lastMonitorRestartAtMillis = 0L
    lastRetriggerResumeAtMillis = 0L
  }
}
