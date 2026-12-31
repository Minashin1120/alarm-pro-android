package com.example.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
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
import com.example.util.DirectBootStorage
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
    const val CHANNEL_ID_ACTIVE_SILENT = "mathwake_alarm_active_silent"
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
    var currentAntiOversleepV2SessionId: Long = 0L
      private set

    @Volatile
    var currentAntiOversleepV2RetriggerCount: Int = 0
      private set

    @Volatile
    var currentIsTestAlarm: Boolean = false
      private set

    @Volatile
    var isActivityForeground: Boolean = false

    @Volatile
    var isRequestingCameraPermission: Boolean = false

    @Volatile
    private var activeInstance: AlarmService? = null

    @Volatile
    private var lastStartRequestedAtMillis: Long = 0L

    @Volatile
    private var lastStartRequestedTriggerId: Long = 0L

    @Volatile
    private var lastStartRequestedAlarmId: Long = -1L

    @Volatile
    private var lastStartRequestedQrRequired: Boolean = false

    @Volatile
    private var lastStartRequestedIsTest: Boolean = false

    @Volatile
    private var dismissStopPendingForTriggerId: Long = 0L

    @Volatile
    private var recentlyDismissedTriggerId: Long = 0L

    @Volatile
    private var recentlyDismissedAtMillis: Long = 0L

    private val audioStateLock = Any()

    private const val START_REQUEST_GRACE_MS = 2_500L
    private const val DISMISSED_TRIGGER_GUARD_MS = 5_000L
    private const val AUDIO_FOCUS_RECOVERY_COOLDOWN_MS = 750L
    private const val FALLBACK_TONE_SAMPLE_RATE = 44_100

    fun currentRingingState(): ActiveRingingAlarmState = ActiveRingingAlarmState(
      isAlarmActive = isAlarmActive,
      alarmId = currentAlarmId,
      triggerId = currentTriggerId,
      qrRequired = currentQrRequired,
      antiOversleepSessionId = currentAntiOversleepSessionId,
      antiOversleepStage = currentAntiOversleepStage,
      antiOversleepStep = currentAntiOversleepStep,
      antiOversleepV2SessionId = currentAntiOversleepV2SessionId,
      antiOversleepV2RetriggerCount = currentAntiOversleepV2RetriggerCount,
      isTestAlarm = currentIsTestAlarm,
    )

    /**
     * Records that a caller has just issued `startForegroundService(ACTION_START_ALARM)` so
     * foreground watchdogs and concurrent receivers see the pending alarm immediately while the
     * first service command is still queued on the main thread.
     */
    fun markStartRequested(
      triggerId: Long,
      nowMillis: Long = System.currentTimeMillis(),
      alarmId: Long = -1L,
      qrRequired: Boolean = false,
      isTestAlarm: Boolean = false,
    ) {
      lastStartRequestedAtMillis = nowMillis
      if (triggerId > 0L) {
        lastStartRequestedTriggerId = triggerId
      }
      if (alarmId > 0L) {
        lastStartRequestedAlarmId = alarmId
      }
      lastStartRequestedQrRequired = qrRequired
      lastStartRequestedIsTest = isTestAlarm
      dismissStopPendingForTriggerId = 0L
    }

    /**
     * Clears the pending start reservation if `startForegroundService()` threw before delivering
     * `ACTION_START_ALARM`, so recovery mechanisms can retry immediately instead of waiting 2.5s.
     */
    fun clearStartRequested(triggerId: Long = 0L) {
      if (triggerId <= 0L || lastStartRequestedTriggerId == triggerId) {
        lastStartRequestedAtMillis = 0L
        lastStartRequestedTriggerId = 0L
        lastStartRequestedAlarmId = -1L
        lastStartRequestedQrRequired = false
        lastStartRequestedIsTest = false
      }
    }

    fun isStartingOrActive(nowMillis: Long = System.currentTimeMillis()): Boolean {
      if (isAlarmActive) return true
      val requestedAt = lastStartRequestedAtMillis
      return requestedAt > 0L && (nowMillis - requestedAt) in 0L until START_REQUEST_GRACE_MS
    }

    fun isQrStartingOrRinging(nowMillis: Long = System.currentTimeMillis()): Boolean {
      if (isAlarmActive) return currentQrRequired
      return isStartingOrActive(nowMillis) && lastStartRequestedQrRequired
    }

    fun activeOrPendingAlarmId(nowMillis: Long = System.currentTimeMillis()): Long {
      if (isAlarmActive) return currentAlarmId
      return if (isStartingOrActive(nowMillis)) lastStartRequestedAlarmId else -1L
    }

    fun isActiveOrPendingTestAlarm(nowMillis: Long = System.currentTimeMillis()): Boolean {
      if (isAlarmActive) return currentIsTestAlarm
      return if (isStartingOrActive(nowMillis)) lastStartRequestedIsTest else false
    }

    fun bringAlarmToFront(context: Context) {
      if (!isAlarmActive || isDismissStopPending()) return
      val instance = activeInstance
      if (instance != null) {
        Handler(Looper.getMainLooper()).post {
          if (activeInstance === instance && isAlarmActive && !isDismissStopPending()) {
            instance.launchActiveAlarmActivity(isFocusReclaim = true)
          }
        }
      } else {
        notifyActivityPaused(context)
      }
    }

    fun isDismissStopPending(): Boolean {
      val pending = dismissStopPendingForTriggerId
      return pending > 0L && (!isAlarmActive || currentTriggerId <= 0L || pending == currentTriggerId)
    }

    fun notifyActivityResumed() {
      isActivityForeground = true
      val instance = activeInstance ?: return
      if (isAlarmActive && !isDismissStopPending()) {
        Handler(Looper.getMainLooper()).post {
          if (activeInstance === instance && isAlarmActive && !isDismissStopPending() && isActivityForeground) {
            instance.demoteHeadsUpNotification()
          }
        }
      }
    }

    fun notifyActivityPaused(context: Context) {
      isActivityForeground = false
      if (isAlarmActive && !isDismissStopPending()) {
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
     * Synchronously stops the active alarm on verified dismissal from [ActiveAlarmActivity].
     *
     * Marks dismissal immediately so background focus-reclaim / watchdog jobs cannot relaunch
     * [ActiveAlarmActivity] during the asynchronous gap before `ACTION_STOP_ALARM` is delivered.
     */
    fun requestDismissStopSync(
      context: Context,
      stopTriggerId: Long,
      stopAlarmId: Long = -1L,
      stopAntiOversleepSessionId: Long = 0L,
      stopAntiOversleepStage: AntiOversleepStage = AntiOversleepStage.SECOND_SLEEP,
      stopAntiOversleepStep: Int = -1,
      stopAntiOversleepV2SessionId: Long = 0L,
      stopAntiOversleepV2RetriggerCount: Int = 0,
    ): Boolean {
      val state = currentRingingState()
      val allowed = AlarmServiceStopGuard.shouldStopForDismiss(
        current = state,
        stopTriggerId = stopTriggerId,
        stopAlarmId = stopAlarmId,
        stopAntiOversleepSessionId = stopAntiOversleepSessionId,
        stopAntiOversleepStage = stopAntiOversleepStage,
        stopAntiOversleepStep = stopAntiOversleepStep,
        stopAntiOversleepV2SessionId = stopAntiOversleepV2SessionId,
        stopAntiOversleepV2RetriggerCount = stopAntiOversleepV2RetriggerCount,
      )
      if (!allowed) return false

      val now = System.currentTimeMillis()
      val targetTriggerId = when {
        state.triggerId > 0L -> state.triggerId
        stopTriggerId > 0L -> stopTriggerId
        else -> lastStartRequestedTriggerId
      }
      if (targetTriggerId > 0L) {
        recentlyDismissedTriggerId = targetTriggerId
        recentlyDismissedAtMillis = now
      }
      dismissStopPendingForTriggerId = targetTriggerId.coerceAtLeast(1L)
      val instance = activeInstance
      if (instance != null) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
          instance.performVerifiedDismissStop()
        } else {
          Handler(Looper.getMainLooper()).post {
            if (activeInstance === instance && isDismissStopPending()) {
              instance.performVerifiedDismissStop()
            }
          }
        }
      } else if (!isAlarmActive) {
        // Service already stopped; still ensure snapshots and progress are clean.
        RebootRecoveryManager.clearRingingAlarm(context)
        AlarmScheduler.cancelBootRecoveryAlarm(context)
        ActiveAlarmProgressStore.clear(context)
      }
      return true
    }

    fun ensureVibrationRunning() {
      val instance = activeInstance ?: return
      if (!isAlarmActive || isDismissStopPending() || !instance.cachedVibrate) return
      Handler(Looper.getMainLooper()).post {
        if (activeInstance === instance && isAlarmActive && !isDismissStopPending() && instance.cachedVibrate) {
          instance.startVibration()
        }
      }
    }

    /**
     * Restores the alarm stream volume and ringer mode the app overrode while ringing.
     * Safe to call from outside the service (e.g. after a reboot when recovery is disabled).
     */
    fun restoreSystemAudioState(context: Context) {
      synchronized(audioStateLock) {
        val appContext = context.applicationContext
        val prefs = DirectBootStorage.getSharedPreferences(appContext, AUDIO_RESTORE_PREFS)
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
  }

  private val mediaPlayerLock = Any()
  @Volatile
  private var mediaPlayer: MediaPlayer? = null
  @Volatile
  private var fallbackAudioTrack: AudioTrack? = null
  @Volatile
  private var lastAudioFocusRecoveryAtMs: Long = 0L
  private var audioFocusRequest: Any? = null
  private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
    // Never pause or mute an active alarm on transient audio focus changes (e.g. camera open,
    // notification chime, or system sound); gently recover playback with a cooldown to prevent
    // audio-focus ping-pong loops with other aggressive audio clients.
    if (
      isAlarmActive &&
      !isDismissStopPending() &&
      (focusChange == AudioManager.AUDIOFOCUS_LOSS ||
        focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT ||
        focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
    ) {
      val now = SystemClock.elapsedRealtime()
      if (now - lastAudioFocusRecoveryAtMs < AUDIO_FOCUS_RECOVERY_COOLDOWN_MS) {
        return@OnAudioFocusChangeListener
      }
      lastAudioFocusRecoveryAtMs = now
      val expectedTriggerId = currentTriggerId
      serviceScope.launch(Dispatchers.Main) {
        if (isAlarmActive && !isDismissStopPending() && currentTriggerId == expectedTriggerId) {
          requestAlarmAudioFocus()
          ensureSoundPlaying(expectedTriggerId)
        }
      }
    }
  }
  private var vibrator: Vibrator? = null
  private var wakeLock: PowerManager.WakeLock? = null
  private var volumeLockJob: Job? = null
  private var foregroundEnforcerJob: Job? = null
  private var reclaimFocusJob: Job? = null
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
  private var userUnlockedReceiverRegistered: Boolean = false

  private val userUnlockedReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
      if (intent?.action != Intent.ACTION_USER_UNLOCKED) return
      unregisterUserUnlockedReceiver()
      DirectBootStorage.migrateIfUnlocked(this@AlarmService)
      if (isAlarmActive && !isDismissStopPending()) {
        try {
          AccessibilityController.enableForAlarm(this@AlarmService)
        } catch (_: Exception) {
        }
      }
    }
  }

  private fun registerUserUnlockedReceiverIfNeeded() {
    if (userUnlockedReceiverRegistered || DirectBootStorage.isUserUnlocked(this)) return
    val filter = IntentFilter(Intent.ACTION_USER_UNLOCKED)
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        registerReceiver(userUnlockedReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
      } else {
        @Suppress("DEPRECATION")
        registerReceiver(userUnlockedReceiver, filter)
      }
      userUnlockedReceiverRegistered = true
    } catch (_: Exception) {
    }
  }

  private fun unregisterUserUnlockedReceiver() {
    if (!userUnlockedReceiverRegistered) return
    userUnlockedReceiverRegistered = false
    try {
      unregisterReceiver(userUnlockedReceiver)
    } catch (_: Exception) {
    }
  }

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    activeInstance = this
    createNotificationChannel()
    initVibrator()
    // Recover from a previous run that was killed before restoring the device audio state.
    restoreSystemAudioState()
  }

  private fun performVerifiedDismissStop() {
    RebootRecoveryManager.clearRingingAlarm(this)
    AlarmScheduler.cancelBootRecoveryAlarm(this)
    ActiveAlarmProgressStore.clear(this)
    stopAlarm()
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    activeInstance = this
    if (intent == null) {
      // Never start ringing with fallback defaults if the OS restarts the service without extras.
      if (!isAlarmActive) {
        stopSelfResult(startId)
      }
      return START_NOT_STICKY
    }

    val action = intent.action ?: ACTION_START_ALARM

    if (action == ACTION_STOP_ALARM) {
      val stopTriggerId = intent.getLongExtra(AlarmScheduler.EXTRA_TRIGGER_ID, 0L)
      val stopAlarmId = intent.getLongExtra(AlarmScheduler.EXTRA_ALARM_ID, -1L)
      val stopV1SessionId = intent.getLongExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_SESSION_ID, 0L)
      val stopV1Step = intent.getIntExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STEP, -1)
      val stopV1Stage = try {
        AntiOversleepStage.valueOf(
          intent.getStringExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STAGE)
            ?: AntiOversleepStage.SECOND_SLEEP.name
        )
      } catch (_: IllegalArgumentException) {
        AntiOversleepStage.SECOND_SLEEP
      }
      val stopV2SessionId = intent.getLongExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_SESSION_ID, 0L)
      val stopV2RetriggerCount = intent.getIntExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_RETRIGGER_COUNT, 0)
      if (
        !AlarmServiceStopGuard.shouldStopForDismiss(
          current = currentRingingState(),
          stopTriggerId = stopTriggerId,
          stopAlarmId = stopAlarmId,
          stopAntiOversleepSessionId = stopV1SessionId,
          stopAntiOversleepStage = stopV1Stage,
          stopAntiOversleepStep = stopV1Step,
          stopAntiOversleepV2SessionId = stopV2SessionId,
          stopAntiOversleepV2RetriggerCount = stopV2RetriggerCount,
        )
      ) {
        Log.w(
          "AlarmService",
          "Ignoring stale ACTION_STOP_ALARM (stopTriggerId=$stopTriggerId, currentTriggerId=$currentTriggerId)"
        )
        return START_NOT_STICKY
      }
      // Only clear the reboot-recovery ringing snapshot and unlock progress on explicit dismissal.
      performVerifiedDismissStop()
      return START_NOT_STICKY
    }

    if (action == ACTION_RECLAIM_FOCUS) {
      if (isAlarmActive && !isActivityForeground && !isDismissStopPending()) {
        reclaimScreenFocus()
      }
      return START_NOT_STICKY
    }

    val incomingTriggerId = intent.getLongExtra(AlarmScheduler.EXTRA_TRIGGER_ID, 0L)
    if (
      !isAlarmActive &&
      incomingTriggerId > 0L &&
      incomingTriggerId == recentlyDismissedTriggerId &&
      (System.currentTimeMillis() - recentlyDismissedAtMillis) in 0L until DISMISSED_TRIGGER_GUARD_MS
    ) {
      // A delayed/duplicate ACTION_START_ALARM arrived for a trigger the user just dismissed;
      // satisfy the startForegroundService() contract briefly and exit without ringing again.
      val cleanupNotification = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle("アラームを終了しています")
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setOngoing(true)
        .build()
      startForegroundCompat(cleanupNotification)
      stopForeground(STOP_FOREGROUND_REMOVE)
      stopSelfResult(startId)
      return START_NOT_STICKY
    }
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
    val incomingIsTest = baseResolvedPayload.antiOversleepSessionId <= 0L &&
      baseResolvedPayload.antiOversleepV2SessionId <= 0L && (
        intent.getBooleanExtra(AlarmScheduler.EXTRA_IS_TEST_ALARM, false) ||
          baseResolvedPayload.alarmId == AlarmScheduler.LOCK_SCREEN_TEST_ALARM_ID ||
          baseResolvedPayload.alarmId == AlarmScheduler.IMMEDIATE_TEST_ALARM_ID ||
          baseResolvedPayload.alarmId <= 0L
      )
    val startDecision = AlarmServiceStartDecider.resolve(
      current = currentRingingState(),
      incoming = baseResolvedPayload,
      incomingTriggerId = incomingTriggerId,
      incomingIsTest = incomingIsTest,
    )
    if (startDecision == AlarmServiceStartDecision.KEEP_EXISTING) {
      // Idempotent handling: keep currentTriggerId, audio playback, watchdogs, and ActiveAlarmActivity
      // state completely untouched; re-post the foreground notification without fullScreenIntent to
      // satisfy any startForegroundService() contract without triggering a spurious open animation.
      val existingNotification = buildAlarmNotificationSafe(
        triggerId = currentTriggerId,
        alarmId = currentAlarmId,
        label = cachedLabel,
        difficulty = cachedDifficulty,
        requiredCount = cachedRequiredCount,
        useDeviceVolume = cachedUseDeviceVolume,
        volumePercent = cachedVolumePercent,
        qrRequired = cachedQrRequired,
        antiOversleepSessionId = cachedAntiOversleepSessionId,
        antiOversleepStep = cachedAntiOversleepStep,
        antiOversleepTotal = cachedAntiOversleepTotal,
        antiOversleepIntervalMinutes = cachedAntiOversleepIntervalMinutes,
        antiOversleepStage = cachedAntiOversleepStage,
        includeFullScreenIntent = !isActivityForeground,
      )
      startForegroundCompat(existingNotification)
      ensureSoundPlaying(currentTriggerId)
      return START_NOT_STICKY
    }
    val resolvedPayload = if (
      isAlarmActive &&
      currentQrRequired &&
      !currentIsTestAlarm &&
      !baseResolvedPayload.qrRequired
    ) {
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
        alarmId == AlarmScheduler.IMMEDIATE_TEST_ALARM_ID ||
        alarmId <= 0L
      )
    cachedIsTestAlarm = isTestAlarm

    dismissStopPendingForTriggerId = 0L
    clearStartRequested()

    currentAlarmId = alarmId
    currentTriggerId = triggerId
    currentQrRequired = cachedQrRequired
    currentAntiOversleepSessionId = cachedAntiOversleepSessionId
    currentAntiOversleepStep = cachedAntiOversleepStep
    currentAntiOversleepStage = resolvedPayload.antiOversleepStage
    currentAntiOversleepV2SessionId = cachedAntiOversleepV2SessionId
    currentAntiOversleepV2RetriggerCount = cachedAntiOversleepV2RetriggerCount
    currentIsTestAlarm = isTestAlarm
    isAlarmActive = true

    val expectedProgressKey = ActiveAlarmProgressKey.buildFromComponents(
      alarmId = alarmId,
      triggerId = triggerId,
      qrRequired = cachedQrRequired,
      requiredCount = cachedRequiredCount,
      baseDifficulty = cachedDifficulty,
      antiOversleepSessionId = cachedAntiOversleepSessionId,
      antiOversleepStage = resolvedPayload.antiOversleepStage,
      antiOversleepStep = cachedAntiOversleepStep,
      antiOversleepV2SessionId = cachedAntiOversleepV2SessionId,
      antiOversleepV2RetriggerCount = cachedAntiOversleepV2RetriggerCount,
    )
    ActiveAlarmProgressStore.clearIfDifferentKey(this, expectedProgressKey)

    // 1. Satisfy startForegroundService() contract IMMEDIATELY before any blocking disk or
    //    Settings.Secure IPC calls so Android 12-16 never kills the service with a timeout.
    val notification = buildAlarmNotificationSafe(
      triggerId = triggerId,
      alarmId = alarmId,
      label = cachedLabel,
      difficulty = cachedDifficulty,
      requiredCount = cachedRequiredCount,
      useDeviceVolume = cachedUseDeviceVolume,
      volumePercent = cachedVolumePercent,
      qrRequired = cachedQrRequired,
      antiOversleepSessionId = cachedAntiOversleepSessionId,
      antiOversleepStep = cachedAntiOversleepStep,
      antiOversleepTotal = cachedAntiOversleepTotal,
      antiOversleepIntervalMinutes = cachedAntiOversleepIntervalMinutes,
      antiOversleepStage = cachedAntiOversleepStage,
      includeFullScreenIntent = !isActivityForeground,
      suppressHeadsUp = isActivityForeground,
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
          antiOversleepV2Enabled = cachedAntiOversleepV2Enabled,
          antiOversleepV2InactivityMinutes = cachedAntiOversleepV2InactivityMinutes,
          antiOversleepV2ConfirmSeconds = cachedAntiOversleepV2ConfirmSeconds,
          antiOversleepV2MonitorMinutes = cachedAntiOversleepV2MonitorMinutes,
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
    registerUserUnlockedReceiverIfNeeded()

    // Hold a partial wake lock while ringing so CPU sleep never stalls audio or watchdogs.
    acquireWakeLock()

    // 2. Request exclusive alarm audio focus & start sound without cutting already-playing audio.
    requestAlarmAudioFocus()
    startSoundPlayback(restartIfPlaying = false)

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

  /**
   * Replaces the high-importance full-screen-intent notification with a quiet low-importance
   * ongoing notification once ActiveAlarmActivity is already visible on screen, so the sticky
   * heads-up banner retracts immediately instead of covering the math problem.
   */
  private fun demoteHeadsUpNotification() {
    try {
      val notification = buildAlarmNotificationSafe(
        triggerId = currentTriggerId,
        alarmId = currentAlarmId,
        label = cachedLabel,
        difficulty = cachedDifficulty,
        requiredCount = cachedRequiredCount,
        useDeviceVolume = cachedUseDeviceVolume,
        volumePercent = cachedVolumePercent,
        qrRequired = cachedQrRequired,
        antiOversleepSessionId = cachedAntiOversleepSessionId,
        antiOversleepStep = cachedAntiOversleepStep,
        antiOversleepTotal = cachedAntiOversleepTotal,
        antiOversleepIntervalMinutes = cachedAntiOversleepIntervalMinutes,
        antiOversleepStage = cachedAntiOversleepStage,
        includeFullScreenIntent = false,
        suppressHeadsUp = true,
      )
      val manager = getSystemService(NotificationManager::class.java)
      manager?.notify(NOTIFICATION_ID, notification)
    } catch (_: Exception) {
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
    includeFullScreenIntent: Boolean = true,
    suppressHeadsUp: Boolean = false,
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
        includeFullScreenIntent,
        suppressHeadsUp,
      )
    } catch (e: Throwable) {
      Log.w("AlarmService", "Primary alarm notification failed, using minimal fallback", e)
      NotificationCompat.Builder(
        this,
        if (suppressHeadsUp) CHANNEL_ID_ACTIVE_SILENT else CHANNEL_ID,
      )
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle("【MathWake】アラーム鳴動中！")
        .setContentText("計算問題を解いてアラームを停止してください")
        .setPriority(if (suppressHeadsUp) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_MAX)
        .setCategory(NotificationCompat.CATEGORY_ALARM)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setOngoing(true)
        .setAutoCancel(false)
        .build()
    }
  }

  private fun reclaimScreenFocus() {
    val expectedTriggerId = currentTriggerId
    reclaimFocusJob?.cancel()
    reclaimFocusJob = serviceScope.launch {
      delay(120) // Brief delay to let the interrupting launch settle before grabbing back
      if (
        isAlarmActive &&
        !isActivityForeground &&
        !isDismissStopPending() &&
        currentTriggerId == expectedTriggerId
      ) {
        launchActiveAlarmActivity(isFocusReclaim = true)
      }
    }
  }

  private fun startForegroundEnforcer() {
    foregroundEnforcerJob?.cancel()
    val expectedTriggerId = currentTriggerId
    foregroundEnforcerJob = serviceScope.launch {
      while (isActive && isAlarmActive && !isDismissStopPending() && currentTriggerId == expectedTriggerId) {
        delay(500)
        // If the activity lost foreground (e.g. camera launched via double-press power button)
        if (!isActivityForeground && isAlarmActive && !isDismissStopPending() && currentTriggerId == expectedTriggerId) {
          launchActiveAlarmActivity(isFocusReclaim = true)
        }
      }
    }
  }

  private fun launchActiveAlarmActivity(isFocusReclaim: Boolean) {
    if (!isAlarmActive || isDismissStopPending()) return
    try {
      val intent = Intent(this@AlarmService, ActiveAlarmActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_NO_ANIMATION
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
    antiOversleepStage: String,
    includeFullScreenIntent: Boolean = true,
    suppressHeadsUp: Boolean = false,
  ): Notification {
    val fullScreenIntent = Intent(this, ActiveAlarmActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or
              Intent.FLAG_ACTIVITY_NO_USER_ACTION or
              Intent.FLAG_ACTIVITY_SINGLE_TOP or
              Intent.FLAG_ACTIVITY_NO_ANIMATION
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

    val effectiveChannelId = if (suppressHeadsUp) CHANNEL_ID_ACTIVE_SILENT else CHANNEL_ID
    val builder = NotificationCompat.Builder(this, effectiveChannelId)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle(title)
      .setContentText(
        if (qrRequired) {
          "計算問題を解き、印刷したQRコードをスキャンして停止してください"
        } else {
          "計算問題を解いてアラームを停止してください"
        }
      )
      .setPriority(if (suppressHeadsUp) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_MAX)
      .setCategory(NotificationCompat.CATEGORY_ALARM)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setOngoing(true)
      .setAutoCancel(false)
      .setContentIntent(pendingIntent)

    if (includeFullScreenIntent && !suppressHeadsUp) {
      builder.setFullScreenIntent(pendingIntent, true)
    }

    return LiveUpdatesHelper.applyPromotedOngoing(
      builder = builder,
      shortCriticalText = chipText,
      onlyAlertOnce = suppressHeadsUp || !includeFullScreenIntent,
    ).build()
  }

  private fun isMediaPlayerPlaying(): Boolean {
    return synchronized(mediaPlayerLock) {
      val mpPlaying = try {
        mediaPlayer?.isPlaying == true
      } catch (_: Exception) {
        false
      }
      val trackPlaying = try {
        fallbackAudioTrack?.playState == AudioTrack.PLAYSTATE_PLAYING
      } catch (_: Exception) {
        false
      }
      mpPlaying || trackPlaying
    }
  }

  private fun ensureSoundPlaying(expectedTriggerId: Long) {
    if (!isAlarmActive || isDismissStopPending() || currentTriggerId != expectedTriggerId) return
    val recoveredExisting = synchronized(mediaPlayerLock) {
      val existing = mediaPlayer
      if (existing != null) {
        try {
          if (existing.isPlaying) return@synchronized true
          existing.start()
          if (existing.isPlaying) return@synchronized true
        } catch (_: Exception) {
        }
      }
      val existingTrack = fallbackAudioTrack
      if (existingTrack != null) {
        try {
          if (existingTrack.playState == AudioTrack.PLAYSTATE_PLAYING) return@synchronized true
          existingTrack.play()
          if (existingTrack.playState == AudioTrack.PLAYSTATE_PLAYING) return@synchronized true
        } catch (_: Exception) {
        }
      }
      false
    }
    if (!recoveredExisting) {
      startSoundPlayback(restartIfPlaying = true)
    }
  }

  private fun requestAlarmAudioFocus() {
    val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val request = (audioFocusRequest as? AudioFocusRequest) ?: AudioFocusRequest.Builder(
          AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE
        )
          .setAudioAttributes(
            AudioAttributes.Builder()
              .setUsage(AudioAttributes.USAGE_ALARM)
              .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
              .build()
          )
          .setAcceptsDelayedFocusGain(false)
          .setWillPauseWhenDucked(false)
          .setOnAudioFocusChangeListener(audioFocusChangeListener)
          .build()
          .also { audioFocusRequest = it }
        audioManager.requestAudioFocus(request)
      } else {
        @Suppress("DEPRECATION")
        audioManager.requestAudioFocus(
          audioFocusChangeListener,
          AudioManager.STREAM_ALARM,
          AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE,
        )
      }
    } catch (e: Exception) {
      Log.w("AlarmService", "Could not request alarm audio focus", e)
    }
  }

  private fun abandonAlarmAudioFocus() {
    val audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        (audioFocusRequest as? AudioFocusRequest)?.let { request ->
          audioManager.abandonAudioFocusRequest(request)
        }
        audioFocusRequest = null
      } else {
        @Suppress("DEPRECATION")
        audioManager.abandonAudioFocus(audioFocusChangeListener)
      }
    } catch (_: Exception) {
    }
  }

  private fun startSoundPlayback(restartIfPlaying: Boolean = true) {
    if (!restartIfPlaying && isMediaPlayerPlaying()) return
    val expectedTriggerId = currentTriggerId
    val candidateUris = listOfNotNull(
      runCatching { RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) }.getOrNull(),
      runCatching { RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE) }.getOrNull(),
      runCatching { RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) }.getOrNull(),
      Settings.System.DEFAULT_ALARM_ALERT_URI,
      Settings.System.DEFAULT_RINGTONE_URI,
    ).distinct()

    if (candidateUris.isEmpty()) {
      releaseMediaPlayer()
      startFallbackAlarmTone()
      return
    }

    releaseMediaPlayer()

    for (alarmUri in candidateUris) {
      val player = MediaPlayer()
      try {
        player.setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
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
          if (isAlarmActive && !isDismissStopPending() && currentTriggerId == expectedTriggerId && mediaPlayer === mp) {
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
        synchronized(mediaPlayerLock) {
          mediaPlayer = player
        }
        return
      } catch (e: Exception) {
        Log.w("AlarmService", "Failed to start MediaPlayer with $alarmUri", e)
        try {
          player.release()
        } catch (_: Exception) {
        }
      }
    }
    Log.e("AlarmService", "All alarm audio URIs failed; falling back to synthesized alarm tone")
    startFallbackAlarmTone()
  }

  private fun startFallbackAlarmTone() {
    try {
      val sampleRate = FALLBACK_TONE_SAMPLE_RATE
      val totalSamples = sampleRate // 1.0 second loop: two sharp alarm beeps
      val pcm = ShortArray(totalSamples)
      for (i in 0 until totalSamples) {
        val phaseMs = (i * 1000) / sampleRate
        val inBeep = (phaseMs in 0..240) || (phaseMs in 340..580)
        if (inBeep) {
          val freq = if (phaseMs < 300) 987.77 else 1318.51
          val t = i.toDouble() / sampleRate
          val wave = kotlin.math.sin(2.0 * kotlin.math.PI * freq * t) +
            0.35 * kotlin.math.sin(2.0 * kotlin.math.PI * (freq * 2.0) * t)
          pcm[i] = ((wave * 0.55).coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
        }
      }
      val byteSize = pcm.size * 2
      val minBuf = AudioTrack.getMinBufferSize(
        sampleRate,
        AudioFormat.CHANNEL_OUT_MONO,
        AudioFormat.ENCODING_PCM_16BIT,
      ).coerceAtLeast(byteSize)
      val track = AudioTrack.Builder()
        .setAudioAttributes(
          AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        )
        .setAudioFormat(
          AudioFormat.Builder()
            .setSampleRate(sampleRate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        )
        .setBufferSizeInBytes(maxOf(byteSize, minBuf))
        .setTransferMode(AudioTrack.MODE_STATIC)
        .build()
      if (track.state != AudioTrack.STATE_INITIALIZED) {
        track.release()
        return
      }
      track.write(pcm, 0, pcm.size)
      track.setLoopPoints(0, pcm.size, -1)
      track.setVolume(1.0f)
      track.play()
      synchronized(mediaPlayerLock) {
        fallbackAudioTrack = track
      }
    } catch (e: Exception) {
      Log.e("AlarmService", "Fallback synthesized alarm tone failed", e)
    }
  }

  private fun scheduleSoundRestart(expectedTriggerId: Long) {
    serviceScope.launch(Dispatchers.Main) {
      delay(250L)
      if (isAlarmActive && !isDismissStopPending() && currentTriggerId == expectedTriggerId && !isMediaPlayerPlaying()) {
        startSoundPlayback(restartIfPlaying = true)
      }
    }
  }

  private fun releaseMediaPlayer() {
    val player: MediaPlayer?
    val track: AudioTrack?
    synchronized(mediaPlayerLock) {
      player = mediaPlayer
      mediaPlayer = null
      track = fallbackAudioTrack
      fallbackAudioTrack = null
    }
    if (player != null) {
      try {
        player.stop()
      } catch (_: Exception) {
      }
      try {
        player.release()
      } catch (_: Exception) {
      }
    }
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          val effect = VibrationEffect.createWaveform(pattern, 0)
          val attrs = VibrationAttributes.Builder()
            .setUsage(VibrationAttributes.USAGE_ALARM)
            .build()
          vib.vibrate(effect, attrs)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          val effect = VibrationEffect.createWaveform(pattern, 0)
          val audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
          @Suppress("DEPRECATION")
          vib.vibrate(effect, audioAttrs)
        } else {
          val audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
          @Suppress("DEPRECATION")
          vib.vibrate(pattern, 0, audioAttrs)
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
      while (isActive && isAlarmActive && !isDismissStopPending() && currentTriggerId == expectedTriggerId) {
        delay(300)
        try {
          // Synchronize audio mutations with restoreSystemAudioState() so an in-flight loop
          // iteration can never overwrite the restored user volume/ringer mode after stopAlarm().
          val stillActive = synchronized(audioStateLock) {
            if (!isActive || !isAlarmActive || isDismissStopPending() || currentTriggerId != expectedTriggerId) {
              return@synchronized false
            }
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
            true
          }
          if (!stillActive) break

          // Audio playback watchdog: if MediaPlayer unexpectedly paused or died (e.g. audio
          // route change, camera HAL interference, or OEM interruption) while the alarm is active,
          // recover playback quickly without tearing down a healthy player.
          val playing = isMediaPlayerPlaying()
          if (!playing) {
            silentTicks += 1
            if (silentTicks >= 2) {
              silentTicks = 0
              launch(Dispatchers.Main) {
                if (isAlarmActive && !isDismissStopPending() && currentTriggerId == expectedTriggerId) {
                  requestAlarmAudioFocus()
                  ensureSoundPlaying(expectedTriggerId)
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
    synchronized(audioStateLock) {
      if (systemAudioStateSaved) return
      val prefs = DirectBootStorage.getSharedPreferences(this, AUDIO_RESTORE_PREFS)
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
    currentAntiOversleepV2SessionId = 0L
    currentAntiOversleepV2RetriggerCount = 0
    currentIsTestAlarm = false
    isActivityForeground = false
    isRequestingCameraPermission = false
    dismissStopPendingForTriggerId = 0L
    clearStartRequested()

    // Ensure Device Admin keyguard restrictions never stay stuck if the alarm ended without
    // passing through ActiveAlarmActivity.dismissAlarmAndExit().
    RebootRecoveryManager.clearDeviceAdminKeyguardLock(this)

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

    reclaimFocusJob?.cancel()
    reclaimFocusJob = null

    // Put the device's own alarm volume / ringer mode back after the forced override.
    restoreSystemAudioState()

    releaseMediaPlayer()
    abandonAlarmAudioFocus()

    try {
      vibrator?.cancel()
    } catch (_: Exception) {
    }

    releaseWakeLock()
    unregisterUserUnlockedReceiver()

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
      val silentActiveChannel = NotificationChannel(
        CHANNEL_ID_ACTIVE_SILENT,
        "MathWake 鳴動中（画面表示時）",
        NotificationManager.IMPORTANCE_LOW
      ).apply {
        description = "アラーム画面の表示中にヘッドアップ通知が問題に被るのを防ぐための静かな進行中通知"
        setSound(null, null)
        enableVibration(false)
        lockscreenVisibility = Notification.VISIBILITY_PUBLIC
      }
      val manager = getSystemService(NotificationManager::class.java)
      manager?.createNotificationChannel(channel)
      manager?.createNotificationChannel(silentActiveChannel)
    }
  }

  override fun onDestroy() {
    if (activeInstance === this) {
      activeInstance = null
    }
    if (isAlarmActive || mediaPlayer != null || systemAudioStateSaved) {
      stopAlarm(shouldStopSelf = false)
    }
    abandonAlarmAudioFocus()
    releaseWakeLock()
    unregisterUserUnlockedReceiver()
    serviceScope.cancel()
    super.onDestroy()
  }
}
