package com.example.util

import android.Manifest
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.example.alarm.AccessibilityWatchdogService
import com.example.alarm.AlarmService

/**
 * Pure decision logic for deciding when to alert the user that the accessibility service is
 * disabled and when to show the non-intrusive unlock overlay dialog.
 */
object AccessibilityAlertPolicy {

  /**
   * Returns true when the app should notify the user and monitor screen unlocks because the
   * accessibility service is disabled.
   *
   * Never alerts when the app itself is allowed to disable accessibility while idle
   * (Device Owner or `WRITE_SECURE_SETTINGS` automatic mode), as doing so would create a
   * false-positive loop during normal idle time.
   */
  fun shouldAlertDisabled(
    isDeviceOwner: Boolean,
    hasSecureSettingsPermission: Boolean,
    isAccessibilityEnabled: Boolean,
    isAccessibilityRunning: Boolean = isAccessibilityEnabled,
    checkRunning: Boolean = false,
  ): Boolean {
    if (isDeviceOwner || hasSecureSettingsPermission) return false
    if (!isAccessibilityEnabled) return true
    return checkRunning && !isAccessibilityRunning
  }

  /**
   * Returns true when an immediate high-priority alert notification should be posted.
   */
  fun shouldPostImmediateAlert(
    isDisabledAlertNeeded: Boolean,
    alreadyNotified: Boolean,
  ): Boolean = isDisabledAlertNeeded && !alreadyNotified

  /**
   * Returns true when the watchdog foreground service should be started to keep listening for
   * `ACTION_USER_PRESENT` in the background.
   */
  fun shouldRunWatchdogService(
    isDisabledAlertNeeded: Boolean,
    isUserUnlocked: Boolean,
    canDrawOverlays: Boolean,
    hasNotificationPermission: Boolean,
  ): Boolean {
    if (!isDisabledAlertNeeded || !isUserUnlocked) return false
    return canDrawOverlays || hasNotificationPermission
  }

  /**
   * Returns true when the non-intrusive overlay dialog should be displayed on screen unlock.
   */
  fun shouldShowUnlockOverlay(
    isDisabledAlertNeeded: Boolean,
    isAlarmRinging: Boolean,
    isWakeCheckShowing: Boolean,
    isInteractive: Boolean,
    isKeyguardLocked: Boolean,
    canDrawOverlays: Boolean,
  ): Boolean {
    if (!isDisabledAlertNeeded) return false
    if (isAlarmRinging || isWakeCheckShowing) return false
    if (!isInteractive || isKeyguardLocked) return false
    return canDrawOverlays
  }
}

/**
 * Coordinates immediate notification and per-unlock non-intrusive overlay prompts whenever
 * MathWake's accessibility service is detected as disabled.
 */
object AccessibilityWatchdog {

  private const val TAG = "AccessibilityWatchdog"

  const val NOTIFICATION_CHANNEL_ID = "mathwake_accessibility_alert_channel"
  const val NOTIFICATION_ID = 1005

  private const val PREFS_NAME = "mathwake_accessibility_watchdog"
  private const val KEY_NOTIFIED_DISABLED = "notified_disabled"
  private const val UNLOCK_SHOW_DEBOUNCE_MS = 1_000L
  private const val DISCONNECT_REBIND_GRACE_MS = 600L
  private const val KEYGUARD_UNLOCK_POLL_INTERVAL_MS = 250L
  private const val KEYGUARD_UNLOCK_POLL_MAX_DURATION_MS = 30_000L
  private val UNLOCK_RETRY_DELAYS_MS = longArrayOf(150L, 400L, 850L)

  private val mainHandler = Handler(Looper.getMainLooper())
  private val stateLock = Any()

  @Volatile
  private var initialized: Boolean = false

  @Volatile
  private var lastUnlockShownAtElapsedMs: Long = 0L

  private var pendingDisconnectCheckRunnable: Runnable? = null
  private var pendingUnlockRetryRunnable: Runnable? = null
  private var pendingKeyguardPollRunnable: Runnable? = null

  private var settingsObserver: ContentObserver? = null
  private var processUnlockReceiver: BroadcastReceiver? = null

  /**
   * Registers process-wide observers for accessibility settings changes and screen unlocks, then
   * performs an initial state check. Safe to call multiple times (idempotent).
   */
  fun initialize(context: Context) {
    val appContext = context.applicationContext
    synchronized(stateLock) {
      if (initialized) return
      initialized = true
    }

    registerSettingsObserver(appContext)
    registerProcessUnlockReceiver(appContext)
    syncState(appContext, checkRunning = false)
  }

