package com.example

import com.example.alarm.ActiveAlarmIntentDecider
import com.example.alarm.ActiveAlarmParams
import com.example.alarm.AlarmTriggerDecision
import com.example.alarm.AlarmTriggerPayload
import com.example.alarm.AlarmTriggerResolver
import com.example.data.model.AlarmEntity
import com.example.math.MathProblemGenerator
import com.example.util.ActivityMonitorMode
import com.example.util.AntiOversleepStateMachine
import com.example.util.LiveUpdatesHelper
import com.example.util.AntiOversleepV2ActivityEvaluator
import com.example.util.AntiOversleepV2BootAction
import com.example.util.AntiOversleepV2Phase
import com.example.util.AntiOversleepV2StateMachine
import com.example.util.AntiOversleepV2TickResult
import com.example.util.PhysicalMotionFilter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AntiOversleepV2UnitTest {

  @Test
  fun physicalMotionFilter_stationaryPhoneNeverTriggers() {
    val filter = PhysicalMotionFilter()
    var t = 1_000L
    repeat(30) {
      assertFalse(filter.onAccelerometerSample(0f, 0f, 9.81f, t))
      t += 200L
    }
  }

  @Test
  fun physicalMotionFilter_ignoresStationaryNoiseAndSparseSpikes() {
    val filter = PhysicalMotionFilter()
    var t = 1_000L
    // Values that exceed the old overly sensitive thresholds (0.65 / 0.30) but stay below the
    // balanced thresholds (1.05 / 0.45) must remain ignored.
    repeat(10) {
      assertFalse(filter.onLinearAccelerationSample(0.75f, 0.25f, 0.2f, t))
      assertFalse(filter.onGyroscopeSample(0.35f, 0.1f, 0.05f, t + 100L))
      t += 400L
    }

    // Two sparse strong impulses separated beyond the burst window (7s) must not trigger.
    assertFalse(filter.onLinearAccelerationSample(1.5f, 0f, 0f, 10_000L))
    assertFalse(filter.onLinearAccelerationSample(1.5f, 0f, 0f, 18_000L))
  }

  @Test
  fun physicalMotionFilter_rejectsSingleBedBumpAndAcceptsSustainedMovement() {
    val filter = PhysicalMotionFilter()
    // Single impulse should not confirm intentional handling.
    assertFalse(filter.onLinearAccelerationSample(1.3f, 0f, 0f, 1_000L))
    // Another spike too close (< 300ms) is ignored as the same shock.
    assertFalse(filter.onLinearAccelerationSample(1.3f, 0f, 0f, 1_150L))
    // A second distinct impulse within the burst window confirms human handling.
    assertTrue(filter.onLinearAccelerationSample(1.2f, 0.2f, 0f, 1_500L))
    // Burst resets after confirmation, so next single impulse alone returns false.
    assertFalse(filter.onLinearAccelerationSample(1.3f, 0f, 0f, 2_000L))
  }

  @Test
  fun physicalMotionFilter_detectsTiltAndGyroscopeHandling() {
    val accelFilter = PhysicalMotionFilter()
    // Establish flat gravity baseline.
    assertFalse(accelFilter.onAccelerometerSample(0f, 0f, 9.81f, 1_000L))
    // Pick up and tilt phone significantly across two separated samples.
    assertFalse(accelFilter.onAccelerometerSample(0f, 6.9f, 6.9f, 1_500L))
    assertTrue(accelFilter.onAccelerometerSample(0f, 8.5f, 4.9f, 2_000L))

    val gyroFilter = PhysicalMotionFilter()
    assertFalse(gyroFilter.onGyroscopeSample(0.30f, 0.05f, 0f, 1_000L))
    assertFalse(gyroFilter.onGyroscopeSample(0.50f, 0f, 0f, 1_500L))
    assertTrue(gyroFilter.onGyroscopeSample(0.55f, 0.1f, 0f, 2_000L))

    gyroFilter.reset()
    assertFalse(gyroFilter.onGyroscopeSample(0.55f, 0f, 0f, 2_500L))
  }

  @Test
  fun activityEvaluator_requiresBothPhysicalAndSoftwareWithinWindow() {
    val now = 100_000L
    // Physical only or software only must not qualify.
    assertFalse(AntiOversleepV2ActivityEvaluator.isCombinedHumanActivity(now, 0L, now))
    assertFalse(AntiOversleepV2ActivityEvaluator.isCombinedHumanActivity(0L, now, now))

    // Separated by more than 20s must not qualify.
    assertFalse(
      AntiOversleepV2ActivityEvaluator.isCombinedHumanActivity(
        lastPhysicalAtMillis = now - 25_000L,
        lastSoftwareAtMillis = now,
        nowMillis = now,
      )
    )

    // Both within 20s qualifies.
    assertTrue(
      AntiOversleepV2ActivityEvaluator.isCombinedHumanActivity(
        lastPhysicalAtMillis = now - 8_000L,
        lastSoftwareAtMillis = now - 2_000L,
        nowMillis = now,
      )
    )

    // Vibration suppression lasts for 3 seconds after our own warning buzz.
    assertTrue(AntiOversleepV2ActivityEvaluator.isSuppressedByVibration(now - 500L, now))
    assertTrue(AntiOversleepV2ActivityEvaluator.isSuppressedByVibration(now - 3_000L, now))
    assertFalse(AntiOversleepV2ActivityEvaluator.isSuppressedByVibration(now - 3_001L, now))
  }

  @Test
  fun stateMachine_startSessionClampsBoundsAndMonitorWindow() {
    val session = AntiOversleepV2StateMachine.startSession(
      sessionId = 0L,
      sourceAlarmId = 7L,
      label = "朝テスト",
      difficulty = MathProblemGenerator.DIFF_HARD,
      requiredCorrectCount = 0,
      useDeviceVolume = false,
      volumePercent = 150,
      vibrate = true,
      qrRequired = true,
      inactivityMinutes = 20,
      confirmSeconds = 3,
      monitorMinutes = 5, // smaller than inactivityMinutes -> raised to 20
      nowMillis = 10_000L,
      bootCount = 4,
    )

    assertEquals(1L, session.sessionId)
    assertEquals(1, session.requiredCorrectCount)
    assertEquals(100, session.volumePercent)
    assertEquals(20, session.inactivityMinutes)
    assertEquals(AntiOversleepV2StateMachine.MIN_CONFIRM_SECONDS, session.confirmSeconds)
    assertEquals(20, session.monitorMinutes)
    assertEquals(10_000L + 20 * 60_000L, session.monitorEndsAtMillis)
    assertEquals(AntiOversleepV2Phase.MONITORING, session.phase)
    assertEquals(4, session.bootCount)
  }

  @Test
  fun stateMachine_physicalOrSoftwareActivityResetsTimerIndependently() {
    val t0 = 1_000_000L
    val session = AntiOversleepV2StateMachine.startSession(
      sessionId = 10L,
      sourceAlarmId = 1L,
      label = "起床",
      difficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCorrectCount = 3,
      useDeviceVolume = true,
      volumePercent = 80,
      vibrate = true,
      qrRequired = false,
      inactivityMinutes = 5,
      confirmSeconds = 30,
      monitorMinutes = 30,
      nowMillis = t0,
    )

    // Confirmed physical movement while screen is off/locked at t0 + 2m resets the timer.
    val afterPhysicalOnly = AntiOversleepV2StateMachine.recordPhysicalActivity(
      current = session,
      nowMillis = t0 + 120_000L,
      isSoftwareCurrentlyInteractiveUnlocked = false,
    )!!
    assertEquals(t0 + 120_000L, afterPhysicalOnly.lastPhysicalActivityAtMillis)
    assertEquals(t0, afterPhysicalOnly.lastSoftwareActivityAtMillis)
    assertEquals(t0 + 120_000L, afterPhysicalOnly.lastVerifiedActivityAtMillis)

    // Software tap/operation alone at t0 + 4m (phone resting flat without moving) also resets it.
    val afterSoftwareOnly = AntiOversleepV2StateMachine.recordSoftwareActivity(
      current = afterPhysicalOnly,
      nowMillis = t0 + 240_000L,
    )!!
    assertEquals(t0 + 240_000L, afterSoftwareOnly.lastSoftwareActivityAtMillis)
    assertEquals(t0 + 240_000L, afterSoftwareOnly.lastVerifiedActivityAtMillis)

    // At t0 + 9m (5m after the last software operation at t0 + 4m), wake check triggers.
    val tick = AntiOversleepV2StateMachine.evaluateTick(afterSoftwareOnly, t0 + 540_000L)
    assertTrue(tick is AntiOversleepV2TickResult.TriggerWakeCheck)
    val pending = (tick as AntiOversleepV2TickResult.TriggerWakeCheck).session
    assertEquals(AntiOversleepV2Phase.WAKE_CHECK_PENDING, pending.phase)
    assertEquals(1, pending.wakeCheckCount)
    assertEquals(t0 + 570_000L, pending.confirmDeadlineAtMillis)
  }

  @Test
  fun stateMachine_combinedPhysicalAndSoftwareResetsTimerAndCompletesMonitoring() {
    val t0 = 1_000_000L
    var session = AntiOversleepV2StateMachine.startSession(
      sessionId = 11L,
      sourceAlarmId = 2L,
      label = "通勤",
      difficulty = MathProblemGenerator.DIFF_EASY,
      requiredCorrectCount = 2,
      useDeviceVolume = true,
      volumePercent = 70,
      vibrate = true,
      qrRequired = false,
      inactivityMinutes = 5,
      confirmSeconds = 30,
      monitorMinutes = 10,
      nowMillis = t0,
    )

    // At t0 + 4m, user handles the phone while unlocked & interactive -> both physical & software verified.
    session = AntiOversleepV2StateMachine.recordPhysicalActivity(
      current = session,
      nowMillis = t0 + 240_000L,
      isSoftwareCurrentlyInteractiveUnlocked = true,
    )!!
    assertEquals(t0 + 240_000L, session.lastPhysicalActivityAtMillis)
    assertEquals(t0 + 240_000L, session.lastSoftwareActivityAtMillis)
    assertEquals(t0 + 240_000L, session.lastVerifiedActivityAtMillis)

    // At t0 + 6m, still well within 5m of lastVerifiedActivityAtMillis (t0 + 4m).
    val midTick = AntiOversleepV2StateMachine.evaluateTick(session, t0 + 360_000L)
    assertTrue(midTick is AntiOversleepV2TickResult.Continue)

    // At t0 + 8m, physical followed 5s later by software activity verifies again.
    session = AntiOversleepV2StateMachine.recordPhysicalActivity(
      current = session,
      nowMillis = t0 + 480_000L,
      isSoftwareCurrentlyInteractiveUnlocked = false,
    )!!
    session = AntiOversleepV2StateMachine.recordSoftwareActivity(
      current = session,
      nowMillis = t0 + 485_000L,
    )!!
    assertEquals(t0 + 485_000L, session.lastVerifiedActivityAtMillis)

    // At t0 + 10m (monitorEndsAtMillis), inactivity deadline is t0 + 13m05s -> session completes.
    val endTick = AntiOversleepV2StateMachine.evaluateTick(session, t0 + 600_000L)
    assertEquals(AntiOversleepV2TickResult.Completed, endTick)
  }

  @Test
  fun stateMachine_wakeCheckConfirmedAndTimeoutRetriggerFlow() {
    val t0 = 2_000_000L
    val session = AntiOversleepV2StateMachine.startSession(
      sessionId = 22L,
      sourceAlarmId = 3L,
      label = "早起き",
      difficulty = MathProblemGenerator.DIFF_HARD,
      requiredCorrectCount = 4,
      useDeviceVolume = false,
      volumePercent = 90,
      vibrate = true,
      qrRequired = true,
      inactivityMinutes = 5,
      confirmSeconds = 30,
      monitorMinutes = 15,
      nowMillis = t0,
    )

    // First inactivity -> wake check pending.
    val firstCheck = AntiOversleepV2StateMachine.evaluateTick(session, t0 + 300_000L)
    assertTrue(firstCheck is AntiOversleepV2TickResult.TriggerWakeCheck)
    val pending1 = (firstCheck as AntiOversleepV2TickResult.TriggerWakeCheck).session

    // User taps "起きています（確認）" within 10 seconds -> returns to MONITORING.
    val resumed = AntiOversleepV2StateMachine.onWakeCheckConfirmed(pending1, t0 + 310_000L)
    assertNotNull(resumed)
    assertEquals(AntiOversleepV2Phase.MONITORING, resumed!!.phase)
    assertEquals(1, resumed.confirmedCheckCount)
    assertEquals(t0 + 310_000L, resumed.lastVerifiedActivityAtMillis)

    // Second inactivity 5 minutes later -> wake check pending again.
    val secondCheck = AntiOversleepV2StateMachine.evaluateTick(resumed, t0 + 610_000L)
    assertTrue(secondCheck is AntiOversleepV2TickResult.TriggerWakeCheck)
    val pending2 = (secondCheck as AntiOversleepV2TickResult.TriggerWakeCheck).session
    assertEquals(2, pending2.wakeCheckCount)

    // Before deadline -> still pending.
    val beforeDeadline = AntiOversleepV2StateMachine.evaluateTick(pending2, t0 + 639_000L)
    assertTrue(beforeDeadline is AntiOversleepV2TickResult.Continue)

    // Deadline expires -> TriggerReAlarm.
    val expired = AntiOversleepV2StateMachine.evaluateTick(pending2, t0 + 640_000L)
    assertTrue(expired is AntiOversleepV2TickResult.TriggerReAlarm)
    val ringing = (expired as AntiOversleepV2TickResult.TriggerReAlarm).session
    assertEquals(AntiOversleepV2Phase.RETRIGGER_RINGING, ringing.phase)
    assertEquals(1, ringing.retriggerCount)

    // User solves math + QR and dismisses the re-triggered alarm at t0 + 850_000L
    // (only 50s before original monitorEndsAtMillis t0 + 900_000L -> extended by full 5m).
    val afterDismiss = AntiOversleepV2StateMachine.onRetriggerAlarmDismissed(
      current = ringing,
      dismissedSessionId = 22L,
      nowMillis = t0 + 850_000L,
    )
    assertNotNull(afterDismiss)
    assertEquals(AntiOversleepV2Phase.MONITORING, afterDismiss!!.phase)
    assertEquals(t0 + 850_000L + 300_000L, afterDismiss.monitorEndsAtMillis)
    assertEquals(t0 + 850_000L, afterDismiss.lastVerifiedActivityAtMillis)
  }

  @Test
  fun stateMachine_wakeCheckConfirmedPastMonitorEndCompletesSession() {
    val t0 = 3_000_000L
    val session = AntiOversleepV2StateMachine.startSession(
      sessionId = 33L,
      sourceAlarmId = 4L,
      label = "終了境界",
      difficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCorrectCount = 2,
      useDeviceVolume = true,
      volumePercent = 80,
      vibrate = true,
      qrRequired = false,
      inactivityMinutes = 5,
      confirmSeconds = 30,
      monitorMinutes = 5,
      nowMillis = t0,
    )

    // Exactly at 5m, inactivity due equals monitorEndsAtMillis -> triggers wake check.
    val check = AntiOversleepV2StateMachine.evaluateTick(session, t0 + 300_000L)
    assertTrue(check is AntiOversleepV2TickResult.TriggerWakeCheck)
    val pending = (check as AntiOversleepV2TickResult.TriggerWakeCheck).session

    // Confirming at t0 + 305s (past monitorEndsAtMillis) completes the session cleanly.
    val afterConfirm = AntiOversleepV2StateMachine.onWakeCheckConfirmed(pending, t0 + 305_000L)
    assertNull(afterConfirm)
  }

  @Test
  fun stateMachine_vibrationPatternIsStrongTriplePulseWithMaxAmplitude() {
    assertArrayEquals(
      longArrayOf(0L, 600L, 180L, 600L, 180L, 600L),
      AntiOversleepV2StateMachine.WAKE_CHECK_VIBRATION_PATTERN,
    )
    assertArrayEquals(
      intArrayOf(0, 255, 0, 255, 0, 255),
      AntiOversleepV2StateMachine.WAKE_CHECK_VIBRATION_AMPLITUDES,
    )
  }

  @Test
  fun stateMachine_bootRecoveryRespectsUserSetting() {
    val t0 = 4_000_000L
    val monitoring = AntiOversleepV2StateMachine.startSession(
      sessionId = 44L,
      sourceAlarmId = 5L,
      label = "再起動テスト",
      difficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCorrectCount = 3,
      useDeviceVolume = true,
      volumePercent = 80,
      vibrate = true,
      qrRequired = false,
      inactivityMinutes = 5,
      confirmSeconds = 30,
      monitorMinutes = 20,
      nowMillis = t0,
      bootCount = 10,
    )

    // Default policy (resumeAfterReboot = false) clears session on reboot.
    assertEquals(
      AntiOversleepV2BootAction.ClearSession,
      AntiOversleepV2StateMachine.resolveBootAction(monitoring, t0 + 60_000L, resumeAfterReboot = false),
    )
    assertTrue(
      AntiOversleepV2StateMachine.shouldDiscardStaleSession(
        session = monitoring,
        currentBootCount = 11,
        resumeAfterReboot = false,
      )
    )
    assertFalse(
      AntiOversleepV2StateMachine.shouldDiscardStaleSession(
        session = monitoring,
        currentBootCount = 11,
        resumeAfterReboot = true,
      )
    )

    // When opt-in enabled, monitoring resumes and expired wake check immediately re-triggers.
    assertTrue(
      AntiOversleepV2StateMachine.resolveBootAction(monitoring, t0 + 60_000L, resumeAfterReboot = true)
        is AntiOversleepV2BootAction.ResumeMonitoring
    )
    val expiredPending = monitoring.copy(
      phase = AntiOversleepV2Phase.WAKE_CHECK_PENDING,
      confirmDeadlineAtMillis = t0 + 100_000L,
    )
    val bootAction = AntiOversleepV2StateMachine.resolveBootAction(
      expiredPending,
      t0 + 120_000L,
      resumeAfterReboot = true,
    )
    assertTrue(bootAction is AntiOversleepV2BootAction.TriggerReAlarmImmediately)
  }

  @Test
  fun integration_payloadAndV1CarryV2SettingsAndIntentDeciderProtectsV2Alarm() {
    val entity = AlarmEntity(
      id = 99L,
      hour = 7,
      minute = 0,
      isEnabled = true,
      label = "v2テスト",
      difficulty = MathProblemGenerator.DIFF_EXPERT,
      requiredCorrectCount = 3,
      antiOversleepEnabled = true,
      antiOversleepIntervalMinutes = 5,
      antiOversleepRepeatCount = 2,
      antiOversleepV2Enabled = true,
      antiOversleepV2InactivityMinutes = 7,
      antiOversleepV2ConfirmSeconds = 45,
      antiOversleepV2MonitorMinutes = 40,
    )

    val payload = AlarmTriggerPayload.fromAlarmEntity(entity)
    assertTrue(payload.antiOversleepV2Enabled)
    assertEquals(7, payload.antiOversleepV2InactivityMinutes)
    assertEquals(45, payload.antiOversleepV2ConfirmSeconds)
    assertEquals(40, payload.antiOversleepV2MonitorMinutes)

    // Lock-screen test disables v2 so test alarms never lock the app.
    val testDecision = AlarmTriggerResolver.resolve(
      intentPayload = payload,
      isLockScreenTest = true,
      isExistingSessionTrigger = false,
      dbAlarm = null,
      dbLookupSucceeded = false,
      activeSession = null,
    )
    assertTrue(testDecision is AlarmTriggerDecision.Fire)
    assertFalse((testDecision as AlarmTriggerDecision.Fire).payload.antiOversleepV2Enabled)

    // V1 session preserves v2 config so v2 starts right after v1 completes.
    val v1Session = AntiOversleepStateMachine.startInitialSession(
      existing = null,
      sessionId = 500L,
      sourceAlarmId = entity.id,
      label = entity.label,
      difficulty = entity.difficulty,
      requiredCorrectCount = entity.requiredCorrectCount,
      useDeviceVolume = entity.useDeviceVolume,
      volumePercent = entity.volumePercent,
      vibrate = entity.vibrate,
      qrRequired = entity.qrRequired,
      intervalMinutes = entity.antiOversleepIntervalMinutes,
      repeatCount = entity.antiOversleepRepeatCount,
      nowMillis = 1_000L,
      antiOversleepV2Enabled = entity.antiOversleepV2Enabled,
      antiOversleepV2InactivityMinutes = entity.antiOversleepV2InactivityMinutes,
      antiOversleepV2ConfirmSeconds = entity.antiOversleepV2ConfirmSeconds,
      antiOversleepV2MonitorMinutes = entity.antiOversleepV2MonitorMinutes,
    )!!
    assertTrue(v1Session.antiOversleepV2Enabled)
    assertEquals(7, v1Session.antiOversleepV2InactivityMinutes)
    assertEquals(45, v1Session.antiOversleepV2ConfirmSeconds)
    assertEquals(40, v1Session.antiOversleepV2MonitorMinutes)

    // Active v2 re-triggered alarm must not be hijacked by an unrelated alarm intent.
    val currentV2 = ActiveAlarmParams(
      alarmId = 99L,
      triggerId = 1001L,
      label = "v2再アラーム",
      baseDifficulty = MathProblemGenerator.DIFF_EXPERT,
      requiredCount = 3,
      useDeviceVolume = true,
      volumePercent = 80,
      qrRequired = false,
      antiOversleepSessionId = 0L,
      antiOversleepStep = -1,
      antiOversleepTotal = 0,
      antiOversleepIntervalMinutes = 5,
      launchNonce = 1L,
      antiOversleepV2SessionId = 777L,
      antiOversleepV2RetriggerCount = 1,
    )
    val unrelated = currentV2.copy(
      alarmId = 100L,
      triggerId = 1002L,
      antiOversleepV2SessionId = 0L,
      antiOversleepV2RetriggerCount = 0,
    )
    assertFalse(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = currentV2,
        hasDismissed = false,
        incoming = unrelated,
        isFocusReclaim = false,
      )
    )
  }

  @Test
  fun antiDozeMode_usesDistinctCopyAndReusesSharedStateMachine() {
    assertEquals(ActivityMonitorMode.ANTI_OVERSLEEP_V2, ActivityMonitorMode.fromName(null))
    assertEquals(ActivityMonitorMode.ANTI_OVERSLEEP_V2, ActivityMonitorMode.fromName("UNKNOWN"))
    assertEquals(ActivityMonitorMode.ANTI_DOZE, ActivityMonitorMode.fromName("ANTI_DOZE"))

    assertEquals("寝落ち対策", ActivityMonitorMode.ANTI_DOZE.displayName)
    assertTrue(ActivityMonitorMode.ANTI_DOZE.warningTitle != ActivityMonitorMode.ANTI_OVERSLEEP_V2.warningTitle)

    val now = 10_000L
    val session = AntiOversleepV2StateMachine.startSession(
      sessionId = 123L,
      sourceAlarmId = 45L,
      label = "夜の寝落ち対策",
      difficulty = MathProblemGenerator.DIFF_HARD,
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 80,
      vibrate = true,
      qrRequired = true,
      inactivityMinutes = 5,
      confirmSeconds = 30,
      monitorMinutes = 60,
      nowMillis = now,
      mode = ActivityMonitorMode.ANTI_DOZE,
    )
    assertTrue(session.isAntiDoze)
    assertEquals(ActivityMonitorMode.ANTI_DOZE, session.mode)

    // Inactivity transitions to wake-check warning and preserves ANTI_DOZE mode.
    val tickWarning = AntiOversleepV2StateMachine.evaluateTick(session, now + 5 * 60_000L)
    assertTrue(tickWarning is AntiOversleepV2TickResult.TriggerWakeCheck)
    val pending = (tickWarning as AntiOversleepV2TickResult.TriggerWakeCheck).session
    assertEquals(ActivityMonitorMode.ANTI_DOZE, pending.mode)

    // Missing confirmation triggers alarm ringing while preserving mode and QR requirement.
    val tickAlarm = AntiOversleepV2StateMachine.evaluateTick(pending, pending.confirmDeadlineAtMillis)
    assertTrue(tickAlarm is AntiOversleepV2TickResult.TriggerReAlarm)
    val ringing = (tickAlarm as AntiOversleepV2TickResult.TriggerReAlarm).session
    assertTrue(ringing.isAntiDoze)
    assertTrue(ringing.qrRequired)
    assertEquals(1, ringing.retriggerCount)

    // Live Updates chip text reflects anti-doze mode distinctly.
    assertEquals(
      "寝落ち1",
      LiveUpdatesHelper.formatAlarmChipText(
        antiOversleepSessionId = 0L,
        antiOversleepStep = -1,
        antiOversleepTotal = 0,
        v2SessionId = ringing.sessionId,
        v2RetriggerCount = ringing.retriggerCount,
        monitorMode = ringing.mode,
      )
    )
  }

  @Test
  fun alarmTriggerResolver_antiDozeIsNeverScheduledAndKeepsAlarmConfigForTest() {
    val dozeRule = AlarmEntity(
      id = 77L,
      hour = 23,
      minute = 30,
      label = "寝落ち防止",
      isEnabled = true,
      daysOfWeek = 0,
      difficulty = MathProblemGenerator.DIFF_EXPERT,
      requiredCorrectCount = 4,
      useDeviceVolume = false,
      volumePercent = 90,
      vibrate = true,
      qrRequired = true,
      antiOversleepV2Enabled = true,
      antiOversleepV2InactivityMinutes = 6,
      antiOversleepV2ConfirmSeconds = 40,
      antiOversleepV2MonitorMinutes = 45,
      isAntiDoze = true,
    )
    val payload = AlarmTriggerPayload.fromAlarmEntity(dozeRule)
    assertTrue(payload.isAntiDoze)
    assertEquals(ActivityMonitorMode.ANTI_DOZE, payload.monitorMode)

    // Any stale scheduled broadcast for an anti-doze rule must be ignored and cancelled.
    val scheduledDecision = AlarmTriggerResolver.resolve(
      intentPayload = payload,
      isLockScreenTest = false,
      isExistingSessionTrigger = false,
      dbAlarm = dozeRule,
      dbLookupSucceeded = true,
      activeSession = null,
    )
    assertEquals(AlarmTriggerDecision.IgnoreAndCancelAlarm(77L), scheduledDecision)

    // Even when DB lookup fails, stale scheduled anti-doze extras must not fire.
    val fallbackDecision = AlarmTriggerResolver.resolve(
      intentPayload = payload,
      isLockScreenTest = false,
      isExistingSessionTrigger = false,
      dbAlarm = null,
      dbLookupSucceeded = false,
      activeSession = null,
    )
    assertEquals(AlarmTriggerDecision.IgnoreAndCancelAlarm(77L), fallbackDecision)

    // Manual alarm test still fires with the configured math/QR/volume alarm settings.
    val testDecision = AlarmTriggerResolver.resolve(
      intentPayload = payload,
      isLockScreenTest = true,
      isExistingSessionTrigger = false,
      dbAlarm = dozeRule,
      dbLookupSucceeded = true,
      activeSession = null,
    )
    assertTrue(testDecision is AlarmTriggerDecision.Fire)
    val testFire = (testDecision as AlarmTriggerDecision.Fire).payload
    assertFalse(testFire.antiOversleepV2Enabled)
    assertEquals(MathProblemGenerator.DIFF_EXPERT, testFire.difficulty)
    assertEquals(4, testFire.requiredCorrectCount)
    assertEquals(90, testFire.volumePercent)
    assertTrue(testFire.qrRequired)
  }

  @Test
  fun shouldScheduleEvaluateAlarm_reschedulesAfterConsumedOrEarlyTickAndSmallShift() {
    val scheduledAt = 300_000L

    // Small shift (+8s) while the previously scheduled alarm is still far in the future -> skip redundant reschedule.
    assertFalse(
      AntiOversleepV2StateMachine.shouldScheduleEvaluateAlarm(
        triggerAtMillis = scheduledAt + 8_000L,
        lastScheduledAtMillis = scheduledAt,
        nowMillis = 100_000L,
        force = false,
      )
    )

    // Large shift (>= 20s) while still in the future -> must reschedule.
    assertTrue(
      AntiOversleepV2StateMachine.shouldScheduleEvaluateAlarm(
        triggerAtMillis = scheduledAt + 25_000L,
        lastScheduledAtMillis = scheduledAt,
        nowMillis = 100_000L,
        force = false,
      )
    )

    // Previously scheduled alarm just fired (even 500ms early) and new target is only +8s later:
    // the OS alarm has been consumed so we MUST schedule a new alarm instead of dropping it!
    assertTrue(
      AntiOversleepV2StateMachine.shouldScheduleEvaluateAlarm(
        triggerAtMillis = scheduledAt + 8_000L,
        lastScheduledAtMillis = scheduledAt,
        nowMillis = scheduledAt - 500L,
        force = false,
      )
    )

    // After cancel or onEvaluateTickAlarmFired resets lastScheduledAtMillis to 0 -> must schedule.
    assertTrue(
      AntiOversleepV2StateMachine.shouldScheduleEvaluateAlarm(
        triggerAtMillis = scheduledAt + 8_000L,
        lastScheduledAtMillis = 0L,
        nowMillis = 100_000L,
        force = false,
      )
    )

    // Invalid trigger timestamp -> never schedule.
    assertFalse(
      AntiOversleepV2StateMachine.shouldScheduleEvaluateAlarm(
        triggerAtMillis = 0L,
        lastScheduledAtMillis = 0L,
        nowMillis = 100_000L,
        force = true,
      )
    )
  }

  @Test
  fun physicalMotionFilter_recoversFromBackwardClockJump() {
    val filter = PhysicalMotionFilter()
    assertFalse(filter.onLinearAccelerationSample(1.5f, 0f, 0f, 50_000L))
    // Clock jumps backward to 10_000L: filter must reset cleanly instead of stalling until 50_300L.
    assertFalse(filter.onLinearAccelerationSample(1.5f, 0f, 0f, 10_000L))
    assertTrue(filter.onLinearAccelerationSample(1.5f, 0f, 0f, 10_500L))
  }

  @Test
  fun stateMachine_corruptedZeroConfirmDeadlineExpiresCleanlyAndWillCompleteFlagAccurate() {
    val t0 = 1_000_000L
    val session = AntiOversleepV2StateMachine.startSession(
      sessionId = 55L,
      sourceAlarmId = 8L,
      label = "境界テスト",
      difficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCorrectCount = 3,
      useDeviceVolume = true,
      volumePercent = 80,
      vibrate = true,
      qrRequired = false,
      inactivityMinutes = 5,
      confirmSeconds = 30,
      monitorMinutes = 10,
      nowMillis = t0,
    )
    // Early in the session (10m left, 5m inactivity): wake check can still occur.
    assertFalse(session.willCompleteWithoutWakeCheck)

    // Activity at t0 + 6m (4m left < 5m inactivity): monitoring will complete without wake check.
    val nearEnd = AntiOversleepV2StateMachine.recordSoftwareActivity(session, t0 + 360_000L)!!
    assertTrue(nearEnd.willCompleteWithoutWakeCheck)

    // Corrupted WAKE_CHECK_PENDING with confirmDeadlineAtMillis == 0 must expire into re-alarm
    // instead of wedging indefinitely.
    val corruptedPending = session.copy(
      phase = AntiOversleepV2Phase.WAKE_CHECK_PENDING,
      confirmDeadlineAtMillis = 0L,
    )
    val tick = AntiOversleepV2StateMachine.evaluateTick(corruptedPending, t0 + 60_000L)
    assertTrue(tick is AntiOversleepV2TickResult.TriggerReAlarm)

    val bootAction = AntiOversleepV2StateMachine.resolveBootAction(
      corruptedPending,
      t0 + 60_000L,
      resumeAfterReboot = true,
    )
    assertTrue(bootAction is AntiOversleepV2BootAction.TriggerReAlarmImmediately)
  }
}
