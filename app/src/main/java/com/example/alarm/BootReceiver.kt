package com.example.alarm

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.data.AppDatabase
import com.example.util.AntiOversleepManager
import com.example.util.AntiOversleepV2Manager
import com.example.util.RebootRecoveryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context, intent: Intent) {
    val action = intent.action ?: return
    val isBootCompleted = action == Intent.ACTION_BOOT_COMPLETED
    val isRescheduleOnly = action == Intent.ACTION_MY_PACKAGE_REPLACED ||
      action == Intent.ACTION_TIME_CHANGED ||
      action == Intent.ACTION_TIMEZONE_CHANGED ||
      (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)
    if (!isBootCompleted && !isRescheduleOnly) return

    val pendingResult = goAsync()
    val appContext = context.applicationContext

    CoroutineScope(Dispatchers.IO).launch {
      try {
        if (isBootCompleted) {
          // Handle any interrupted anti-oversleep session or ringing alarm according to the user's
          // reboot-recovery preference (defaults to discarding without retrying).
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

        val db = AppDatabase.getDatabase(appContext)
        val enabledAlarms = db.alarmDao().getEnabledAlarms()
        for (alarm in enabledAlarms) {
          AlarmScheduler.scheduleAlarm(appContext, alarm)
        }
      } catch (_: Exception) {
      } finally {
        pendingResult?.finish()
      }
    }
  }
}