  /**
   * Called immediately when [com.example.alarm.PowerMenuBlockerAccessibilityService] connects.
   * Clears any active alert notification, dismisses the unlock overlay, and stops the watchdog
   * service.
   */
  fun onAccessibilityConnected(context: Context) {
    val appContext = context.applicationContext
    cancelPendingDisconnectCheck()
    clearAlert(appContext)
  }

  /**
   * Called when [com.example.alarm.PowerMenuBlockerAccessibilityService] unbinds or is destroyed.
   * If the disconnect was not an intentional idle self-disable, immediately alerts the user when
   * disabled in system settings, or verifies after a brief rebind grace period if still listed.
   */
  fun onAccessibilityDisconnected(
    context: Context,
    intentionalIdleDisable: Boolean = false,
  ) {
    val appContext = context.applicationContext
    if (intentionalIdleDisable) return
    if (AccessibilityController.canDisableWhileIdle(appContext)) return
    if (!DirectBootStorage.isUserUnlocked(appContext)) return

    if (!AccessibilityController.isServiceEnabled(appContext)) {
      cancelPendingDisconnectCheck()
      handleDisabledDetected(appContext)
      return
    }

    // Still listed in Settings.Secure (could be an OS crash/kill or a quick rebind).
    // Confirm after a brief grace window so normal rebinds do not false-trigger.
    cancelPendingDisconnectCheck()
    val runnable = Runnable {
      if (!AccessibilityController.canDisableWhileIdle(appContext) &&
        !AccessibilityController.isServiceRunning(appContext)
      ) {
        handleDisabledDetected(appContext)
      }
    }
    synchronized(stateLock) {
      pendingDisconnectCheckRunnable = runnable
    }
    mainHandler.postDelayed(runnable, DISCONNECT_REBIND_GRACE_MS)
  }

  /**
   * Synchronizes alert notification, overlay, and background unlock-monitor service with the
   * current accessibility state. Safe to call from Application, MainActivity, BootReceiver, and
   * ContentObserver.
   */
  fun syncState(context: Context, checkRunning: Boolean = false) {
    val appContext = context.applicationContext
    if (!DirectBootStorage.isUserUnlocked(appContext)) return

    val shouldAlert = isDisabledAlertNeeded(appContext, checkRunning = checkRunning)
    if (shouldAlert) {
      handleDisabledDetected(appContext)
    } else {
      clearAlert(appContext)
    }
  }

  /**
   * Handles screen-on (`ACTION_SCREEN_ON`).
   *
   * - If the device is already unlocked (e.g. lock screen set to "None" or instant biometric
   *   unlock), shows the overlay immediately.
   * - If the keyguard is currently locked, starts a lightweight bounded poll (250ms, up to 30s
   *   while screen stays interactive) that detects the `locked -> unlocked` transition even on
   *   Android 14-16 / OEM ROMs that suppress or delay `ACTION_USER_PRESENT`.
   */
  fun onScreenOn(context: Context) {
    val appContext = context.applicationContext
    if (!DirectBootStorage.isUserUnlocked(appContext)) return
    if (!isDisabledAlertNeeded(appContext, checkRunning = false)) {
      clearAlert(appContext)
      return
    }

    val km = appContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
    if (km?.isKeyguardLocked == false) {
      cancelPendingKeyguardPoll()
      onUserUnlockedScreen(appContext, fromUserPresent = false)
      return
    }

    startKeyguardUnlockPoll(appContext)
  }

