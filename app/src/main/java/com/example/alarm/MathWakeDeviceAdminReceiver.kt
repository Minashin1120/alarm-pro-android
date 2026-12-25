package com.example.alarm

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.example.MainActivity
import com.example.util.AccessibilityController
import com.example.util.AntiOversleepManager
import com.example.util.AntiOversleepV2Manager

class MathWakeDeviceAdminReceiver : DeviceAdminReceiver() {

  override fun onEnabled(context: Context, intent: Intent) {
    super.onEnabled(context, intent)
    Toast.makeText(context, "MathWake: 端末管理者権限が有効化されました（脱出防止強化）", Toast.LENGTH_SHORT).show()
  }

  override fun onDisableRequested(context: Context, intent: Intent): CharSequence? {
    val returnTarget = AntiOversleepSettingsBlocker.resolveReturnTarget(
      isServiceRinging = AlarmService.isAlarmActive,
      isV1Ringing = AntiOversleepManager.isRingingFast(context),
      isV2Ringing = AntiOversleepV2Manager.isRingingFast(context),
      isV1Locked = AntiOversleepManager.isLocked(context),
      isV2Active = AntiOversleepV2Manager.isActive(context),
    )
    if (returnTarget != AntiOversleepSettingsBlocker.LockdownReturnTarget.NONE) {
      AccessibilityController.enableForLockdown(context, forceRebindIfDisconnected = true)
      when (returnTarget) {
        AntiOversleepSettingsBlocker.LockdownReturnTarget.RECLAIM_ACTIVE_ALARM -> {
          AlarmService.notifyActivityPaused(context)
        }
        AntiOversleepSettingsBlocker.LockdownReturnTarget.RESUME_V1_RINGING -> {
          AntiOversleepManager.resumeRingingAlarm(context)
        }
        AntiOversleepSettingsBlocker.LockdownReturnTarget.RESUME_V2_RINGING -> {
          AntiOversleepV2Manager.resumeRingingAlarm(context)
        }
        AntiOversleepSettingsBlocker.LockdownReturnTarget.ANTI_OVERSLEEP_LOCK_SCREEN -> {
          val lockIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
              Intent.FLAG_ACTIVITY_SINGLE_TOP or
              Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            putExtra(MainActivity.EXTRA_SETTINGS_BLOCKED, true)
          }
          try {
            context.startActivity(lockIntent)
          } catch (_: Exception) {
          }
        }
        AntiOversleepSettingsBlocker.LockdownReturnTarget.NONE -> Unit
      }
      return "二度寝対策ロック中またはアラーム鳴動中です。すべてのアラームをクリアするまで端末管理者権限を無効化しないでください。"
    }
    return super.onDisableRequested(context, intent)
  }

  override fun onDisabled(context: Context, intent: Intent) {
    super.onDisabled(context, intent)
    Toast.makeText(context, "MathWake: 端末管理者権限が無効化されました", Toast.LENGTH_SHORT).show()
  }
}
