package com.example.alarm

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.example.MainActivity
import com.example.util.AccessibilityController
import com.example.util.AntiOversleepManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Fallback protection used when the app is not provisioned as Device Owner.
 *
 * A Device Owner gets real OS-level protection through [LockTaskController]. This service is the
 * best-effort layer for normal installs: it notices that System UI opened the notification shade
 * or the power menu while an alarm is ringing and closes it immediately.
 *
 * The service is intentionally unprivileged. It declares no window-content retrieval, no key event
 * filtering and no gesture capability (see `res/xml/accessibility_service_config.xml`), because
 * requesting those makes banking / payment apps warn the user about this app. Detection therefore
 * relies only on the class names reported by accessibility window events.
 *
 * Important limitations on Android 12+:
 *  - The power button itself cannot be intercepted by a normal app or accessibility service.
 *  - The power menu is only closed *after* System UI opens it.
 *  - Android 14+ requires "Allow restricted settings" before a sideloaded APK can enable this
 *    accessibility service.
 *  - Any enabled accessibility service can still be flagged by some banking apps, and Play
 *    Integrity's App Access Risk reports sideloaded apps with an enabled service as
 *    `UNKNOWN_CAPTURING` / `UNKNOWN_CONTROLLING`. The service is therefore only kept enabled
 *    while an alarm is ringing: [AccessibilityController] turns it on when the alarm starts and
 *    removes it when the alarm stops. In Device Owner mode it is not needed at all and disables
 *    itself.
 *    (Declaring `isAccessibilityTool="true"` is **not** a workaround: Google restricts that
 *    flag to disability tools and only reviewed Play apps are excluded from the verdict.)
 */
class PowerMenuBlockerAccessibilityService : AccessibilityService() {

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var monitorJob: Job? = null
  private var lastShadeActionAt = 0L
  private var lastPowerActionAt = 0L
  private var lastSettingsBlockAt = 0L

  private var topShieldView: View? = null
  private var powerBlockerView: View? = null
  private var powerBlockerHideAt = 0L
  private var powerBlockerConsumed = false
  private var settingsBlockerView: View? = null
  private var settingsBlockerHideAt = 0L

  override fun onServiceConnected() {
    super.onServiceConnected()

    // Subscribe to window changes only. No content retrieval / key filtering is requested here.
    serviceInfo?.let { info ->
      info.eventTypes = info.eventTypes or
        AccessibilityEvent.TYPE_WINDOWS_CHANGED or
        AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
      info.notificationTimeout = 50
      serviceInfo = info
    }

    startMonitor()
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    val isRinging = AlarmService.isAlarmActive
    val isAntiOversleepLocked = AntiOversleepManager.isLocked(this)
    if (!isRinging && !isAntiOversleepLocked) return

    val pkg = event?.packageName?.toString()
    if (pkg != null && pkg.equals(packageName, ignoreCase = true)) {
      // Returned to MathWake itself; lift the temporary touch blocker immediately.
      removeSettingsBlocker()
      return
    }

    // Some OEMs use a non-SystemUI package for the power dialog, so check the class first.
    val className = event?.className?.toString()?.lowercase().orEmpty()
    if (isRinging) {
      when {
        isPowerClass(className) -> {
          showPowerBlocker()
          closePowerMenu()
          return
        }
        isShadeClass(className) && isSystemUiPackage(event?.packageName) -> {
          closeNotificationShade()
          return
        }
      }
    }

    if (
      AntiOversleepSettingsBlocker.shouldBlockWindow(
        packageName = event?.packageName,
        className = event?.className,
        ownPackageName = packageName,
        isRinging = isRinging,
        isAntiOversleepLocked = isAntiOversleepLocked,
      )
    ) {
      blockSettingsWindow(isRinging = isRinging)
    }
  }

  override fun onInterrupt() {
    // No-op
  }

  override fun onUnbind(intent: Intent?): Boolean {
    reenableIfStillLocked()
    return super.onUnbind(intent)
  }

  override fun onDestroy() {
    monitorJob?.cancel()
    monitorJob = null
    removeTopShield()
    removePowerBlocker()
    removeSettingsBlocker()
    powerBlockerConsumed = false
    serviceScope.cancel()
    reenableIfStillLocked()
    super.onDestroy()
  }

  private fun reenableIfStillLocked() {
    if (AlarmService.isAlarmActive || AntiOversleepManager.isLocked(this)) {
      AccessibilityController.scheduleReenableIfNeeded(this) {
        AlarmService.isAlarmActive || AntiOversleepManager.isLocked(applicationContext)
      }
    }
  }

