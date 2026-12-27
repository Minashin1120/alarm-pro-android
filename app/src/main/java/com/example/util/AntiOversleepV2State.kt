package com.example.util

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

/**
 * Shared monitoring mode used by the physical + software inactivity detector.
 *
 * - [ANTI_OVERSLEEP_V2]: Starts after an alarm is dismissed to prevent falling back asleep.
 * - [ANTI_DOZE]: Starts standalone (scheduled or manual) without an initial alarm and rings
 *   only when inactivity is detected and the warning goes unconfirmed.
 */
enum class ActivityMonitorMode(
  val displayName: String,
  val monitorChannelTitle: String,
  val wakeCheckChannelTitle: String,
  val warningTitle: String,
  val warningBody: String,
  val warningBadge: String,
  val testBadge: String,
  val confirmButtonLabel: String,
  val confirmedToast: String,
  val completedToast: String,
  val retriggerReasonShort: String,
  val alarmLabelSuffix: String,
  val alarmChipPrefix: String,
  val statusDescription: String,
  val settingsBlockedMessage: String,
  val testCompleteToast: String,
  val testAlarmButtonLabel: String,
  val testAlarmStartToast: String,
) {
  ANTI_OVERSLEEP_V2(
    displayName = "二度寝対策v2",
    monitorChannelTitle = "二度寝対策v2 操作監視",
    wakeCheckChannelTitle = "二度寝対策v2 起床確認",
    warningTitle = "起きてますか？",
    warningBody = "画面をご確認して操作しない場合、再度アラームがなります。",
    warningBadge = "二度寝対策v2・無操作検知",
    testBadge = "二度寝対策v2・確認テスト",
    confirmButtonLabel = "起きています（確認）",
    confirmedToast = "起床を確認しました（操作監視を継続します）",
    completedToast = "二度寝対策v2の監視が完了しました！",
    retriggerReasonShort = "起床確認の応答がなかったため再鳴動",
    alarmLabelSuffix = "未確認による再鳴動",
    alarmChipPrefix = "再鳴動",
    statusDescription = "物理的な動きと画面操作の両方を監視しています。\n監視が完了するまでアラーム設定の変更・削除はロックされます。",
    settingsBlockedMessage = "二度寝対策v2監視中のため、設定アプリ・ユーザー補助変更・アンインストール画面をブロックしました。",
    testCompleteToast = "起床確認テストをクリアしました！",
    testAlarmButtonLabel = "5秒後にv2「起きてますか？」テスト",
    testAlarmStartToast = "📳 5秒後に「起きてますか？」警告が出ます！画面をロックしてお待ちください",
  ),
  ANTI_DOZE(
    displayName = "寝落ち対策",
    monitorChannelTitle = "寝落ち対策 操作監視",
    wakeCheckChannelTitle = "寝落ち対策 確認",
    warningTitle = "寝落ちしていませんか？",
    warningBody = "操作を確認できない場合、アラームが鳴ります。",
    warningBadge = "寝落ち対策・無操作検知",
    testBadge = "寝落ち対策・確認テスト",
    confirmButtonLabel = "起きています",
    confirmedToast = "確認しました（寝落ち対策を継続します）",
    completedToast = "寝落ち対策の監視が完了しました！",
    retriggerReasonShort = "寝落ち確認に応答がなかったためアラーム鳴動",
    alarmLabelSuffix = "寝落ち検知による鳴動",
    alarmChipPrefix = "寝落ち",
    statusDescription = "スマホの物理的な動きと画面操作を監視しています。\n操作が途絶えると警告後にアラームが鳴り、監視完了まで設定変更はロックされます。",
    settingsBlockedMessage = "寝落ち対策監視中のため、設定アプリ・ユーザー補助変更・アンインストール画面をブロックしました。",
    testCompleteToast = "寝落ち確認テストをクリアしました！",
    testAlarmButtonLabel = "5秒後に「寝落ちしていませんか？」テスト",
    testAlarmStartToast = "📳 5秒後に「寝落ちしていませんか？」警告が出ます！画面をロックしてお待ちください",
  );

  val warningMessage: String
    get() = "$warningTitle$warningBody"

  companion object {
    fun fromName(raw: String?): ActivityMonitorMode {
      return values().firstOrNull { it.name == raw } ?: ANTI_OVERSLEEP_V2
    }
  }
}

