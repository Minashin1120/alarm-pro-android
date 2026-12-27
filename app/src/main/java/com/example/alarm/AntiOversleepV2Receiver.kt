package com.example.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.example.util.ActivityMonitorMode
import com.example.util.AntiOversleepV2Manager
import com.example.util.AntiOversleepV2StateMachine

/**
 * Exact-alarm backup receiver for Anti-Oversleep v2 so inactivity wake checks and confirmation
 * deadlines fire reliably even when the device is locked in Doze mode.
 */
class AntiOversleepV2Receiver : BroadcastReceiver() {

  companion object {
    const val ACTION_V2_EVALUATE_TICK = "com.aistudio.mathwake.ACTION_V2_EVALUATE_TICK"
    const val ACTION_V2_CONFIRM_TIMEOUT = "com.aistudio.mathwake.ACTION_V2_CONFIRM_TIMEOUT"
    const val ACTION_V2_TEST_WAKE_CHECK = "com.aistudio.mathwake.ACTION_V2_TEST_WAKE_CHECK"
  }

  override fun onReceive(context: Context, intent: Intent) {
    val appContext = context.applicationContext
    val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val wakeLock = try {
      powerManager?.newWakeLock(
        PowerManager.PARTIAL_WAKE_LOCK,
        "MathWake:AntiOversleepV2WakeLock"
      )?.apply {
        acquire(30_000L)
      }
    } catch (_: Exception) {
      null
    }

    try {
      when (intent.action) {
        ACTION_V2_EVALUATE_TICK -> {
          AntiOversleepV2Manager.onEvaluateTickAlarmFired(appContext)
        }

        ACTION_V2_CONFIRM_TIMEOUT -> {
          AntiOversleepV2Manager.onConfirmTimeoutAlarmFired(appContext)
        }

        ACTION_V2_TEST_WAKE_CHECK -> {
          AntiOversleepV2Manager.dispatchTestWakeCheck(
            context = appContext,
            alarmId = intent.getLongExtra(AlarmScheduler.EXTRA_ALARM_ID, AlarmScheduler.LOCK_SCREEN_TEST_ALARM_ID),
            label = intent.getStringExtra(AlarmScheduler.EXTRA_ALARM_LABEL) ?: "アラーム",
            difficulty = AlarmTriggerResolver.normalizeDifficulty(
              intent.getStringExtra(AlarmScheduler.EXTRA_DIFFICULTY)
            ),
            requiredCorrectCount = intent.getIntExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, 3),
            useDeviceVolume = intent.getBooleanExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, false),
            volumePercent = intent.getIntExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, 85),
            vibrate = intent.getBooleanExtra(AlarmScheduler.EXTRA_VIBRATE, true),
            qrRequired = intent.getBooleanExtra(AlarmScheduler.EXTRA_QR_REQUIRED, false),
            confirmSeconds = intent.getIntExtra(
              AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_CONFIRM_SECONDS,
              AntiOversleepV2StateMachine.DEFAULT_CONFIRM_SECONDS,
            ),
            mode = ActivityMonitorMode.fromName(
              intent.getStringExtra(AlarmScheduler.EXTRA_MONITOR_MODE)
            ),
          )
        }
      }
    } finally {
      if (wakeLock?.isHeld == true) {
        wakeLock.release()
      }
    }
  }
}
