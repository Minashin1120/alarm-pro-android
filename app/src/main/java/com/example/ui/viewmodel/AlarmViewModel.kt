package com.example.ui.viewmodel

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ActiveAlarmActivity
import com.example.alarm.AlarmScheduler
import com.example.alarm.AlarmService
import com.example.data.AppDatabase
import com.example.data.model.AlarmEntity
import com.example.data.repository.AlarmRepository
import com.example.util.AntiOversleepManager
import com.example.util.AntiOversleepV2Manager
import com.example.util.DirectBootStorage
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AlarmViewModel(application: Application) : AndroidViewModel(application) {

  private companion object {
    const val PREFS_NAME = "mathwake_app_prefs"
    const val KEY_DEFAULT_ALARM_SEEDED = "default_alarm_seeded"
  }

  private val repository: AlarmRepository

  val alarms: StateFlow<List<AlarmEntity>>

  init {
    val alarmDao = AppDatabase.getDatabase(application).alarmDao()
    repository = AlarmRepository(alarmDao)
    alarms = repository.allAlarms.stateIn(
      scope = viewModelScope,
      started = SharingStarted.WhileSubscribed(5000),
      initialValue = emptyList()
    )

    // Pre-populate with a sample alarm only once on a fresh install when the DB is completely empty.
    viewModelScope.launch {
      val prefs = DirectBootStorage.getSharedPreferences(application, PREFS_NAME)
      val totalCount = repository.getAlarmCount()
      if (totalCount > 0) {
        if (!prefs.getBoolean(KEY_DEFAULT_ALARM_SEEDED, false)) {
          prefs.edit().putBoolean(KEY_DEFAULT_ALARM_SEEDED, true).apply()
        }
        return@launch
      }
      if (!prefs.getBoolean(KEY_DEFAULT_ALARM_SEEDED, false)) {
        val sampleAlarm = AlarmEntity(
          hour = 7,
          minute = 0,
          label = "朝の起床",
          isEnabled = true,
          daysOfWeek = 31, // Weekdays (Mon-Fri)
          difficulty = "MEDIUM",
          requiredCorrectCount = 3,
          useDeviceVolume = false,
          volumePercent = 85,
          vibrate = true
        )
        val id = repository.insert(sampleAlarm)
        prefs.edit().putBoolean(KEY_DEFAULT_ALARM_SEEDED, true).apply()
        AlarmScheduler.scheduleAlarm(application, sampleAlarm.copy(id = id))
      }
    }
  }

  private fun isAppLocked(): Boolean {
    val app = getApplication<Application>()
    return AlarmService.isStartingOrActive() ||
      AntiOversleepManager.isLocked(app) ||
      AntiOversleepV2Manager.isActive(app)
  }

  fun saveAlarm(alarm: AlarmEntity) {
    if (isAppLocked()) return
    val app = getApplication<Application>()
    viewModelScope.launch {
      if (isAppLocked()) return@launch
      if (alarm.isAntiDoze) {
        // Anti-doze rules are never scheduled ahead of time; adding a new rule starts it now.
        if (alarm.id == 0L) {
          val toInsert = alarm.copy(isEnabled = true, daysOfWeek = 0)
          val newId = repository.insert(toInsert)
          val saved = toInsert.copy(id = newId)
          AlarmScheduler.cancelAlarm(app, saved)
          if (!isAppLocked()) {
            AntiOversleepV2Manager.startFromAntiDozeTrigger(app, saved)
          }
        } else {
          val updated = alarm.copy(daysOfWeek = 0)
          repository.update(updated)
          AlarmScheduler.cancelAlarm(app, updated)
        }
        return@launch
      }

      if (alarm.id == 0L) {
        val newId = repository.insert(alarm)
        val saved = alarm.copy(id = newId)
        if (saved.isEnabled) {
          AlarmScheduler.scheduleAlarm(app, saved)
        }
      } else {
        repository.update(alarm)
        if (alarm.isEnabled) {
          AlarmScheduler.scheduleAlarm(app, alarm)
        } else {
          AlarmScheduler.cancelAlarm(app, alarm)
        }
      }
    }
  }

  fun toggleAlarm(alarm: AlarmEntity, enabled: Boolean) {
    if (isAppLocked()) return
    val app = getApplication<Application>()
    viewModelScope.launch {
      if (isAppLocked()) return@launch
      if (alarm.isAntiDoze) {
        val updated = alarm.copy(isEnabled = enabled, daysOfWeek = 0)
        repository.update(updated)
        AlarmScheduler.cancelAlarm(app, updated)
        if (enabled && !isAppLocked()) {
          AntiOversleepV2Manager.startFromAntiDozeTrigger(app, updated)
        }
        return@launch
      }
      val updated = alarm.copy(isEnabled = enabled)
      repository.update(updated)
      if (enabled) {
        AlarmScheduler.scheduleAlarm(app, updated)
      } else {
        AlarmScheduler.cancelAlarm(app, updated)
      }
    }
  }

  fun deleteAlarm(alarm: AlarmEntity) {
    if (isAppLocked()) return
    viewModelScope.launch {
      if (isAppLocked()) return@launch
      AlarmScheduler.cancelAlarm(getApplication(), alarm)
      repository.delete(alarm)
    }
  }

  fun restoreAlarm(alarm: AlarmEntity) {
    if (isAppLocked()) return
    val app = getApplication<Application>()
    viewModelScope.launch {
      if (isAppLocked()) return@launch
      if (alarm.isAntiDoze) {
        // Restore without immediately locking the user into monitoring or scheduling a future time.
        val restored = alarm.copy(isEnabled = false, daysOfWeek = 0)
        val restoredId = repository.insert(restored)
        AlarmScheduler.cancelAlarmById(app, restoredId)
        return@launch
      }
      val restoredId = repository.insert(alarm)
      val restored = alarm.copy(id = restoredId)
      if (restored.isEnabled) {
        AlarmScheduler.scheduleAlarm(app, restored)
      }
    }
  }

  fun testAlarm(context: Context, alarm: AlarmEntity) {
    if (isAppLocked()) return
    val triggerId = AlarmScheduler.nextTriggerId()
    val testAlarmId = AlarmScheduler.IMMEDIATE_TEST_ALARM_ID
    AlarmService.markStartRequested(
      triggerId = triggerId,
      alarmId = testAlarmId,
      qrRequired = alarm.qrRequired,
      isTestAlarm = true,
    )
    // Immediate test: Start service and launch ActiveAlarmActivity with a dedicated test ID so it
    // never collides with or swallows a real scheduled alarm sharing alarm.id.
    val serviceIntent = Intent(context, AlarmService::class.java).apply {
      action = AlarmService.ACTION_START_ALARM
      putExtra(AlarmScheduler.EXTRA_TRIGGER_ID, triggerId)
      putExtra(AlarmScheduler.EXTRA_ALARM_ID, testAlarmId)
      putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, "${alarm.label} (テスト鳴動)")
      putExtra(AlarmScheduler.EXTRA_DIFFICULTY, alarm.difficulty)
      putExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, alarm.requiredCorrectCount)
      putExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, alarm.useDeviceVolume)
      putExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, alarm.volumePercent)
      putExtra(AlarmScheduler.EXTRA_VIBRATE, alarm.vibrate)
      putExtra(AlarmScheduler.EXTRA_QR_REQUIRED, alarm.qrRequired)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_SESSION_ID, 0L)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STEP, -1)
      putExtra(AlarmScheduler.EXTRA_IS_TEST_ALARM, true)
    }

    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.startForegroundService(serviceIntent)
      } else {
        context.startService(serviceIntent)
      }
    } catch (_: Exception) {
      AlarmService.clearStartRequested(triggerId)
    }

    val activityIntent = Intent(context, ActiveAlarmActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or
              Intent.FLAG_ACTIVITY_CLEAR_TOP or
              Intent.FLAG_ACTIVITY_SINGLE_TOP
      putExtra(AlarmScheduler.EXTRA_TRIGGER_ID, triggerId)
      putExtra(AlarmScheduler.EXTRA_IS_FOCUS_RECLAIM, false)
      putExtra(AlarmScheduler.EXTRA_ALARM_ID, testAlarmId)
      putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, "${alarm.label} (テスト鳴動)")
      putExtra(AlarmScheduler.EXTRA_DIFFICULTY, alarm.difficulty)
      putExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, alarm.requiredCorrectCount)
      putExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, alarm.useDeviceVolume)
      putExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, alarm.volumePercent)
      putExtra(AlarmScheduler.EXTRA_VIBRATE, alarm.vibrate)
      putExtra(AlarmScheduler.EXTRA_QR_REQUIRED, alarm.qrRequired)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_SESSION_ID, 0L)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STEP, -1)
      putExtra(AlarmScheduler.EXTRA_IS_TEST_ALARM, true)
    }
    try {
      context.startActivity(activityIntent)
    } catch (_: Exception) {
    }
  }

  fun testLockScreenAlarm(context: Context, alarm: AlarmEntity) {
    if (isAppLocked()) return
    AlarmScheduler.scheduleLockScreenTest(context, alarm, 5)
  }

  fun testAntiOversleepV2WakeCheck(context: Context, alarm: AlarmEntity) {
    if (isAppLocked()) return
    AntiOversleepV2Manager.scheduleTestWakeCheck(context, alarm, 5)
  }

  fun startAntiDozeNow(context: Context, alarm: AlarmEntity) {
    if (isAppLocked()) return
    AntiOversleepV2Manager.startFromAntiDozeTrigger(context, alarm)
  }
}
