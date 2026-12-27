package com.example.alarm

import com.example.data.model.AlarmEntity
import com.example.math.MathProblemGenerator
import com.example.util.ActivityMonitorMode
import com.example.util.AntiOversleepSession
import com.example.util.AntiOversleepStage
import com.example.util.AntiOversleepStateMachine
import com.example.util.AntiOversleepV2Session
import com.example.util.AntiOversleepV2StateMachine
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
  val antiOversleepV2Enabled: Boolean = false,
  val antiOversleepV2InactivityMinutes: Int = AntiOversleepV2StateMachine.DEFAULT_INACTIVITY_MINUTES,
  val antiOversleepV2ConfirmSeconds: Int = AntiOversleepV2StateMachine.DEFAULT_CONFIRM_SECONDS,
  val antiOversleepV2MonitorMinutes: Int = AntiOversleepV2StateMachine.DEFAULT_MONITOR_MINUTES,
  val antiOversleepV2SessionId: Long = 0L,
  val antiOversleepV2RetriggerCount: Int = 0,
  val isAntiDoze: Boolean = false,
  val monitorMode: ActivityMonitorMode = ActivityMonitorMode.ANTI_OVERSLEEP_V2,
) {
  /**
   * If an anti-oversleep session is currently ringing, enforce its authoritative configuration
   * (including [qrRequired], stage, difficulty, and session step) so stale or secondary intent
   * extras can never downgrade an active anti-oversleep alarm.
   */
  fun reconcileWithActiveSession(activeSession: AntiOversleepSession?): AlarmTriggerPayload {
    if (activeSession == null || !activeSession.isRinging) return this
    val resolvedStep = if (
      antiOversleepSessionId == activeSession.sessionId &&
      antiOversleepStage == activeSession.stage &&
      antiOversleepStep in activeSession.currentStep..activeSession.totalRepeats
    ) {
      antiOversleepStep
    } else {
      activeSession.currentStep
    }
    val reconciled = fromAntiOversleepSession(activeSession, resolvedStep)
    return if (qrRequired && !reconciled.qrRequired) {
      reconciled.copy(qrRequired = true)
    } else {
      reconciled
    }
  }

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
        antiOversleepV2Enabled = alarm.antiOversleepV2Enabled,
        antiOversleepV2InactivityMinutes = AntiOversleepV2StateMachine.clampInactivityMinutes(
          alarm.antiOversleepV2InactivityMinutes
        ),
        antiOversleepV2ConfirmSeconds = AntiOversleepV2StateMachine.clampConfirmSeconds(
          alarm.antiOversleepV2ConfirmSeconds
        ),
        antiOversleepV2MonitorMinutes = AntiOversleepV2StateMachine.clampMonitorMinutes(
          alarm.antiOversleepV2MonitorMinutes
        ),
        isAntiDoze = alarm.isAntiDoze,
        monitorMode = if (alarm.isAntiDoze) {
          ActivityMonitorMode.ANTI_DOZE
        } else {
          ActivityMonitorMode.ANTI_OVERSLEEP_V2
        },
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
        antiOversleepV2Enabled = session.antiOversleepV2Enabled,
        antiOversleepV2InactivityMinutes = session.antiOversleepV2InactivityMinutes,
        antiOversleepV2ConfirmSeconds = session.antiOversleepV2ConfirmSeconds,
        antiOversleepV2MonitorMinutes = session.antiOversleepV2MonitorMinutes,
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
        antiOversleepV2Enabled = snapshot.antiOversleepV2Enabled,
        antiOversleepV2InactivityMinutes = snapshot.antiOversleepV2InactivityMinutes,
        antiOversleepV2ConfirmSeconds = snapshot.antiOversleepV2ConfirmSeconds,
        antiOversleepV2MonitorMinutes = snapshot.antiOversleepV2MonitorMinutes,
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

  /**
   * A secondary alarm fired while an anti-oversleep alarm is actively ringing.
   * Do not let it hijack the ringing alarm (which could drop QR verification or session state),
   * while still executing any DB/reschedule housekeeping for the secondary alarm.
   */
  data class IgnoreWhileAntiOversleepRinging(
    val postFireAction: AlarmPostFireAction,
  ) : AlarmTriggerDecision()

  /**
   * A non-QR alarm or test alarm fired while a regular QR-required alarm is actively ringing.
   * Keep the ringing QR alarm intact so it cannot be dismissed without scanning QR, while still
   * executing any DB/reschedule housekeeping for the secondary alarm.
   */
  data class IgnoreWhileQrAlarmRinging(
    val postFireAction: AlarmPostFireAction,
  ) : AlarmTriggerDecision()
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
    isQrAlarmCurrentlyRinging: Boolean = false,
    isSameFollowupCurrentlyRinging: Boolean = false,
    activeV2Session: AntiOversleepV2Session? = null,
    isAnyAlarmCurrentlyRinging: Boolean = false,
    currentlyRingingAlarmId: Long = -1L,
    isCurrentAlarmTest: Boolean = false,
  ): AlarmTriggerDecision {
    val isV2Ringing = activeV2Session?.isRinging == true

    if (isBootRecovery) {
      if (activeSession?.isRinging == true || isV2Ringing) {
        return AlarmTriggerDecision.IgnoreAndCancelBootRecovery
      }
      if (!resumeAfterRebootEnabled || pendingBootRecovery == null) {
        return AlarmTriggerDecision.IgnoreAndCancelBootRecovery
      }
      if (isQrAlarmCurrentlyRinging && !isCurrentAlarmTest) {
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
      if (intentPayload.antiOversleepStage != activeSession.stage) {
        return AlarmTriggerDecision.IgnoreAndCancelFollowup
      }
      val step = intentPayload.antiOversleepStep
      if (step < 0 || step < activeSession.currentStep || step > activeSession.totalRepeats) {
        return AlarmTriggerDecision.IgnoreAndCancelFollowup
      }
      if (isV2Ringing) {
        return AlarmTriggerDecision.IgnoreWhileAntiOversleepRinging(AlarmPostFireAction.None)
      }
      if (activeSession.isRinging && step == activeSession.currentStep && isSameFollowupCurrentlyRinging) {
        // The exact same anti-oversleep step is already actively ringing in AlarmService;
        // do not re-fire with a new triggerId (which would cut audio and cause stop-guard mismatch).
        return AlarmTriggerDecision.IgnoreWhileAntiOversleepRinging(AlarmPostFireAction.None)
      }
      val baseResolved = AlarmTriggerPayload.fromAntiOversleepSession(activeSession, step)
      val resolved = if (isQrAlarmCurrentlyRinging && !isCurrentAlarmTest && !baseResolved.qrRequired) {
        baseResolved.copy(qrRequired = true)
      } else {
        baseResolved
      }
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
      if (activeSession?.isRinging == true || isV2Ringing) {
        return AlarmTriggerDecision.IgnoreWhileAntiOversleepRinging(AlarmPostFireAction.None)
      }
      if (isQrAlarmCurrentlyRinging) {
        return AlarmTriggerDecision.IgnoreWhileQrAlarmRinging(AlarmPostFireAction.None)
      }
      if (isAnyAlarmCurrentlyRinging && (!isCurrentAlarmTest || (currentlyRingingAlarmId > 0L && currentlyRingingAlarmId == intentPayload.alarmId))) {
        return AlarmTriggerDecision.IgnoreWhileQrAlarmRinging(AlarmPostFireAction.None)
      }
      return AlarmTriggerDecision.Fire(
        payload = intentPayload.copy(
          difficulty = normalizeDifficulty(intentPayload.difficulty),
          requiredCorrectCount = intentPayload.requiredCorrectCount.coerceAtLeast(1),
          antiOversleepEnabled = false,
          antiOversleepSessionId = 0L,
          antiOversleepStep = -1,
          antiOversleepTotal = 0,
          antiOversleepV2Enabled = false,
          antiOversleepV2SessionId = 0L,
        ),
        shouldStartAntiOversleepSession = false,
        postFireAction = AlarmPostFireAction.None,
      )
    }

    if (dbLookupSucceeded) {
      if (dbAlarm == null || !dbAlarm.isEnabled) {
        return AlarmTriggerDecision.IgnoreAndCancelAlarm(intentPayload.alarmId)
      }
      if (dbAlarm.isAntiDoze) {
        // Anti-doze rules are never scheduled in advance; cancel any stale PendingIntent.
        return AlarmTriggerDecision.IgnoreAndCancelAlarm(dbAlarm.id)
      }
      val postAction = if (dbAlarm.daysOfWeek != 0) {
        AlarmPostFireAction.RescheduleRepeating(dbAlarm)
      } else {
        AlarmPostFireAction.DisableOneTime(dbAlarm)
      }
      if (activeSession?.isRinging == true || isV2Ringing) {
        return AlarmTriggerDecision.IgnoreWhileAntiOversleepRinging(postAction)
      }
      if (isQrAlarmCurrentlyRinging && !isCurrentAlarmTest) {
        // Never interrupt an active QR-required alarm (even with another QR alarm), otherwise
        // completed math / QR scan progress would be reset or audio cut mid-unlock.
        return AlarmTriggerDecision.IgnoreWhileQrAlarmRinging(postAction)
      }
      val resolved = AlarmTriggerPayload.fromAlarmEntity(dbAlarm).copy(
        difficulty = normalizeDifficulty(dbAlarm.difficulty),
      )
      if (isAnyAlarmCurrentlyRinging && !isCurrentAlarmTest) {
        val isSameAlarm = currentlyRingingAlarmId > 0L && currentlyRingingAlarmId == dbAlarm.id
        val wouldServiceKeepExisting = !resolved.qrRequired && !dbAlarm.antiOversleepEnabled
        if (isSameAlarm || wouldServiceKeepExisting) {
          return AlarmTriggerDecision.IgnoreWhileQrAlarmRinging(postAction)
        }
      }
      return AlarmTriggerDecision.Fire(
        payload = resolved,
        shouldStartAntiOversleepSession = dbAlarm.antiOversleepEnabled && activeSession == null && activeV2Session == null,
        postFireAction = postAction,
      )
    }

    if (activeSession?.isRinging == true || isV2Ringing) {
      return AlarmTriggerDecision.IgnoreWhileAntiOversleepRinging(AlarmPostFireAction.None)
    }
    if (isQrAlarmCurrentlyRinging && !isCurrentAlarmTest) {
      return AlarmTriggerDecision.IgnoreWhileQrAlarmRinging(AlarmPostFireAction.None)
    }

    // Safety fallback when DB lookup unexpectedly throws: still ring using intent extras.
    val fallbackPayload = intentPayload.copy(
      difficulty = normalizeDifficulty(intentPayload.difficulty),
      requiredCorrectCount = intentPayload.requiredCorrectCount.coerceAtLeast(1),
    )
    if (fallbackPayload.isAntiDoze) {
      return AlarmTriggerDecision.IgnoreAndCancelAlarm(fallbackPayload.alarmId)
    }
    if (isAnyAlarmCurrentlyRinging && !isCurrentAlarmTest) {
      val isSameAlarm = currentlyRingingAlarmId > 0L && currentlyRingingAlarmId == fallbackPayload.alarmId
      val wouldServiceKeepExisting = !fallbackPayload.qrRequired && !fallbackPayload.antiOversleepEnabled
      if (isSameAlarm || wouldServiceKeepExisting) {
        return AlarmTriggerDecision.IgnoreWhileQrAlarmRinging(AlarmPostFireAction.None)
      }
    }
    return AlarmTriggerDecision.Fire(
      payload = fallbackPayload,
      shouldStartAntiOversleepSession = fallbackPayload.antiOversleepEnabled && activeSession == null && activeV2Session == null,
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
  val vibrate: Boolean = true,
  val isTestAlarm: Boolean = false,
  val antiOversleepV2Enabled: Boolean = false,
  val antiOversleepV2InactivityMinutes: Int = AntiOversleepV2StateMachine.DEFAULT_INACTIVITY_MINUTES,
  val antiOversleepV2ConfirmSeconds: Int = AntiOversleepV2StateMachine.DEFAULT_CONFIRM_SECONDS,
  val antiOversleepV2MonitorMinutes: Int = AntiOversleepV2StateMachine.DEFAULT_MONITOR_MINUTES,
  val antiOversleepV2SessionId: Long = 0L,
  val antiOversleepV2RetriggerCount: Int = 0,
  val monitorMode: ActivityMonitorMode = ActivityMonitorMode.ANTI_OVERSLEEP_V2,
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
      thirdSleepRepeatCount == other.thirdSleepRepeatCount &&
      antiOversleepV2Enabled == other.antiOversleepV2Enabled &&
      antiOversleepV2InactivityMinutes == other.antiOversleepV2InactivityMinutes &&
      antiOversleepV2ConfirmSeconds == other.antiOversleepV2ConfirmSeconds &&
      antiOversleepV2MonitorMinutes == other.antiOversleepV2MonitorMinutes &&
      antiOversleepV2SessionId == other.antiOversleepV2SessionId &&
      antiOversleepV2RetriggerCount == other.antiOversleepV2RetriggerCount &&
      monitorMode == other.monitorMode
  }

  /**
   * Aligns activity parameters with the authoritative ringing anti-oversleep session so stale
   * extras (e.g., from a restored Activity intent or overlapping alarm) can never strip
   * [qrRequired], stage, or session state.
   */
  fun reconcileWithActiveSession(activeSession: AntiOversleepSession?): ActiveAlarmParams {
    if (activeSession == null || !activeSession.isRinging) return this
    val resolvedStep = if (
      antiOversleepSessionId == activeSession.sessionId &&
      antiOversleepStage == activeSession.stage &&
      antiOversleepStep in activeSession.currentStep..activeSession.totalRepeats
    ) {
      antiOversleepStep
    } else {
      activeSession.currentStep
    }
    return copy(
      alarmId = activeSession.sourceAlarmId,
      label = activeSession.label,
      baseDifficulty = AlarmTriggerResolver.normalizeDifficulty(activeSession.difficulty),
      requiredCount = activeSession.requiredCorrectCount.coerceAtLeast(1),
      useDeviceVolume = activeSession.useDeviceVolume,
      volumePercent = activeSession.volumePercent.coerceIn(0, 100),
      vibrate = activeSession.vibrate,
      qrRequired = qrRequired || activeSession.qrRequired,
      isTestAlarm = false,
      antiOversleepSessionId = activeSession.sessionId,
      antiOversleepStep = resolvedStep,
      antiOversleepTotal = activeSession.totalRepeats.coerceAtLeast(1),
      antiOversleepIntervalMinutes = activeSession.intervalMinutes,
      antiOversleepStage = activeSession.stage,
      thirdSleepEnabled = activeSession.thirdSleepEnabled,
      thirdSleepIntervalMinutes = activeSession.thirdSleepIntervalMinutes,
      thirdSleepRepeatCount = activeSession.thirdSleepRepeatCount,
      antiOversleepV2Enabled = activeSession.antiOversleepV2Enabled,
      antiOversleepV2InactivityMinutes = activeSession.antiOversleepV2InactivityMinutes,
      antiOversleepV2ConfirmSeconds = activeSession.antiOversleepV2ConfirmSeconds,
      antiOversleepV2MonitorMinutes = activeSession.antiOversleepV2MonitorMinutes,
      antiOversleepV2SessionId = 0L,
      antiOversleepV2RetriggerCount = 0,
    )
  }

  /**
   * Aligns activity parameters with an actively ringing Anti-Oversleep v2 / Anti-Doze session so
   * dismissal always invokes `handleRetriggerAlarmDismissed` and never leaves the v2 session stuck
   * in `RETRIGGER_RINGING` (which would immediately re-launch math after QR completion).
   */
  fun reconcileWithActiveV2Session(activeV2Session: AntiOversleepV2Session?): ActiveAlarmParams {
    if (activeV2Session == null || !activeV2Session.isRinging) return this
    if (antiOversleepSessionId > 0L) return this
    return copy(
      alarmId = activeV2Session.sourceAlarmId,
      label = activeV2Session.label,
      baseDifficulty = AlarmTriggerResolver.normalizeDifficulty(activeV2Session.difficulty),
      requiredCount = activeV2Session.requiredCorrectCount.coerceAtLeast(1),
      useDeviceVolume = activeV2Session.useDeviceVolume,
      volumePercent = activeV2Session.volumePercent.coerceIn(0, 100),
      vibrate = activeV2Session.vibrate,
      qrRequired = qrRequired || activeV2Session.qrRequired,
      isTestAlarm = false,
      antiOversleepV2Enabled = true,
      antiOversleepV2InactivityMinutes = activeV2Session.inactivityMinutes,
      antiOversleepV2ConfirmSeconds = activeV2Session.confirmSeconds,
      antiOversleepV2MonitorMinutes = activeV2Session.monitorMinutes,
      antiOversleepV2SessionId = activeV2Session.sessionId,
      antiOversleepV2RetriggerCount = activeV2Session.retriggerCount,
      monitorMode = activeV2Session.mode,
    )
  }

  fun toTriggerPayload(): AlarmTriggerPayload = AlarmTriggerPayload(
    alarmId = alarmId,
    label = label,
    difficulty = baseDifficulty,
    requiredCorrectCount = requiredCount,
    useDeviceVolume = useDeviceVolume,
    volumePercent = volumePercent,
    vibrate = vibrate,
    qrRequired = qrRequired,
    antiOversleepEnabled = antiOversleepSessionId > 0L,
    antiOversleepIntervalMinutes = antiOversleepIntervalMinutes,
    antiOversleepRepeatCount = antiOversleepTotal,
    antiOversleepSessionId = antiOversleepSessionId,
    antiOversleepStep = antiOversleepStep,
    antiOversleepTotal = antiOversleepTotal,
    antiOversleepStage = antiOversleepStage,
    thirdSleepEnabled = thirdSleepEnabled,
    thirdSleepIntervalMinutes = thirdSleepIntervalMinutes,
    thirdSleepRepeatCount = thirdSleepRepeatCount,
    antiOversleepV2Enabled = antiOversleepV2Enabled,
    antiOversleepV2InactivityMinutes = antiOversleepV2InactivityMinutes,
    antiOversleepV2ConfirmSeconds = antiOversleepV2ConfirmSeconds,
    antiOversleepV2MonitorMinutes = antiOversleepV2MonitorMinutes,
    antiOversleepV2SessionId = antiOversleepV2SessionId,
    antiOversleepV2RetriggerCount = antiOversleepV2RetriggerCount,
    monitorMode = monitorMode,
  )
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
    activeServiceState: ActiveRingingAlarmState? = null,
  ): Boolean {
    if (current == null) return true
    if (isFocusReclaim) {
      // Focus-reclaim relaunches must never reset progress or overwrite a newer alarm with stale extras.
      return false
    }
    if (hasDismissed) return true
    val serviceAlreadyMatchesIncoming = activeServiceState != null &&
      activeServiceState.isAlarmActive &&
      incoming.triggerId > 0L &&
      activeServiceState.triggerId == incoming.triggerId
    if (
      activeServiceState != null &&
      activeServiceState.isAlarmActive &&
      !serviceAlreadyMatchesIncoming
    ) {
      val serviceDecision = AlarmServiceStartDecider.resolve(
        current = activeServiceState,
        incoming = incoming.toTriggerPayload(),
        incomingTriggerId = incoming.triggerId,
        incomingIsTest = incoming.isTestAlarm,
      )
      if (serviceDecision == AlarmServiceStartDecision.KEEP_EXISTING) {
        return false
      }
    }
    if (current.isTestAlarm && !incoming.isTestAlarm) {
      // A real scheduled/session alarm always supersedes a ringing test alarm (even if the test
      // alarm had qrRequired = true and the real alarm does not).
      return true
    }
    if (current.qrRequired && !incoming.qrRequired) {
      // Never allow any non-QR alarm (regular or anti-oversleep) to overwrite a ringing QR alarm.
      return false
    }
    if (current.antiOversleepSessionId > 0L) {
      // Never allow an unrelated alarm, backward stage, or stale/duplicate step to replace
      // an actively ringing anti-oversleep alarm (which would reset math/QR progress).
      if (incoming.antiOversleepSessionId != current.antiOversleepSessionId) {
        return false
      }
      if (
        current.antiOversleepStage == AntiOversleepStage.THIRD_SLEEP &&
        incoming.antiOversleepStage == AntiOversleepStage.SECOND_SLEEP
      ) {
        return false
      }
      if (
        incoming.antiOversleepStage == current.antiOversleepStage &&
        incoming.antiOversleepStep <= current.antiOversleepStep
      ) {
        return false
      }
    }
    if (current.antiOversleepV2SessionId > 0L) {
      if (incoming.antiOversleepV2SessionId != current.antiOversleepV2SessionId) {
        return false
      }
      if (incoming.antiOversleepV2RetriggerCount <= current.antiOversleepV2RetriggerCount) {
        return false
      }
    }
    if (
      current.qrRequired &&
      incoming.qrRequired &&
      current.alarmId > 0L &&
      incoming.alarmId == current.alarmId &&
      current.hasSameAlarmConfig(incoming)
    ) {
      // Re-delivery of the same actively ringing QR alarm (e.g., notification fullScreenIntent or
      // recovery relaunch with a new triggerId) must keep math completion and QR scanner state.
      return false
    }
    if (incoming.triggerId > 0L && current.triggerId > 0L) {
      return incoming.triggerId != current.triggerId
    }
    return !current.hasSameAlarmConfig(incoming)
  }

  /**
   * Returns true when [incoming] represents the exact same actively ringing alarm/step that was
   * rejected by [shouldApplyIncoming] to preserve math/QR progress, yet carries a newer
   * `triggerId` matching [activeServiceTriggerId]. Updating only `triggerId` (while preserving
   * `launchNonce` and migrating progress key) guarantees dismissal stops [AlarmService] cleanly.
   */
  fun shouldSyncTriggerIdOnly(
    current: ActiveAlarmParams?,
    hasDismissed: Boolean,
    incoming: ActiveAlarmParams,
    isFocusReclaim: Boolean,
    activeServiceTriggerId: Long,
  ): Boolean {
    if (current == null || hasDismissed) return false
    if (incoming.triggerId <= 0L || incoming.triggerId == current.triggerId) return false
    if (activeServiceTriggerId <= 0L || incoming.triggerId != activeServiceTriggerId) return false
    if (isFocusReclaim) {
      return isSameRingingAlarmInstance(current, incoming)
    }
    if (shouldApplyIncoming(current, hasDismissed = false, incoming = incoming, isFocusReclaim = false)) {
      return false
    }
    return isSameRingingAlarmInstance(current, incoming)
  }

  fun isSameRingingAlarmInstance(
    current: ActiveAlarmParams,
    incoming: ActiveAlarmParams,
  ): Boolean {
    if (current.antiOversleepSessionId > 0L) {
      return incoming.antiOversleepSessionId == current.antiOversleepSessionId &&
        incoming.antiOversleepStage == current.antiOversleepStage &&
        incoming.antiOversleepStep == current.antiOversleepStep
    }
    if (current.antiOversleepV2SessionId > 0L) {
      return incoming.antiOversleepV2SessionId == current.antiOversleepV2SessionId &&
        incoming.antiOversleepV2RetriggerCount == current.antiOversleepV2RetriggerCount
    }
    return incoming.antiOversleepSessionId <= 0L &&
      incoming.antiOversleepV2SessionId <= 0L &&
      current.alarmId > 0L &&
      incoming.alarmId == current.alarmId &&
      current.hasSameAlarmConfig(incoming)
  }
}

