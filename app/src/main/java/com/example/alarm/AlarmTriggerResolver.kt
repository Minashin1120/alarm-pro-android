package com.example.alarm

import com.example.data.model.AlarmEntity
import com.example.math.MathProblemGenerator
import com.example.util.AntiOversleepSession
import com.example.util.AntiOversleepStage
import com.example.util.AntiOversleepStateMachine
import com.example.util.RingingAlarmSnapshot

/**
 * Snapshot of all alarm configuration values needed to start [AlarmService] and
 * [com.example.ActiveAlarmActivity].
 */
data class AlarmTriggerPayload(
  val alarmId: Long,
  val label: String,
  val difficulty: String,
  val requiredCorrectCount: Int,
  val useDeviceVolume: Boolean,
  val volumePercent: Int,
  val vibrate: Boolean,
  val qrRequired: Boolean,
  val antiOversleepEnabled: Boolean = false,
  val antiOversleepIntervalMinutes: Int = AntiOversleepStateMachine.DEFAULT_INTERVAL_MINUTES,
  val antiOversleepRepeatCount: Int = AntiOversleepStateMachine.DEFAULT_REPEAT_COUNT,
  val antiOversleepSessionId: Long = 0L,
  val antiOversleepStep: Int = -1,
  val antiOversleepTotal: Int = 0,
  val antiOversleepStage: AntiOversleepStage = AntiOversleepStage.SECOND_SLEEP,
  val thirdSleepEnabled: Boolean = false,
  val thirdSleepIntervalMinutes: Int = AntiOversleepStateMachine.DEFAULT_INTERVAL_MINUTES,
  val thirdSleepRepeatCount: Int = AntiOversleepStateMachine.DEFAULT_REPEAT_COUNT,
) {
  companion object {
    fun fromAlarmEntity(alarm: AlarmEntity): AlarmTriggerPayload {
      return AlarmTriggerPayload(
        alarmId = alarm.id,
        label = alarm.label,
        difficulty = alarm.difficulty,
        requiredCorrectCount = alarm.requiredCorrectCount.coerceAtLeast(1),
        useDeviceVolume = alarm.useDeviceVolume,
        volumePercent = alarm.volumePercent.coerceIn(0, 100),
        vibrate = alarm.vibrate,
        qrRequired = alarm.qrRequired,
        antiOversleepEnabled = alarm.antiOversleepEnabled,
        antiOversleepIntervalMinutes = AntiOversleepStateMachine.clampIntervalMinutes(
          alarm.antiOversleepIntervalMinutes
        ),
        antiOversleepRepeatCount = AntiOversleepStateMachine.clampRepeatCount(
          alarm.antiOversleepRepeatCount
        ),
        antiOversleepStage = AntiOversleepStage.SECOND_SLEEP,
        thirdSleepEnabled = alarm.antiOversleepEnabled && alarm.thirdSleepEnabled,
        thirdSleepIntervalMinutes = AntiOversleepStateMachine.clampIntervalMinutes(
          alarm.thirdSleepIntervalMinutes
        ),
        thirdSleepRepeatCount = AntiOversleepStateMachine.clampRepeatCount(
          alarm.thirdSleepRepeatCount
        ),
      )
    }

    fun fromAntiOversleepSession(
      session: AntiOversleepSession,
      step: Int,
    ): AlarmTriggerPayload {
      return AlarmTriggerPayload(
        alarmId = session.sourceAlarmId,
        label = session.label,
        difficulty = session.difficulty,
        requiredCorrectCount = session.requiredCorrectCount.coerceAtLeast(1),
        useDeviceVolume = session.useDeviceVolume,
        volumePercent = session.volumePercent.coerceIn(0, 100),
        vibrate = session.vibrate,
        qrRequired = session.qrRequired,
        antiOversleepEnabled = true,
        antiOversleepIntervalMinutes = session.intervalMinutes,
        antiOversleepRepeatCount = session.totalRepeats,
        antiOversleepSessionId = session.sessionId,
        antiOversleepStep = step,
        antiOversleepTotal = session.totalRepeats.coerceAtLeast(1),
        antiOversleepStage = session.stage,
        thirdSleepEnabled = session.thirdSleepEnabled,
        thirdSleepIntervalMinutes = session.thirdSleepIntervalMinutes,
        thirdSleepRepeatCount = session.thirdSleepRepeatCount,
      )
    }

    fun fromRingingAlarmSnapshot(snapshot: RingingAlarmSnapshot): AlarmTriggerPayload {
      return AlarmTriggerPayload(
        alarmId = snapshot.alarmId,
        label = snapshot.label,
        difficulty = AlarmTriggerResolver.normalizeDifficulty(snapshot.difficulty),
        requiredCorrectCount = snapshot.requiredCorrectCount.coerceAtLeast(1),
        useDeviceVolume = snapshot.useDeviceVolume,
        volumePercent = snapshot.volumePercent.coerceIn(0, 100),
        vibrate = snapshot.vibrate,
        qrRequired = snapshot.qrRequired,
        antiOversleepEnabled = false,
      )
    }
  }
}

