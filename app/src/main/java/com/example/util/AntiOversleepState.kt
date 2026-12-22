package com.example.util

/**
 * Lifecycle phase of an active anti-oversleep session.
 *
 * - [INITIAL_RINGING]: The original alarm has fired and has not been dismissed yet.
 * - [WAITING_NEXT]: The previous alarm was dismissed and the next follow-up is scheduled.
 * - [FOLLOWUP_RINGING]: A follow-up alarm (1..totalRepeats) is currently ringing.
 */
enum class AntiOversleepPhase {
  INITIAL_RINGING,
  WAITING_NEXT,
  FOLLOWUP_RINGING,
}

/**
 * Which post-alarm prevention stage the active session is currently running.
 *
 * - [SECOND_SLEEP]: Initial alarm and the 二度寝対策 follow-up sequence.
 * - [THIRD_SLEEP]: The 三度寝対策 follow-up sequence started after [SECOND_SLEEP] completes.
 */
enum class AntiOversleepStage {
  SECOND_SLEEP,
  THIRD_SLEEP,
  ;

  val isThirdSleep: Boolean
    get() = this == THIRD_SLEEP

  val displayName: String
    get() = when (this) {
      SECOND_SLEEP -> "二度寝対策"
      THIRD_SLEEP -> "三度寝対策"
    }
}

/**
 * Snapshot of an active anti-oversleep session.
 *
 * While a session exists, the app stays completely locked so the user cannot edit,
 * disable, or delete alarms until the final follow-up alarm (including third-sleep prevention,
 * if enabled) is dismissed.
 */
data class AntiOversleepSession(
  val sessionId: Long,
  val sourceAlarmId: Long,
  val label: String,
  val difficulty: String,
  val requiredCorrectCount: Int,
  val useDeviceVolume: Boolean,
  val volumePercent: Int,
  val vibrate: Boolean,
  val qrRequired: Boolean,
  val intervalMinutes: Int,
  val totalRepeats: Int,
  // 0 during the initial alarm; 1..totalRepeats for follow-up alarms (waiting or ringing).
  val currentStep: Int,
  val phase: AntiOversleepPhase,
  // Scheduled wall-clock trigger time when phase == WAITING_NEXT; 0 otherwise.
  val nextTriggerAtMillis: Long,
  val startedAtMillis: Long,
  // System BOOT_COUNT at the time this session was persisted; -1 if unavailable.
  val bootCount: Int = -1,
  val stage: AntiOversleepStage = AntiOversleepStage.SECOND_SLEEP,
  val thirdSleepEnabled: Boolean = false,
  val thirdSleepIntervalMinutes: Int = AntiOversleepStateMachine.DEFAULT_INTERVAL_MINUTES,
  val thirdSleepRepeatCount: Int = AntiOversleepStateMachine.DEFAULT_REPEAT_COUNT,
  val antiOversleepV2Enabled: Boolean = false,
  val antiOversleepV2InactivityMinutes: Int = AntiOversleepV2StateMachine.DEFAULT_INACTIVITY_MINUTES,
  val antiOversleepV2ConfirmSeconds: Int = AntiOversleepV2StateMachine.DEFAULT_CONFIRM_SECONDS,
  val antiOversleepV2MonitorMinutes: Int = AntiOversleepV2StateMachine.DEFAULT_MONITOR_MINUTES,
) {
  /** Number of follow-up alarms already dismissed in the current stage. */
  val completedRepeats: Int
    get() = when (phase) {
      AntiOversleepPhase.INITIAL_RINGING -> 0
      AntiOversleepPhase.WAITING_NEXT -> (currentStep - 1).coerceAtLeast(0)
      AntiOversleepPhase.FOLLOWUP_RINGING -> (currentStep - 1).coerceAtLeast(0)
    }

  /** Number of follow-up alarms still remaining to be dismissed in the current stage. */
  val remainingRepeats: Int
    get() = (totalRepeats - completedRepeats).coerceAtLeast(0)

  /** True while either the initial alarm or a follow-up alarm is actively ringing. */
  val isRinging: Boolean
    get() = phase == AntiOversleepPhase.INITIAL_RINGING ||
      phase == AntiOversleepPhase.FOLLOWUP_RINGING

  /** True when dismissing the final alarm of the current stage transitions into third-sleep. */
  val hasPendingThirdSleep: Boolean
    get() = stage == AntiOversleepStage.SECOND_SLEEP && thirdSleepEnabled
}

/**
 * Recovery action to perform after a device reboot while an anti-oversleep session is active.
 */
sealed class AntiOversleepBootAction {
  data object None : AntiOversleepBootAction()

  /** Discards the interrupted session and clears all lock protections without retrying. */
  data object ClearSession : AntiOversleepBootAction()