/**
 * Final safety gate before dismissing an alarm in [com.example.ActiveAlarmActivity].
 *
 * Ensures any alarm configured with QR unlock (regular or anti-oversleep) cannot be dismissed
 * unless both the math streak and QR verification have completed (when a QR token exists on device).
 */
object ActiveAlarmDismissGuard {

  fun isQrUnlockRequired(
    params: ActiveAlarmParams?,
    activeSession: AntiOversleepSession?,
    hasIssuedQrToken: Boolean,
    isServiceQrRequired: Boolean = false,
  ): Boolean {
    if (!hasIssuedQrToken) return false
    val paramQr = params?.qrRequired == true
    val sessionQr = activeSession != null && activeSession.isRinging && activeSession.qrRequired
    return paramQr || sessionQr || isServiceQrRequired
  }

  fun canDismiss(
    params: ActiveAlarmParams?,
    activeSession: AntiOversleepSession?,
    hasIssuedQrToken: Boolean,
    isMathCompleted: Boolean,
    isQrVerified: Boolean,
    isServiceQrRequired: Boolean = false,
  ): Boolean {
    if (!isMathCompleted) return false
    if (isQrUnlockRequired(params, activeSession, hasIssuedQrToken, isServiceQrRequired) && !isQrVerified) {
      return false
    }
    return true
  }
}

