package com.example.util

import android.app.KeyguardManager
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Floating overlay card shown by Anti-Oversleep v2 when the device is unlocked and interactive
 * (not on the lock screen), so the user can confirm they are awake without being pulled out of
 * the app they are currently using.
 *
 * Uses native Android views instead of ComposeView so it runs reliably from a Service or
 * BroadcastReceiver context without needing a LifecycleOwner.
 */
object WakeCheckOverlayController {

  private const val TAG = "WakeCheckOverlay"
  private const val TICK_INTERVAL_MS = 100L

  // App theme colors matching ui/theme/Color.kt
  private const val COLOR_SLATE_950 = 0xFF090D16.toInt()
  private const val COLOR_SLATE_900 = 0xFF0F172A.toInt()
  private const val COLOR_SLATE_800 = 0xFF1E293B.toInt()
  private const val COLOR_SLATE_400 = 0xFF94A3B8.toInt()
  private const val COLOR_SLATE_200 = 0xFFE2E8F0.toInt()
  private const val COLOR_SLATE_100 = 0xFFF1F5F9.toInt()
  private const val COLOR_TEAL_V2 = 0xFF14B8A6.toInt()
  private const val COLOR_INDIGO_DOZE = 0xFF818CF8.toInt()
  private const val COLOR_AMBER = 0xFFF59E0B.toInt()
  private const val COLOR_CRIMSON = 0xFFEF4444.toInt()
  private const val COLOR_EMERALD = 0xFF10B981.toInt()

  private val mainHandler = Handler(Looper.getMainLooper())
  private var overlayView: View? = null
  private var tickRunnable: Runnable? = null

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
   * Displays the floating wake-check overlay on the main thread.
   * Returns true if overlay permission is available and showing was initiated.
   */
  fun show(
    context: Context,
    session: AntiOversleepV2Session,
    isTest: Boolean,
  ): Boolean {
    val appContext = context.applicationContext
    if (!canShowOverlay(appContext)) return false

    if (Looper.myLooper() == Looper.getMainLooper()) {
      return showOnMain(appContext, session, isTest)
    }

    val success = AtomicBoolean(false)
    val latch = java.util.concurrent.CountDownLatch(1)
    mainHandler.post {
      try {
        success.set(showOnMain(appContext, session, isTest))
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
    session: AntiOversleepV2Session,
    isTest: Boolean,
  ): Boolean {
    dismissOnMain(appContext)

    // Re-verify the device did not lock / turn off before this runnable executed on Main;
    // TYPE_APPLICATION_OVERLAY is hidden behind the lock screen on Android 8+.
    val pm = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val km = appContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
    if ((pm != null && !pm.isInteractive) || km?.isKeyguardLocked == true) {
      return false
    }

    val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
      ?: return false

    val density = appContext.resources.displayMetrics.density
    fun dp(value: Int): Int = (value * density + 0.5f).toInt()
    fun dpF(value: Float): Float = value * density

    var resolved = false
    val mode = session.mode
    val primaryColor = if (session.isAntiDoze) COLOR_INDIGO_DOZE else COLOR_TEAL_V2
    val confirmSeconds = session.confirmSeconds.coerceAtLeast(1)
    val totalMs = confirmSeconds * 1_000L
    val deadlineAtMillis = session.confirmDeadlineAtMillis.let {
      if (it > 0L) it else System.currentTimeMillis() + totalMs
    }

    val cardBg = GradientDrawable().apply {
      shape = GradientDrawable.RECTANGLE
      cornerRadius = dpF(20f)
      setColor(COLOR_SLATE_900)
      setStroke(dp(2), primaryColor)
    }

    val rootContainer = LinearLayout(appContext).apply {
      orientation = LinearLayout.VERTICAL
      background = cardBg
      setPadding(dp(18), dp(14), dp(18), dp(16))
      elevation = dpF(16f)
    }

    // Header row: status pill + countdown badge
    val headerRow = LinearLayout(appContext).apply {
      orientation = LinearLayout.HORIZONTAL
      gravity = Gravity.CENTER_VERTICAL
    }

    val badgeView = TextView(appContext).apply {
      text = if (isTest) mode.testBadge else mode.warningBadge
      setTextColor(primaryColor)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
      typeface = Typeface.DEFAULT_BOLD
      layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }

    val countdownText = TextView(appContext).apply {
      text = "あと ${confirmSeconds} 秒"
      setTextColor(COLOR_SLATE_100)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
      typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }

    headerRow.addView(badgeView)
    headerRow.addView(countdownText)
    rootContainer.addView(headerRow)

    // Title
    val titleView = TextView(appContext).apply {
      text = mode.warningTitle
      setTextColor(COLOR_SLATE_100)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, if (session.isAntiDoze) 19f else 22f)
      typeface = Typeface.DEFAULT_BOLD
      setPadding(0, dp(6), 0, dp(2))
    }
    rootContainer.addView(titleView)

    // Message
    val messageView = TextView(appContext).apply {
      text = mode.warningBody
      setTextColor(COLOR_SLATE_200)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
      setPadding(0, 0, 0, dp(10))
    }
    rootContainer.addView(messageView)

    // Progress bar
    val progressTrack = GradientDrawable().apply {
      shape = GradientDrawable.RECTANGLE
      cornerRadius = dpF(4f)
      setColor(COLOR_SLATE_800)
    }
    val progressFill = GradientDrawable().apply {
      shape = GradientDrawable.RECTANGLE
      cornerRadius = dpF(4f)
      setColor(primaryColor)
    }
    val progressBar = ProgressBar(appContext, null, android.R.attr.progressBarStyleHorizontal).apply {
      max = 1000
      progress = 1000
      progressDrawable = LayerDrawable(
        arrayOf(
          progressTrack,
          ClipDrawable(progressFill, Gravity.START, ClipDrawable.HORIZONTAL),
        )
      )
      layoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        dp(6),
      ).apply {
        bottomMargin = dp(12)
      }
    }
    rootContainer.addView(progressBar)

    // Confirm button
    val buttonBg = GradientDrawable().apply {
      shape = GradientDrawable.RECTANGLE
      cornerRadius = dpF(14f)
      setColor(COLOR_EMERALD)
    }
    val confirmButton = Button(appContext).apply {
      text = mode.confirmButtonLabel
      setTextColor(COLOR_SLATE_950)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
      typeface = Typeface.DEFAULT_BOLD
      isAllCaps = false
      background = buttonBg
      stateListAnimator = null
      layoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        dp(50),
      )
      setOnClickListener {
        if (resolved) return@setOnClickListener
        resolved = true
        dismissOnMain(appContext)
        if (isTest) {
          AntiOversleepV2Manager.cancelWakeCheckNotification(appContext)
          Toast.makeText(appContext, mode.testCompleteToast, Toast.LENGTH_SHORT).show()
        } else {
          when (AntiOversleepV2Manager.confirmAwakeDetailed(appContext, session.sessionId)) {
            is AntiOversleepV2Manager.WakeCheckConfirmResult.Confirmed -> {
              Toast.makeText(appContext, mode.confirmedToast, Toast.LENGTH_SHORT).show()
            }
            AntiOversleepV2Manager.WakeCheckConfirmResult.Completed -> {
              Toast.makeText(appContext, mode.completedToast, Toast.LENGTH_SHORT).show()
            }
            AntiOversleepV2Manager.WakeCheckConfirmResult.AlreadyExpiredOrInactive -> Unit
          }
        }
      }
    }
    rootContainer.addView(confirmButton)