  data class ScheduleFollowup(
    val session: AntiOversleepSession,
    val triggerAtMillis: Long,
  ) : AntiOversleepBootAction()

  data class TriggerImmediately(
    val session: AntiOversleepSession,
  ) : AntiOversleepBootAction()
}

/**
 * Pure state machine for anti-oversleep sessions. Kept free of Android dependencies so every
 * transition and edge case can be verified in JVM unit tests.
 */
object AntiOversleepStateMachine {

  const val MIN_INTERVAL_MINUTES = 1
  const val MAX_INTERVAL_MINUTES = 60
  const val DEFAULT_INTERVAL_MINUTES = 5

  const val MIN_REPEAT_COUNT = 1
  const val MAX_REPEAT_COUNT = 10
  const val DEFAULT_REPEAT_COUNT = 3

  const val MILLIS_PER_MINUTE = 60_000L

  fun clampIntervalMinutes(minutes: Int): Int =
    minutes.coerceIn(MIN_INTERVAL_MINUTES, MAX_INTERVAL_MINUTES)

  fun clampRepeatCount(count: Int): Int =
    count.coerceIn(MIN_REPEAT_COUNT, MAX_REPEAT_COUNT)

  /**
   * Starts a new anti-oversleep session when the initial alarm fires.
   *
   * Returns null if another session is already active so an overlapping alarm cannot
   * overwrite or cancel the in-progress lock.
   */
  fun startInitialSession(
    existing: AntiOversleepSession?,
    sessionId: Long,
    sourceAlarmId: Long,
    label: String,
    difficulty: String,
    requiredCorrectCount: Int,
    useDeviceVolume: Boolean,
    volumePercent: Int,
    vibrate: Boolean,
    qrRequired: Boolean,
    intervalMinutes: Int,
    repeatCount: Int,
    nowMillis: Long,
    bootCount: Int = -1,
    thirdSleepEnabled: Boolean = false,
    thirdSleepIntervalMinutes: Int = DEFAULT_INTERVAL_MINUTES,
    thirdSleepRepeatCount: Int = DEFAULT_REPEAT_COUNT,
    antiOversleepV2Enabled: Boolean = false,
    antiOversleepV2InactivityMinutes: Int = AntiOversleepV2StateMachine.DEFAULT_INACTIVITY_MINUTES,
    antiOversleepV2ConfirmSeconds: Int = AntiOversleepV2StateMachine.DEFAULT_CONFIRM_SECONDS,
    antiOversleepV2MonitorMinutes: Int = AntiOversleepV2StateMachine.DEFAULT_MONITOR_MINUTES,
  ): AntiOversleepSession? {
    if (existing != null) return null
    val safeInterval = clampIntervalMinutes(intervalMinutes)
    val safeRepeats = clampRepeatCount(repeatCount)
    val safeThirdInterval = clampIntervalMinutes(thirdSleepIntervalMinutes)
    val safeThirdRepeats = clampRepeatCount(thirdSleepRepeatCount)
    return AntiOversleepSession(
      sessionId = sessionId,
      sourceAlarmId = sourceAlarmId,
      label = label,
      difficulty = difficulty,
      requiredCorrectCount = requiredCorrectCount.coerceAtLeast(1),
      useDeviceVolume = useDeviceVolume,
      volumePercent = volumePercent.coerceIn(0, 100),
      vibrate = vibrate,
      qrRequired = qrRequired,
      intervalMinutes = safeInterval,
      totalRepeats = safeRepeats,
      currentStep = 0,
      phase = AntiOversleepPhase.INITIAL_RINGING,
      nextTriggerAtMillis = 0L,
      startedAtMillis = nowMillis,
      bootCount = bootCount,
      stage = AntiOversleepStage.SECOND_SLEEP,
      thirdSleepEnabled = thirdSleepEnabled,
      thirdSleepIntervalMinutes = safeThirdInterval,
      thirdSleepRepeatCount = safeThirdRepeats,
      antiOversleepV2Enabled = antiOversleepV2Enabled,
      antiOversleepV2InactivityMinutes = AntiOversleepV2StateMachine.clampInactivityMinutes(
        antiOversleepV2InactivityMinutes
      ),
      antiOversleepV2ConfirmSeconds = AntiOversleepV2StateMachine.clampConfirmSeconds(
        antiOversleepV2ConfirmSeconds
      ),
      antiOversleepV2MonitorMinutes = AntiOversleepV2StateMachine.clampMonitorMinutes(
        antiOversleepV2MonitorMinutes
      ),
    )
  }