/**
 * Snapshot of the alarm currently ringing inside [AlarmService], used by [AlarmServiceStartDecider]
 * and [AlarmServiceStopGuard] to keep service lifecycle operations idempotent and race-free.
 */
data class ActiveRingingAlarmState(
  val isAlarmActive: Boolean,
  val alarmId: Long = -1L,
  val triggerId: Long = 0L,
  val qrRequired: Boolean = false,
  val antiOversleepSessionId: Long = 0L,
  val antiOversleepStage: AntiOversleepStage = AntiOversleepStage.SECOND_SLEEP,
  val antiOversleepStep: Int = -1,
  val antiOversleepV2SessionId: Long = 0L,
  val antiOversleepV2RetriggerCount: Int = 0,
  val isTestAlarm: Boolean = false,
)

enum class AlarmServiceStartDecision {
  START_OR_REPLACE,
  KEEP_EXISTING,
}

/**
 * Pure decision logic for [AlarmService.onStartCommand] (`ACTION_START_ALARM`).
 *
 * Prevents duplicate / overlapping start intents for an already-ringing alarm from tearing down
 * `MediaPlayer` (cutting audio mid-math/QR), re-posting `fullScreenIntent` (triggering a spurious
 * open animation), or mutating `currentTriggerId` (causing dismissal to be rejected by
 * [AlarmServiceStopGuard] and restarting math from scratch).
 */
