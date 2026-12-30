package com.example.alarm

import android.app.KeyguardManager
import android.app.Notification
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.R
import com.example.util.AccessibilityWatchdog

/**
 * Lightweight foreground service that runs ONLY while MathWake's accessibility service is
 * detected as disabled.
 *
 * On Android 8+, `Intent.ACTION_USER_PRESENT` cannot be received by a manifest-declared
 * BroadcastReceiver. Running this service while accessibility is disabled keeps the dynamic
 * screen-unlock receiver active so the non-intrusive re-enable overlay dialog can be shown on
 * every unlock until the user re-enables the service, at which point this service stops
 * immediately.
 */
class AccessibilityWatchdogService : Service() {

  companion object {
    private const val TAG = "AccessibilityWatchdogSvc"

    const val ACTION_START_WATCHDOG = "com.aistudio.mathwake.ACTION_START_ACCESSIBILITY_WATCHDOG"
    const val ACTION_STOP_WATCHDOG = "com.aistudio.mathwake.ACTION_STOP_ACCESSIBILITY_WATCHDOG"

    @Volatile
    var isRunning: Boolean = false
      private set
  }

  private var unlockReceiverRegistered: Boolean = false

  private val unlockReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
      when (intent?.action) {
        Intent.ACTION_USER_PRESENT -> {
          AccessibilityWatchdog.onUserUnlockedScreen(
            this@AccessibilityWatchdogService,
            fromUserPresent = true,
          )
        }
        Intent.ACTION_SCREEN_ON -> {
          val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
          if (km?.isKeyguardLocked == false) {
            AccessibilityWatchdog.onUserUnlockedScreen(
              this@AccessibilityWatchdogService,
              fromUserPresent = false,
            )
          }
        }
        Intent.ACTION_SCREEN_OFF -> {
          AccessibilityWatchdog.onScreenOff(this@AccessibilityWatchdogService)
        }
      }
    }
  }

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    AccessibilityWatchdog.ensureNotificationChannel(this)
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    if (intent?.action == ACTION_STOP_WATCHDOG) {
      stopWatchdogAndSelf()
      return START_NOT_STICKY
    }

    if (!AccessibilityWatchdog.isDisabledAlertNeeded(this, checkRunning = false)) {
      startForegroundMinimalForImmediateStop()
      stopWatchdogAndSelf()
      return START_NOT_STICKY
    }

    isRunning = true
    val notification = try {
      AccessibilityWatchdog.buildAlertNotification(this, alertOnce = true)
    } catch (e: Throwable) {
      Log.w(TAG, "Primary watchdog notification failed, using minimal fallback", e)
      NotificationCompat.Builder(this, AccessibilityWatchdog.NOTIFICATION_CHANNEL_ID)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle("ユーザー補助が解除されています")
        .setContentText("設定から有効化してください")
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setOnlyAlertOnce(true)
        .build()
    }
    startForegroundCompat(notification)
    registerUnlockReceiver()
    return START_STICKY
  }

  private fun startForegroundMinimalForImmediateStop() {
    val notification = NotificationCompat.Builder(this, AccessibilityWatchdog.NOTIFICATION_CHANNEL_ID)
      .setSmallIcon(R.mipmap.ic_launcher)
      .setContentTitle("ユーザー補助の監視を終了しています")
      .setPriority(NotificationCompat.PRIORITY_LOW)
      .setOnlyAlertOnce(true)
      .build()
    startForegroundCompat(notification)
  }

  private fun startForegroundCompat(notification: Notification) {
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        startForeground(
          AccessibilityWatchdog.NOTIFICATION_ID,
          notification,
          ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        )
      } else {
        startForeground(AccessibilityWatchdog.NOTIFICATION_ID, notification)
      }
    } catch (e: Exception) {
      Log.w(TAG, "startForeground with SPECIAL_USE failed, retrying fallback", e)
      try {
        startForeground(AccessibilityWatchdog.NOTIFICATION_ID, notification)
      } catch (fallbackError: Exception) {
        Log.e(TAG, "Fallback startForeground failed for AccessibilityWatchdogService", fallbackError)
      }
    }
  }

  private fun registerUnlockReceiver() {
    if (unlockReceiverRegistered) return
    val filter = IntentFilter().apply {
      addAction(Intent.ACTION_USER_PRESENT)
      addAction(Intent.ACTION_SCREEN_ON)
      addAction(Intent.ACTION_SCREEN_OFF)
    }
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        registerReceiver(unlockReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
      } else {
        @Suppress("DEPRECATION")
        registerReceiver(unlockReceiver, filter)
      }
      unlockReceiverRegistered = true
    } catch (e: Exception) {
      Log.w(TAG, "Failed to register unlock receiver in watchdog service", e)
    }
  }

  private fun unregisterUnlockReceiver() {
    if (!unlockReceiverRegistered) return
    try {
      unregisterReceiver(unlockReceiver)
    } catch (_: Exception) {
    }
    unlockReceiverRegistered = false
  }

  private fun stopWatchdogAndSelf() {
    isRunning = false
    unregisterUnlockReceiver()
    stopForeground(STOP_FOREGROUND_REMOVE)
    stopSelf()
  }

  override fun onDestroy() {
    isRunning = false
    unregisterUnlockReceiver()
    super.onDestroy()
  }
}
