package com.example.alarm

import android.app.KeyguardManager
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
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.util.AntiOversleepLockdownController
import com.example.util.AntiOversleepStateMachine
import com.example.util.AntiOversleepV2ActivityEvaluator
import com.example.util.AntiOversleepV2Manager
import com.example.util.AntiOversleepV2Phase
import com.example.util.AntiOversleepV2Session
import com.example.util.AntiOversleepV2TickResult
import com.example.util.LiveUpdatesHelper
import com.example.util.PhysicalMotionFilter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground service that monitors BOTH physical handling (accelerometer / linear acceleration /
 * gyroscope) AND software interaction (screen interactive + keyguard unlocked / ACTION_USER_PRESENT)
 * during an active Anti-Oversleep v2 session.
 *
 * Neither physical movement alone (e.g. rolling over in bed) nor software screen-on alone
 * (e.g. notification waking the screen while lying flat) resets the inactivity timer.
 */
class AntiOversleepV2MonitorService : Service(), SensorEventListener {

  companion object {
    private const val TAG = "AntiOversleepV2Service"
    const val CHANNEL_ID = "mathwake_v2_monitor_channel"
    const val NOTIFICATION_ID = 1003

    const val ACTION_START_MONITORING = "com.aistudio.mathwake.ACTION_V2_START_MONITORING"
    const val ACTION_STOP_MONITORING = "com.aistudio.mathwake.ACTION_V2_STOP_MONITORING"

    private const val ACTIVE_TICK_MS = 1_000L
    private const val IDLE_TICK_MS = 3_000L
    private const val NOTIFICATION_MIN_REFRESH_INTERVAL_MS = 5_000L
    private const val TOUCH_ACTIVITY_DEBOUNCE_MS = 1_000L

    @Volatile
    var isRunning: Boolean = false
      private set

    @Volatile
    private var activeInstance: AntiOversleepV2MonitorService? = null

    /**
     * Requests an in-process refresh of the Live Update monitor notification.
     *
     * Pass [immediate] = true for discrete state changes (phase transitions, confirmations,
     * screen wake) so updates bypass the activity-reset throttle.
     */
    fun requestNotificationRefresh(immediate: Boolean = false) {
      val instance = activeInstance ?: return
      instance.scheduleNotificationRefresh(immediate)
    }
  }

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private var monitorJob: Job? = null

  private var sensorManager: SensorManager? = null
  private var sensorsRegistered: Boolean = false
  private var hasLinearAccelSensor: Boolean = false
  private val motionFilter = PhysicalMotionFilter()

  private var receiverRegistered: Boolean = false
  private val notificationLock = Any()
  private var lastNotificationUpdateAt: Long = 0L
  private var lastNotificationSignature: String? = null
  private val mainHandler = Handler(Looper.getMainLooper())
  @Volatile
  private var touchWatcherView: View? = null
  @Volatile
  private var lastOutsideTouchRecordedAt: Long = 0L