object AlarmServiceStartDecider {

  fun resolve(
    current: ActiveRingingAlarmState,
    incoming: AlarmTriggerPayload,
    incomingTriggerId: Long,
    incomingIsTest: Boolean = false,
  ): AlarmServiceStartDecision {
    if (!current.isAlarmActive) {
      return AlarmServiceStartDecision.START_OR_REPLACE
    }
    if (incomingTriggerId > 0L && current.triggerId > 0L && incomingTriggerId == current.triggerId) {
      return AlarmServiceStartDecision.KEEP_EXISTING
    }
    // A real scheduled/session alarm always supersedes a ringing test alarm.
    if (current.isTestAlarm && !incomingIsTest) {
      return AlarmServiceStartDecision.START_OR_REPLACE
    }

    // Active v1 anti-oversleep alarm: only advance to a strictly newer step or THIRD_SLEEP stage
    // within the same session; ignore duplicate deliveries and unrelated alarms.
    if (current.antiOversleepSessionId > 0L) {
      if (incoming.antiOversleepSessionId != current.antiOversleepSessionId) {
        return AlarmServiceStartDecision.KEEP_EXISTING
      }
      if (
        current.antiOversleepStage == AntiOversleepStage.THIRD_SLEEP &&
        incoming.antiOversleepStage == AntiOversleepStage.SECOND_SLEEP
      ) {
        return AlarmServiceStartDecision.KEEP_EXISTING
      }
      if (
        incoming.antiOversleepStage == current.antiOversleepStage &&
        incoming.antiOversleepStep <= current.antiOversleepStep
      ) {
        return AlarmServiceStartDecision.KEEP_EXISTING
      }
      return AlarmServiceStartDecision.START_OR_REPLACE
    }

    // Active v2 / anti-doze re-trigger alarm: only advance to a strictly newer retrigger count.
    if (current.antiOversleepV2SessionId > 0L) {
      if (incoming.antiOversleepV2SessionId != current.antiOversleepV2SessionId) {
        return AlarmServiceStartDecision.KEEP_EXISTING
      }
      return if (incoming.antiOversleepV2RetriggerCount > current.antiOversleepV2RetriggerCount) {
        AlarmServiceStartDecision.START_OR_REPLACE
      } else {
        AlarmServiceStartDecision.KEEP_EXISTING
      }
    }

    // Active QR-required regular alarm: never replace with another regular/test alarm, even if
    // the incoming alarm also requires QR (e.g. duplicate recovery or back-to-back scheduled alarm).
    if (current.qrRequired) {
      if (incoming.antiOversleepSessionId > 0L || incoming.antiOversleepV2SessionId > 0L) {
        return AlarmServiceStartDecision.START_OR_REPLACE
      }
      return AlarmServiceStartDecision.KEEP_EXISTING
    }

    // Active regular non-QR alarm: keep existing if another non-QR regular/test alarm arrives so
    // an in-progress math streak and sound playback are not abruptly cut; still allow upgrading
    // to a QR-required or anti-oversleep v1/v2 alarm.
    if (
      incoming.antiOversleepSessionId <= 0L &&
      incoming.antiOversleepV2SessionId <= 0L &&
      !incoming.qrRequired
    ) {
      return AlarmServiceStartDecision.KEEP_EXISTING
    }

    return AlarmServiceStartDecision.START_OR_REPLACE
  }
}

