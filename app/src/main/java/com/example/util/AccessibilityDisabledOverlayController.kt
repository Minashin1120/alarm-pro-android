package com.example.util

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.example.R
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Native-view floating overlay card shown on screen unlock while MathWake's accessibility
 * service is disabled.
 *
 * Designed to minimize interference with whatever app is already open:
 * - Uses `FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCH_MODAL` so it never steals keyboard/IME focus
 *   and touches outside the card pass straight through to the underlying app.
 * - Anchored compactly near the top of the screen without dimming the background.
 * - Easily dismissible via the top-right `✕` button, the `閉じる` button, or swiping
 *   left / right / up on the card.
 * - Provides a one-tap shortcut directly into System Accessibility Settings.
 */
object AccessibilityDisabledOverlayController {

  private const val TAG = "AccessibilityOverlay"

  // App theme colors matching ui/theme/Color.kt
  private const val COLOR_SLATE_950 = 0xFF090D16.toInt()
  private const val COLOR_SLATE_900 = 0xFF0F172A.toInt()
  private const val COLOR_SLATE_800 = 0xFF1E293B.toInt()
  private const val COLOR_SLATE_700 = 0xFF334155.toInt()
  private const val COLOR_SLATE_400 = 0xFF94A3B8.toInt()
  private const val COLOR_SLATE_200 = 0xFFE2E8F0.toInt()
  private const val COLOR_SLATE_100 = 0xFFF1F5F9.toInt()
  private const val COLOR_AMBER = 0xFFF59E0B.toInt()

  private val mainHandler = Handler(Looper.getMainLooper())
  private var overlayView: View? = null
  private var overlayWindowManager: WindowManager? = null

  @Volatile
  var isShowing: Boolean = false
    private set