  private val screenAndUnlockReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
      when (intent?.action) {
        Intent.ACTION_USER_PRESENT -> {
          // User actively unlocked the device — strong software human interaction signal.
          AntiOversleepV2Manager.recordSoftwareActivity(this@AntiOversleepV2MonitorService)
          scheduleNotificationRefresh(immediate = true)
        }
        Intent.ACTION_SCREEN_ON -> {
          // Screen-on alone (e.g. notification wake on an unlocked device) is not user operation,
          // but refresh the Live Update text immediately so it never appears stale on wake.
          scheduleNotificationRefresh(immediate = true)
        }
        Intent.ACTION_SCREEN_OFF -> {
          // If a floating wake-check overlay is currently shown, promote it to full-screen
          // WakeCheckActivity so it remains visible over the lock screen.
          AntiOversleepV2Manager.promoteOverlayToFullScreenWakeCheckIfNeeded(
            this@AntiOversleepV2MonitorService
          )
        }
      }
    }
  }

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    createNotificationChannel()
    sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP_MONITORING) {
      stopMonitoringAndSelf()
      return START_NOT_STICKY
    }

    val session = AntiOversleepV2Manager.getActiveSession(this)
    if (session == null) {
      // Callers use startForegroundService(); satisfy the FGS contract briefly before stopping
      // so Android 12-16 does not kill the entire process with ForegroundServiceDidNotStartInTimeException.
      startForegroundMinimalForImmediateStop()
      stopMonitoringAndSelf()
      return START_NOT_STICKY
    }

    isRunning = true
    activeInstance = this
    startForegroundWithNotification(session)
    registerSensors()
    registerScreenReceiver()
    ensureTouchWatcher()
    startMonitorLoop()

    return START_STICKY
  }

  private fun startForegroundMinimalForImmediateStop() {
    val notification = NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle("操作監視を終了しています")
      .setPriority(NotificationCompat.PRIORITY_LOW)
      .setOngoing(true)
      .build()
    startForegroundCompat(notification)
  }

  private fun startForegroundWithNotification(session: AntiOversleepV2Session) {
    val now = System.currentTimeMillis()
    val notification = try {
      buildMonitorNotification(session, now)
    } catch (e: Throwable) {
      Log.w(TAG, "Primary v2 monitor notification failed, using minimal fallback", e)
      NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle("${session.mode.displayName} 監視中")
        .setContentText("物理＋画面操作を監視中です")
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setOngoing(true)
        .build()
    }
    synchronized(notificationLock) {
      lastNotificationUpdateAt = SystemClock.elapsedRealtime()
      lastNotificationSignature = buildNotificationSignature(session, now)
    }
    startForegroundCompat(notification)
  }

  private fun startForegroundCompat(notification: Notification) {
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        startForeground(
          NOTIFICATION_ID,
          notification,
          ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        )
      } else {
        startForeground(NOTIFICATION_ID, notification)
      }
    } catch (e: Exception) {
      Log.w(TAG, "startForeground with SPECIAL_USE failed, retrying fallback", e)
      try {
        startForeground(NOTIFICATION_ID, notification)
      } catch (fallbackError: Exception) {
        Log.e(TAG, "Fallback startForeground failed for v2 monitor service", fallbackError)
      }
    }
  }

  private fun registerSensors() {
    if (sensorsRegistered) return
    val manager = sensorManager ?: return
    motionFilter.reset()

    // Prefer linear acceleration (hardware-fused gravity removal), fallback to raw accelerometer.
    val linearAccel = manager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
    val accelerometer = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    val gyroscope = manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    hasLinearAccelSensor = linearAccel != null
    val batchUs = 500_000 // 500ms FIFO batching to minimize battery usage

    if (linearAccel != null) {
      manager.registerListener(this, linearAccel, SensorManager.SENSOR_DELAY_NORMAL, batchUs)
    }
    // Always register accelerometer if linear acceleration is unavailable (also provides tilt angle).
    if (accelerometer != null && !hasLinearAccelSensor) {
      manager.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_NORMAL, batchUs)
    }
    if (gyroscope != null) {
      manager.registerListener(this, gyroscope, SensorManager.SENSOR_DELAY_NORMAL, batchUs)
    }

    sensorsRegistered = true
  }

  private fun unregisterSensors() {
    if (!sensorsRegistered) return
    try {
      sensorManager?.unregisterListener(this)
    } catch (_: Exception) {
    }
    sensorsRegistered = false
    motionFilter.reset()
  }

  private fun registerScreenReceiver() {
    if (receiverRegistered) return
    val filter = IntentFilter().apply {
      addAction(Intent.ACTION_USER_PRESENT)
      addAction(Intent.ACTION_SCREEN_ON)
      addAction(Intent.ACTION_SCREEN_OFF)
    }
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        registerReceiver(screenAndUnlockReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
      } else {
        @Suppress("DEPRECATION")
        registerReceiver(screenAndUnlockReceiver, filter)
      }
      receiverRegistered = true
    } catch (e: Exception) {
      Log.w(TAG, "Failed to register screen/unlock receiver", e)
    }
  }

  private fun ensureTouchWatcher() {
    if (touchWatcherView != null) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) return
    val windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return

    val watcher = View(this).apply {
      setBackgroundColor(Color.TRANSPARENT)
      setOnTouchListener { _, event ->
        if (event.action == MotionEvent.ACTION_OUTSIDE && isDeviceUnlockedAndInteractive()) {
          val nowElapsed = SystemClock.elapsedRealtime()
          if (nowElapsed - lastOutsideTouchRecordedAt >= TOUCH_ACTIVITY_DEBOUNCE_MS) {
            lastOutsideTouchRecordedAt = nowElapsed
            AntiOversleepV2Manager.recordSoftwareActivity(this@AntiOversleepV2MonitorService)
          }
        }
        false
      }
    }

    val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
      @Suppress("DEPRECATION")
      WindowManager.LayoutParams.TYPE_PHONE
    }
    val params = WindowManager.LayoutParams(
      1,
      1,
      overlayType,
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
        WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
      PixelFormat.TRANSLUCENT,
    ).apply {
      gravity = Gravity.TOP or Gravity.START
    }

    try {
      windowManager.addView(watcher, params)
      touchWatcherView = watcher
    } catch (e: Exception) {
      Log.w(TAG, "Could not add 1x1 touch watcher overlay", e)
    }
  }

  private fun removeTouchWatcher() {
    if (Looper.myLooper() != Looper.getMainLooper()) {
      mainHandler.post { removeTouchWatcher() }
      return
    }
    val view = touchWatcherView ?: return
    touchWatcherView = null
    try {
      (getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.removeView(view)
    } catch (_: Exception) {
    }
  }

  private fun unregisterScreenReceiver() {
    if (!receiverRegistered) return
    try {
      unregisterReceiver(screenAndUnlockReceiver)
    } catch (_: Exception) {
    }
    receiverRegistered = false
  }

  override fun onSensorChanged(event: SensorEvent?) {
    val ev = event ?: return
    val nowElapsed = SystemClock.elapsedRealtime()
    // Suppress sensor spikes caused by our own "ブーブー" warning vibration.
    if (AntiOversleepV2ActivityEvaluator.isSuppressedByVibration(
        AntiOversleepV2Manager.lastVibrationAtMillis,
        nowElapsed
      )
    ) {
      return
    }

    // Use monotonic sensor capture timestamp (ms) so 500ms FIFO-batched samples retain their
    // true inter-sample spacing and are immune to wall-clock adjustments.
    val sampleMs = if (ev.timestamp > 0L) ev.timestamp / 1_000_000L else nowElapsed
    val confirmedMotion = when (ev.sensor.type) {
      Sensor.TYPE_LINEAR_ACCELERATION -> {
        if (ev.values.size >= 3) {
          motionFilter.onLinearAccelerationSample(ev.values[0], ev.values[1], ev.values[2], sampleMs)
        } else {
          false
        }
      }
      Sensor.TYPE_ACCELEROMETER -> {
        if (ev.values.size >= 3) {
          motionFilter.onAccelerometerSample(ev.values[0], ev.values[1], ev.values[2], sampleMs)
        } else {
          false
        }
      }
      Sensor.TYPE_GYROSCOPE -> {
        if (ev.values.size >= 3) {
          motionFilter.onGyroscopeSample(ev.values[0], ev.values[1], ev.values[2], sampleMs)
        } else {
          false
        }
      }
      else -> false
    }

    if (confirmedMotion) {
      AntiOversleepV2Manager.recordPhysicalActivity(
        context = this,
        isSoftwareCurrentlyInteractiveUnlocked = isDeviceUnlockedAndInteractive(),
      )
    }
  }

  override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
    // No-op
  }

  private fun isDeviceUnlockedAndInteractive(): Boolean {
    val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
    if (!pm.isInteractive) return false
    val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return true
    return !km.isKeyguardLocked
  }

  private fun startMonitorLoop() {
    monitorJob?.cancel()
    monitorJob = serviceScope.launch {
      while (isActive) {
        val now = System.currentTimeMillis()
        val session = AntiOversleepV2Manager.getActiveSession(this@AntiOversleepV2MonitorService)
        if (session == null) {
          stopMonitoringAndSelf()
          return@launch
        }

        val result = AntiOversleepV2Manager.evaluateAndAdvance(
          this@AntiOversleepV2MonitorService,
          now
        )
        if (result is AntiOversleepV2TickResult.Completed) {
          stopMonitoringAndSelf()
          return@launch
        }

        val latest = AntiOversleepV2Manager.getActiveSession(this@AntiOversleepV2MonitorService)
        if (latest != null) {
          AntiOversleepLockdownController.ensureActiveIfNeeded(this@AntiOversleepV2MonitorService)
        }
        if (latest != null && latest.phase == AntiOversleepV2Phase.MONITORING) {
          if (touchWatcherView == null) {
            serviceScope.launch(Dispatchers.Main) {
              ensureTouchWatcher()
            }
          }
        } else if (touchWatcherView != null) {
          serviceScope.launch(Dispatchers.Main) {
            removeTouchWatcher()
          }
        }
        if (latest != null) {
          refreshMonitorNotificationIfNeeded(latest, System.currentTimeMillis(), immediate = false)
        }

        val sleepMs = if (latest?.phase == AntiOversleepV2Phase.WAKE_CHECK_PENDING ||
          isDeviceUnlockedAndInteractive()
        ) {
          ACTIVE_TICK_MS
        } else {
          IDLE_TICK_MS
        }
        delay(sleepMs)
      }
    }
  }

  private fun scheduleNotificationRefresh(immediate: Boolean) {
    serviceScope.launch {
      val latest = AntiOversleepV2Manager.getActiveSession(this@AntiOversleepV2MonitorService)
        ?: return@launch
      refreshMonitorNotificationIfNeeded(latest, System.currentTimeMillis(), immediate = immediate)
    }
  }

  private fun refreshMonitorNotificationIfNeeded(
    session: AntiOversleepV2Session,
    nowMillis: Long,
    immediate: Boolean,
  ) {
    val signature = buildNotificationSignature(session, nowMillis)
    val nowElapsed = SystemClock.elapsedRealtime()
    val shouldPost = synchronized(notificationLock) {
      if (signature == lastNotificationSignature) {
        false
      } else if (!immediate && nowElapsed - lastNotificationUpdateAt < NOTIFICATION_MIN_REFRESH_INTERVAL_MS) {
        false
      } else {
        lastNotificationSignature = signature
        lastNotificationUpdateAt = nowElapsed
        true
      }
    }
    if (!shouldPost) return
    updateMonitorNotification(session, nowMillis)
  }

  private fun buildNotificationSignature(
    session: AntiOversleepV2Session,
    nowMillis: Long,
  ): String {
    val remainingMonitorMs = (session.monitorEndsAtMillis - nowMillis).coerceAtLeast(0L)
    val remainingInactivityMs = (session.nextWakeCheckAtMillis - nowMillis).coerceAtLeast(0L)
    val monitorMinutesBucket = (remainingMonitorMs + 59_999L) / 60_000L
    val inactivityBucket = (remainingInactivityMs + 29_999L) / 30_000L
    val progress = LiveUpdatesHelper.computeTimeProgress(
      startedAtMillis = session.startedAtMillis,
      endsAtMillis = session.monitorEndsAtMillis,
      nowMillis = nowMillis,
    )
    val targetWhenMillis = resolveTargetWhenMillis(session, nowMillis)
    return "${session.sessionId}|${session.mode.name}|${session.phase.name}|" +
      "${session.willCompleteWithoutWakeCheck}|$monitorMinutesBucket|$inactivityBucket|" +
      "$progress|${targetWhenMillis ?: 0L}"
  }

  private fun resolveTargetWhenMillis(
    session: AntiOversleepV2Session,
    nowMillis: Long,
  ): Long? = when (session.phase) {
    AntiOversleepV2Phase.MONITORING -> session.monitorEndsAtMillis.takeIf { it > nowMillis }
    AntiOversleepV2Phase.WAKE_CHECK_PENDING -> session.confirmDeadlineAtMillis.takeIf { it > nowMillis }
    AntiOversleepV2Phase.RETRIGGER_RINGING -> null
  }

  private fun updateMonitorNotification(session: AntiOversleepV2Session, nowMillis: Long) {
    val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
    try {
      manager.notify(NOTIFICATION_ID, buildMonitorNotification(session, nowMillis))
    } catch (_: Exception) {
    }
  }

  private fun buildMonitorNotification(
    session: AntiOversleepV2Session,
    nowMillis: Long,
  ): Notification {
    val openAppIntent = Intent(this, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
    }
    val contentIntent = PendingIntent.getActivity(
      this,
      NOTIFICATION_ID,
      openAppIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    val remainingMonitorMs = (session.monitorEndsAtMillis - nowMillis).coerceAtLeast(0L)
    val remainingInactivityMs = (session.nextWakeCheckAtMillis - nowMillis).coerceAtLeast(0L)
    val monitorMinutesLeft = ((remainingMonitorMs + 59_999L) / 60_000L).coerceAtLeast(0L)
    val inactivityText = AntiOversleepStateMachine.formatCountdown(remainingInactivityMs)

    val mode = session.mode
    val title = when (session.phase) {
      AntiOversleepV2Phase.MONITORING -> "${mode.displayName} 監視中（残り約 ${monitorMinutesLeft}分）"
      AntiOversleepV2Phase.WAKE_CHECK_PENDING -> "${mode.warningTitle} 確認待ち"
      AntiOversleepV2Phase.RETRIGGER_RINGING -> "${mode.displayName} アラーム鳴動中"
    }
    val text = when (session.phase) {
      AntiOversleepV2Phase.MONITORING ->
        if (session.willCompleteWithoutWakeCheck) {
          "物理＋画面操作を監視中・このまま監視終了まで残り約 ${monitorMinutesLeft}分"
        } else {
          "物理＋画面操作を監視中・無操作警告まであと $inactivityText"
        }
      AntiOversleepV2Phase.WAKE_CHECK_PENDING ->
        mode.warningBody
      AntiOversleepV2Phase.RETRIGGER_RINGING ->
        "計算問題を解いてアラームを停止してください"
    }

    val progress = LiveUpdatesHelper.computeTimeProgress(
      startedAtMillis = session.startedAtMillis,
      endsAtMillis = session.monitorEndsAtMillis,
      nowMillis = nowMillis,
    )
    val chipText = when (session.phase) {
      AntiOversleepV2Phase.MONITORING -> LiveUpdatesHelper.formatChipRemaining(remainingMonitorMs)
      AntiOversleepV2Phase.WAKE_CHECK_PENDING -> "確認待ち"
      AntiOversleepV2Phase.RETRIGGER_RINGING -> mode.alarmChipPrefix
    }
    val targetWhenMillis = resolveTargetWhenMillis(session, nowMillis)
    val useCountdownChronometer = session.phase == AntiOversleepV2Phase.MONITORING &&
      targetWhenMillis != null

    val builder = NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle(title)
      .setContentText(text)
      .setOngoing(true)
      .setAutoCancel(false)
      .setOnlyAlertOnce(true)
      .setPriority(NotificationCompat.PRIORITY_LOW)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setContentIntent(contentIntent)

    // Only promote the monitor notification to the Live Update status-bar chip while in
    // MONITORING phase; during WAKE_CHECK_PENDING and RETRIGGER_RINGING let notification 1004
    // or AlarmService (1001) cleanly own the promoted chip without contention.
    if (session.phase == AntiOversleepV2Phase.MONITORING) {
      LiveUpdatesHelper.applyPromotedOngoing(
        builder = builder,
        shortCriticalText = chipText,
        targetWhenMillis = targetWhenMillis,
        useCountdownChronometer = useCountdownChronometer,
        onlyAlertOnce = true,
        nowMillis = nowMillis,
      )
      LiveUpdatesHelper.applyProgressStyle(
        builder = builder,
        progress = progress,
        isAlertState = false,
      )
    }
    return builder.build()
  }

  private fun createNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel = NotificationChannel(
        CHANNEL_ID,
        "操作監視（二度寝対策v2・寝落ち対策）",
        NotificationManager.IMPORTANCE_LOW,
      ).apply {
        description = "スマホの物理的な動きと操作を監視して無操作を検知します"
        setSound(null, null)
        enableVibration(false)
      }
      val manager = getSystemService(NotificationManager::class.java)
      manager?.createNotificationChannel(channel)
    }
  }

  private fun stopMonitoringAndSelf() {
    isRunning = false
    if (activeInstance === this) {
      activeInstance = null
    }
    synchronized(notificationLock) {
      lastNotificationSignature = null
    }
    monitorJob?.cancel()
    monitorJob = null
    unregisterSensors()
    unregisterScreenReceiver()
    removeTouchWatcher()
    stopForeground(STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  override fun onDestroy() {
    isRunning = false
    if (activeInstance === this) {
      activeInstance = null
    }
    synchronized(notificationLock) {
      lastNotificationSignature = null
    }
    monitorJob?.cancel()
    monitorJob = null
    unregisterSensors()
    unregisterScreenReceiver()
    removeTouchWatcher()
    serviceScope.cancel()
    super.onDestroy()
  }
}