/**
 * Lifecycle phase of an active Anti-Oversleep v2 session.
 *
 * - [MONITORING]: Monitoring combined physical motion and software interaction.
 * - [WAKE_CHECK_PENDING]: No combined human operation was detected for [AntiOversleepV2Session.inactivityMinutes];
 *   a lock-screen warning with a single buzz vibration is shown and awaits confirmation.
 * - [RETRIGGER_RINGING]: The confirmation button was not tapped in time; the full alarm is ringing.
 */
enum class AntiOversleepV2Phase {
  MONITORING,
  WAKE_CHECK_PENDING,
  RETRIGGER_RINGING,
}

/**
 * Persistent snapshot of an active Anti-Oversleep v2 monitoring session.
 */
data class AntiOversleepV2Session(
  val sessionId: Long,
  val sourceAlarmId: Long,
  val label: String,
  val difficulty: String,
  val requiredCorrectCount: Int,
  val useDeviceVolume: Boolean,
  val volumePercent: Int,
  val vibrate: Boolean,
  val qrRequired: Boolean,
  val inactivityMinutes: Int,
  val confirmSeconds: Int,
  val monitorMinutes: Int,
  val phase: AntiOversleepV2Phase,
  val startedAtMillis: Long,
  val monitorEndsAtMillis: Long,
  val lastPhysicalActivityAtMillis: Long,
  val lastSoftwareActivityAtMillis: Long,
  val lastVerifiedActivityAtMillis: Long,
  val confirmDeadlineAtMillis: Long = 0L,
  val wakeCheckCount: Int = 0,
  val confirmedCheckCount: Int = 0,
  val retriggerCount: Int = 0,
  val bootCount: Int = -1,
  val mode: ActivityMonitorMode = ActivityMonitorMode.ANTI_OVERSLEEP_V2,
) {
  val isAntiDoze: Boolean
    get() = mode == ActivityMonitorMode.ANTI_DOZE
  val inactivityMillis: Long
    get() = inactivityMinutes * AntiOversleepV2StateMachine.MILLIS_PER_MINUTE

  val confirmMillis: Long
    get() = confirmSeconds * AntiOversleepV2StateMachine.MILLIS_PER_SECOND

  /** Wall-clock timestamp when the next inactivity wake check will fire if no activity happens. */
  val nextWakeCheckAtMillis: Long
    get() = (lastVerifiedActivityAtMillis + inactivityMillis).coerceAtMost(monitorEndsAtMillis)

  /** True when remaining monitoring time is shorter than [inactivityMinutes], so monitoring will finish without another wake check. */
  val willCompleteWithoutWakeCheck: Boolean
    get() = lastVerifiedActivityAtMillis + inactivityMillis > monitorEndsAtMillis

  val isRinging: Boolean
    get() = phase == AntiOversleepV2Phase.RETRIGGER_RINGING

  val isWakeCheckPending: Boolean
    get() = phase == AntiOversleepV2Phase.WAKE_CHECK_PENDING

  /** True if physical handling was detected within the recent correlation window. */
  fun hasRecentPhysicalActivity(nowMillis: Long): Boolean {
    return lastPhysicalActivityAtMillis > 0L &&
      (nowMillis - lastPhysicalActivityAtMillis) in 0L..AntiOversleepV2ActivityEvaluator.CORRELATION_WINDOW_MS
  }

  /** True if unlocked software operation was detected within the recent correlation window. */
  fun hasRecentSoftwareActivity(nowMillis: Long): Boolean {
    return lastSoftwareActivityAtMillis > 0L &&
      (nowMillis - lastSoftwareActivityAtMillis) in 0L..AntiOversleepV2ActivityEvaluator.CORRELATION_WINDOW_MS
  }
}

/**
 * Evaluation outcome for each monitoring tick.
 */
sealed class AntiOversleepV2TickResult {
  data class Continue(val session: AntiOversleepV2Session) : AntiOversleepV2TickResult()
  data class TriggerWakeCheck(val session: AntiOversleepV2Session) : AntiOversleepV2TickResult()
  data class TriggerReAlarm(val session: AntiOversleepV2Session) : AntiOversleepV2TickResult()
  data object Completed : AntiOversleepV2TickResult()
}