  /**
   * Marks the scheduled follow-up alarm as currently ringing.
   */
  fun onFollowupTriggered(
    current: AntiOversleepSession?,
    triggeredSessionId: Long,
    triggeredStep: Int,
  ): AntiOversleepSession? {
    if (current == null) return null
    if (current.sessionId != triggeredSessionId) return current
    if (triggeredStep !in 1..current.totalRepeats) return current
    return current.copy(
      currentStep = triggeredStep,
      phase = AntiOversleepPhase.FOLLOWUP_RINGING,
      nextTriggerAtMillis = 0L,
    )
  }

  /**
   * Transitions the session after an alarm is dismissed.
   *
   * - If [dismissedSessionId] does not match [current], returns [current] unchanged so
   *   dismissing an unrelated alarm never interferes with the lock.
   * - If more follow-up alarms remain, returns the updated session in [AntiOversleepPhase.WAITING_NEXT]
   *   scheduled for `nowMillis + intervalMinutes * 60_000L`.
   * - If the final follow-up alarm was dismissed, returns null to clear the lock.
   */
  fun onAlarmDismissed(
    current: AntiOversleepSession?,
    dismissedSessionId: Long,
    dismissedStep: Int,
    nowMillis: Long,
  ): AntiOversleepSession? {
    if (current == null) return null
    if (current.sessionId != dismissedSessionId) return current
    if (!current.isRinging || dismissedStep != current.currentStep) return current
    if (!current.isRinging || dismissedStep != current.currentStep) return current

    if (dismissedStep >= current.totalRepeats) {
      if (current.stage == AntiOversleepStage.SECOND_SLEEP && current.thirdSleepEnabled) {
        val safeThirdInterval = clampIntervalMinutes(current.thirdSleepIntervalMinutes)
        val safeThirdRepeats = clampRepeatCount(current.thirdSleepRepeatCount)
        return current.copy(
          stage = AntiOversleepStage.THIRD_SLEEP,
          intervalMinutes = safeThirdInterval,
          totalRepeats = safeThirdRepeats,
          currentStep = 1,
          phase = AntiOversleepPhase.WAITING_NEXT,
          nextTriggerAtMillis = nowMillis + safeThirdInterval * MILLIS_PER_MINUTE,
        )
      }
      return null
    }

    val nextStep = (dismissedStep + 1).coerceIn(1, current.totalRepeats)
    val nextTriggerAt = nowMillis + current.intervalMinutes * MILLIS_PER_MINUTE
    return current.copy(
      currentStep = nextStep,
      phase = AntiOversleepPhase.WAITING_NEXT,
      nextTriggerAtMillis = nextTriggerAt,
    )
  }

  /**
   * Decides how to handle an active session after a device reboot.
   *
   * By default ([resumeAfterReboot] == false), an interrupted session is cleared instead of
   * retrying or restoring the lock. When the user explicitly opts in ([resumeAfterReboot] == true),
   * an in-flight ring or missed follow-up fires immediately and a future follow-up is rescheduled.
   */
  fun resolveBootAction(
    current: AntiOversleepSession?,
    nowMillis: Long,
    resumeAfterReboot: Boolean = RebootRecoveryPolicy.DEFAULT_RESUME_AFTER_REBOOT,
  ): AntiOversleepBootAction {
    if (current == null) return AntiOversleepBootAction.None
    if (!resumeAfterReboot) return AntiOversleepBootAction.ClearSession
    return when (current.phase) {
      AntiOversleepPhase.INITIAL_RINGING,
      AntiOversleepPhase.FOLLOWUP_RINGING -> AntiOversleepBootAction.TriggerImmediately(current)

      AntiOversleepPhase.WAITING_NEXT -> {
        if (current.nextTriggerAtMillis > nowMillis) {
          AntiOversleepBootAction.ScheduleFollowup(current, current.nextTriggerAtMillis)
        } else {
          AntiOversleepBootAction.TriggerImmediately(current)
        }
      }
    }
  }

  /**
   * Returns true when a persisted session belongs to an earlier device boot while reboot
   * recovery is disabled, so callers can discard it even before ACTION_BOOT_COMPLETED arrives.
   */
  fun shouldDiscardStaleSession(
    session: AntiOversleepSession?,
    currentBootCount: Int,
    resumeAfterReboot: Boolean,
  ): Boolean {
    if (session == null || resumeAfterReboot) return false
    return RebootRecoveryPolicy.hasDeviceRebootedSince(session.bootCount, currentBootCount)
  }

  /** Formats remaining milliseconds as MM:SS (clamped at 00:00). */
  fun formatCountdown(remainingMillis: Long): String {
    val totalSeconds = (remainingMillis.coerceAtLeast(0L) + 999L) / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%02d:%02d".format(minutes, seconds)
  }
}