    // Sub-label
    val subLabel = TextView(appContext).apply {
      text = "対象: ${session.label.ifBlank { "アラーム" }}"
      setTextColor(COLOR_SLATE_400)
      setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
      gravity = Gravity.CENTER
      setPadding(0, dp(8), 0, 0)
    }
    rootContainer.addView(subLabel)

    val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
      @Suppress("DEPRECATION")
      WindowManager.LayoutParams.TYPE_PHONE
    }

    val screenWidth = appContext.resources.displayMetrics.widthPixels
    val desiredWidth = (screenWidth - dp(24)).coerceAtMost(dp(460))
    val statusBarHeight = statusBarHeightPx(appContext)

    val params = WindowManager.LayoutParams(
      desiredWidth,
      WindowManager.LayoutParams.WRAP_CONTENT,
      overlayType,
      WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
        WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
      PixelFormat.TRANSLUCENT,
    ).apply {
      gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
      y = statusBarHeight + dp(12)
    }

    return try {
      windowManager.addView(rootContainer, params)
      overlayView = rootContainer
      isShowing = true

      val runnable = object : Runnable {
        override fun run() {
          if (resolved || overlayView !== rootContainer) return
          val remainingMs = (deadlineAtMillis - System.currentTimeMillis()).coerceAtLeast(0L)
          if (remainingMs <= 0L) {
            resolved = true
            dismissOnMain(appContext)
            if (isTest) {
              AntiOversleepV2Manager.cancelWakeCheckNotification(appContext)
              AntiOversleepV2Manager.launchTestReAlarmFromSession(appContext, session)
            } else {
              AntiOversleepV2Manager.triggerReAlarmNow(appContext, session.sessionId)
            }
            return
          }

          val remainingSec = ((remainingMs + 999L) / 1_000L).toInt().coerceAtLeast(0)
          val ratio = (remainingMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
          val accentColor = when {
            remainingSec <= 10 -> COLOR_CRIMSON
            remainingSec <= confirmSeconds / 2 -> COLOR_AMBER
            else -> primaryColor
          }

          countdownText.text = "あと ${remainingSec} 秒"
          countdownText.setTextColor(if (remainingSec <= 10) COLOR_CRIMSON else COLOR_SLATE_100)
          badgeView.setTextColor(accentColor)
          cardBg.setStroke(dp(2), accentColor)
          progressFill.setColor(accentColor)
          progressBar.progress = (ratio * 1000f).toInt().coerceIn(0, 1000)

          mainHandler.postDelayed(this, TICK_INTERVAL_MS)
        }
      }
      tickRunnable = runnable
      mainHandler.post(runnable)
      true
    } catch (e: Exception) {
      Log.w(TAG, "Failed to show wake-check overlay", e)
      overlayView = null
      isShowing = false
      false
    }
  }

  private fun dismissOnMain(appContext: Context?) {
    tickRunnable?.let { mainHandler.removeCallbacks(it) }
    tickRunnable = null
    val view = overlayView ?: run {
      isShowing = false
      return
    }
    overlayView = null
    isShowing = false
    try {
      val wm = (appContext ?: view.context).getSystemService(Context.WINDOW_SERVICE) as? WindowManager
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
