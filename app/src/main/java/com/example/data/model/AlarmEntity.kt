package com.example.data.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "alarms")
data class AlarmEntity(
  @PrimaryKey(autoGenerate = true)
  val id: Long = 0,
  val hour: Int,
  val minute: Int,
  val label: String = "アラーム",
  val isEnabled: Boolean = true,
  val daysOfWeek: Int = 127, // 127 = 0b1111111 (毎日)
  val difficulty: String = "MEDIUM", // EASY, MEDIUM, HARD
  val requiredCorrectCount: Int = 3, // 1, 3, 5
  val useDeviceVolume: Boolean = false, // false = 独自音量指定, true = 端末音量を遵守
  val volumePercent: Int = 85, // 0..100
  val vibrate: Boolean = true,
  // Physical "wake-up QR": the printed sheet must be scanned in addition to the math streak.
  @ColumnInfo(defaultValue = "0")
  val qrRequired: Boolean = false,
  // Anti-oversleep mode: re-fires with identical settings after dismissal and locks the app
  // until the final follow-up alarm is dismissed.
  @ColumnInfo(defaultValue = "0")
  val antiOversleepEnabled: Boolean = false,
  @ColumnInfo(defaultValue = "5")
  val antiOversleepIntervalMinutes: Int = 5,
  @ColumnInfo(defaultValue = "3")
  val antiOversleepRepeatCount: Int = 3,
  // Third-sleep prevention mode: runs after the anti-oversleep phase finishes, keeping the app
  // locked with the same re-fire behavior until the final third-sleep alarm is dismissed.
  @ColumnInfo(defaultValue = "0")
  val thirdSleepEnabled: Boolean = false,
  @ColumnInfo(defaultValue = "5")
  val thirdSleepIntervalMinutes: Int = 5,
  @ColumnInfo(defaultValue = "3")
  val thirdSleepRepeatCount: Int = 3,
  // Anti-oversleep v2: monitors combined physical motion + software operation after dismissal,
  // issues a single buzz lock-screen wake check if inactive, and re-triggers the alarm if unconfirmed.
  @ColumnInfo(defaultValue = "0")
  val antiOversleepV2Enabled: Boolean = false,
  @ColumnInfo(defaultValue = "5")
  val antiOversleepV2InactivityMinutes: Int = 5,
  @ColumnInfo(defaultValue = "30")
  val antiOversleepV2ConfirmSeconds: Int = 30,
  @ColumnInfo(defaultValue = "30")
  val antiOversleepV2MonitorMinutes: Int = 30,
  // Anti-doze mode: stored separately from normal alarms; starts inactivity monitoring directly
  // at the scheduled time and only rings the alarm if the user stops operating the phone and
  // fails to confirm the warning. Reuses the antiOversleepV2* duration fields above.
  @ColumnInfo(defaultValue = "0")
  val isAntiDoze: Boolean = false
) {
  val formattedTime: String
    get() = "%02d:%02d".format(hour, minute)

  fun isDaySelected(dayIndex: Int): Boolean { // 0: Mon, 1: Tue, ... 6: Sun
    return (daysOfWeek and (1 shl dayIndex)) != 0
  }

  val daysSummary: String
    get() {
      if (daysOfWeek == 0) return "1回のみ"
      if (daysOfWeek == 127) return "毎日"
      if (daysOfWeek == 31) return "平日（月〜金）"
      if (daysOfWeek == 96) return "休日（土・日）"
      val dayNames = listOf("月", "火", "水", "木", "金", "土", "日")
      val selected = mutableListOf<String>()
      for (i in 0..6) {
        if (isDaySelected(i)) selected.add(dayNames[i])
      }
      return selected.joinToString("・")
    }

  val difficultyLabel: String
    get() = com.example.math.MathProblemGenerator.getDifficultyLabel(difficulty)
}