sealed class AlarmPostFireAction {
  data object None : AlarmPostFireAction()
  data class RescheduleRepeating(val alarm: AlarmEntity) : AlarmPostFireAction()
  data class DisableOneTime(val alarm: AlarmEntity) : AlarmPostFireAction()
  data class MarkFollowupRinging(val sessionId: Long, val step: Int) : AlarmPostFireAction()
}

sealed class AlarmTriggerDecision {
  data class Fire(
    val payload: AlarmTriggerPayload,
    val shouldStartAntiOversleepSession: Boolean,
    val postFireAction: AlarmPostFireAction,
  ) : AlarmTriggerDecision()

  data class IgnoreAndCancelAlarm(val alarmId: Long) : AlarmTriggerDecision()

  data object IgnoreAndCancelFollowup : AlarmTriggerDecision()

  data object IgnoreAndCancelBootRecovery : AlarmTriggerDecision()
}

/**
 * Pure decision logic for [AlarmReceiver].
 *
 * Room DB (for regular alarms) and [com.example.util.AntiOversleepManager] (for follow-up alarms)
 * are the single sources of truth: stale PendingIntent extras can never override edited settings,
 * and disabled/deleted alarms or completed anti-oversleep sessions are ignored and cancelled.
 */
object AlarmTriggerResolver {

  fun resolve(
    intentPayload: AlarmTriggerPayload,
    isLockScreenTest: Boolean,
    isExistingSessionTrigger: Boolean,
    dbAlarm: AlarmEntity?,
    dbLookupSucceeded: Boolean,
    activeSession: AntiOversleepSession?,
    isBootRecovery: Boolean = false,
    pendingBootRecovery: RingingAlarmSnapshot? = null,
    resumeAfterRebootEnabled: Boolean = false,
  ): AlarmTriggerDecision {
    if (isBootRecovery) {
      if (!resumeAfterRebootEnabled || pendingBootRecovery == null) {
        return AlarmTriggerDecision.IgnoreAndCancelBootRecovery
      }
      return AlarmTriggerDecision.Fire(
        payload = AlarmTriggerPayload.fromRingingAlarmSnapshot(pendingBootRecovery),
        shouldStartAntiOversleepSession = false,
        postFireAction = AlarmPostFireAction.None,
      )
    }

    if (isExistingSessionTrigger) {
      if (activeSession == null || activeSession.sessionId != intentPayload.antiOversleepSessionId) {
        return AlarmTriggerDecision.IgnoreAndCancelFollowup
      }
      val step = intentPayload.antiOversleepStep
      val resolved = AlarmTriggerPayload.fromAntiOversleepSession(activeSession, step)
      val postAction = if (step > 0) {
        AlarmPostFireAction.MarkFollowupRinging(activeSession.sessionId, step)
      } else {
        AlarmPostFireAction.None
      }
      return AlarmTriggerDecision.Fire(
        payload = resolved,
        shouldStartAntiOversleepSession = false,
        postFireAction = postAction,
      )
    }

    if (isLockScreenTest || intentPayload.alarmId <= 0L) {
      return AlarmTriggerDecision.Fire(
        payload = intentPayload.copy(
          difficulty = normalizeDifficulty(intentPayload.difficulty),
          requiredCorrectCount = intentPayload.requiredCorrectCount.coerceAtLeast(1),
          antiOversleepEnabled = false,
          antiOversleepSessionId = 0L,
          antiOversleepStep = -1,
          antiOversleepTotal = 0,
        ),
        shouldStartAntiOversleepSession = false,
        postFireAction = AlarmPostFireAction.None,
      )
    }

    if (dbLookupSucceeded) {
      if (dbAlarm == null || !dbAlarm.isEnabled) {
        return AlarmTriggerDecision.IgnoreAndCancelAlarm(intentPayload.alarmId)
      }
      val resolved = AlarmTriggerPayload.fromAlarmEntity(dbAlarm).copy(
        difficulty = normalizeDifficulty(dbAlarm.difficulty),
      )
      val postAction = if (dbAlarm.daysOfWeek != 0) {
        AlarmPostFireAction.RescheduleRepeating(dbAlarm)
      } else {
        AlarmPostFireAction.DisableOneTime(dbAlarm)
      }
      return AlarmTriggerDecision.Fire(
        payload = resolved,
        shouldStartAntiOversleepSession = dbAlarm.antiOversleepEnabled,
        postFireAction = postAction,
      )
    }

    // Safety fallback when DB lookup unexpectedly throws: still ring using the intent extras.
    val fallbackPayload = intentPayload.copy(
      difficulty = normalizeDifficulty(intentPayload.difficulty),
      requiredCorrectCount = intentPayload.requiredCorrectCount.coerceAtLeast(1),
    )
    return AlarmTriggerDecision.Fire(
      payload = fallbackPayload,
      shouldStartAntiOversleepSession = fallbackPayload.antiOversleepEnabled,
      postFireAction = AlarmPostFireAction.None,
    )
  }

