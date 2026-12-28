package com.example.util

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.core.content.ContextCompat
import com.example.alarm.AntiOversleepSettingsBlocker
import com.example.alarm.PowerMenuBlockerAccessibilityService

/**
 * Keeps the optional accessibility fallback off while no alarm is ringing.
 *
 * Why this exists: payment / banking apps commonly flag any enabled non-system accessibility
 * service without checking what it can actually read. Play Integrity's App Access Risk also
 * reports side-loaded apps with such a service as `UNKNOWN_CAPTURING` / `UNKNOWN_CONTROLLING`.
 * Detection therefore does not require the service to read the screen, and the install source
 * makes it riskier than a Play-installed accessibility app. Keeping the service enabled all day
 * breaks those apps even though it only does useful work during an alarm.
 *
 * Android has no public API that lets a normal app enable an accessibility service:
 *  - Device Owner installs do not need this service at all (lock task mode already blocks the
 *    shade and power menu), so the service simply disables itself when idle.
 *  - With `WRITE_SECURE_SETTINGS` granted over ADB, the service is added when an alarm starts
 *    and removed again when the alarm stops.
 *  - Without either capability the service has to stay enabled (previous behaviour); the setup
 *    UI explains how to move to the automatic mode.
 */
object AccessibilityController {

  private const val PREFS_NAME = "mathwake_accessibility"
  private const val KEY_MASTER_WAS_ENABLED = "master_was_enabled"
  private const val FORCE_REBIND_MIN_INTERVAL_MS = 3_000L
  private const val FORCE_REBIND_GAP_MS = 200L

  private val mainHandler = Handler(Looper.getMainLooper())

  @Volatile
  private var lastForceRebindAtMs: Long = 0L

  @Volatile
  private var toggleGeneration: Long = 0L

  private var pendingRebindRunnable: Runnable? = null

  fun componentName(context: Context): ComponentName =
    ComponentName(context, PowerMenuBlockerAccessibilityService::class.java)

  /** True when this app's accessibility service is currently enabled in system settings. */
  fun isServiceEnabled(context: Context): Boolean {
    val masterEnabled = Settings.Secure.getInt(
      context.contentResolver,
      Settings.Secure.ACCESSIBILITY_ENABLED,
      0
    ) == 1
    if (!masterEnabled) return false

    val target = componentName(context).flattenToString()
    val enabled = Settings.Secure.getString(
      context.contentResolver,
      Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    )
    return AccessibilityServiceList.contains(enabled, target)
  }

  /**
   * True when our accessibility service is actually bound/running, not merely written to
   * `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES`. On Android 13+, a sideloaded app without
   * `ACCESS_RESTRICTED_SETTINGS` can appear in `Settings.Secure` without ever binding.
   */
  fun isServiceRunning(context: Context): Boolean {
    if (PowerMenuBlockerAccessibilityService.isConnected) return true
    val am = context.applicationContext.getSystemService(Context.ACCESSIBILITY_SERVICE)
      as? AccessibilityManager ?: return false
    val target = componentName(context)
    return try {
      val running = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
      running.any { info ->
        val si = info.resolveInfo?.serviceInfo ?: return@any false
        si.packageName.equals(target.packageName, ignoreCase = true) &&
          si.name.equals(target.className, ignoreCase = true)
      }
    } catch (_: Exception) {
      false
    }
  }

  /** Granted from a PC with `adb shell pm grant ... WRITE_SECURE_SETTINGS`. */
  fun hasSecureSettingsPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(
      context,
      Manifest.permission.WRITE_SECURE_SETTINGS
    ) == PackageManager.PERMISSION_GRANTED

  fun isDeviceOwner(context: Context): Boolean {
    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
    return dpm?.isDeviceOwnerApp(context.packageName) == true
  }