  private fun startKeyguardUnlockPoll(appContext: Context) {
    cancelPendingKeyguardPoll()
    val startedAtElapsed = SystemClock.elapsedRealtime()
    val runnable = object : Runnable {
      override fun run() {
        val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (pm != null && !pm.isInteractive) {
          cancelPendingKeyguardPoll()
          return
        }
        if (!isDisabledAlertNeeded(appContext, checkRunning = false)) {
          clearAlert(appContext)
          return
        }
        val km = appContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km?.isKeyguardLocked == false) {
          cancelPendingKeyguardPoll()
          onUserUnlockedScreen(appContext, fromUserPresent = true)
          return
        }
        if (SystemClock.elapsedRealtime() - startedAtElapsed >= KEYGUARD_UNLOCK_POLL_MAX_DURATION_MS) {
          cancelPendingKeyguardPoll()
          return
        }
        mainHandler.postDelayed(this, KEYGUARD_UNLOCK_POLL_INTERVAL_MS)
      }
    }
    synchronized(stateLock) {
      pendingKeyguardPollRunnable = runnable
    }
    mainHandler.postDelayed(runnable, KEYGUARD_UNLOCK_POLL_INTERVAL_MS)
  }

  /**
   * Handles screen unlock (`ACTION_USER_PRESENT` or unlocked `ACTION_SCREEN_ON`).
   *
   * Only records the debounce timestamp once the overlay actually shows, and retries briefly
   * across the keyguard-dismiss transition so fast fingerprint/face unlocks where
   * `isKeyguardLocked` or `isInteractive` lags momentarily are never dropped.
   */
  fun onUserUnlockedScreen(context: Context, fromUserPresent: Boolean = true) {
    val appContext = context.applicationContext
    if (!DirectBootStorage.isUserUnlocked(appContext)) return

    cancelPendingKeyguardPoll()

    val nowElapsed = SystemClock.elapsedRealtime()
    synchronized(stateLock) {
      if (AccessibilityDisabledOverlayController.isShowing &&
        nowElapsed - lastUnlockShownAtElapsedMs < UNLOCK_SHOW_DEBOUNCE_MS
      ) {
        return
      }
    }

    cancelPendingUnlockRetry()
    attemptShowUnlockOverlay(
      appContext = appContext,
      retryIndex = 0,
      fromUserPresent = fromUserPresent,
    )
  }

  private fun attemptShowUnlockOverlay(
    appContext: Context,
    retryIndex: Int,
    fromUserPresent: Boolean,
  ) {
    val shouldAlert = isDisabledAlertNeeded(appContext, checkRunning = false)
    if (!shouldAlert) {
      clearAlert(appContext)
      return
    }

    val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val km = appContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
    val isInteractive = pm?.isInteractive ?: true
    val isKeyguardLocked = km?.isKeyguardLocked ?: false
    val canDrawOverlays = AccessibilityDisabledOverlayController.canShowOverlay(appContext)
    val isFinalAttempt = retryIndex >= UNLOCK_RETRY_DELAYS_MS.size
    val ignoreKeyguardLag = fromUserPresent && isFinalAttempt

    val shouldShowOverlay = AccessibilityAlertPolicy.shouldShowUnlockOverlay(
      isDisabledAlertNeeded = true,
      isAlarmRinging = AlarmService.isStartingOrActive(),
      isWakeCheckShowing = WakeCheckOverlayController.isShowing,
      isInteractive = isInteractive,
      isKeyguardLocked = if (ignoreKeyguardLag) false else isKeyguardLocked,
      canDrawOverlays = canDrawOverlays,
    )

    if (shouldShowOverlay) {
      val shown = AccessibilityDisabledOverlayController.show(
        context = appContext,
        ignoreKeyguardLockCheck = ignoreKeyguardLag,
      )
      if (shown) {
        synchronized(stateLock) {
          lastUnlockShownAtElapsedMs = SystemClock.elapsedRealtime()
        }
        return
      }
    }

    // Retry briefly when the device is still mid-transition (e.g. keyguard fade-out or
    // interactive state update right after fingerprint unlock) and overlay permission is granted.
    if (canDrawOverlays && !AlarmService.isStartingOrActive() && !WakeCheckOverlayController.isShowing &&
      retryIndex < UNLOCK_RETRY_DELAYS_MS.size
    ) {
      val delayMs = UNLOCK_RETRY_DELAYS_MS[retryIndex]
      val runnable = Runnable {
        attemptShowUnlockOverlay(
          appContext = appContext,
          retryIndex = retryIndex + 1,
          fromUserPresent = fromUserPresent,
        )
      }
      synchronized(stateLock) {
        pendingUnlockRetryRunnable = runnable
      }
      mainHandler.postDelayed(runnable, delayMs)
    }
  }

  /**
   * Dismisses any visible overlay when the screen turns off so it appears fresh on the next
   * unlock instead of sitting stale behind the lock screen.
   */
  fun onScreenOff(context: Context) {
    cancelPendingKeyguardPoll()
    cancelPendingUnlockRetry()
    synchronized(stateLock) {
      lastUnlockShownAtElapsedMs = 0L
    }
    AccessibilityDisabledOverlayController.dismiss(context.applicationContext)
  }

  fun isDisabledAlertNeeded(context: Context, checkRunning: Boolean = false): Boolean {
    val appContext = context.applicationContext
    return AccessibilityAlertPolicy.shouldAlertDisabled(
      isDeviceOwner = AccessibilityController.isDeviceOwner(appContext),
      hasSecureSettingsPermission = AccessibilityController.hasSecureSettingsPermission(appContext),
      isAccessibilityEnabled = AccessibilityController.isServiceEnabled(appContext),
      isAccessibilityRunning = AccessibilityController.isServiceRunning(appContext),
      checkRunning = checkRunning,
    )
  }

  private fun handleDisabledDetected(appContext: Context) {
    ensureNotificationChannel(appContext)

    val prefs = DirectBootStorage.getSharedPreferences(appContext, PREFS_NAME)
    val alreadyNotified = prefs.getBoolean(KEY_NOTIFIED_DISABLED, false)
    val shouldPostImmediate = AccessibilityAlertPolicy.shouldPostImmediateAlert(
      isDisabledAlertNeeded = true,
      alreadyNotified = alreadyNotified,
    )

    if (shouldPostImmediate) {
      prefs.edit().putBoolean(KEY_NOTIFIED_DISABLED, true).commit()
      postAlertNotification(appContext, alertOnce = false)
    }

    val shouldRunService = AccessibilityAlertPolicy.shouldRunWatchdogService(
      isDisabledAlertNeeded = true,
      isUserUnlocked = DirectBootStorage.isUserUnlocked(appContext),
      canDrawOverlays = AccessibilityDisabledOverlayController.canShowOverlay(appContext),
      hasNotificationPermission = hasNotificationPermission(appContext),
    )

    if (shouldRunService && !AccessibilityWatchdogService.isRunning) {
      startWatchdogService(appContext)
    }
  }

  fun clearAlert(context: Context) {
    val appContext = context.applicationContext
    cancelPendingDisconnectCheck()
    cancelPendingKeyguardPoll()
    cancelPendingUnlockRetry()

    val prefs = DirectBootStorage.getSharedPreferences(appContext, PREFS_NAME)
    if (prefs.getBoolean(KEY_NOTIFIED_DISABLED, false)) {
      prefs.edit().putBoolean(KEY_NOTIFIED_DISABLED, false).commit()
    }

    AccessibilityDisabledOverlayController.dismiss(appContext)

    try {
      val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      manager?.cancel(NOTIFICATION_ID)
    } catch (_: Exception) {
    }

    if (AccessibilityWatchdogService.isRunning) {
      stopWatchdogService(appContext)
    }
  }

  fun ensureNotificationChannel(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel = NotificationChannel(
        NOTIFICATION_CHANNEL_ID,
        "ユーザー補助の解除アラート",
        NotificationManager.IMPORTANCE_HIGH,
      ).apply {
        description = "ユーザー補助サービスが解除されたことを検知したときに即座に通知します"
        enableVibration(true)
      }
      val manager = context.getSystemService(NotificationManager::class.java)
      manager?.createNotificationChannel(channel)
    }
  }

  fun buildAlertNotification(context: Context, alertOnce: Boolean): Notification {
    val appContext = context.applicationContext
    ensureNotificationChannel(appContext)

    val settingsIntent = PermissionManager.createAccessibilitySettingsIntent(appContext)
    val contentIntent = PendingIntent.getActivity(
      appContext,
      NOTIFICATION_ID,
      settingsIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    return NotificationCompat.Builder(appContext, NOTIFICATION_CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle("ユーザー補助が解除されています")
      .setContentText("MathWakeのユーザー補助が無効です。タップして設定から有効化してください。")
      .setStyle(
        NotificationCompat.BigTextStyle().bigText(
          "MathWakeのユーザー補助サービスが解除されていることを検知しました。脱出防止を維持するため、ユーザー補助設定から再度有効化してください。"
        )
      )
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setCategory(NotificationCompat.CATEGORY_STATUS)
      .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
      .setOnlyAlertOnce(alertOnce)
      .setContentIntent(contentIntent)
      .addAction(
        0,
        "ユーザー補助設定を開く",
        contentIntent,
      )
      .build()
  }

  private fun postAlertNotification(appContext: Context, alertOnce: Boolean) {
    if (!hasNotificationPermission(appContext)) return
    try {
      val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      manager?.notify(NOTIFICATION_ID, buildAlertNotification(appContext, alertOnce = alertOnce))
    } catch (e: Exception) {
      Log.w(TAG, "Failed to post accessibility disabled notification", e)
    }
  }

  private fun startWatchdogService(appContext: Context) {
    val intent = Intent(appContext, AccessibilityWatchdogService::class.java).apply {
      action = AccessibilityWatchdogService.ACTION_START_WATCHDOG
    }
    try {
      ContextCompat.startForegroundService(appContext, intent)
    } catch (e: Exception) {
      // Android 12+ may restrict background FGS start when overlay & battery exemptions are
      // not yet granted. The standard notification and process-level receiver still act as
      // fallback.
      Log.w(TAG, "Could not start AccessibilityWatchdogService in background", e)
    }
  }

  private fun stopWatchdogService(appContext: Context) {
    val intent = Intent(appContext, AccessibilityWatchdogService::class.java).apply {
      action = AccessibilityWatchdogService.ACTION_STOP_WATCHDOG
    }
    try {
      appContext.startService(intent)
    } catch (_: Exception) {
      try {
        appContext.stopService(Intent(appContext, AccessibilityWatchdogService::class.java))
      } catch (_: Exception) {
      }
    }
  }

  private fun hasNotificationPermission(context: Context): Boolean {
    val enabled = try {
      NotificationManagerCompat.from(context).areNotificationsEnabled()
    } catch (_: Exception) {
      true
    }
    if (!enabled) return false
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS,
      ) == PackageManager.PERMISSION_GRANTED
    } else {
      true
    }
  }

  private fun registerSettingsObserver(appContext: Context) {
    if (settingsObserver != null) return
    val observer = object : ContentObserver(mainHandler) {
      override fun onChange(selfChange: Boolean) {
        syncState(appContext, checkRunning = false)
      }
    }
    try {
      val resolver = appContext.contentResolver
      resolver.registerContentObserver(
        Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
        false,
        observer,
      )
      resolver.registerContentObserver(
        Settings.Secure.getUriFor(Settings.Secure.ACCESSIBILITY_ENABLED),
        false,
        observer,
      )
      settingsObserver = observer
    } catch (e: Exception) {
      Log.w(TAG, "Could not register accessibility ContentObserver", e)
    }
  }

  private fun registerProcessUnlockReceiver(appContext: Context) {
    if (processUnlockReceiver != null) return
    val receiver = object : BroadcastReceiver() {
      override fun onReceive(context: Context?, intent: Intent?) {
        when (intent?.action) {
          Intent.ACTION_USER_PRESENT -> onUserUnlockedScreen(appContext, fromUserPresent = true)
          Intent.ACTION_SCREEN_ON -> onScreenOn(appContext)
          Intent.ACTION_SCREEN_OFF -> onScreenOff(appContext)
        }
      }
    }
    val filter = IntentFilter().apply {
      addAction(Intent.ACTION_USER_PRESENT)
      addAction(Intent.ACTION_SCREEN_ON)
      addAction(Intent.ACTION_SCREEN_OFF)
    }
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        appContext.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
      } else {
        @Suppress("DEPRECATION")
        appContext.registerReceiver(receiver, filter)
      }
      processUnlockReceiver = receiver
    } catch (e: Exception) {
      Log.w(TAG, "Could not register process-level unlock receiver", e)
    }
  }

  private fun cancelPendingDisconnectCheck() {
    synchronized(stateLock) {
      pendingDisconnectCheckRunnable?.let { mainHandler.removeCallbacks(it) }
      pendingDisconnectCheckRunnable = null
    }
  }

  private fun cancelPendingUnlockRetry() {
    synchronized(stateLock) {
      pendingUnlockRetryRunnable?.let { mainHandler.removeCallbacks(it) }
      pendingUnlockRetryRunnable = null
    }
  }

  private fun cancelPendingKeyguardPoll() {
    synchronized(stateLock) {
      pendingKeyguardPollRunnable?.let { mainHandler.removeCallbacks(it) }
      pendingKeyguardPollRunnable = null
    }
  }

  internal fun resetForTesting(context: Context) {
    cancelPendingDisconnectCheck()
    cancelPendingKeyguardPoll()
    cancelPendingUnlockRetry()
    synchronized(stateLock) {
      lastUnlockShownAtElapsedMs = 0L
    }
    AccessibilityDisabledOverlayController.dismiss(context)
    DirectBootStorage.getSharedPreferences(context, PREFS_NAME)
      .edit()
      .clear()
      .commit()
  }
}
