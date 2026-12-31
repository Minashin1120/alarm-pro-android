package com.example.alarm

import kotlin.math.roundToInt

/**
 * Reason for a preemptive (in-process) power-menu shield trigger before an AccessibilityEvent
 * arrives from System UI.
 */
enum class PowerMenuPreemptReason {
  /**
   * Volume-Up pressed while ringing in fixed-volume mode (e.g. Pixel's Power + Volume-Up combo).
   * Raises the full-screen shield immediately without sending GLOBAL_ACTION_BACK so an accidental
   * volume press does not close the in-app QR scanner.
   */
  VOLUME_UP_COMBO,

  /**
   * ActiveAlarmActivity lost window focus while ringing (e.g. GlobalActionsDialog opened).
   * Raises the full-screen shield immediately and fires GLOBAL_ACTION_BACK to dismiss the dialog.
   */
  WINDOW_FOCUS_LOSS,
}

/**
 * Pure decision logic for preemptive power-menu blocking and the ringing-screen upper touch
 * shield. Kept Android-free so every edge case can be verified in JVM unit tests.
 */
object PowerMenuPreemptionPolicy {

  /** Default cap when no measured interactive-button top coordinate is provided (e.g. QR camera). */
  const val MAX_UPPER_SHIELD_HEIGHT_RATIO_DEFAULT = 0.62f

  /** Higher cap allowed when the topmost interactive control's Y coordinate is measured directly. */
  const val MAX_UPPER_SHIELD_HEIGHT_RATIO_MEASURED = 0.72f

  /** Minimum vertical clearance kept above the topmost interactive button on the alarm screen. */
  const val INTERACTIVE_CLEARANCE_DP = 12f

  /** Minimum height below which adding a separate upper shield adds no value over the top bar shield. */
  const val MIN_USEFUL_SHIELD_HEIGHT_DP = 80f

  fun shouldTriggerVolumeUpPreempt(
    isRinging: Boolean,
    useDeviceVolume: Boolean,
    isDismissed: Boolean,
    isRequestingCameraPermission: Boolean,
    isDeviceOwner: Boolean,
  ): Boolean {
    return isRinging &&
      !useDeviceVolume &&
      !isDismissed &&
      !isRequestingCameraPermission &&
      !isDeviceOwner
  }

  fun shouldTriggerFocusLossPreempt(
    isRinging: Boolean,
    isDismissed: Boolean,
    isRequestingCameraPermission: Boolean,
    isDeviceOwner: Boolean,
  ): Boolean {
    return isRinging &&
      !isDismissed &&
      !isRequestingCameraPermission &&
      !isDeviceOwner
  }

  fun shouldSendBackOnPreempt(reason: PowerMenuPreemptReason): Boolean {
    return reason == PowerMenuPreemptReason.WINDOW_FOCUS_LOSS
  }

  fun shouldEnableUpperTouchShield(
    isRinging: Boolean,
    isAlarmScreenActive: Boolean,
    isRequestingCameraPermission: Boolean,
    isDeviceOwner: Boolean,
  ): Boolean {
    return isRinging &&
      isAlarmScreenActive &&
      !isRequestingCameraPermission &&
      !isDeviceOwner
  }

  /**
   * Computes the pixel height of the transparent upper touch-absorbing overlay shown across all
   * ringing screens (math quiz, QR prompt, QR scanner, and dismiss confirmation). Never overlaps
   * [safeInteractiveTopPx] (minus [INTERACTIVE_CLEARANCE_DP]) so the user can always tap answer
   * options and action buttons even on small displays or large font scales.
   *
   * Returns 0 when no safe height above the interactive controls is available.
   */
  fun computeUpperTouchShieldHeightPx(
    screenHeightPx: Int,
    safeInteractiveTopPx: Int?,
    density: Float,
  ): Int {
    if (screenHeightPx <= 0 || density <= 0f) return 0
    val clearancePx = (INTERACTIVE_CLEARANCE_DP * density).roundToInt()
    val bounded = if (safeInteractiveTopPx != null && safeInteractiveTopPx > 0) {
      val maxMeasuredHeight = (screenHeightPx * MAX_UPPER_SHIELD_HEIGHT_RATIO_MEASURED).roundToInt()
      minOf(maxMeasuredHeight, (safeInteractiveTopPx - clearancePx).coerceAtLeast(0))
    } else {
      (screenHeightPx * MAX_UPPER_SHIELD_HEIGHT_RATIO_DEFAULT).roundToInt()
    }
    val minUsefulPx = (MIN_USEFUL_SHIELD_HEIGHT_DP * density).roundToInt()
    return if (bounded >= minUsefulPx) bounded else 0
  }
}