/**
 * Boot recovery action for an interrupted v2 session.
 */
sealed class AntiOversleepV2BootAction {
  data object None : AntiOversleepV2BootAction()
  data object ClearSession : AntiOversleepV2BootAction()
  data class ResumeMonitoring(val session: AntiOversleepV2Session) : AntiOversleepV2BootAction()
  data class TriggerReAlarmImmediately(val session: AntiOversleepV2Session) : AntiOversleepV2BootAction()
}

/**
 * Pure physical motion filter that distinguishes intentional human device handling
 * (picking up, tilting, holding, tapping in hand) from stationary sensor noise,
 * a single accidental bed bump, or the phone's own vibration motor.
 */
class PhysicalMotionFilter(
  private val linearAccelThreshold: Float = AntiOversleepV2ActivityEvaluator.LINEAR_ACCEL_THRESHOLD,
  private val gyroThreshold: Float = AntiOversleepV2ActivityEvaluator.GYRO_THRESHOLD,
  private val tiltDeltaDegreesThreshold: Float = AntiOversleepV2ActivityEvaluator.TILT_DELTA_DEGREES,
  private val requiredImpulses: Int = AntiOversleepV2ActivityEvaluator.MIN_PHYSICAL_IMPULSES,
  private val burstWindowMs: Long = AntiOversleepV2ActivityEvaluator.PHYSICAL_BURST_WINDOW_MS,
  private val minImpulseGapMs: Long = AntiOversleepV2ActivityEvaluator.MIN_IMPULSE_GAP_MS,
) {
  private var hasGravityEstimate = false
  private var gravityX = 0f
  private var gravityY = 0f
  private var gravityZ = 0f

  private var hasBaselineOrientation = false
  private var baseNormX = 0f
  private var baseNormY = 0f
  private var baseNormZ = 0f

  private var burstStartAtMs = 0L
  private var lastImpulseAtMs = 0L
  private var impulseCount = 0

  fun reset() {
    hasGravityEstimate = false
    hasBaselineOrientation = false
    burstStartAtMs = 0L
    lastImpulseAtMs = 0L
    impulseCount = 0
  }

  /**
   * Feeds a raw accelerometer sample `(x, y, z)` in m/s² (including gravity).
   * Returns true when a confirmed multi-impulse human physical movement is detected.
   */
  fun onAccelerometerSample(x: Float, y: Float, z: Float, nowMillis: Long): Boolean {
    if (!hasGravityEstimate) {
      gravityX = x
      gravityY = y
      gravityZ = z
      hasGravityEstimate = true
      updateOrientationBaseline(x, y, z)
      return false
    }

    val alpha = 0.8f
    gravityX = alpha * gravityX + (1f - alpha) * x
    gravityY = alpha * gravityY + (1f - alpha) * y
    gravityZ = alpha * gravityZ + (1f - alpha) * z

    val linX = x - gravityX
    val linY = y - gravityY
    val linZ = z - gravityZ
    val linearMag = sqrt(linX * linX + linY * linY + linZ * linZ)

    val tiltMoved = checkTiltDelta(gravityX, gravityY, gravityZ)
    if (linearMag >= linearAccelThreshold || tiltMoved) {
      if (tiltMoved) {
        updateOrientationBaseline(gravityX, gravityY, gravityZ)
      }
      return registerImpulse(nowMillis)
    }
    return false
  }

  /**
   * Feeds a gravity-removed linear acceleration sample `(x, y, z)` in m/s².
   */
  fun onLinearAccelerationSample(x: Float, y: Float, z: Float, nowMillis: Long): Boolean {
    val mag = sqrt(x * x + y * y + z * z)
    return if (mag >= linearAccelThreshold) {
      registerImpulse(nowMillis)
    } else {
      false
    }
  }

  /**
   * Feeds a gyroscope sample `(wx, wy, wz)` in rad/s.
   */
  fun onGyroscopeSample(wx: Float, wy: Float, wz: Float, nowMillis: Long): Boolean {
    val mag = sqrt(wx * wx + wy * wy + wz * wz)
    return if (mag >= gyroThreshold) {
      registerImpulse(nowMillis)
    } else {
      false
    }
  }

  private fun updateOrientationBaseline(gx: Float, gy: Float, gz: Float) {
    val norm = sqrt(gx * gx + gy * gy + gz * gz)
    if (norm < 1f) return
    baseNormX = gx / norm
    baseNormY = gy / norm
    baseNormZ = gz / norm
    hasBaselineOrientation = true
  }

  private fun checkTiltDelta(gx: Float, gy: Float, gz: Float): Boolean {
    val norm = sqrt(gx * gx + gy * gy + gz * gz)
    if (norm < 1f) return false
    if (!hasBaselineOrientation) {
      updateOrientationBaseline(gx, gy, gz)
      return false
    }
    val nx = gx / norm
    val ny = gy / norm
    val nz = gz / norm
    val dot = (nx * baseNormX + ny * baseNormY + nz * baseNormZ).coerceIn(-1f, 1f)
    val angleDeg = Math.toDegrees(acos(dot.toDouble())).toFloat()
    return angleDeg >= tiltDeltaDegreesThreshold
  }

  private fun registerImpulse(nowMillis: Long): Boolean {
    if (lastImpulseAtMs > 0L && nowMillis < lastImpulseAtMs) {
      // Defensive reset if a non-monotonic clock ever jumped backward.
      burstStartAtMs = 0L
      lastImpulseAtMs = 0L
      impulseCount = 0
    }
    if (lastImpulseAtMs > 0L && nowMillis - lastImpulseAtMs < minImpulseGapMs) {
      return false
    }
    if (burstStartAtMs == 0L || nowMillis - burstStartAtMs > burstWindowMs) {
      burstStartAtMs = nowMillis
      impulseCount = 1
      lastImpulseAtMs = nowMillis
      return requiredImpulses <= 1
    }
    impulseCount += 1
    lastImpulseAtMs = nowMillis
    if (impulseCount >= requiredImpulses) {
      // Confirmed sustained human movement; reset burst so next detection requires fresh movement.
      burstStartAtMs = 0L
      impulseCount = 0
      return true
    }
    return false
  }
}

