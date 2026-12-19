package com.example.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.AppDatabase
import com.example.util.AntiOversleepManager
import com.example.util.RebootRecoveryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
      // Handle any interrupted anti-oversleep session or ringing alarm according to the user's
      // reboot-recovery preference (defaults to discarding without retrying).
      try {
        AntiOversleepManager.recoverAfterBoot(context)
      } catch (_: Exception) {
      }
      try {
        RebootRecoveryManager.recoverRingingAlarmAfterBoot(context)
      } catch (_: Exception) {
      }

      CoroutineScope(Dispatchers.IO).launch {
        try {
          val db = AppDatabase.getDatabase(context)
          val enabledAlarms = db.alarmDao().getEnabledAlarms()
          for (alarm in enabledAlarms) {
            AlarmScheduler.scheduleAlarm(context, alarm)
          }
        } catch (_: Exception) {
        }
      }
    }
  }
}