  private fun startMonitor() {
    monitorJob?.cancel()
    monitorJob = serviceScope.launch {
      while (isActive) {
        val isRinging = AlarmService.isAlarmActive
        val isAntiOversleepLocked =
          AntiOversleepManager.isLocked(this@PowerMenuBlockerAccessibilityService)
        val now = SystemClock.uptimeMillis()

        if (settingsBlockerView != null && now >= settingsBlockerHideAt) {
          removeSettingsBlocker()
        }

        if (isRinging) {
          ensureTopShield()

          if (powerBlockerView != null && now >= powerBlockerHideAt) {
            removePowerBlocker()
          }
          delay(ACTIVE_POLL_INTERVAL_MS)
        } else if (isAntiOversleepLocked) {
          // During anti-oversleep waiting period, keep the service alive to block Settings,
          // Accessibility toggle, Force Stop, and Uninstall without blocking normal phone use.
          removeTopShield()
          removePowerBlocker()
          powerBlockerConsumed = false
          delay(ACTIVE_POLL_INTERVAL_MS)
        } else {
          removeTopShield()
          removePowerBlocker()
          removeSettingsBlocker()
          powerBlockerConsumed = false

          // Never stay enabled outside an alarm or anti-oversleep lock: payment apps and Play
          // Integrity flag any enabled accessibility service, even though this one does not read
          // screen contents. Skipped when the app would not be able to re-enable it later.
          if (AccessibilityController.canDisableWhileIdle(this@PowerMenuBlockerAccessibilityService)) {
            AccessibilityController.disable(this@PowerMenuBlockerAccessibilityService)
            disableSelf()
            return@launch
          }
          delay(IDLE_POLL_INTERVAL_MS)
        }
      }
    }
  }

  /**
   * Transparent touch shield over the status bar area.
   *
   * Accessibility overlays are layered above the status bar, so this blocks the downward swipe
   * that opens the notification shade even when the app is not Device Owner.
   */
  private fun ensureTopShield() {
    if (topShieldView != null) return
    val windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return

    val shield = View(this).apply {
      setBackgroundColor(Color.TRANSPARENT)
      setOnTouchListener { _, _ -> true }
    }

    val params = WindowManager.LayoutParams(
      WindowManager.LayoutParams.MATCH_PARENT,
      topShieldHeightPx(),
      WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
      PixelFormat.TRANSLUCENT
    ).apply {
      gravity = Gravity.TOP
    }

    try {
      windowManager.addView(shield, params)
      topShieldView = shield
    } catch (_: Exception) {
      // Overlay permission can be revoked while the service is running.
    }
  }

