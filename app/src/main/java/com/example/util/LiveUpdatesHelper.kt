package com.example.util

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat

/**
 * Helper for Android 16 (API 36+) Live Updates (promoted ongoing notifications).
 *
 * On Android 15 and earlier, all calls degrade gracefully to standard ongoing notifications
 * without throwing or changing required permission checks.
 */
object LiveUpdatesHelper {

  const val ANDROID_16_API_LEVEL = 36
  private const val PROGRESS_MAX = 100
  private const val COLOR_COMPLETED = 0xFFF59E0B.toInt() // AmberPrimary
  private const val COLOR_REMAINING = 0xFF334155.toInt() // Slate700
  private const val COLOR_ALERT = 0xFFEF4444.toInt() // CrimsonAlarm

  /** True when running on Android 16 (API 36) or later. */
  fun isSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = sdkInt >= ANDROID_16_API_LEVEL

  /**
   * True when the OS allows this app to post promoted ongoing notifications (Live Updates).
   * Always false below Android 16.
   */
  fun canPostPromotedNotifications(context: Context): Boolean {
    if (!isSupported()) return false
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
      ?: return false
    return try {
      manager.canPostPromotedNotifications()
    } catch (_: Exception) {
      false
    }
  }

  /**
   * Opens the system Live Updates (promoted notifications) setting for this app on Android 16+,
   * falling back to standard app notification settings if unavailable.
   */
  fun openLiveUpdatesSettings(context: Context) {
    if (isSupported()) {
      val intent = Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      }
      try {
        context.startActivity(intent)
        return
      } catch (_: Exception) {
        // Fallback below
      }
    }
    PermissionManager.openAppNotificationSettings(context)
  }

  /**
   * Computes elapsed progress in `0..100` for a time-bounded window.
   */
  fun computeTimeProgress(
    startedAtMillis: Long,
    endsAtMillis: Long,
    nowMillis: Long,
  ): Int {
    val total = endsAtMillis - startedAtMillis
    if (total <= 0L) return PROGRESS_MAX
    val elapsed = (nowMillis - startedAtMillis).coerceIn(0L, total)
    return ((elapsed * PROGRESS_MAX) / total).toInt().coerceIn(0, PROGRESS_MAX)
  }

  /**
   * Computes completed step progress in `0..100` for a repeatable anti-oversleep sequence.
   */
  fun computeStepProgress(completedSteps: Int, totalSteps: Int): Int {
    if (totalSteps <= 0) return PROGRESS_MAX
    val clampedCompleted = completedSteps.coerceIn(0, totalSteps)
    return ((clampedCompleted * PROGRESS_MAX) / totalSteps).coerceIn(0, PROGRESS_MAX)
  }

  /**
   * Formats a compact status-bar chip string for remaining duration (kept <= 6 chars so Android 16
   * displays it cleanly inside the Live Update chip without truncation).
   */
  fun formatChipRemaining(remainingMillis: Long): String {
    val totalSeconds = (remainingMillis.coerceAtLeast(0L) + 999L) / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return if (minutes >= 60L) {
      val hours = minutes / 60L
      val remMin = minutes % 60L
      String.format("%dh%02dm", hours, remMin)
    } else {
      String.format("%d:%02d", minutes, seconds)
    }
  }

  /**
   * Formats a compact status-bar chip string for ringing alarms.
   */
  fun formatAlarmChipText(
    antiOversleepSessionId: Long,
    antiOversleepStep: Int,
    antiOversleepTotal: Int,
    v2SessionId: Long,
    v2RetriggerCount: Int,
    monitorMode: ActivityMonitorMode = ActivityMonitorMode.ANTI_OVERSLEEP_V2,
  ): String {
    return when {
      v2SessionId > 0L -> "${monitorMode.alarmChipPrefix}${v2RetriggerCount.coerceAtLeast(1)}"
      antiOversleepSessionId > 0L && antiOversleepStep > 0 && antiOversleepTotal > 0 ->
        "${antiOversleepStep}/${antiOversleepTotal}"
      else -> "鳴動中"
    }
  }

  /**
   * Returns true when a live OS countdown chronometer should drive the Live Update chip
   * instead of a static text label.
   */
  fun shouldUseCountdownChronometer(
    targetWhenMillis: Long?,
    useCountdownChronometer: Boolean,
    nowMillis: Long = System.currentTimeMillis(),
  ): Boolean {
    return useCountdownChronometer && targetWhenMillis != null && targetWhenMillis > nowMillis
  }

  /**
   * Resolves the `shortCriticalText` value passed to Android 16 Live Updates.
   *
   * Android 16 ranks non-null `shortCriticalText` ABOVE `setWhen` + `setUsesChronometer`, so
   * passing a static label suppresses the OS's real-time countdown chip. When a countdown
   * chronometer is active for a future target timestamp, this returns `null` so System UI renders
   * the live ticking timer directly without requiring repeated `notify()` calls.
   */
  fun resolveChipShortCriticalText(
    shortCriticalText: String?,
    targetWhenMillis: Long?,
    useCountdownChronometer: Boolean,
    nowMillis: Long = System.currentTimeMillis(),
  ): String? {
    return if (shouldUseCountdownChronometer(targetWhenMillis, useCountdownChronometer, nowMillis)) {
      null
    } else {
      shortCriticalText
    }
  }

  /**
   * Configures a [NotificationCompat.Builder] to qualify as an Android 16 Live Update
   * while remaining completely safe on older Android versions.
   *
   * When [useCountdownChronometer] is true and [targetWhenMillis] is in the future,
   * `shortCriticalText` is intentionally cleared to `null` so the OS displays a real-time
   * ticking countdown in the status-bar chip instead of static text.
   */
  fun applyPromotedOngoing(
    builder: NotificationCompat.Builder,
    shortCriticalText: String? = null,
    targetWhenMillis: Long? = null,
    useCountdownChronometer: Boolean = false,
    onlyAlertOnce: Boolean = false,
    nowMillis: Long = System.currentTimeMillis(),
  ): NotificationCompat.Builder {
    val useChronometer = shouldUseCountdownChronometer(
      targetWhenMillis = targetWhenMillis,
      useCountdownChronometer = useCountdownChronometer,
      nowMillis = nowMillis,
    )
    val effectiveShortText = resolveChipShortCriticalText(
      shortCriticalText = shortCriticalText,
      targetWhenMillis = targetWhenMillis,
      useCountdownChronometer = useCountdownChronometer,
      nowMillis = nowMillis,
    )

    builder
      .setOngoing(true)
      .setColorized(false)

    try {
      builder
        .setRequestPromotedOngoing(true)
        .setShortCriticalText(effectiveShortText)
    } catch (_: Throwable) {
      // Degrade gracefully to a standard ongoing notification if promoted APIs fail on an OEM ROM.
    }

    if (onlyAlertOnce) {
      builder.setOnlyAlertOnce(true)
    }

    if (targetWhenMillis != null && targetWhenMillis > 0L) {
      try {
        builder
          .setWhen(targetWhenMillis)
          .setShowWhen(true)
        if (useChronometer) {
          builder
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
        }
      } catch (_: Throwable) {
      }
    }

    return builder
  }

  /**
   * Applies a clean [NotificationCompat.ProgressStyle] bar for ongoing tracking notifications.
   *
   * @param progress Value in `0..100`
   * @param segmentCount Optional number of discrete segments (e.g., total anti-oversleep repeats).
   * @param isAlertState When true, highlights the track with crimson alarm color.
   */
  fun applyProgressStyle(
    builder: NotificationCompat.Builder,
    progress: Int,
    segmentCount: Int = 1,
    isAlertState: Boolean = false,
  ): NotificationCompat.Builder {
    if (!isSupported()) return builder
    val clampedProgress = progress.coerceIn(0, PROGRESS_MAX)
    val safeSegments = segmentCount.coerceIn(1, 10)
    val baseLength = PROGRESS_MAX / safeSegments
    val remainder = PROGRESS_MAX % safeSegments
    val activeColor = if (isAlertState) COLOR_ALERT else COLOR_COMPLETED

    try {
      val segments = List(safeSegments) { index ->
        val length = baseLength + if (index == safeSegments - 1) remainder else 0
        NotificationCompat.ProgressStyle.Segment(length).setColor(
          if (isAlertState) activeColor else COLOR_REMAINING
        )
      }

      val style = NotificationCompat.ProgressStyle()
        .setProgress(clampedProgress)
        .setProgressSegments(segments)
        .setStyledByProgress(true)

      builder.setStyle(style)
    } catch (_: Throwable) {
      // Degrade gracefully without ProgressStyle if unavailable on this build.
    }
    return builder
  }
}