/**
 * Dual-signal correlation rules requiring BOTH physical motion AND software operation
 * before resetting the inactivity sleep timer.
 */
object AntiOversleepV2ActivityEvaluator {
  const val CORRELATION_WINDOW_MS = 20_000L
  const val LINEAR_ACCEL_THRESHOLD = 1.05f
  const val GYRO_THRESHOLD = 0.45f
  const val TILT_DELTA_DEGREES = 13.5f
  const val MIN_PHYSICAL_IMPULSES = 2
  const val PHYSICAL_BURST_WINDOW_MS = 7_000L
  const val MIN_IMPULSE_GAP_MS = 300L
  const val VIBRATION_SUPPRESSION_MS = 3_000L

  fun isSuppressedByVibration(lastVibrationAtMillis: Long, nowMillis: Long): Boolean {
    if (lastVibrationAtMillis <= 0L) return false
    val elapsed = nowMillis - lastVibrationAtMillis
    return elapsed in 0L..VIBRATION_SUPPRESSION_MS
  }

  /**
   * Returns true only when BOTH physical device handling and unlocked software operation
   * have occurred within [CORRELATION_WINDOW_MS] of each other.
   */
  fun isCombinedHumanActivity(
    lastPhysicalAtMillis: Long,
    lastSoftwareAtMillis: Long,
    nowMillis: Long,
  ): Boolean {
    if (lastPhysicalAtMillis <= 0L || lastSoftwareAtMillis <= 0L) return false
    val delta = abs(lastPhysicalAtMillis - lastSoftwareAtMillis)
    if (delta > CORRELATION_WINDOW_MS) return false
    val newest = maxOf(lastPhysicalAtMillis, lastSoftwareAtMillis)
    return (nowMillis - newest) in 0L..CORRELATION_WINDOW_MS
  }
}

/**
 * Pure state machine for Anti-Oversleep v2 sessions. Free of Android dependencies for JVM testing.
 */
object AntiOversleepV2StateMachine {

  const val MIN_INACTIVITY_MINUTES = 1
  const val MAX_INACTIVITY_MINUTES = 60
  const val DEFAULT_INACTIVITY_MINUTES = 5

