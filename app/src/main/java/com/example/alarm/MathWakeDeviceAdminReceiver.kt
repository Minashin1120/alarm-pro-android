package com.example.alarm

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.example.MainActivity
import com.example.util.AccessibilityController
import com.example.util.AntiOversleepManager

class MathWakeDeviceAdminReceiver : DeviceAdminReceiver() {

  override fun onEnabled(context: Context, intent: Intent) {
    super.onEnabled(context, intent)
    Toast.makeText(context, "MathWake: 端末管理者権限が有効化されました（脱出防止強化）", Toast.LENGTH_SHORT).show()
  }

  override fun onDisableRequested(context: Context, intent: Intent): CharSequence? {
    val isRinging = AlarmService.isAlarmActive
    val isLocked = AntiOversleepManager.isLocked(context)
    if (isRinging || isLocked) {
      AccessibilityController.enableForLockdown(context, forceRebindIfDisconnected = true)
      if (isRinging) {
        AlarmService.notifyActivityPaused(context)
      } else {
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
      return "二度寝対策ロック中またはアラーム鳴動中です。すべてのアラームをクリアするまで端末管理者権限を無効化しないでください。"
    }
    return super.onDisableRequested(context, intent)
  }

  override fun onDisabled(context: Context, intent: Intent) {
    super.onDisabled(context, intent)
    Toast.makeText(context, "MathWake: 端末管理者権限が無効化されました", Toast.LENGTH_SHORT).show()
  }
}
