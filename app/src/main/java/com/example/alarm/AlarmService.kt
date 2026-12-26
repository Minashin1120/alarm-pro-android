package com.example.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.ActiveAlarmActivity
import com.example.R
import com.example.util.AccessibilityController
import com.example.util.ActivityMonitorMode
import com.example.util.AntiOversleepLockdownController
import com.example.util.AntiOversleepManager
import com.example.util.AntiOversleepStage
import com.example.util.AntiOversleepStateMachine
import com.example.util.AntiOversleepV2Manager
import com.example.util.AntiOversleepV2StateMachine
import com.example.util.LiveUpdatesHelper
import com.example.util.RebootRecoveryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AlarmService : Service() {

  companion object {
    const val CHANNEL_ID = "mathwake_alarm_channel"
    const val NOTIFICATION_ID = 1001

    const val ACTION_START_ALARM = "com.aistudio.mathwake.ACTION_START_ALARM"
    const val ACTION_STOP_ALARM = "com.aistudio.mathwake.ACTION_STOP_ALARM"
    const val ACTION_RECLAIM_FOCUS = "com.aistudio.mathwake.ACTION_RECLAIM_FOCUS"

    // The alarm temporarily overrides the device alarm volume / ringer mode, so the
    // original values must be persisted (not just kept in memory) and restored even if
    // the process is killed while the alarm is ringing.
    private const val AUDIO_RESTORE_PREFS = "mathwake_audio_restore"
    private const val KEY_AUDIO_STATE_SAVED = "audio_state_saved"
    private const val KEY_ORIGINAL_ALARM_VOLUME = "original_alarm_volume"
    private const val KEY_ORIGINAL_RINGER_MODE = "original_ringer_mode"

    @Volatile
    var isAlarmActive: Boolean = false
      private set

    @Volatile
    var currentAlarmId: Long = -1L
      private set

    @Volatile
    var currentTriggerId: Long = 0L
      private set

    @Volatile
    var currentQrRequired: Boolean = false
      private set

    @Volatile
    var currentAntiOversleepSessionId: Long = 0L
      private set

    @Volatile
    var currentAntiOversleepStep: Int = -1
      private set

    @Volatile
    var currentAntiOversleepStage: AntiOversleepStage = AntiOversleepStage.SECOND_SLEEP
      private set

    @Volatile
    var isActivityForeground: Boolean = false

    fun notifyActivityResumed() {
      isActivityForeground = true
    }

    fun notifyActivityPaused(context: Context) {
      isActivityForeground = false
      if (isAlarmActive) {
        // Send reclaim intent immediately to pull alarm screen back over Camera/other apps
        val intent = Intent(context, AlarmService::class.java).apply {
          action = ACTION_RECLAIM_FOCUS
        }
        try {
          context.startService(intent)
        } catch (_: Exception) {}
      }
    }

    /**
     * Restores the alarm stream volume and ringer mode the app overrode while ringing.
     * Safe to call from outside the service (e.g. after a reboot when recovery is disabled).
     */
    fun restoreSystemAudioState(context: Context) {
      val appContext = context.applicationContext
      val prefs = appContext.getSharedPreferences(AUDIO_RESTORE_PREFS, Context.MODE_PRIVATE)
      if (!prefs.getBoolean(KEY_AUDIO_STATE_SAVED, false)) return

      val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
      if (audioManager != null) {
        val originalVolume = prefs.getInt(KEY_ORIGINAL_ALARM_VOLUME, -1)
        val maxVolume = try {
          audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        } catch (e: Exception) {
          Log.w("AlarmService", "Could not read max alarm volume", e)
          -1
        }
        if (originalVolume in 0..maxVolume) {
          try {
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, originalVolume, 0)
          } catch (e: Exception) {
            Log.w("AlarmService", "Could not restore alarm volume", e)
          }
        }

        val originalRingerMode = prefs.getInt(KEY_ORIGINAL_RINGER_MODE, -1)
        if (originalRingerMode != -1) {
          try {
            audioManager.ringerMode = originalRingerMode
          } catch (e: Exception) {
            Log.w("AlarmService", "Could not restore ringer mode", e)
          }
        }
      }

      prefs.edit().clear().commit()
    }
  }

  private var mediaPlayer: MediaPlayer? = null
  private var vibrator: Vibrator? = null
  private var wakeLock: PowerManager.WakeLock? = null
  private var volumeLockJob: Job? = null
  private var foregroundEnforcerJob: Job? = null
  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

  private var cachedLabel: String = "アラーム"
  private var cachedDifficulty: String = "MEDIUM"
  private var cachedRequiredCount: Int = 3
  private var cachedUseDeviceVolume: Boolean = false
  private var cachedVolumePercent: Int = 85
  private var cachedQrRequired: Boolean = false
  private var cachedAntiOversleepSessionId: Long = 0L
  private var cachedAntiOversleepStep: Int = -1
  private var cachedAntiOversleepTotal: Int = 0
  private var cachedAntiOversleepIntervalMinutes: Int = 0
  private var cachedAntiOversleepStage: String = "SECOND_SLEEP"
  private var cachedThirdSleepEnabled: Boolean = false
  private var cachedThirdSleepIntervalMinutes: Int = 5
  private var cachedThirdSleepRepeatCount: Int = 3
  private var cachedVibrate: Boolean = true
  private var cachedAntiOversleepV2Enabled: Boolean = false
  private var cachedAntiOversleepV2InactivityMinutes: Int = AntiOversleepV2StateMachine.DEFAULT_INACTIVITY_MINUTES
  private var cachedAntiOversleepV2ConfirmSeconds: Int = AntiOversleepV2StateMachine.DEFAULT_CONFIRM_SECONDS
  private var cachedAntiOversleepV2MonitorMinutes: Int = AntiOversleepV2StateMachine.DEFAULT_MONITOR_MINUTES
  private var cachedAntiOversleepV2SessionId: Long = 0L
  private var cachedAntiOversleepV2RetriggerCount: Int = 0
  private var cachedMonitorMode: ActivityMonitorMode = ActivityMonitorMode.ANTI_OVERSLEEP_V2
  private var cachedIsTestAlarm: Boolean = false
  private var systemAudioStateSaved: Boolean = false

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    createNotificationChannel()
    initVibrator()
    // Recover from a previous run that was killed before restoring the device audio state.
    restoreSystemAudioState()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent == null) {
      // Never start ringing with fallback defaults if the OS restarts the service without extras.
      if (!isAlarmActive) {
        stopSelf()
      }
      return START_NOT_STICKY
    }

    val action = intent.action ?: ACTION_START_ALARM

    if (action == ACTION_STOP_ALARM) {
      val stopTriggerId = intent.getLongExtra(AlarmScheduler.EXTRA_TRIGGER_ID, 0L)
      if (!AlarmServiceStopGuard.shouldStop(stopTriggerId, currentTriggerId, isAlarmActive)) {
        Log.w(
          "AlarmService",
          "Ignoring stale ACTION_STOP_ALARM (stopTriggerId=$stopTriggerId, currentTriggerId=$currentTriggerId)"
        )
        return START_NOT_STICKY
      }
      // Only clear the reboot-recovery ringing snapshot and unlock progress on explicit dismissal.
      RebootRecoveryManager.clearRingingAlarm(this)
      AlarmScheduler.cancelBootRecoveryAlarm(this)
      ActiveAlarmProgressStore.clear(this)
      stopAlarm()
      return START_NOT_STICKY
    }

    if (action == ACTION_RECLAIM_FOCUS) {
      if (isAlarmActive) {
        reclaimScreenFocus()
      }
      return START_NOT_STICKY
    }

    val incomingTriggerId = intent.getLongExtra(AlarmScheduler.EXTRA_TRIGGER_ID, 0L)
    val triggerId = if (incomingTriggerId > 0L) incomingTriggerId else AlarmScheduler.nextTriggerId()
    val rawStage = try {
      AntiOversleepStage.valueOf(
        intent.getStringExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STAGE)
          ?: AntiOversleepStage.SECOND_SLEEP.name
      )
    } catch (_: IllegalArgumentException) {
      AntiOversleepStage.SECOND_SLEEP
    }
    val rawPayload = AlarmTriggerPayload(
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
      antiOversleepEnabled = intent.getLongExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_SESSION_ID,
        0L
      ) > 0L,
      antiOversleepIntervalMinutes = intent.getIntExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_INTERVAL_MINUTES,
        0
      ),
      antiOversleepRepeatCount = intent.getIntExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_TOTAL, 0),
      antiOversleepSessionId = intent.getLongExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_SESSION_ID,
        0L
      ),
      antiOversleepStep = intent.getIntExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STEP, -1),
      antiOversleepTotal = intent.getIntExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_TOTAL, 0),
      antiOversleepStage = rawStage,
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
      antiOversleepV2SessionId = intent.getLongExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_SESSION_ID,
        0L
      ),
      antiOversleepV2RetriggerCount = intent.getIntExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_RETRIGGER_COUNT,
        0
      ),
      monitorMode = ActivityMonitorMode.fromName(
        intent.getStringExtra(AlarmScheduler.EXTRA_MONITOR_MODE)
      ),
    )
    val baseResolvedPayload = rawPayload.reconcileWithActiveSession(
      AntiOversleepManager.getActiveSession(this)
    )
    if (isAlarmActive && currentQrRequired && !baseResolvedPayload.qrRequired) {
      if (baseResolvedPayload.antiOversleepSessionId <= 0L) {
        // Keep the active QR alarm untouched; re-post foreground notification to satisfy
        // startForegroundService() timing contract without overwriting cached state.
        val existingNotification = buildAlarmNotificationSafe(
          currentTriggerId,
          currentAlarmId,
          cachedLabel,
          cachedDifficulty,
          cachedRequiredCount,
          cachedUseDeviceVolume,
          cachedVolumePercent,
          cachedQrRequired,
          cachedAntiOversleepSessionId,
          cachedAntiOversleepStep,
          cachedAntiOversleepTotal,
          cachedAntiOversleepIntervalMinutes,
          cachedAntiOversleepStage
        )
        startForegroundCompat(existingNotification)
        return START_NOT_STICKY
      }
    }
    val resolvedPayload = if (isAlarmActive && currentQrRequired && !baseResolvedPayload.qrRequired) {
      baseResolvedPayload.copy(qrRequired = true)
    } else {
      baseResolvedPayload
    }

    val alarmId = resolvedPayload.alarmId
    cachedLabel = resolvedPayload.label
    cachedDifficulty = resolvedPayload.difficulty
    cachedRequiredCount = resolvedPayload.requiredCorrectCount
    cachedUseDeviceVolume = resolvedPayload.useDeviceVolume
    cachedVolumePercent = resolvedPayload.volumePercent
    cachedQrRequired = resolvedPayload.qrRequired
    cachedAntiOversleepSessionId = resolvedPayload.antiOversleepSessionId
    cachedAntiOversleepStep = resolvedPayload.antiOversleepStep
    cachedAntiOversleepTotal = resolvedPayload.antiOversleepTotal
    cachedAntiOversleepIntervalMinutes = resolvedPayload.antiOversleepIntervalMinutes
    cachedAntiOversleepStage = resolvedPayload.antiOversleepStage.name
    cachedThirdSleepEnabled = resolvedPayload.thirdSleepEnabled
    cachedThirdSleepIntervalMinutes = resolvedPayload.thirdSleepIntervalMinutes
    cachedThirdSleepRepeatCount = resolvedPayload.thirdSleepRepeatCount
    cachedVibrate = resolvedPayload.vibrate
    cachedAntiOversleepV2Enabled = resolvedPayload.antiOversleepV2Enabled
    cachedAntiOversleepV2InactivityMinutes = resolvedPayload.antiOversleepV2InactivityMinutes
    cachedAntiOversleepV2ConfirmSeconds = resolvedPayload.antiOversleepV2ConfirmSeconds
    cachedAntiOversleepV2MonitorMinutes = resolvedPayload.antiOversleepV2MonitorMinutes
    cachedAntiOversleepV2SessionId = resolvedPayload.antiOversleepV2SessionId
    cachedAntiOversleepV2RetriggerCount = resolvedPayload.antiOversleepV2RetriggerCount
    cachedMonitorMode = resolvedPayload.monitorMode
    val shouldVibrate = resolvedPayload.vibrate
    val isTestAlarm = cachedAntiOversleepSessionId <= 0L && cachedAntiOversleepV2SessionId <= 0L && (
      intent.getBooleanExtra(AlarmScheduler.EXTRA_IS_TEST_ALARM, false) ||
        alarmId == AlarmScheduler.LOCK_SCREEN_TEST_ALARM_ID ||
        alarmId <= 0L
      )
    cachedIsTestAlarm = isTestAlarm

    currentAlarmId = alarmId
    currentTriggerId = triggerId
    currentQrRequired = cachedQrRequired
    currentAntiOversleepSessionId = cachedAntiOversleepSessionId
    currentAntiOversleepStep = cachedAntiOversleepStep
    currentAntiOversleepStage = resolvedPayload.antiOversleepStage
    isAlarmActive = true

    // 1. Satisfy startForegroundService() contract IMMEDIATELY before any blocking disk or
    //    Settings.Secure IPC calls so Android 12-16 never kills the service with a timeout.
    val notification = buildAlarmNotificationSafe(
      triggerId,
      alarmId,
      cachedLabel,
      cachedDifficulty,
      cachedRequiredCount,
      cachedUseDeviceVolume,
      cachedVolumePercent,
      cachedQrRequired,
      cachedAntiOversleepSessionId,
      cachedAntiOversleepStep,
      cachedAntiOversleepTotal,
      cachedAntiOversleepIntervalMinutes,
      cachedAntiOversleepStage
    )
    startForegroundCompat(notification)

    if (!isTestAlarm && cachedAntiOversleepSessionId <= 0L && cachedAntiOversleepV2SessionId <= 0L) {
      try {
        RebootRecoveryManager.recordRingingAlarm(
          context = this,
          alarmId = alarmId,
          label = cachedLabel,
          difficulty = cachedDifficulty,
          requiredCorrectCount = cachedRequiredCount,
          useDeviceVolume = cachedUseDeviceVolume,
          volumePercent = cachedVolumePercent,
          vibrate = shouldVibrate,
          qrRequired = cachedQrRequired,
        )
      } catch (e: Exception) {
        Log.w("AlarmService", "Could not record ringing alarm snapshot", e)
      }
    } else if (cachedAntiOversleepSessionId > 0L || cachedAntiOversleepV2SessionId > 0L) {
      // Anti-oversleep sessions manage their own reboot policy independently.
      try {
        RebootRecoveryManager.clearRingingAlarm(this)
      } catch (_: Exception) {
      }
    }

    // Enable the optional accessibility fallback only for the duration of this alarm.
    // It must be enabled after isAlarmActive is set, otherwise the service would see an
    // idle state and immediately disable itself again.
    try {
      AccessibilityController.enableForAlarm(this)
    } catch (e: Exception) {
      Log.w("AlarmService", "Could not enable accessibility fallback for alarm", e)
    }

    // Hold a partial wake lock while ringing so CPU sleep never stalls audio or watchdogs.
    acquireWakeLock()

    // 2. Play Sound
    startSoundPlayback()

    // 3. Start or stop Vibration according to this alarm's setting
    if (shouldVibrate) {
      startVibration()
    } else {
      try {
        vibrator?.cancel()
      } catch (_: Exception) {
      }
    }

    // 4. Volume + Ringer Mode Lockdown (and audio playback watchdog)
    manageVolumeAndRinger(cachedUseDeviceVolume, cachedVolumePercent)

    // 5. Watchdog to continuously pull screen to front if Camera or other activity interrupts
    startForegroundEnforcer()

    return START_NOT_STICKY
  }

  private fun startForegroundCompat(notification: Notification) {
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        startForeground(
          NOTIFICATION_ID,
          notification,
          ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
        )
      } else {
        startForeground(NOTIFICATION_ID, notification)
      }
    } catch (e: Exception) {
      Log.w("AlarmService", "startForeground with MEDIA_PLAYBACK type failed, retrying fallback", e)
      try {
        startForeground(NOTIFICATION_ID, notification)
      } catch (fallbackError: Exception) {
        Log.e("AlarmService", "Fallback startForeground also failed", fallbackError)
      }
    }
  }

  private fun buildAlarmNotificationSafe(
    triggerId: Long,
    alarmId: Long,
    label: String,
    difficulty: String,
    requiredCount: Int,
    useDeviceVolume: Boolean,
    volumePercent: Int,
    qrRequired: Boolean,
    antiOversleepSessionId: Long,
    antiOversleepStep: Int,
    antiOversleepTotal: Int,
    antiOversleepIntervalMinutes: Int,
    antiOversleepStage: String,
  ): Notification {
    return try {
      buildAlarmNotification(
        triggerId,
        alarmId,
        label,
        difficulty,
        requiredCount,
        useDeviceVolume,
        volumePercent,
        qrRequired,
        antiOversleepSessionId,
        antiOversleepStep,
        antiOversleepTotal,
        antiOversleepIntervalMinutes,
        antiOversleepStage,
      )
    } catch (e: Throwable) {
      Log.w("AlarmService", "Primary alarm notification failed, using minimal fallback", e)
      NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle("【MathWake】アラーム鳴動中！")
        .setContentText("計算問題を解いてアラームを停止してください")
        .setPriority(NotificationCompat.PRIORITY_MAX)
        .setCategory(NotificationCompat.CATEGORY_ALARM)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setOngoing(true)
        .setAutoCancel(false)
        .build()
    }
  }

  private fun reclaimScreenFocus() {
    val expectedTriggerId = currentTriggerId
    serviceScope.launch {
      delay(120) // Brief delay to let the interrupting launch settle before grabbing back
      if (isAlarmActive && currentTriggerId == expectedTriggerId) {
        launchActiveAlarmActivity(isFocusReclaim = true)
      }
    }
  }

  private fun startForegroundEnforcer() {
    foregroundEnforcerJob?.cancel()
    foregroundEnforcerJob = serviceScope.launch {
      while (isActive && isAlarmActive) {
        delay(500)
        // If the activity lost focus (e.g. camera launched via double-press power button)
        if (!isActivityForeground && isAlarmActive) {
          launchActiveAlarmActivity(isFocusReclaim = true)
        }
      }
    }
  }

  private fun launchActiveAlarmActivity(isFocusReclaim: Boolean) {
    try {
      val intent = Intent(this@AlarmService, ActiveAlarmActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra(AlarmScheduler.EXTRA_TRIGGER_ID, currentTriggerId)
        putExtra(AlarmScheduler.EXTRA_IS_FOCUS_RECLAIM, isFocusReclaim)
        putExtra(AlarmScheduler.EXTRA_ALARM_ID, currentAlarmId)
        putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, cachedLabel)
        putExtra(AlarmScheduler.EXTRA_DIFFICULTY, cachedDifficulty)
        putExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, cachedRequiredCount)
        putExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, cachedUseDeviceVolume)
        putExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, cachedVolumePercent)
        putExtra(AlarmScheduler.EXTRA_QR_REQUIRED, cachedQrRequired)
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_SESSION_ID, cachedAntiOversleepSessionId)
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STEP, cachedAntiOversleepStep)
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_TOTAL, cachedAntiOversleepTotal)
        putExtra(
          AlarmScheduler.EXTRA_ANTI_OVERSLEEP_INTERVAL_MINUTES,
          cachedAntiOversleepIntervalMinutes
        )
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STAGE, cachedAntiOversleepStage)
        putExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_ENABLED, cachedThirdSleepEnabled)
        putExtra(
          AlarmScheduler.EXTRA_THIRD_SLEEP_INTERVAL_MINUTES,
          cachedThirdSleepIntervalMinutes
        )
        putExtra(
          AlarmScheduler.EXTRA_THIRD_SLEEP_REPEAT_COUNT,
          cachedThirdSleepRepeatCount
        )
        putExtra(AlarmScheduler.EXTRA_VIBRATE, cachedVibrate)
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_ENABLED, cachedAntiOversleepV2Enabled)
        putExtra(
          AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_INACTIVITY_MINUTES,
          cachedAntiOversleepV2InactivityMinutes
        )
        putExtra(
          AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_CONFIRM_SECONDS,
          cachedAntiOversleepV2ConfirmSeconds
        )
        putExtra(
          AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_MONITOR_MINUTES,
          cachedAntiOversleepV2MonitorMinutes
        )
        putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_SESSION_ID, cachedAntiOversleepV2SessionId)
        putExtra(
          AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_RETRIGGER_COUNT,
          cachedAntiOversleepV2RetriggerCount
        )
        putExtra(AlarmScheduler.EXTRA_MONITOR_MODE, cachedMonitorMode.name)
        putExtra(AlarmScheduler.EXTRA_IS_TEST_ALARM, cachedIsTestAlarm)
      }
      startActivity(intent)
    } catch (e: Exception) {
      Log.w("AlarmService", "Failed to launch ActiveAlarmActivity from service", e)
    }
  }

  private fun buildAlarmNotification(
    triggerId: Long,
    alarmId: Long,
    label: String,
    difficulty: String,
    requiredCount: Int,
    useDeviceVolume: Boolean,
    volumePercent: Int,
    qrRequired: Boolean,
    antiOversleepSessionId: Long,
    antiOversleepStep: Int,
    antiOversleepTotal: Int,
    antiOversleepIntervalMinutes: Int,
    antiOversleepStage: String
  ): Notification {
    val fullScreenIntent = Intent(this, ActiveAlarmActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or
              Intent.FLAG_ACTIVITY_NO_USER_ACTION or
              Intent.FLAG_ACTIVITY_SINGLE_TOP
      putExtra(AlarmScheduler.EXTRA_TRIGGER_ID, triggerId)
      putExtra(AlarmScheduler.EXTRA_IS_FOCUS_RECLAIM, false)
      putExtra(AlarmScheduler.EXTRA_ALARM_ID, alarmId)
      putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, label)
      putExtra(AlarmScheduler.EXTRA_DIFFICULTY, difficulty)
      putExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, requiredCount)
      putExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, useDeviceVolume)
      putExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, volumePercent)
      putExtra(AlarmScheduler.EXTRA_QR_REQUIRED, qrRequired)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_SESSION_ID, antiOversleepSessionId)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STEP, antiOversleepStep)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_TOTAL, antiOversleepTotal)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_INTERVAL_MINUTES, antiOversleepIntervalMinutes)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STAGE, antiOversleepStage)
      putExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_ENABLED, cachedThirdSleepEnabled)
      putExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_INTERVAL_MINUTES, cachedThirdSleepIntervalMinutes)
      putExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_REPEAT_COUNT, cachedThirdSleepRepeatCount)
      putExtra(AlarmScheduler.EXTRA_VIBRATE, cachedVibrate)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_ENABLED, cachedAntiOversleepV2Enabled)
      putExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_INACTIVITY_MINUTES,
        cachedAntiOversleepV2InactivityMinutes
      )
      putExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_CONFIRM_SECONDS,
        cachedAntiOversleepV2ConfirmSeconds
      )
      putExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_MONITOR_MINUTES,
        cachedAntiOversleepV2MonitorMinutes
      )
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_SESSION_ID, cachedAntiOversleepV2SessionId)
      putExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_RETRIGGER_COUNT,
        cachedAntiOversleepV2RetriggerCount
      )
      putExtra(AlarmScheduler.EXTRA_MONITOR_MODE, cachedMonitorMode.name)
      putExtra(AlarmScheduler.EXTRA_IS_TEST_ALARM, cachedIsTestAlarm)
    }

    val pendingIntent = PendingIntent.getActivity(
      this,
      0,
      fullScreenIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val stageLabel = if (antiOversleepStage == "THIRD_SLEEP") "三度寝対策" else "二度寝対策"
    val title = when {
      cachedAntiOversleepV2SessionId > 0L ->
        "【MathWake】${cachedMonitorMode.displayName} アラーム鳴動中（${cachedAntiOversleepV2RetriggerCount.coerceAtLeast(1)}回目）！"
      antiOversleepSessionId > 0L && antiOversleepStep > 0 && antiOversleepTotal > 0 ->
        "【MathWake】${stageLabel}アラーム鳴動中（$antiOversleepStep/${antiOversleepTotal}回目）！"
      else ->
        "【MathWake】アラーム鳴動中！"
    }

    val chipText = LiveUpdatesHelper.formatAlarmChipText(
      antiOversleepSessionId = antiOversleepSessionId,
      antiOversleepStep = antiOversleepStep,
      antiOversleepTotal = antiOversleepTotal,
      v2SessionId = cachedAntiOversleepV2SessionId,
      v2RetriggerCount = cachedAntiOversleepV2RetriggerCount,
      monitorMode = cachedMonitorMode,
    )

    val builder = NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle(title)
      .setContentText(
        if (qrRequired) {
          "計算問題を解き、印刷したQRコードをスキャンして停止してください"
        } else {
          "計算問題を解いてアラームを停止してください"
        }
      )
      .setPriority(NotificationCompat.PRIORITY_MAX)
      .setCategory(NotificationCompat.CATEGORY_ALARM)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setOngoing(true)
      .setAutoCancel(false)
      .setFullScreenIntent(pendingIntent, true)
      .setContentIntent(pendingIntent)

    return LiveUpdatesHelper.applyPromotedOngoing(
      builder = builder,
      shortCriticalText = chipText,
    ).build()
  }

  private fun startSoundPlayback() {
    val expectedTriggerId = currentTriggerId
    val candidateUris = listOfNotNull(
      RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
      RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
      RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
      Settings.System.DEFAULT_ALARM_ALERT_URI,
      Settings.System.DEFAULT_RINGTONE_URI,
    ).distinct()

    if (candidateUris.isEmpty()) return

    releaseMediaPlayer()

    for (alarmUri in candidateUris) {
      val player = MediaPlayer()
      try {
        player.setDataSource(this@AlarmService, alarmUri)
        player.setAudioAttributes(
          AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        )
        player.isLooping = true
        player.setOnErrorListener { mp, what, extra ->
          Log.w("AlarmService", "MediaPlayer error (what=$what, extra=$extra); restarting playback")
          if (mediaPlayer === mp) {
            releaseMediaPlayer()
            scheduleSoundRestart(expectedTriggerId)
          }
          true
        }
        player.setOnCompletionListener { mp ->
          // Some OEM ringtone codecs ignore isLooping; manually restart if still ringing.
          if (isAlarmActive && currentTriggerId == expectedTriggerId && mediaPlayer === mp) {
            try {
              mp.seekTo(0)
              mp.start()
            } catch (_: Exception) {
              releaseMediaPlayer()
              scheduleSoundRestart(expectedTriggerId)
            }
          }
        }
        player.prepare()
        player.start()
        mediaPlayer = player
        return
      } catch (e: Exception) {
        Log.w("AlarmService", "Failed to start MediaPlayer with $alarmUri", e)
        try {
          player.release()
        } catch (_: Exception) {
        }
      }
    }
    Log.e("AlarmService", "All alarm audio URIs failed to start playback")
  }

  private fun scheduleSoundRestart(expectedTriggerId: Long) {
    serviceScope.launch(Dispatchers.Main) {
      delay(400L)
      if (isAlarmActive && currentTriggerId == expectedTriggerId && mediaPlayer == null) {
        startSoundPlayback()
      }
    }
  }

  private fun releaseMediaPlayer() {
    val player = mediaPlayer ?: return
    mediaPlayer = null
    try {
      player.stop()
    } catch (_: Exception) {
    }
    try {
      player.release()
    } catch (_: Exception) {
    }
  }

  private fun initVibrator() {
    vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      val vibratorManager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
      vibratorManager?.defaultVibrator
    } else {
      @Suppress("DEPRECATION")
      getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }
  }

  private fun startVibration() {
    try {
      vibrator?.let { vib ->
        if (!vib.hasVibrator()) return
        val pattern = longArrayOf(0, 800, 300, 800, 300)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          val effect = VibrationEffect.createWaveform(pattern, 0)
          vib.vibrate(effect)
        } else {
          @Suppress("DEPRECATION")
          vib.vibrate(pattern, 0)
        }
      }
    } catch (e: Exception) {
      Log.w("AlarmService", "Could not start alarm vibration", e)
    }
  }

  private fun acquireWakeLock() {
    try {
      val existing = wakeLock
      if (existing != null && existing.isHeld) return
      val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
      val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MathWake:AlarmServiceWakeLock").apply {
        setReferenceCounted(false)
      }
      lock.acquire(60L * 60L * 1000L) // 60-minute safety timeout; released explicitly on stopAlarm()
      wakeLock = lock
    } catch (e: Exception) {
      Log.w("AlarmService", "Could not acquire AlarmService WakeLock", e)
    }
  }

  private fun releaseWakeLock() {
    val lock = wakeLock ?: return
    wakeLock = null
    try {
      if (lock.isHeld) {
        lock.release()
      }
    } catch (_: Exception) {
    }
  }

  private fun manageVolumeAndRinger(useDeviceVolume: Boolean, volumePercent: Int) {
    volumeLockJob?.cancel()

    val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return

    // Remember the user's own settings before overriding them so they can be put back
    // when the alarm is dismissed instead of permanently changing the device volume.
    saveSystemAudioState(audioManager)

    // Always force ringer mode to NORMAL to prevent silent/vibrate from muting the alarm
    try {
      if (audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL) {
        audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL
      }
    } catch (e: Exception) {
      Log.w("AlarmService", "Could not set initial ringer mode", e)
    }

    if (!useDeviceVolume) {
      val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
      if (maxVol > 0) {
        val targetVol = ((maxVol * volumePercent) / 100).coerceIn(1, maxVol)
        try {
          audioManager.setStreamVolume(AudioManager.STREAM_ALARM, targetVol, 0)
        } catch (e: Exception) {
          Log.w("AlarmService", "Could not set initial alarm volume", e)
        }
      }
    }

    val expectedTriggerId = currentTriggerId
    volumeLockJob = serviceScope.launch {
      var silentTicks = 0
      while (isActive && isAlarmActive && currentTriggerId == expectedTriggerId) {
        delay(300)
        try {
          // Continuously force ringer mode back to NORMAL
          if (audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL) {
            audioManager.ringerMode = AudioManager.RINGER_MODE_NORMAL
          }

          if (!useDeviceVolume) {
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            if (maxVol > 0) {
              val targetVol = ((maxVol * volumePercent) / 100).coerceIn(1, maxVol)
              val currentVol = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
              if (currentVol < targetVol) {
                audioManager.setStreamVolume(AudioManager.STREAM_ALARM, targetVol, 0)
              }
            }
          }

          // Audio playback watchdog: if MediaPlayer unexpectedly paused or died (e.g. audio
          // route change or OEM interruption) while the alarm is active, restart sound playback.
          val playing = try {
            mediaPlayer?.isPlaying == true
          } catch (_: Exception) {
            false
          }
          if (!playing) {
            silentTicks += 1
            if (silentTicks >= 4) {
              silentTicks = 0
              launch(Dispatchers.Main) {
                if (isAlarmActive && currentTriggerId == expectedTriggerId) {
                  val stillSilent = try {
                    mediaPlayer?.isPlaying != true
                  } catch (_: Exception) {
                    true
                  }
                  if (stillSilent) {
                    startSoundPlayback()
                  }
                }
              }
            }
          } else {
            silentTicks = 0
          }
        } catch (_: Exception) {
        }
      }
    }
  }

  /**
   * Persists the current alarm stream volume and ringer mode so [restoreSystemAudioState]
   * can put them back when the alarm ends. Stored on disk because the service process can be
   * killed while ringing.
   */
  private fun saveSystemAudioState(audioManager: AudioManager) {
    if (systemAudioStateSaved) return
    val prefs = getSharedPreferences(AUDIO_RESTORE_PREFS, Context.MODE_PRIVATE)
    if (prefs.getBoolean(KEY_AUDIO_STATE_SAVED, false)) return
    try {
      prefs.edit()
        .putBoolean(KEY_AUDIO_STATE_SAVED, true)
        .putInt(
          KEY_ORIGINAL_ALARM_VOLUME,
          audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
        )
        .putInt(KEY_ORIGINAL_RINGER_MODE, audioManager.ringerMode)
        .commit()
      systemAudioStateSaved = true
    } catch (e: Exception) {
      Log.w("AlarmService", "Could not persist original audio state", e)
    }
  }

  private fun restoreSystemAudioState() {
    Companion.restoreSystemAudioState(this)
    systemAudioStateSaved = false
  }

  private fun stopAlarm(shouldStopSelf: Boolean = true) {
    isAlarmActive = false
    currentAlarmId = -1L
    currentTriggerId = 0L
    currentQrRequired = false
    currentAntiOversleepSessionId = 0L
    currentAntiOversleepStep = -1
    currentAntiOversleepStage = AntiOversleepStage.SECOND_SLEEP
    isActivityForeground = false

    // Remove the accessibility fallback again so payment apps stop warning while idle,
    // except while an anti-oversleep lock session still needs Settings/Uninstall blocking.
    if (!AntiOversleepManager.isLocked(this) && !AntiOversleepV2Manager.isActive(this)) {
      AccessibilityController.disable(this)
    }
    AntiOversleepLockdownController.syncWithSession(this)

    volumeLockJob?.cancel()
    volumeLockJob = null

    foregroundEnforcerJob?.cancel()
    foregroundEnforcerJob = null

    // Put the device's own alarm volume / ringer mode back after the forced override.
    restoreSystemAudioState()

    releaseMediaPlayer()

    try {
      vibrator?.cancel()
    } catch (_: Exception) {
    }

    releaseWakeLock()

    stopForeground(STOP_FOREGROUND_REMOVE)
    if (shouldStopSelf) {
      stopSelf()
    }
  }

  private fun createNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel = NotificationChannel(
        CHANNEL_ID,
        "MathWake 目覚ましアラーム",
        NotificationManager.IMPORTANCE_HIGH
      ).apply {
        description = "数学パズルを解いて解除する目覚ましアラーム"
        setSound(null, null)
        enableVibration(true)
        lockscreenVisibility = Notification.VISIBILITY_PUBLIC
      }
      val manager = getSystemService(NotificationManager::class.java)
      manager?.createNotificationChannel(channel)
    }
  }

  override fun onDestroy() {
    if (isAlarmActive || mediaPlayer != null || systemAudioStateSaved) {
      stopAlarm(shouldStopSelf = false)
    }
    releaseWakeLock()
    serviceScope.cancel()
    super.onDestroy()
  }
}
