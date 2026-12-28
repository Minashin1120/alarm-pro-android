package com.example.util

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Build
import android.os.UserManager
import android.util.Log
import com.example.alarm.AlarmService
import com.example.alarm.LockTaskController

/**
 * Coordinates system-level tamper protections for active anti-oversleep sessions so the user
 * cannot bypass follow-up alarms via Settings, Accessibility toggle, Force Stop, or Uninstall.
 *
 * Two layers:
 * 1. Device Owner (OS-level): blocks uninstall, app control (force stop / clear data /
 *    permissions / notifications), safe boot, and date/time changes. Only the restrictions
 *    actually added by this controller are cleared when the session finishes.
 * 2. Non-Device-Owner with `WRITE_SECURE_SETTINGS`: keeps the accessibility blocker service
 *    enabled for the entire anti-oversleep lock session (so Settings and Package Installer are
 *    blocked during the waiting period as well), then disables it again once the final
 *    follow-up alarm is dismissed.
 */
object AntiOversleepLockdownController {

  private const val TAG = "AntiOversleepLockdown"
  private const val PREFS_NAME = "mathwake_anti_oversleep_lockdown"
  private const val KEY_DO_APPLIED = "do_restrictions_applied"
  private const val KEY_PREV_UNINSTALL_BLOCKED = "prev_uninstall_blocked"
  private const val KEY_ADDED_RESTRICTIONS = "added_restrictions"

  private val lockdownLock = Any()

  /**
   * Synchronizes system protections with the current anti-oversleep lock state.
   * Safe to call repeatedly (idempotent).
   *
   * Session lock state is read outside [lockdownLock] to preserve a strict lock ordering and
   * prevent AB-BA deadlocks with [AntiOversleepManager] and [AntiOversleepV2Manager].
   */
  fun syncWithSession(context: Context) {
    val appContext = context.applicationContext
    val isLocked = AntiOversleepManager.isLocked(appContext) ||
      AntiOversleepV2Manager.isActive(appContext)
    if (isLocked) {
      applyProtections(appContext)
    } else {
      clearProtections(appContext)
    }
  }

  fun applyProtections(context: Context) {
    val appContext = context.applicationContext
    synchronized(lockdownLock) {
      if (LockTaskController.isDeviceOwner(appContext)) {
        applyDeviceOwnerRestrictions(appContext)
      }
      // During anti-oversleep / anti-doze waiting periods, Lock Task Mode is not active so the
      // user can still use other apps; DPM has no user restriction that blocks the power menu.
      // Enable (or rebind if detached) the accessibility blocker whenever WRITE_SECURE_SETTINGS
      // is granted, including on Device Owner installs, and disable it again on session completion.
      AccessibilityController.enableForLockdown(
        appContext,
        forceRebindIfDisconnected = true,
        allowForDeviceOwner = true,
      )
    }
  }

  fun clearProtections(context: Context) {
    val appContext = context.applicationContext
    synchronized(lockdownLock) {
      clearDeviceOwnerRestrictions(appContext)
      if (!AlarmService.isStartingOrActive() || LockTaskController.isDeviceOwner(appContext)) {
        AccessibilityController.disable(appContext)
      }
    }
  }

  /**
   * Lightweight watchdog helper for background services (e.g. [com.example.alarm.AntiOversleepV2MonitorService])
   * to re-enable / rebind the accessibility blocker if an OEM killed it while an anti-oversleep
   * or anti-doze session is active. No-op when WRITE_SECURE_SETTINGS is unavailable.
   */
  fun ensureActiveIfNeeded(context: Context) {
    val appContext = context.applicationContext
    if (!AccessibilityController.hasSecureSettingsPermission(appContext)) return
    val locked = AntiOversleepManager.isLockedFast(appContext) ||
      AntiOversleepV2Manager.isActiveFast(appContext)
    if (!locked) return
    if (!AccessibilityController.isServiceRunning(appContext)) {
      AccessibilityController.enableForLockdown(
        appContext,
        forceRebindIfDisconnected = true,
        allowForDeviceOwner = true,
      )
    }
  }