  /**
   * True when the service may disable itself while no alarm is ringing.
   *
   * Device Owner mode does not need the service (lock task mode is stronger), and with
   * `WRITE_SECURE_SETTINGS` the app can turn it back on when the next alarm fires. Without one
   * of those, disabling now would permanently remove the escape protection.
   */
  fun canDisableWhileIdle(context: Context): Boolean =
    hasSecureSettingsPermission(context) || isDeviceOwner(context)

  /**
   * Enables the fallback for the alarm that is currently ringing.
   *
   * Returns false when the app cannot (or does not need to) enable it.
   */
  fun enableForAlarm(context: Context): Boolean =
    enableForLockdown(context, forceRebindIfDisconnected = true)

  /**
   * Enables the accessibility blocker while an alarm is ringing or an anti-oversleep lock
   * session is active.
   *
   * When [forceRebindIfDisconnected] is true and the service is listed in `Settings.Secure` but
   * not actually bound/connected (e.g. after a crash or OEM kill), re-toggles our entry in
   * `ENABLED_ACCESSIBILITY_SERVICES` (throttled) so Android rebinds the service.
   *
   * Returns false when the app cannot (or does not need to) enable it.
   */
  @Synchronized
  fun enableForLockdown(
    context: Context,
    forceRebindIfDisconnected: Boolean = false,
    allowForDeviceOwner: Boolean = false,
  ): Boolean {
    val appContext = context.applicationContext
    if (isDeviceOwner(appContext) && !allowForDeviceOwner) return false
    if (!hasSecureSettingsPermission(appContext)) return false

    val now = SystemClock.uptimeMillis()
    val alreadyListed = isServiceEnabled(appContext)
    if (alreadyListed) {
      if (!forceRebindIfDisconnected || isServiceRunning(appContext)) {
        return true
      }
      if (now - lastForceRebindAtMs < FORCE_REBIND_MIN_INTERVAL_MS) {
        return true
      }
    }

    lastForceRebindAtMs = now
    pendingRebindRunnable?.let { mainHandler.removeCallbacks(it) }
    pendingRebindRunnable = null
    val generation = ++toggleGeneration

    return try {
      val resolver = appContext.contentResolver
      val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      if (!prefs.contains(KEY_MASTER_WAS_ENABLED)) {
        val masterWasEnabled = Settings.Secure.getInt(
          resolver,
          Settings.Secure.ACCESSIBILITY_ENABLED,
          0
        ) == 1
        prefs.edit().putBoolean(KEY_MASTER_WAS_ENABLED, masterWasEnabled).commit()
      }

      val target = componentName(appContext).flattenToString()
      val currentList = Settings.Secure.getString(
        resolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
      )
      if (alreadyListed) {
        // Remove our entry first and re-add after a brief asynchronous gap so
        // AccessibilityManagerService's ContentObserver observes a real transition instead of
        // coalescing back-to-back writes.
        val withoutOurs = AccessibilityServiceList.remove(currentList, target)
        Settings.Secure.putString(
          resolver,
          Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
          withoutOurs
        )
        val runnable = Runnable {
          finishDelayedRebind(appContext, generation, target)
        }
        pendingRebindRunnable = runnable
        mainHandler.postDelayed(runnable, FORCE_REBIND_GAP_MS)
        return true
      }
      writeEnabledService(resolver, target)
    } catch (_: Exception) {
      false
    }
  }

  private fun finishDelayedRebind(appContext: Context, expectedGeneration: Long, target: String) {
    val isRinging = com.example.alarm.AlarmService.isStartingOrActive() ||
      AntiOversleepManager.isRingingFast(appContext) ||
      AntiOversleepV2Manager.isRingingFast(appContext)
    val isAntiOversleepLocked = AntiOversleepManager.isLockedFast(appContext) ||
      AntiOversleepV2Manager.isActiveFast(appContext)
    val shouldStillEnable = AntiOversleepSettingsBlocker.shouldKeepAccessibilityEnabled(
      isDeviceOwner = isDeviceOwner(appContext),
      isRinging = isRinging,
      isAntiOversleepLocked = isAntiOversleepLocked,
    )
    synchronized(this) {
      if (toggleGeneration != expectedGeneration) return
      pendingRebindRunnable = null
      if (!shouldStillEnable || !hasSecureSettingsPermission(appContext)) {
        return
      }
      try {
        writeEnabledService(appContext.contentResolver, target)
      } catch (_: Exception) {
      }
    }
  }