  fun normalizeDifficulty(raw: String?): String {
    return when (raw) {
      MathProblemGenerator.DIFF_EASY,
      MathProblemGenerator.DIFF_MEDIUM,
      MathProblemGenerator.DIFF_HARD,
      MathProblemGenerator.DIFF_EXPERT,
      MathProblemGenerator.DIFF_NIGHTMARE -> raw
      else -> MathProblemGenerator.DIFF_MEDIUM
    }
  }
}

/**
 * Parameters currently displayed by [com.example.ActiveAlarmActivity].
 */
data class ActiveAlarmParams(
  val alarmId: Long,
  val triggerId: Long,
  val label: String,
  val baseDifficulty: String,
  val requiredCount: Int,
  val useDeviceVolume: Boolean,
  val volumePercent: Int,
  val qrRequired: Boolean,
  val antiOversleepSessionId: Long,
  val antiOversleepStep: Int,
  val antiOversleepTotal: Int,
  val antiOversleepIntervalMinutes: Int,
  val launchNonce: Long,
  val antiOversleepStage: AntiOversleepStage = AntiOversleepStage.SECOND_SLEEP,
  val thirdSleepEnabled: Boolean = false,
  val thirdSleepIntervalMinutes: Int = AntiOversleepStateMachine.DEFAULT_INTERVAL_MINUTES,
  val thirdSleepRepeatCount: Int = AntiOversleepStateMachine.DEFAULT_REPEAT_COUNT,
) {
  fun hasSameAlarmConfig(other: ActiveAlarmParams): Boolean {
    return alarmId == other.alarmId &&
      label == other.label &&
      baseDifficulty == other.baseDifficulty &&
      requiredCount == other.requiredCount &&
      useDeviceVolume == other.useDeviceVolume &&
      volumePercent == other.volumePercent &&
      qrRequired == other.qrRequired &&
      antiOversleepSessionId == other.antiOversleepSessionId &&
      antiOversleepStep == other.antiOversleepStep &&
      antiOversleepTotal == other.antiOversleepTotal &&
      antiOversleepIntervalMinutes == other.antiOversleepIntervalMinutes &&
      antiOversleepStage == other.antiOversleepStage &&
      thirdSleepEnabled == other.thirdSleepEnabled &&
      thirdSleepIntervalMinutes == other.thirdSleepIntervalMinutes &&
      thirdSleepRepeatCount == other.thirdSleepRepeatCount
  }
}

/**
 * Decides whether [com.example.ActiveAlarmActivity.onNewIntent] should replace the currently
 * displayed alarm parameters and reset quiz progress.
 */
object ActiveAlarmIntentDecider {

  fun shouldApplyIncoming(
    current: ActiveAlarmParams?,
    hasDismissed: Boolean,
    incoming: ActiveAlarmParams,
    isFocusReclaim: Boolean,
  ): Boolean {
    if (current == null) return true
    if (isFocusReclaim) {
      // Focus-reclaim relaunches must never reset progress or overwrite a newer alarm with stale extras.
      return false
    }
    if (hasDismissed) return true
    if (incoming.triggerId > 0L && current.triggerId > 0L) {
      return incoming.triggerId != current.triggerId
    }
    return !current.hasSameAlarmConfig(incoming)
  }
}