  private fun removeTopShield() {
    val view = topShieldView ?: return
    topShieldView = null
    try {
      (getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.removeView(view)
    } catch (_: Exception) {
    }
  }

  private fun topShieldHeightPx(): Int {
    val res = resources
    val id = res.getIdentifier("status_bar_height", "dimen", "android")
    val statusBarHeight = if (id > 0) {
      res.getDimensionPixelSize(id)
    } else {
      (24 * res.displayMetrics.density).toInt()
    }
    return statusBarHeight + (24 * res.displayMetrics.density).toInt()
  }

  /**
   * Full-screen touch shield shown only for a short moment when the power menu appears.
   * It prevents an immediate tap on "Restart"/"Power off" while the back action closes it.
   */
  private fun showPowerBlocker() {
    if (powerBlockerConsumed) return
    powerBlockerConsumed = true

    val windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
    val blocker = View(this).apply {
      setBackgroundColor(Color.TRANSPARENT)
      setOnTouchListener { _, _ -> true }
    }

    val params = WindowManager.LayoutParams(
      WindowManager.LayoutParams.MATCH_PARENT,
      WindowManager.LayoutParams.MATCH_PARENT,
      WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
      PixelFormat.TRANSLUCENT
    )

    try {
      windowManager.addView(blocker, params)
      powerBlockerView = blocker
      powerBlockerHideAt = SystemClock.uptimeMillis() + 700L
    } catch (_: Exception) {
      powerBlockerConsumed = false
    }
  }

  private fun removePowerBlocker() {
    val view = powerBlockerView ?: return
    powerBlockerView = null
    powerBlockerHideAt = 0L
    try {
      (getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.removeView(view)
    } catch (_: Exception) {
    }
  }

  /**
   * Immediately blocks taps on Settings / Uninstall / Accessibility / Device Admin windows,
   * dismisses them with Back + Home, and returns the user to MathWake's lock or alarm screen.
   */
  private fun blockSettingsWindow(isRinging: Boolean) {
    val now = SystemClock.uptimeMillis()
    showSettingsBlocker()
    if (now - lastSettingsBlockAt < SETTINGS_BLOCK_DEBOUNCE_MS) return
    lastSettingsBlockAt = now

    performGlobalAction(GLOBAL_ACTION_BACK)
    performGlobalAction(GLOBAL_ACTION_HOME)

    serviceScope.launch {
      delay(120L)
      if (isRinging && AlarmService.isAlarmActive) {
        AlarmService.notifyActivityPaused(this@PowerMenuBlockerAccessibilityService)
      } else if (AntiOversleepManager.isLocked(this@PowerMenuBlockerAccessibilityService)) {
        launchAntiOversleepLockScreen()
      }
    }
  }

  private fun launchAntiOversleepLockScreen() {
    val intent = Intent(this, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or
        Intent.FLAG_ACTIVITY_SINGLE_TOP or
        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
      putExtra(MainActivity.EXTRA_SETTINGS_BLOCKED, true)
    }
    try {
      startActivity(intent)
    } catch (_: Exception) {
    }
  }

  private fun showSettingsBlocker() {
    settingsBlockerHideAt = SystemClock.uptimeMillis() + SETTINGS_BLOCKER_DURATION_MS
    if (settingsBlockerView != null) return

    val windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
    val blocker = View(this).apply {
      setBackgroundColor(Color.TRANSPARENT)
      setOnTouchListener { _, _ -> true }
    }

    val params = WindowManager.LayoutParams(
      WindowManager.LayoutParams.MATCH_PARENT,
      WindowManager.LayoutParams.MATCH_PARENT,
      WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
      PixelFormat.TRANSLUCENT
    )

    try {
      windowManager.addView(blocker, params)
      settingsBlockerView = blocker
    } catch (_: Exception) {
    }
  }

  private fun removeSettingsBlocker() {
    val view = settingsBlockerView ?: return
    settingsBlockerView = null
    settingsBlockerHideAt = 0L
    try {
      (getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.removeView(view)
    } catch (_: Exception) {
    }
  }

  private fun closeNotificationShade() {
    val now = SystemClock.uptimeMillis()
    if (now - lastShadeActionAt < 120L) return
    lastShadeActionAt = now

    var handled = false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      handled = performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
    }
    if (!handled) {
      performGlobalAction(GLOBAL_ACTION_BACK)
    }

    // Second attempt in case the shade animation was still starting.
    serviceScope.launch {
      delay(80L)
      if (AlarmService.isAlarmActive) {
        performGlobalAction(GLOBAL_ACTION_BACK)
      }
    }
  }

  private fun closePowerMenu() {
    val now = SystemClock.uptimeMillis()
    if (now - lastPowerActionAt < 150L) return
    lastPowerActionAt = now

    performGlobalAction(GLOBAL_ACTION_BACK)
    serviceScope.launch {
      delay(60L)
      if (AlarmService.isAlarmActive) {
        performGlobalAction(GLOBAL_ACTION_BACK)
      }
    }
  }

  private fun isPowerClass(className: String): Boolean =
    className.contains("globalactions") ||
      className.contains("powermenu") ||
      className.contains("powerdialog")

  private fun isShadeClass(className: String): Boolean =
    className.contains("shade") ||
      className.contains("statusbar") ||
      className.contains("qspanel") ||
      className.contains("quicksettings") ||
      className.contains("notificationpanel")

  private fun isSystemUiPackage(packageName: CharSequence?): Boolean {
    val pkg = packageName?.toString()?.lowercase() ?: return false
    return pkg == "com.android.systemui" ||
      pkg.contains("systemui") ||
      pkg == "com.miui.securitycenter" ||
      pkg.contains("samsung.android.app.power") ||
      pkg.contains("samsung.android.globalactions")
  }

  private companion object {
    const val ACTIVE_POLL_INTERVAL_MS = 150L
    const val IDLE_POLL_INTERVAL_MS = 500L
    const val SETTINGS_BLOCK_DEBOUNCE_MS = 200L
    const val SETTINGS_BLOCKER_DURATION_MS = 700L
  }
}