  private fun writeEnabledService(resolver: android.content.ContentResolver, target: String): Boolean {
    val listWritten = Settings.Secure.putString(
      resolver,
      Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
      AccessibilityServiceList.add(
        Settings.Secure.getString(
          resolver,
          Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ),
        target
      )
    )
    val masterWritten = Settings.Secure.putInt(
      resolver,
      Settings.Secure.ACCESSIBILITY_ENABLED,
      1
    )
    return listWritten && masterWritten
  }

  /**
   * Removes this app's service from the enabled list while preserving other services.
   * Does nothing when the app lacks [Manifest.permission.WRITE_SECURE_SETTINGS].
   */
  @Synchronized
  fun disable(context: Context): Boolean {
    if (!hasSecureSettingsPermission(context)) return false
    toggleGeneration++
    pendingRebindRunnable?.let { mainHandler.removeCallbacks(it) }
    pendingRebindRunnable = null

    return try {
      val resolver = context.contentResolver
      val target = componentName(context).flattenToString()
      val current = Settings.Secure.getString(
        resolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
      )
      val isListed = AccessibilityServiceList.contains(current, target)
      val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

      if (isListed) {
        val remaining = AccessibilityServiceList.remove(current, target)
        Settings.Secure.putString(
          resolver,
          Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
          remaining
        )

        val masterWasEnabled = prefs.getBoolean(KEY_MASTER_WAS_ENABLED, true)
        if (remaining.isEmpty() || !masterWasEnabled) {
          Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
        }
      }
      prefs.edit().remove(KEY_MASTER_WAS_ENABLED).commit()
      true
    } catch (_: Exception) {
      false
    }
  }

  /**
   * Re-enables the service immediately and via staggered retries if it was disabled externally
   * while an alarm or anti-oversleep lock is still active (requires WRITE_SECURE_SETTINGS).
   */
  fun scheduleReenableIfNeeded(
    context: Context,
    allowForDeviceOwner: Boolean = false,
    shouldRemainEnabled: () -> Boolean,
  ) {
    val appContext = context.applicationContext
    if ((isDeviceOwner(appContext) && !allowForDeviceOwner) || !hasSecureSettingsPermission(appContext)) {
      return
    }
    if (shouldRemainEnabled()) {
      enableForLockdown(
        appContext,
        forceRebindIfDisconnected = true,
        allowForDeviceOwner = allowForDeviceOwner,
      )
    }
    val handler = Handler(Looper.getMainLooper())
    val retryDelaysMs = longArrayOf(200L, 600L, 1_500L)
    for (delayMs in retryDelaysMs) {
      handler.postDelayed(
        {
          if (shouldRemainEnabled() && !isServiceRunning(appContext)) {
            enableForLockdown(
              appContext,
              forceRebindIfDisconnected = true,
              allowForDeviceOwner = allowForDeviceOwner,
            )
          }
        },
        delayMs,
      )
    }
  }

  fun secureSettingsGrantCommand(context: Context): String = buildString {
    append("adb shell pm grant ${context.packageName} android.permission.WRITE_SECURE_SETTINGS")
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      // Android 13+ gates accessibility services of side-loaded apps behind
      // ACCESS_RESTRICTED_SETTINGS; allowing it lets the automatic toggle bind the service.
      append("\nadb shell cmd appops set ${context.packageName} ACCESS_RESTRICTED_SETTINGS allow")
    }
  }
}