/**
 * Pure guard for [AlarmService.ACTION_STOP_ALARM].
 *
 * When a new alarm triggers right as an outgoing [com.example.ActiveAlarmActivity] sends
 * `ACTION_STOP_ALARM`, matching [stopTriggerId] against [currentTriggerId] prevents the stale
 * stop intent from abruptly silencing the new alarm.
 */
object AlarmServiceStopGuard {
  fun shouldStop(
    stopTriggerId: Long,
    currentTriggerId: Long,
    isAlarmActive: Boolean,
  ): Boolean {
    if (!isAlarmActive) return true
    if (stopTriggerId <= 0L || currentTriggerId <= 0L) return true
    return stopTriggerId == currentTriggerId
  }

  /**
   * Extended stop guard for verified user dismissal from [com.example.ActiveAlarmActivity].
   *
   * Allows stopping when either `stopTriggerId` matches `current.triggerId` OR the stop request
   * explicitly identifies the exact same ringing alarm instance (v1 session+stage+step, v2
   * session+retriggerCount, or same regular `alarmId`), while still blocking stale stops from a
   * previous alarm once a genuinely different alarm has taken over.
   */
  fun shouldStopForDismiss(
    current: ActiveRingingAlarmState,
    stopTriggerId: Long,
    stopAlarmId: Long = -1L,
    stopAntiOversleepSessionId: Long = 0L,
    stopAntiOversleepStage: AntiOversleepStage = AntiOversleepStage.SECOND_SLEEP,
    stopAntiOversleepStep: Int = -1,
    stopAntiOversleepV2SessionId: Long = 0L,
    stopAntiOversleepV2RetriggerCount: Int = 0,
  ): Boolean {
    if (!current.isAlarmActive) return true
    if (shouldStop(stopTriggerId, current.triggerId, isAlarmActive = true)) return true

    if (current.antiOversleepSessionId > 0L) {
      return stopAntiOversleepSessionId == current.antiOversleepSessionId &&
        stopAntiOversleepStage == current.antiOversleepStage &&
        stopAntiOversleepStep == current.antiOversleepStep
    }
    if (current.antiOversleepV2SessionId > 0L) {
      return stopAntiOversleepV2SessionId == current.antiOversleepV2SessionId &&
        stopAntiOversleepV2RetriggerCount == current.antiOversleepV2RetriggerCount
    }
    return stopAntiOversleepSessionId <= 0L &&
      stopAntiOversleepV2SessionId <= 0L &&
      current.alarmId > 0L &&
      stopAlarmId == current.alarmId
  }
}

/**
 * Guards math option taps against duplicate dispatch on the same problem token or rapid
 * post-freeze tap bursts so a single user tap can never accidentally advance an extra step.
 */
object MathAnswerTapGuard {
  const val MIN_ANSWER_INTERVAL_MS: Long = 180L

  fun shouldAcceptTap(
    isMathCompleted: Boolean,
    tappedProblemToken: Int,
    currentProblemToken: Int,
    lastAcceptedAtMillis: Long,
    nowMillis: Long,
    minIntervalMs: Long = MIN_ANSWER_INTERVAL_MS,
  ): Boolean {
    if (isMathCompleted) return false
    if (tappedProblemToken != currentProblemToken) return false
    if (lastAcceptedAtMillis > 0L) {
      val elapsed = nowMillis - lastAcceptedAtMillis
      if (elapsed in 0L until minIntervalMs) return false
    }
    return true
  }
}