  const val MIN_CONFIRM_SECONDS = 10
  const val MAX_CONFIRM_SECONDS = 120
  const val DEFAULT_CONFIRM_SECONDS = 30

  const val MIN_MONITOR_MINUTES = 5
  const val MAX_MONITOR_MINUTES = 120
  const val DEFAULT_MONITOR_MINUTES = 30

  const val MILLIS_PER_SECOND = 1_000L
  const val MILLIS_PER_MINUTE = 60_000L

  // Strong triple-pulse "ブーブーブー" warning vibration pattern (non-repeating).
  val WAKE_CHECK_VIBRATION_PATTERN = longArrayOf(0L, 600L, 180L, 600L, 180L, 600L)
  // Maximum amplitude on devices that support amplitude control.
  val WAKE_CHECK_VIBRATION_AMPLITUDES = intArrayOf(0, 255, 0, 255, 0, 255)

  fun clampInactivityMinutes(minutes: Int): Int =
    minutes.coerceIn(MIN_INACTIVITY_MINUTES, MAX_INACTIVITY_MINUTES)

  fun clampConfirmSeconds(seconds: Int): Int =
    seconds.coerceIn(MIN_CONFIRM_SECONDS, MAX_CONFIRM_SECONDS)

  fun clampMonitorMinutes(minutes: Int): Int =
    minutes.coerceIn(MIN_MONITOR_MINUTES, MAX_MONITOR_MINUTES)

  fun startSession(
    sessionId: Long,
    sourceAlarmId: Long,
    label: String,
    difficulty: String,
    requiredCorrectCount: Int,
    useDeviceVolume: Boolean,
    volumePercent: Int,
    vibrate: Boolean,
    qrRequired: Boolean,
    inactivityMinutes: Int,
    confirmSeconds: Int,
    monitorMinutes: Int,
    nowMillis: Long,
    bootCount: Int = -1,
    mode: ActivityMonitorMode = ActivityMonitorMode.ANTI_OVERSLEEP_V2,
  ): AntiOversleepV2Session {
    val safeInactivity = clampInactivityMinutes(inactivityMinutes)
    val safeConfirm = clampConfirmSeconds(confirmSeconds)
    val safeMonitor = clampMonitorMinutes(monitorMinutes).coerceAtLeast(safeInactivity)
    return AntiOversleepV2Session(
      sessionId = sessionId.coerceAtLeast(1L),
      sourceAlarmId = sourceAlarmId,
      label = label,
      difficulty = difficulty,
      requiredCorrectCount = requiredCorrectCount.coerceAtLeast(1),
      useDeviceVolume = useDeviceVolume,
      volumePercent = volumePercent.coerceIn(0, 100),
      vibrate = vibrate,
      qrRequired = qrRequired,
      inactivityMinutes = safeInactivity,
      confirmSeconds = safeConfirm,
      monitorMinutes = safeMonitor,
      phase = AntiOversleepV2Phase.MONITORING,
      startedAtMillis = nowMillis,
      monitorEndsAtMillis = nowMillis + safeMonitor * MILLIS_PER_MINUTE,
      lastPhysicalActivityAtMillis = nowMillis,
      lastSoftwareActivityAtMillis = nowMillis,
      lastVerifiedActivityAtMillis = nowMillis,
      confirmDeadlineAtMillis = 0L,
      wakeCheckCount = 0,
      confirmedCheckCount = 0,
      retriggerCount = 0,
      bootCount = bootCount,
      mode = mode,
    )
  }

  /**
   * Records confirmed physical handling detected by device motion sensors.
   *
   * Confirmed physical motion (filtered by [PhysicalMotionFilter] to ignore single bumps and
   * stationary noise) always counts as verified wakefulness even when the screen is off or
   * locked (e.g., walking with the phone in a pocket).
   */
  fun recordPhysicalActivity(
    current: AntiOversleepV2Session?,
    nowMillis: Long,
    isSoftwareCurrentlyInteractiveUnlocked: Boolean = false,
  ): AntiOversleepV2Session? {
    if (current == null || current.phase != AntiOversleepV2Phase.MONITORING) return current
    val updatedSoftware = if (isSoftwareCurrentlyInteractiveUnlocked) {
      maxOf(current.lastSoftwareActivityAtMillis, nowMillis)
    } else {
      current.lastSoftwareActivityAtMillis
    }
    val updatedPhysical = maxOf(current.lastPhysicalActivityAtMillis, nowMillis)
    val verifiedAt = maxOf(current.lastVerifiedActivityAtMillis, nowMillis)
    return current.copy(
      lastPhysicalActivityAtMillis = updatedPhysical,
      lastSoftwareActivityAtMillis = updatedSoftware,
      lastVerifiedActivityAtMillis = verifiedAt,
    )
  }