  fun canShowOverlay(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      Settings.canDrawOverlays(context.applicationContext)
    } else {
      true
    }
  }

  /**
   * Displays the non-intrusive floating dialog on the main thread.
   * Returns true if overlay permission is available and showing succeeded.
   */
  fun show(
    context: Context,
    ignoreKeyguardLockCheck: Boolean = false,
  ): Boolean {
    val appContext = context.applicationContext
    if (!canShowOverlay(appContext)) return false

    if (Looper.myLooper() == Looper.getMainLooper()) {
      return showOnMain(appContext, ignoreKeyguardLockCheck)
    }

    val success = AtomicBoolean(false)
    val latch = java.util.concurrent.CountDownLatch(1)
    mainHandler.post {
      try {
        success.set(showOnMain(appContext, ignoreKeyguardLockCheck))
      } finally {
        latch.countDown()
      }
    }
    return try {
      latch.await(500L, java.util.concurrent.TimeUnit.MILLISECONDS)
      success.get()
    } catch (_: InterruptedException) {
      false
    }
  }

  fun dismiss(context: Context? = null) {
    if (Looper.myLooper() != Looper.getMainLooper()) {
      mainHandler.post { dismissOnMain(context?.applicationContext) }
      return
    }
    dismissOnMain(context?.applicationContext)
  }

  private fun showOnMain(
    appContext: Context,
    ignoreKeyguardLockCheck: Boolean,
  ): Boolean {
    dismissOnMain(appContext)

    // Re-verify the device is interactive and unlocked; TYPE_APPLICATION_OVERLAY cannot appear
    // above the keyguard on Android 8+. When ACTION_USER_PRESENT has already fired and retries
    // have elapsed, ignoreKeyguardLockCheck guards against OEMs whose isKeyguardLocked lags.
    val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val km = appContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
    if (pm != null && !pm.isInteractive) {
      return false
    }
    if (!ignoreKeyguardLockCheck && km?.isKeyguardLocked == true) {
      return false
    }

    val uiContext = resolveOverlayContext(appContext)
    val windowManager = (uiContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
      ?: (appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
      ?: return false

    val density = uiContext.resources.displayMetrics.density
    fun dp(value: Int): Int = (value * density + 0.5f).toInt()
    fun dpF(value: Float): Float = value * density

    val cardBg = GradientDrawable().apply {
      shape = GradientDrawable.RECTANGLE
      cornerRadius = dpF(18f)
      setColor(COLOR_SLATE_900)
      setStroke(dp(2), COLOR_AMBER)
    }

    val cardView = LinearLayout(uiContext).apply {
      orientation = LinearLayout.VERTICAL
      background = cardBg
      setPadding(dp(16), dp(12), dp(14), dp(14))
      elevation = dpF(12f)
    }

    // Header row: warning badge + quick ✕ dismiss button
    val headerRow = LinearLayout(uiContext).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
    }

    val badgeView = TextView(uiContext).apply {
      text = "ユーザー補助が解除されています"
      setTextColor(COLOR_AMBER)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
      typeface = Typeface.DEFAULT_BOLD
      layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }

    val closeIconBg = GradientDrawable().apply {
      shape = GradientDrawable.OVAL
      setColor(COLOR_SLATE_800)
    }
    val closeIconButton = TextView(uiContext).apply {
      text = "✕"
      setTextColor(COLOR_SLATE_200)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
      typeface = Typeface.DEFAULT_BOLD
      gravity = Gravity.CENTER
      background = closeIconBg
      contentDescription = "閉じる"
      layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply {
        marginStart = dp(8)
      }
      setOnClickListener {
        dismissOnMain(appContext)
      }
    }

    headerRow.addView(badgeView)
    headerRow.addView(closeIconButton)
    cardView.addView(headerRow)

    // Concise message
    val messageView = TextView(uiContext).apply {
      text = "MathWakeのユーザー補助が無効になっています。脱出防止を有効にするため、設定からオンにしてください。"
      setTextColor(COLOR_SLATE_100)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
      setLineSpacing(dpF(2f), 1.0f)
      setPadding(0, dp(6), 0, dp(10))
    }
    cardView.addView(messageView)

    // Action row: [ あとで ]  [ ユーザー補助設定を開く ]
    val actionRow = LinearLayout(uiContext).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
    }

    val dismissBtnBg = GradientDrawable().apply {
      shape = GradientDrawable.RECTANGLE
      cornerRadius = dpF(12f)
      setColor(COLOR_SLATE_800)
      setStroke(dp(1), COLOR_SLATE_700)
    }
    val dismissButton = Button(uiContext).apply {
      text = "あとで"
      setTextColor(COLOR_SLATE_200)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
      typeface = Typeface.DEFAULT_BOLD
      isAllCaps = false
      background = dismissBtnBg
      stateListAnimator = null
      minHeight = 0
      minimumHeight = 0
      setPadding(dp(14), 0, dp(14), 0)
      layoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT,
        dp(40),
      ).apply {
        marginEnd = dp(8)
      }
      setOnClickListener {
        dismissOnMain(appContext)
      }
    }

    val openSettingsBtnBg = GradientDrawable().apply {
      shape = GradientDrawable.RECTANGLE
      cornerRadius = dpF(12f)
      setColor(COLOR_AMBER)
    }
    val openSettingsButton = Button(uiContext).apply {
      text = "ユーザー補助設定を開く"
      setTextColor(COLOR_SLATE_950)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
      typeface = Typeface.DEFAULT_BOLD
      isAllCaps = false
      background = openSettingsBtnBg
      stateListAnimator = null
      minHeight = 0
      minimumHeight = 0
      setPadding(dp(12), 0, dp(12), 0)
      layoutParams = LinearLayout.LayoutParams(
        0,
        dp(40),
        1f,
      )
      setOnClickListener {
        dismissOnMain(appContext)
        PermissionManager.requestAccessibilityPermission(appContext)
      }
    }

    actionRow.addView(dismissButton)
    actionRow.addView(openSettingsButton)
    cardView.addView(actionRow)

    // Subtle hint for swipe dismiss
    val hintView = TextView(uiContext).apply {
      text = "左右または上にスワイプで簡単に閉じられます"
      setTextColor(COLOR_SLATE_400)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
      gravity = Gravity.CENTER
      setPadding(0, dp(6), 0, 0)
    }
    cardView.addView(hintView)

    // Wrapper FrameLayout supports smooth swipe-to-dismiss without clipping shadows or stealing
    // button taps unless the finger actually moves past touchSlop.
    val touchSlop = ViewConfiguration.get(uiContext).scaledTouchSlop
    val horizontalDismissThreshold = dpF(72f)
    val upwardDismissThreshold = dpF(44f)

    val rootContainer = object : FrameLayout(uiContext) {
      private var downRawX = 0f
      private var downRawY = 0f
      private var isDragging = false

      override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
          MotionEvent.ACTION_DOWN -> {
            downRawX = ev.rawX
            downRawY = ev.rawY
            isDragging = false
          }
          MotionEvent.ACTION_MOVE -> {
            val dx = ev.rawX - downRawX
            val dy = ev.rawY - downRawY
            if (abs(dx) > touchSlop || dy < -touchSlop) {
              isDragging = true
              return true
            }
          }
        }
        return false
      }

      override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
          MotionEvent.ACTION_DOWN -> {
            downRawX = ev.rawX
            downRawY = ev.rawY
            return true
          }
          MotionEvent.ACTION_MOVE -> {
            val dx = ev.rawX - downRawX
            val dy = ev.rawY - downRawY
            if (!isDragging && (abs(dx) > touchSlop || dy < -touchSlop)) {
              isDragging = true
            }
            if (isDragging) {
              if (abs(dx) >= abs(dy)) {
                cardView.translationX = dx
                cardView.translationY = 0f
                val progress = (abs(dx) / (horizontalDismissThreshold * 2f)).coerceIn(0f, 0.7f)
                cardView.alpha = 1f - progress
              } else if (dy < 0f) {
                cardView.translationX = 0f
                cardView.translationY = dy
                val progress = (abs(dy) / (upwardDismissThreshold * 2f)).coerceIn(0f, 0.7f)
                cardView.alpha = 1f - progress
              }
            }
            return true
          }
          MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            if (isDragging) {
              val dx = cardView.translationX
              val dy = cardView.translationY
              if (abs(dx) >= horizontalDismissThreshold || dy <= -upwardDismissThreshold) {
                dismissOnMain(appContext)
              } else {
                cardView.animate()
                  .translationX(0f)
                  .translationY(0f)
                  .alpha(1f)
                  .setDuration(150L)
                  .start()
              }
              isDragging = false
              return true
            }
          }
        }
        return super.onTouchEvent(ev)
      }
    }.apply {
      setBackgroundColor(Color.TRANSPARENT)
      addView(
        cardView,
        FrameLayout.LayoutParams(
          FrameLayout.LayoutParams.MATCH_PARENT,
          FrameLayout.LayoutParams.WRAP_CONTENT,
        ),
      )
    }

    val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
      @Suppress("DEPRECATION")
      WindowManager.LayoutParams.TYPE_PHONE
    }

    val screenWidth = appContext.resources.displayMetrics.widthPixels
    val desiredWidth = (screenWidth - dp(24)).coerceAtMost(dp(440))
    val statusBarHeight = statusBarHeightPx(appContext)

    val params = WindowManager.LayoutParams(
      desiredWidth,
      WindowManager.LayoutParams.WRAP_CONTENT,
      overlayType,
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
      PixelFormat.TRANSLUCENT,
    ).apply {
      gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
      y = statusBarHeight + dp(10)
    }

    return try {
      windowManager.addView(rootContainer, params)
      overlayView = rootContainer
      overlayWindowManager = windowManager
      isShowing = true
      true
    } catch (e: Exception) {
      Log.w(TAG, "Failed to show accessibility disabled overlay via primary WindowManager", e)
      // Fallback to ApplicationContext's WindowManager if WindowContext failed on an OEM ROM.
      val fallbackWm = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
      if (fallbackWm != null && fallbackWm !== windowManager) {
        try {
          fallbackWm.addView(rootContainer, params)
          overlayView = rootContainer
          overlayWindowManager = fallbackWm
          isShowing = true
          return true
        } catch (fallbackError: Exception) {
          Log.w(TAG, "Fallback WindowManager.addView also failed", fallbackError)
        }
      }
      overlayView = null
      overlayWindowManager = null
      isShowing = false
      false
    }
  }

  private fun resolveOverlayContext(appContext: Context): Context {
    val base = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      try {
        val dm = appContext.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        if (display != null) {
          appContext.createDisplayContext(display)
            .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        } else {
          appContext
        }
      } catch (_: Throwable) {
        appContext
      }
    } else {
      appContext
    }
    return ContextThemeWrapper(base, R.style.Theme_MyApplication)
  }

  private fun dismissOnMain(appContext: Context?) {
    val view = overlayView ?: run {
      overlayWindowManager = null
      isShowing = false
      return
    }
    val wm = overlayWindowManager
      ?: ((appContext ?: view.context).getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
    overlayView = null
    overlayWindowManager = null
    isShowing = false
    try {
      wm?.removeView(view)
    } catch (_: Exception) {
    }
  }

  private fun statusBarHeightPx(context: Context): Int {
    val res = context.resources
    val id = res.getIdentifier("status_bar_height", "dimen", "android")
    return if (id > 0) {
      res.getDimensionPixelSize(id)
    } else {
      (24 * res.displayMetrics.density).toInt()
    }
  }
}
