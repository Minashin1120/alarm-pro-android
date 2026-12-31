package com.example.alarm

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.example.MainActivity
import com.example.util.AccessibilityController
import com.example.util.AccessibilityWatchdog
import com.example.util.AntiOversleepManager
import com.example.util.AntiOversleepV2Manager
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

  private enum class ShieldReason {
    POWER_MENU,
    SETTINGS,
  }

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var monitorJob: Job? = null
  private var lastShadeActionAt = 0L
  private var lastPowerActionAt = 0L
  private var lastSettingsBlockAt = 0L

  private var cachedWindowManager: WindowManager? = null
  private var ownPackageNameLower: String = ""

  private var topShieldView: View? = null
  private var upperTouchShieldView: View? = null
  private var upperTouchShieldParams: WindowManager.LayoutParams? = null
  private var upperTouchShieldHeightPx: Int = 0

  // Single pre-armed full-screen opaque overlay kept attached (0x0, GONE, FLAG_NOT_TOUCHABLE)
  // while an alarm or anti-oversleep lock is active. On detection we flip it visible via
  // updateViewLayout() instead of cold-adding a new window/surface on every blocked event.
  private var shieldOverlayView: FrameLayout? = null
  private var shieldOverlayParams: WindowManager.LayoutParams? = null
  private var shieldTitleView: TextView? = null
  private var shieldSubtitleView: TextView? = null
  private var shieldIsBlocking: Boolean = false
  private var shieldCurrentReason: ShieldReason? = null

  private var powerBlockerShownAt = 0L
  private var powerBlockerHideAt = 0L
  private var powerBlockerFromFocusLossOnly = false
  private var settingsBlockerShownAt = 0L
  private var settingsBlockerHideAt = 0L

  @Volatile
  private var activeBlockedWindow: Boolean = false

  @Volatile
  private var activePowerMenuBlock: Boolean = false

  @Volatile
  private var reenableScheduledForDisconnect: Boolean = false

  @Volatile
  private var intentionalIdleDisable: Boolean = false

  override fun onServiceConnected() {
    super.onServiceConnected()
    isConnected = true
    activeInstance = this
    reenableScheduledForDisconnect = false
    intentionalIdleDisable = false
    ownPackageNameLower = packageName.lowercase()
    cachedWindowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    AccessibilityWatchdog.onAccessibilityConnected(this)

    // Device Owner mode enforces OS-level Lock Task while ringing, so it only keeps the
    // accessibility service enabled during anti-oversleep / anti-doze sessions (where Lock Task
    // is not active and DPM cannot block the power menu). Disable immediately when not needed.
    val isDeviceOwner = AccessibilityController.isDeviceOwner(this)
    if (
      isDeviceOwner &&
      !AntiOversleepSettingsBlocker.shouldKeepAccessibilityEnabled(
        isDeviceOwner = true,
        isRinging = isEffectivelyRingingFast(),
        isAntiOversleepLocked = isAntiOversleepLockedFast(),
      )
    ) {
      intentionalIdleDisable = true
      if (!AccessibilityController.disable(this)) {
        disableSelf()
      }
      return
    }

    // Subscribe to window changes only. No content retrieval / key filtering is requested here.
    // Keep notificationTimeout at 0 so window events are delivered without artificial delay.
    serviceInfo?.let { info ->
      info.eventTypes = info.eventTypes or
        AccessibilityEvent.TYPE_WINDOWS_CHANGED or
        AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
      info.notificationTimeout = 0
      serviceInfo = info
    }

    if (isLockdownActiveFast()) {
      ensureShieldOverlay()
    }
    if (isEffectivelyRingingFast() && !isDeviceOwner) {
      ensureTopShield()
      syncUpperTouchShield()
    }

    startMonitor()
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    val isRinging = isEffectivelyRingingFast()
    val isAntiOversleepLocked = AntiOversleepManager.isLockedFast(this) ||
      AntiOversleepV2Manager.isActiveFast(this)
    if (!isRinging && !isAntiOversleepLocked) return

    val pkg = event?.packageName?.toString()
    val cls = event?.className?.toString()
    if (pkg.isNullOrBlank() && cls.isNullOrBlank()) return

    val ownPkg = ownPackageNameLower.ifEmpty { packageName.lowercase() }
    if (pkg != null && pkg.equals(ownPkg, ignoreCase = true)) {
      // Returned to MathWake itself; lift blockers once their brief minimum hold expires so
      // trailing animation events do not prematurely uncover a closing power/settings dialog.
      if (!isSettingsBlockerInMinHold()) {
        activeBlockedWindow = false
        settingsBlockerShownAt = 0L
        settingsBlockerHideAt = 0L
      }
      if (!isPowerBlockerInMinHold()) {
        activePowerMenuBlock = false
        powerBlockerShownAt = 0L
        powerBlockerHideAt = 0L
        powerBlockerFromFocusLossOnly = false
      }
      syncShieldOverlayState()
      return
    }

    // Power / reboot menu must be dismissed both while ringing and during anti-oversleep lock.
    if (
      AntiOversleepSettingsBlocker.shouldBlockPowerMenu(
        packageName = event?.packageName,
        className = event?.className,
        isRinging = isRinging,
        isAntiOversleepLocked = isAntiOversleepLocked,
        eventTexts = event?.text,
        contentDescription = event?.contentDescription,
      )
    ) {
      activePowerMenuBlock = true
      powerBlockerFromFocusLossOnly = false
      showPowerBlocker()
      closePowerMenu()
      return
    }

    val className = cls?.lowercase().orEmpty()
    if (isRinging && isShadeClass(className) && isSystemUiPackage(event?.packageName)) {
      closeNotificationShade()
      return
    }

    if (
      AntiOversleepSettingsBlocker.shouldBlockWindow(
        packageName = event?.packageName,
        className = event?.className,
        ownPackageName = ownPkg,
        isRinging = isRinging,
        isAntiOversleepLocked = isAntiOversleepLocked,
        isRequestingCameraPermission = AlarmService.isRequestingCameraPermission,
      )
    ) {
      activeBlockedWindow = true
      blockSettingsWindow()
      return
    }

    // A non-blocked, non-power foreground window appeared (e.g. Launcher or normal app):
    // lift temporary blockers after their short minimum hold so normal phone use during
    // anti-oversleep waiting is unaffected. Do not clear the power blocker on System UI events
    // because System UI emits intermediate window events while opening the power menu.
    if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && !pkg.isNullOrBlank()) {
      if (!isSettingsBlockerInMinHold()) {
        activeBlockedWindow = false
        settingsBlockerShownAt = 0L
        settingsBlockerHideAt = 0L
      }
      if (!isSystemUiPackage(event.packageName) && !isPowerBlockerInMinHold()) {
        activePowerMenuBlock = false
        powerBlockerShownAt = 0L
        powerBlockerHideAt = 0L
        powerBlockerFromFocusLossOnly = false
      }
      syncShieldOverlayState()
      // Also record unlocked software activity for v2 monitoring only when switching to another
      // normal app while interactive and unlocked (own app uses MainActivity.onUserInteraction).
      if (!isSystemUiPackage(event.packageName) &&
        !pkg.equals(ownPkg, ignoreCase = true) &&
        isDeviceUnlockedAndInteractive() &&
        AntiOversleepV2Manager.isActiveFast(this)
      ) {
        AntiOversleepV2Manager.recordSoftwareActivity(this)
      }
    }
  }

  private fun isDeviceUnlockedAndInteractive(): Boolean {
    val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
    if (!pm.isInteractive) return false
    val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return true
    return !km.isKeyguardLocked
  }

  override fun onInterrupt() {
    // No-op
  }

  override fun onUnbind(intent: Intent?): Boolean {
    isConnected = false
    if (activeInstance === this) {
      activeInstance = null
    }
    reenableIfStillLocked()
    AccessibilityWatchdog.onAccessibilityDisconnected(
      context = this,
      intentionalIdleDisable = intentionalIdleDisable,
    )
    return super.onUnbind(intent)
  }

  override fun onDestroy() {
    isConnected = false
    if (activeInstance === this) {
      activeInstance = null
    }
    activeBlockedWindow = false
    activePowerMenuBlock = false
    powerBlockerFromFocusLossOnly = false
    monitorJob?.cancel()
    monitorJob = null
    removeTopShield()
    removeUpperTouchShield()
    removeShieldOverlay()
    cachedWindowManager = null
    serviceScope.cancel()
    reenableIfStillLocked()
    AccessibilityWatchdog.onAccessibilityDisconnected(
      context = this,
      intentionalIdleDisable = intentionalIdleDisable,
    )
    super.onDestroy()
  }

  private fun reenableIfStillLocked() {
    if (reenableScheduledForDisconnect) return
    val isDeviceOwner = AccessibilityController.isDeviceOwner(this)
    val shouldKeep = AntiOversleepSettingsBlocker.shouldKeepAccessibilityEnabled(
      isDeviceOwner = isDeviceOwner,
      isRinging = isEffectivelyRingingFast(),
      isAntiOversleepLocked = isAntiOversleepLockedFast(),
    )
    if (shouldKeep) {
      reenableScheduledForDisconnect = true
      AccessibilityController.scheduleReenableIfNeeded(
        context = this,
        allowForDeviceOwner = isDeviceOwner,
      ) {
        AntiOversleepSettingsBlocker.shouldKeepAccessibilityEnabled(
          isDeviceOwner = AccessibilityController.isDeviceOwner(applicationContext),
          isRinging = AlarmService.isStartingOrActive() ||
            AntiOversleepManager.isRingingFast(applicationContext) ||
            AntiOversleepV2Manager.isRingingFast(applicationContext),
          isAntiOversleepLocked = AntiOversleepManager.isLocked(applicationContext) ||
            AntiOversleepV2Manager.isActive(applicationContext),
        )
      }
    }
  }

  private fun startMonitor() {
    monitorJob?.cancel()
    monitorJob = serviceScope.launch {
      var consecutiveIdlePolls = 0
      while (isActive) {
        val isDeviceOwner = AccessibilityController.isDeviceOwner(
          this@PowerMenuBlockerAccessibilityService
        )
        val isRinging = isEffectivelyRingingFast()
        val isAntiOversleepLocked =
          AntiOversleepManager.isLocked(this@PowerMenuBlockerAccessibilityService) ||
            AntiOversleepV2Manager.isActive(this@PowerMenuBlockerAccessibilityService)
        val shouldKeepService = AntiOversleepSettingsBlocker.shouldKeepAccessibilityEnabled(
          isDeviceOwner = isDeviceOwner,
          isRinging = isRinging,
          isAntiOversleepLocked = isAntiOversleepLocked,
        )
        val now = SystemClock.uptimeMillis()

        if (activeBlockedWindow && now >= settingsBlockerHideAt) {
          activeBlockedWindow = false
          settingsBlockerShownAt = 0L
          settingsBlockerHideAt = 0L
        }
        if (activePowerMenuBlock && now >= powerBlockerHideAt) {
          activePowerMenuBlock = false
          powerBlockerShownAt = 0L
          powerBlockerHideAt = 0L
          powerBlockerFromFocusLossOnly = false
        }

        if (shouldKeepService && isRinging && !isDeviceOwner) {
          consecutiveIdlePolls = 0
          ensureTopShield()
          syncUpperTouchShield()
          ensureShieldOverlay()
          syncShieldOverlayState()
          delay(ACTIVE_POLL_INTERVAL_MS)
        } else if (shouldKeepService) {
          consecutiveIdlePolls = 0
          // During anti-oversleep / anti-doze waiting period (including on Device Owner installs
          // where Lock Task Mode is not active), keep the service and pre-armed shield alive to
          // block Settings, Accessibility toggle, Force Stop, Uninstall, and Power Menu
          // instantaneously without blocking normal notification shade / normal app use.
          removeTopShield()
          removeUpperTouchShield()
          ensureShieldOverlay()
          syncShieldOverlayState()
          delay(ACTIVE_POLL_INTERVAL_MS)
        } else {
          removeTopShield()
          removeUpperTouchShield()
          activeBlockedWindow = false
          activePowerMenuBlock = false
          powerBlockerShownAt = 0L
          powerBlockerHideAt = 0L
          powerBlockerFromFocusLossOnly = false
          settingsBlockerShownAt = 0L
          settingsBlockerHideAt = 0L
          removeShieldOverlay()

          // Never stay enabled outside an alarm or anti-oversleep lock: payment apps and Play
          // Integrity flag any enabled accessibility service, even though this one does not read
          // screen contents. Confirm across two polls to avoid racing a freshly starting alarm.
          if (AccessibilityController.canDisableWhileIdle(this@PowerMenuBlockerAccessibilityService)) {
            consecutiveIdlePolls += 1
            if (consecutiveIdlePolls >= IDLE_DISABLE_CONFIRM_POLLS) {
              val stillNeeded = AntiOversleepSettingsBlocker.shouldKeepAccessibilityEnabled(
                isDeviceOwner = AccessibilityController.isDeviceOwner(
                  this@PowerMenuBlockerAccessibilityService
                ),
                isRinging = isEffectivelyRingingFast(),
                isAntiOversleepLocked = isAntiOversleepLockedFast(),
              )
              if (!stillNeeded) {
                intentionalIdleDisable = true
                val disabledViaSecureSettings =
                  AccessibilityController.disable(this@PowerMenuBlockerAccessibilityService)
                if (!disabledViaSecureSettings) {
                  disableSelf()
                }
                return@launch
              }
              consecutiveIdlePolls = 0
            }
          }
          delay(IDLE_POLL_INTERVAL_MS)
        }
      }
    }
  }

  private fun windowManager(): WindowManager? {
    val cached = cachedWindowManager
    if (cached != null) return cached
    return (getSystemService(Context.WINDOW_SERVICE) as? WindowManager).also {
      cachedWindowManager = it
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
    val wm = windowManager() ?: return

    val shield = View(this).apply {
      setBackgroundColor(Color.TRANSPARENT)
      importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
      setOnTouchListener { _, _ -> true }
    }

    val params = WindowManager.LayoutParams(
      WindowManager.LayoutParams.MATCH_PARENT,
      topShieldHeightPx(),
      WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
      PixelFormat.TRANSLUCENT
    ).apply {
      gravity = Gravity.TOP
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        layoutInDisplayCutoutMode =
          WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
      }
    }

    try {
      wm.addView(shield, params)
      topShieldView = shield
    } catch (_: Exception) {
      // Overlay permission can be revoked while the service is running.
    }
  }

  private fun removeTopShield() {
    val view = topShieldView ?: return
    topShieldView = null
    try {
      windowManager()?.removeView(view)
    } catch (_: Exception) {
    }
  }

  /**
   * Transparent touch-absorbing overlay over the upper non-interactive portion of the active alarm
   * screen (math quiz, QR prompt, QR scanner, and dismiss confirmation). Keeps taps from landing
   * on the power-options buttons during the ~100ms window before System UI finishes dispatching
   * AccessibilityEvents.
   */
  private fun syncUpperTouchShield() {
    val isDeviceOwner = AccessibilityController.isDeviceOwner(this)
    val shouldEnable = PowerMenuPreemptionPolicy.shouldEnableUpperTouchShield(
      isRinging = isEffectivelyRingingFast(),
      isAlarmScreenActive = upperTouchShieldRequested,
      isRequestingCameraPermission = AlarmService.isRequestingCameraPermission,
      isDeviceOwner = isDeviceOwner,
    )
    if (!shouldEnable) {
      removeUpperTouchShield()
      return
    }

    val metrics = resources.displayMetrics
    val heightPx = PowerMenuPreemptionPolicy.computeUpperTouchShieldHeightPx(
      screenHeightPx = metrics.heightPixels,
      safeInteractiveTopPx = upperTouchShieldSafeInteractiveTopPx,
      density = metrics.density,
    )
    if (heightPx <= 0) {
      removeUpperTouchShield()
      return
    }

    val wm = windowManager() ?: return
    val existingView = upperTouchShieldView
    val existingParams = upperTouchShieldParams
    if (existingView != null && existingParams != null) {
      if (upperTouchShieldHeightPx != heightPx) {
        existingParams.height = heightPx
        try {
          wm.updateViewLayout(existingView, existingParams)
          upperTouchShieldHeightPx = heightPx
        } catch (_: Exception) {
          removeUpperTouchShield()
        }
      }
      return
    }

    val shield = View(this).apply {
      setBackgroundColor(Color.TRANSPARENT)
      importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
      setOnTouchListener { _, _ -> true }
    }
    val params = WindowManager.LayoutParams(
      WindowManager.LayoutParams.MATCH_PARENT,
      heightPx,
      WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
      PixelFormat.TRANSLUCENT,
    ).apply {
      gravity = Gravity.TOP
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        layoutInDisplayCutoutMode =
          WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
      }
    }
    try {
      wm.addView(shield, params)
      upperTouchShieldView = shield
      upperTouchShieldParams = params
      upperTouchShieldHeightPx = heightPx
    } catch (_: Exception) {
    }
  }

  private fun removeUpperTouchShield() {
    val view = upperTouchShieldView ?: return
    upperTouchShieldView = null
    upperTouchShieldParams = null
    upperTouchShieldHeightPx = 0
    try {
      windowManager()?.removeView(view)
    } catch (_: Exception) {
    }
  }

  private fun handlePreemptivePowerBlock(reason: PowerMenuPreemptReason) {
    if (!isEffectivelyRingingFast()) return
    if (AccessibilityController.isDeviceOwner(this)) return
    if (AlarmService.isRequestingCameraPermission) return

    val now = SystemClock.uptimeMillis()
    val durationMs = when (reason) {
      PowerMenuPreemptReason.VOLUME_UP_COMBO -> VOLUME_UP_PREEMPT_DURATION_MS
      PowerMenuPreemptReason.WINDOW_FOCUS_LOSS -> FOCUS_LOSS_PREEMPT_DURATION_MS
    }
    // Preserve an existing real power-menu block if one is already active.
    val alreadyConfirmedPowerMenu = activePowerMenuBlock && !powerBlockerFromFocusLossOnly
    activePowerMenuBlock = true
    powerBlockerShownAt = now
    powerBlockerHideAt = maxOf(powerBlockerHideAt, now + durationMs)
    powerBlockerFromFocusLossOnly =
      !alreadyConfirmedPowerMenu && reason == PowerMenuPreemptReason.WINDOW_FOCUS_LOSS
    setShieldBlocking(true, ShieldReason.POWER_MENU)

    if (PowerMenuPreemptionPolicy.shouldSendBackOnPreempt(reason)) {
      closePowerMenu()
    }
  }

  private fun handleActivityFocusRegained() {
    // Only lift a transient focus-loss preemptive shield early; never cut short a confirmed
    // power-menu event or an active Volume-Up combo hold.
    if (activePowerMenuBlock && powerBlockerFromFocusLossOnly) {
      activePowerMenuBlock = false
      powerBlockerShownAt = 0L
      powerBlockerHideAt = 0L
      powerBlockerFromFocusLossOnly = false
      syncShieldOverlayState()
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

  private fun isPowerBlockerInMinHold(): Boolean =
    activePowerMenuBlock &&
      (SystemClock.uptimeMillis() - powerBlockerShownAt) < POWER_BLOCKER_MIN_HOLD_MS

  private fun isSettingsBlockerInMinHold(): Boolean =
    activeBlockedWindow &&
      (SystemClock.uptimeMillis() - settingsBlockerShownAt) < SETTINGS_BLOCKER_MIN_HOLD_MS

  private fun ensureShieldOverlay() {
    if (shieldOverlayView != null && shieldOverlayParams != null) return
    val wm = windowManager() ?: return

    val density = resources.displayMetrics.density
    fun dp(value: Int): Int = (value * density + 0.5f).toInt()

    val titleView = TextView(this).apply {
      text = "操作をブロックしました"
      setTextColor(Color.WHITE)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
      typeface = Typeface.DEFAULT_BOLD
      gravity = Gravity.CENTER
    }
    val subtitleView = TextView(this).apply {
      text = "アラーム・対策ロック中は利用できません"
      setTextColor(SHIELD_SUBTITLE_COLOR)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
      gravity = Gravity.CENTER
      setPadding(0, dp(8), 0, 0)
    }
    val content = LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      gravity = Gravity.CENTER
      setPadding(dp(24), dp(24), dp(24), dp(24))
      addView(titleView)
      addView(subtitleView)
    }

    val container = FrameLayout(this).apply {
      setBackgroundColor(SHIELD_BG_COLOR)
      visibility = View.GONE
      isClickable = true
      isFocusable = false
      importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
      setOnTouchListener { _, _ -> true }
      addView(
        content,
        FrameLayout.LayoutParams(
          FrameLayout.LayoutParams.MATCH_PARENT,
          FrameLayout.LayoutParams.WRAP_CONTENT,
          Gravity.CENTER
        )
      )
    }

    val params = WindowManager.LayoutParams(
      0,
      0,
      WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
      SHIELD_PASS_THROUGH_FLAGS,
      PixelFormat.OPAQUE
    ).apply {
      gravity = Gravity.TOP or Gravity.START
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        layoutInDisplayCutoutMode =
          WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
      }
    }

    try {
      wm.addView(container, params)
      shieldOverlayView = container
      shieldOverlayParams = params
      shieldTitleView = titleView
      shieldSubtitleView = subtitleView
      shieldIsBlocking = false
      shieldCurrentReason = null
    } catch (_: Exception) {
    }
  }

  private fun setShieldBlocking(blocking: Boolean, reason: ShieldReason? = null) {
    if (blocking) {
      if (shieldOverlayView == null || shieldOverlayParams == null) {
        ensureShieldOverlay()
      }
      val view = shieldOverlayView ?: return
      val params = shieldOverlayParams ?: return

      if (reason != null && reason != shieldCurrentReason) {
        shieldCurrentReason = reason
        when (reason) {
          ShieldReason.POWER_MENU -> {
            shieldTitleView?.text = "電源メニューをブロックしました"
            shieldSubtitleView?.text = "アラーム・対策ロック中は電源オプションを使用できません"
          }
          ShieldReason.SETTINGS -> {
            shieldTitleView?.text = "設定・アンインストールをブロックしました"
            shieldSubtitleView?.text = "対策ロック中は変更できません"
          }
        }
      }

      if (shieldIsBlocking) return

      params.width = WindowManager.LayoutParams.MATCH_PARENT
      params.height = WindowManager.LayoutParams.MATCH_PARENT
      params.flags = SHIELD_BLOCKING_FLAGS
      view.visibility = View.VISIBLE
      try {
        windowManager()?.updateViewLayout(view, params)
        shieldIsBlocking = true
      } catch (_: Exception) {
        removeShieldOverlay()
        ensureShieldOverlay()
        val retryView = shieldOverlayView ?: return
        val retryParams = shieldOverlayParams ?: return
        retryParams.width = WindowManager.LayoutParams.MATCH_PARENT
        retryParams.height = WindowManager.LayoutParams.MATCH_PARENT
        retryParams.flags = SHIELD_BLOCKING_FLAGS
        retryView.visibility = View.VISIBLE
        try {
          windowManager()?.updateViewLayout(retryView, retryParams)
          shieldIsBlocking = true
        } catch (_: Exception) {
        }
      }
      return
    }

    if (!shieldIsBlocking) return
    val view = shieldOverlayView ?: return
    val params = shieldOverlayParams ?: return
    params.width = 0
    params.height = 0
    params.flags = SHIELD_PASS_THROUGH_FLAGS
    view.visibility = View.GONE
    shieldIsBlocking = false
    shieldCurrentReason = null
    try {
      windowManager()?.updateViewLayout(view, params)
    } catch (_: Exception) {
      removeShieldOverlay()
    }
  }

  private fun syncShieldOverlayState() {
    when {
      activePowerMenuBlock -> setShieldBlocking(true, ShieldReason.POWER_MENU)
      activeBlockedWindow -> setShieldBlocking(true, ShieldReason.SETTINGS)
      else -> setShieldBlocking(false)
    }
  }

  private fun removeShieldOverlay() {
    val view = shieldOverlayView
    shieldOverlayView = null
    shieldOverlayParams = null
    shieldTitleView = null
    shieldSubtitleView = null
    shieldIsBlocking = false
    shieldCurrentReason = null
    if (view == null) return
    try {
      windowManager()?.removeView(view)
    } catch (_: Exception) {
    }
  }

  /**
   * Full-screen opaque shield shown while the power menu is being dismissed.
   * Covers the entire display instantly via the pre-armed overlay so the user cannot see or tap
   * "Restart"/"Power off" during dismissal.
   */
  private fun showPowerBlocker() {
    val now = SystemClock.uptimeMillis()
    powerBlockerShownAt = now
    powerBlockerHideAt = now + POWER_BLOCKER_DURATION_MS
    setShieldBlocking(true, ShieldReason.POWER_MENU)
  }

  /**
   * Immediately covers and blocks taps on Settings / Uninstall / Accessibility / Device Admin
   * windows, launches MathWake right away, and dismisses them with tight Back + Home retries.
   * Retries stop automatically as soon as a non-blocked window takes foreground.
   */
  private fun blockSettingsWindow() {
    val now = SystemClock.uptimeMillis()
    settingsBlockerShownAt = now
    settingsBlockerHideAt = now + SETTINGS_BLOCKER_DURATION_MS
    setShieldBlocking(true, ShieldReason.SETTINGS)

    if (now - lastSettingsBlockAt < SETTINGS_BLOCK_DEBOUNCE_MS) return
    lastSettingsBlockAt = now

    performGlobalAction(GLOBAL_ACTION_BACK)
    returnToMathWake()

    serviceScope.launch {
      delay(35L)
      if (!isLockdownActiveFast() || !activeBlockedWindow) return@launch
      if (shouldSendHomeNow()) {
        performGlobalAction(GLOBAL_ACTION_HOME)
      } else {
        performGlobalAction(GLOBAL_ACTION_BACK)
      }
      returnToMathWake()

      delay(90L)
      if (!isLockdownActiveFast()) return@launch
      if (activeBlockedWindow) {
        performGlobalAction(GLOBAL_ACTION_BACK)
        if (shouldSendHomeNow()) {
          performGlobalAction(GLOBAL_ACTION_HOME)
        }
      }
      returnToMathWake()

      delay(180L)
      if (!isLockdownActiveFast() || !activeBlockedWindow) return@launch
      performGlobalAction(GLOBAL_ACTION_BACK)
      if (shouldSendHomeNow()) {
        performGlobalAction(GLOBAL_ACTION_HOME)
      }
      returnToMathWake()
    }
  }

  private fun isEffectivelyRingingFast(): Boolean =
    AlarmService.isStartingOrActive() ||
      AntiOversleepManager.isRingingFast(this) ||
      AntiOversleepV2Manager.isRingingFast(this)

  private fun shouldSendHomeNow(): Boolean =
    AntiOversleepSettingsBlocker.shouldSendHomeOnSettingsBlock(
      isServiceRinging = AlarmService.isStartingOrActive(),
      isV1Ringing = AntiOversleepManager.isRingingFast(this),
      isV2Ringing = AntiOversleepV2Manager.isRingingFast(this),
    )

  private fun isAntiOversleepLockedFast(): Boolean =
    AntiOversleepManager.isLockedFast(this) ||
      AntiOversleepV2Manager.isActiveFast(this)

  private fun isLockdownActiveFast(): Boolean =
    AlarmService.isStartingOrActive() || isAntiOversleepLockedFast()

  private fun returnToMathWake() {
    when (
      AntiOversleepSettingsBlocker.resolveReturnTarget(
        isServiceRinging = AlarmService.isAlarmActive,
        isV1Ringing = AntiOversleepManager.isRingingFast(this),
        isV2Ringing = AntiOversleepV2Manager.isRingingFast(this),
        isV1Locked = AntiOversleepManager.isLockedFast(this),
        isV2Active = AntiOversleepV2Manager.isActiveFast(this),
      )
    ) {
      AntiOversleepSettingsBlocker.LockdownReturnTarget.RECLAIM_ACTIVE_ALARM -> {
        AlarmService.notifyActivityPaused(this)
      }
      AntiOversleepSettingsBlocker.LockdownReturnTarget.RESUME_V1_RINGING -> {
        AntiOversleepManager.resumeRingingAlarm(this)
      }
      AntiOversleepSettingsBlocker.LockdownReturnTarget.RESUME_V2_RINGING -> {
        AntiOversleepV2Manager.resumeRingingAlarm(this)
      }
      AntiOversleepSettingsBlocker.LockdownReturnTarget.ANTI_OVERSLEEP_LOCK_SCREEN -> {
        launchAntiOversleepLockScreen()
      }
      AntiOversleepSettingsBlocker.LockdownReturnTarget.NONE -> Unit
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

  private fun closeNotificationShade() {
    val now = SystemClock.uptimeMillis()
    if (now - lastShadeActionAt < 100L) return
    lastShadeActionAt = now

    var handled = false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      handled = performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
    }
    if (!handled) {
      performGlobalAction(GLOBAL_ACTION_BACK)
    }

    // Second attempt in case the shade animation was still starting.
    // On Android 12+, retry GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE instead of sending a stray
    // GLOBAL_ACTION_BACK into ActiveAlarmActivity (which could interrupt the QR scanner).
    serviceScope.launch {
      delay(60L)
      if (AlarmService.isAlarmActive) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
          performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        } else {
          performGlobalAction(GLOBAL_ACTION_BACK)
        }
      }
    }
  }

  private fun closePowerMenu() {
    val now = SystemClock.uptimeMillis()
    if (now - lastPowerActionAt < POWER_ACTION_DEBOUNCE_MS) return
    lastPowerActionAt = now

    performGlobalAction(GLOBAL_ACTION_BACK)
    serviceScope.launch {
      val retryDelays = longArrayOf(35L, 50L, 70L, 95L, 130L)
      for (waitMs in retryDelays) {
        delay(waitMs)
        if (!isLockdownActiveFast() || !activePowerMenuBlock) return@launch
        performGlobalAction(GLOBAL_ACTION_BACK)
      }
    }
  }

  private fun isShadeClass(className: String): Boolean =
    className.contains("shade") ||
      className.contains("statusbar") ||
      className.contains("qspanel") ||
      className.contains("quicksettings") ||
      className.contains("notificationpanel")

  private fun isSystemUiPackage(packageName: CharSequence?): Boolean {
    val pkg = packageName?.toString()?.lowercase() ?: return false
    return pkg == "android" ||
      pkg == "com.android.systemui" ||
      pkg.contains("systemui") ||
      pkg == "com.miui.securitycenter" ||
      pkg.contains("globalactions") ||
      pkg.contains("powermenu") ||
      pkg.contains("poweroptions") ||
      pkg.contains("samsung.android.app.power")
  }

  companion object {
    @Volatile
    var isConnected: Boolean = false
      private set

    @Volatile
    private var activeInstance: PowerMenuBlockerAccessibilityService? = null

    @Volatile
    private var upperTouchShieldRequested: Boolean = false

    @Volatile
    private var upperTouchShieldSafeInteractiveTopPx: Int? = null

    /**
     * Synchronously raises the pre-armed full-screen shield from the in-process alarm activity
     * before System UI's AccessibilityEvent arrives.
     */
    fun triggerPreemptivePowerBlock(reason: PowerMenuPreemptReason) {
      val service = activeInstance ?: return
      service.serviceScope.launch {
        service.handlePreemptivePowerBlock(reason)
      }
    }

    /**
     * Notifies the service that ActiveAlarmActivity regained window focus so a transient
     * focus-loss preemptive shield can be lifted immediately without lingering.
     */
    fun notifyActivityFocusRegained() {
      val service = activeInstance ?: return
      service.serviceScope.launch {
        service.handleActivityFocusRegained()
      }
    }

    /**
     * Updates whether the transparent upper touch-absorbing overlay should be active on the
     * ringing alarm screen (math quiz, QR prompt, QR scanner, or dismiss confirmation).
     */
    fun setUpperTouchShieldState(active: Boolean, safeInteractiveTopPx: Int? = null) {
      upperTouchShieldRequested = active
      upperTouchShieldSafeInteractiveTopPx = if (active) safeInteractiveTopPx else null
      val service = activeInstance ?: return
      service.serviceScope.launch {
        service.syncUpperTouchShield()
      }
    }

    fun clearUpperTouchShield() {
      setUpperTouchShieldState(active = false, safeInteractiveTopPx = null)
    }

    private val SHIELD_BG_COLOR = Color.rgb(9, 13, 22) // Slate950 opaque
    private val SHIELD_SUBTITLE_COLOR = Color.rgb(148, 163, 184) // Slate400

    private const val SHIELD_PASS_THROUGH_FLAGS =
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

    private const val SHIELD_BLOCKING_FLAGS =
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

    private const val ACTIVE_POLL_INTERVAL_MS = 150L
    private const val IDLE_POLL_INTERVAL_MS = 250L
    private const val IDLE_DISABLE_CONFIRM_POLLS = 2
    private const val SETTINGS_BLOCK_DEBOUNCE_MS = 80L
    private const val SETTINGS_BLOCKER_DURATION_MS = 1_200L
    private const val SETTINGS_BLOCKER_MIN_HOLD_MS = 250L
    private const val POWER_ACTION_DEBOUNCE_MS = 80L
    private const val POWER_BLOCKER_DURATION_MS = 1_200L
    private const val POWER_BLOCKER_MIN_HOLD_MS = 450L
    private const val VOLUME_UP_PREEMPT_DURATION_MS = 1_100L
    private const val FOCUS_LOSS_PREEMPT_DURATION_MS = 900L
  }
}