  /**
   * Records software human operation (e.g. tapping the screen, device unlock, or switching apps).
   *
   * Counts as verified wakefulness on its own so using the phone while it rests flat on a desk
   * or stand (tapping without moving it) also resets the inactivity timer. Passive screen-on
   * events such as notifications are not passed here.
   */
  fun recordSoftwareActivity(
    current: AntiOversleepV2Session?,
    nowMillis: Long,
  ): AntiOversleepV2Session? {
    if (current == null || current.phase != AntiOversleepV2Phase.MONITORING) return current
    val updatedSoftware = maxOf(current.lastSoftwareActivityAtMillis, nowMillis)
    val verifiedAt = maxOf(current.lastVerifiedActivityAtMillis, nowMillis)
    return current.copy(
      lastSoftwareActivityAtMillis = updatedSoftware,
      lastVerifiedActivityAtMillis = verifiedAt,
    )
  }

  /**
   * Evaluates elapsed time against the inactivity threshold, confirmation deadline,
   * and total monitoring window.
   */
  fun evaluateTick(
    current: AntiOversleepV2Session?,
    nowMillis: Long,
  ): AntiOversleepV2TickResult {
    if (current == null) return AntiOversleepV2TickResult.Completed

    return when (current.phase) {
      AntiOversleepV2Phase.MONITORING -> {
        val inactivityDueAt = current.lastVerifiedActivityAtMillis + current.inactivityMillis
        if (nowMillis >= current.monitorEndsAtMillis && inactivityDueAt > current.monitorEndsAtMillis) {
          AntiOversleepV2TickResult.Completed
        } else if (nowMillis >= inactivityDueAt) {
          val pending = current.copy(
            phase = AntiOversleepV2Phase.WAKE_CHECK_PENDING,
            confirmDeadlineAtMillis = nowMillis + current.confirmMillis,
            wakeCheckCount = current.wakeCheckCount + 1,
          )
          AntiOversleepV2TickResult.TriggerWakeCheck(pending)
        } else if (nowMillis >= current.monitorEndsAtMillis) {
          AntiOversleepV2TickResult.Completed
        } else {
          AntiOversleepV2TickResult.Continue(current)
        }
      }

      AntiOversleepV2Phase.WAKE_CHECK_PENDING -> {
        if (current.confirmDeadlineAtMillis <= 0L || current.confirmDeadlineAtMillis <= nowMillis) {
          val ringing = current.copy(
            phase = AntiOversleepV2Phase.RETRIGGER_RINGING,
            confirmDeadlineAtMillis = 0L,
            retriggerCount = current.retriggerCount + 1,
          )
          AntiOversleepV2TickResult.TriggerReAlarm(ringing)
        } else {
          AntiOversleepV2TickResult.Continue(current)
        }
      }

      AntiOversleepV2Phase.RETRIGGER_RINGING -> {
        AntiOversleepV2TickResult.Continue(current)
      }
    }
  }

  /**
   * User tapped the "起きています（確認）" button on the lock-screen warning in time.
   * Returns null if the monitoring window has completed, or the resumed MONITORING session.
   */
  fun onWakeCheckConfirmed(
    current: AntiOversleepV2Session?,
    nowMillis: Long,
  ): AntiOversleepV2Session? {
    if (current == null) return null
    if (current.phase != AntiOversleepV2Phase.WAKE_CHECK_PENDING) return current
    if (nowMillis >= current.monitorEndsAtMillis) {
      return null
    }
    return current.copy(
      phase = AntiOversleepV2Phase.MONITORING,
      lastPhysicalActivityAtMillis = nowMillis,
      lastSoftwareActivityAtMillis = nowMillis,
      lastVerifiedActivityAtMillis = nowMillis,
      confirmDeadlineAtMillis = 0L,
      confirmedCheckCount = current.confirmedCheckCount + 1,
    )
  }