  private fun managedUserRestrictions(): List<String> = buildList {
    add(UserManager.DISALLOW_UNINSTALL_APPS)
    add(UserManager.DISALLOW_APPS_CONTROL)
    add(UserManager.DISALLOW_SAFE_BOOT)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      add(UserManager.DISALLOW_CONFIG_DATE_TIME)
    }
  }

  private fun applyDeviceOwnerRestrictions(context: Context) {
    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
      ?: return
    if (!dpm.isDeviceOwnerApp(context.packageName)) return

    val admin = LockTaskController.admin(context)
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val alreadyApplied = prefs.getBoolean(KEY_DO_APPLIED, false)

    val prevUninstallBlocked = if (alreadyApplied) {
      prefs.getBoolean(KEY_PREV_UNINSTALL_BLOCKED, false)
    } else {
      try {
        dpm.isUninstallBlocked(admin, context.packageName)
      } catch (_: Exception) {
        false
      }
    }

    val addedRestrictions = prefs.getStringSet(KEY_ADDED_RESTRICTIONS, emptySet())
      ?.toMutableSet()
      ?: mutableSetOf()

    val existingBundle = try {
      dpm.getUserRestrictions(admin)
    } catch (_: Exception) {
      null
    }

    val restrictionsToAdd = mutableListOf<String>()
    for (restriction in managedUserRestrictions()) {
      val wasAlreadySet = existingBundle?.getBoolean(restriction, false) == true
      if (!wasAlreadySet) {
        restrictionsToAdd.add(restriction)
        addedRestrictions.add(restriction)
      }
    }

    // Write-ahead persist the baseline and planned restrictions BEFORE calling DPM so a
    // mid-apply process death can never forget which restrictions belong to this session.
    prefs.edit()
      .putBoolean(KEY_DO_APPLIED, true)
      .putBoolean(KEY_PREV_UNINSTALL_BLOCKED, prevUninstallBlocked)
      .putStringSet(KEY_ADDED_RESTRICTIONS, addedRestrictions.toSet())
      .commit()

    try {
      dpm.setUninstallBlocked(admin, context.packageName, true)
    } catch (e: Exception) {
      Log.w(TAG, "Could not block uninstall via Device Owner", e)
    }

    var failedAny = false
    for (restriction in restrictionsToAdd) {
      try {
        dpm.addUserRestriction(admin, restriction)
      } catch (e: Exception) {
        failedAny = true
        addedRestrictions.remove(restriction)
        Log.w(TAG, "Could not add Device Owner restriction $restriction", e)
      }
    }

    if (failedAny) {
      prefs.edit()
        .putBoolean(KEY_DO_APPLIED, true)
        .putBoolean(KEY_PREV_UNINSTALL_BLOCKED, prevUninstallBlocked)
        .putStringSet(KEY_ADDED_RESTRICTIONS, addedRestrictions.toSet())
        .commit()
    }
  }

  private fun clearDeviceOwnerRestrictions(context: Context) {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    if (!prefs.getBoolean(KEY_DO_APPLIED, false)) return

    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
    if (dpm == null || !dpm.isDeviceOwnerApp(context.packageName)) {
      prefs.edit().clear().commit()
      return
    }

    val admin = LockTaskController.admin(context)
    val prevUninstallBlocked = prefs.getBoolean(KEY_PREV_UNINSTALL_BLOCKED, false)
    var uninstallRestoreFailed = false
    if (!prevUninstallBlocked) {
      try {
        dpm.setUninstallBlocked(admin, context.packageName, false)
      } catch (e: Exception) {
        uninstallRestoreFailed = true
        Log.w(TAG, "Could not restore uninstall block state", e)
      }
    }

    val addedRestrictions = prefs.getStringSet(KEY_ADDED_RESTRICTIONS, emptySet()).orEmpty()
    val remainingRestrictions = mutableSetOf<String>()
    for (restriction in addedRestrictions) {
      try {
        dpm.clearUserRestriction(admin, restriction)
      } catch (e: Exception) {
        remainingRestrictions.add(restriction)
        Log.w(TAG, "Could not clear Device Owner restriction $restriction", e)
      }
    }

    if (!uninstallRestoreFailed && remainingRestrictions.isEmpty()) {
      prefs.edit().clear().commit()
    } else {
      // Keep track of any restrictions whose clear call failed so subsequent syncs retry them.
      prefs.edit()
        .putBoolean(KEY_DO_APPLIED, true)
        .putBoolean(KEY_PREV_UNINSTALL_BLOCKED, if (uninstallRestoreFailed) false else true)
        .putStringSet(KEY_ADDED_RESTRICTIONS, remainingRestrictions)
        .commit()
    }
  }
}
