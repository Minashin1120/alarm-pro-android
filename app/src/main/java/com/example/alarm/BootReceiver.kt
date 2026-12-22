package com.example.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.AppDatabase
import com.example.util.AntiOversleepManager
import com.example.util.AntiOversleepV2Manager
import com.example.util.RebootRecoveryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {

  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
      val pendingResult = goAsync()
      val appContext = context.applicationContext

      CoroutineScope(Dispatchers.IO).launch {
        try {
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
}