  /**
   * User solved math (+ QR if required) and dismissed the re-triggered alarm.
   * Resumes monitoring with a fresh activity timestamp and ensures at least one full
   * inactivity period remains so falling asleep enforces staying awake.
   */
  fun onRetriggerAlarmDismissed(
    current: AntiOversleepV2Session?,
    dismissedSessionId: Long,
    nowMillis: Long,
  ): AntiOversleepV2Session? {
    if (current == null) return null
    if (current.sessionId != dismissedSessionId) return current
    if (current.phase != AntiOversleepV2Phase.RETRIGGER_RINGING) return current

    val extendedMonitorEnd = maxOf(
      current.monitorEndsAtMillis,
      nowMillis + current.inactivityMillis,
    )
    return current.copy(
      phase = AntiOversleepV2Phase.MONITORING,
      monitorEndsAtMillis = extendedMonitorEnd,
      lastPhysicalActivityAtMillis = nowMillis,
      lastSoftwareActivityAtMillis = nowMillis,
      lastVerifiedActivityAtMillis = nowMillis,
      confirmDeadlineAtMillis = 0L,
    )
  }

  fun resolveBootAction(
    current: AntiOversleepV2Session?,
    nowMillis: Long,
    resumeAfterReboot: Boolean = RebootRecoveryPolicy.DEFAULT_RESUME_AFTER_REBOOT,
  ): AntiOversleepV2BootAction {
    if (current == null) return AntiOversleepV2BootAction.None
    if (!resumeAfterReboot) return AntiOversleepV2BootAction.ClearSession

    return when (current.phase) {
      AntiOversleepV2Phase.RETRIGGER_RINGING ->
        AntiOversleepV2BootAction.TriggerReAlarmImmediately(current)

      AntiOversleepV2Phase.WAKE_CHECK_PENDING -> {
        if (current.confirmDeadlineAtMillis <= 0L || current.confirmDeadlineAtMillis <= nowMillis) {
          AntiOversleepV2BootAction.TriggerReAlarmImmediately(
            current.copy(
              phase = AntiOversleepV2Phase.RETRIGGER_RINGING,
              confirmDeadlineAtMillis = 0L,
              retriggerCount = current.retriggerCount + 1,
            )
          )
        } else {
          AntiOversleepV2BootAction.ResumeMonitoring(current)
        }
      }

      AntiOversleepV2Phase.MONITORING -> {
        if (nowMillis >= current.monitorEndsAtMillis) {
          AntiOversleepV2BootAction.ClearSession
        } else {
          AntiOversleepV2BootAction.ResumeMonitoring(current)
        }
      }
    }
  }

  fun shouldDiscardStaleSession(
    session: AntiOversleepV2Session?,
    currentBootCount: Int,
    resumeAfterReboot: Boolean,
  ): Boolean {
    if (session == null || resumeAfterReboot) return false
    return RebootRecoveryPolicy.hasDeviceRebootedSince(session.bootCount, currentBootCount)
  }

  /**
   * Decides whether the v2 `ACTION_V2_EVALUATE_TICK` AlarmManager backup alarm must be
   * (re-)scheduled.
   *
   * Returns true whenever:
   * - [force] is true,
   * - no alarm is currently tracked ([lastScheduledAtMillis] <= 0),
   * - the previously scheduled alarm timestamp has already passed or is imminent
   *   (`nowMillis + 1_000L >= lastScheduledAtMillis`), meaning the OS alarm was already consumed,
   * - or the target trigger time shifted by at least [minDeltaMs].
   */
  fun shouldScheduleEvaluateAlarm(
    triggerAtMillis: Long,
    lastScheduledAtMillis: Long,
    nowMillis: Long,
    force: Boolean,
    minDeltaMs: Long = 20_000L,
  ): Boolean {
    if (triggerAtMillis <= 0L) return false
    if (force) return true
    if (lastScheduledAtMillis <= 0L) return true
    if (nowMillis + 1_000L >= lastScheduledAtMillis) return true
    return kotlin.math.abs(triggerAtMillis - lastScheduledAtMillis) >= minDeltaMs
  }
}
