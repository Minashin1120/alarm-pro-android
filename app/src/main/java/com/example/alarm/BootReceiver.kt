package com.example.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.example.data.AppDatabase
import com.example.util.AccessibilityController
import com.example.util.AccessibilityWatchdog
import com.example.util.AntiOversleepManager
import com.example.util.AntiOversleepV2Manager
import com.example.util.BootEventKind
import com.example.util.DirectBootPolicy
import com.example.util.DirectBootStorage
import com.example.util.RebootRecoveryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context, intent: Intent) {
    val eventKind = DirectBootPolicy.resolveBootEvent(intent.action)
    if (eventKind == BootEventKind.IGNORE) return

    val pendingResult = goAsync()
    val appContext = context.applicationContext
    val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val wakeLock = try {
      powerManager?.newWakeLock(
        PowerManager.PARTIAL_WAKE_LOCK,
        "MathWake:BootReceiverWakeLock"
      )?.apply {
        acquire(30_000L)
      }
    } catch (_: Exception) {
      null
    }

    CoroutineScope(Dispatchers.IO).launch {
      try {
        // Migrate legacy CE storage into Device Protected Storage as soon as the user is unlocked
        // (e.g. immediately on MY_PACKAGE_REPLACED after an app update, or on BOOT_COMPLETED).
        try {
          DirectBootStorage.migrateIfUnlocked(appContext)
        } catch (_: Exception) {
        }

        if (DirectBootPolicy.shouldRunBootRecovery(eventKind)) {
          // Handle any interrupted anti-oversleep session or ringing alarm according to the user's
          // reboot-recovery preference (defaults to discarding without retrying).
          // Works on both LOCKED_BOOT_COMPLETED (Direct Boot / BFU) and BOOT_COMPLETED (AFU).
          try {
            AntiOversleepManager.recoverAfterBoot(appContext)
          } catch (_: Exception) {
          }
          try {
            AntiOversleepV2Manager.recoverAfterBoot(appContext)
          } catch (_: Exception) {
          }
          try {
            RebootRecoveryManager.recoverRingingAlarmAfterBoot(appContext)
          } catch (_: Exception) {
          }

          // If an alarm is already ringing from Direct Boot when the user first unlocks, ensure
          // the accessibility fallback is bound now in case an OEM deferred binding during BFU.
          if (eventKind == BootEventKind.UNLOCKED_BOOT && AlarmService.isStartingOrActive()) {
            try {
              AccessibilityController.enableForAlarm(appContext)
            } catch (_: Exception) {
            }
          }
        } else {
          // App update, clock/timezone adjustment, or exact-alarm grant: never discard active
          // sessions; re-arm their AlarmManager triggers cleanly.
          try {
            AntiOversleepManager.reschedulePendingFollowupIfNeeded(appContext)
          } catch (_: Exception) {
          }
          try {
            AntiOversleepV2Manager.rescheduleActiveAlarmsIfNeeded(appContext)
          } catch (_: Exception) {
          }
        }

        if (DirectBootStorage.hasAccessibleDatabase(appContext)) {
          val db = AppDatabase.getDatabase(appContext)
          val enabledAlarms = db.alarmDao().getEnabledAlarms()
          for (alarm in enabledAlarms) {
            AlarmScheduler.scheduleAlarm(appContext, alarm)
          }
        }

        if (DirectBootStorage.isUserUnlocked(appContext)) {
          try {
            AccessibilityWatchdog.syncState(appContext, checkRunning = false)
          } catch (_: Exception) {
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
}
