package com.example

import com.example.alarm.ActiveAlarmIntentDecider
import com.example.alarm.ActiveAlarmParams
import com.example.alarm.AlarmTriggerDecision
import com.example.alarm.AlarmTriggerPayload
import com.example.alarm.AlarmTriggerResolver
import com.example.data.model.AlarmEntity
import com.example.math.MathProblemGenerator
import com.example.util.AntiOversleepStateMachine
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
    // Values that exceed the old overly sensitive thresholds (0.65 / 0.30) must stay ignored.
    repeat(10) {
      assertFalse(filter.onLinearAccelerationSample(0.9f, 0.3f, 0.2f, t))
      assertFalse(filter.onGyroscopeSample(0.45f, 0.1f, 0.05f, t + 100L))
      t += 400L
    }

    // Two sparse strong impulses separated beyond the burst window (5s) must not trigger.
    assertFalse(filter.onLinearAccelerationSample(2.0f, 0f, 0f, 10_000L))
    assertFalse(filter.onLinearAccelerationSample(2.0f, 0f, 0f, 12_000L))
    assertFalse(filter.onLinearAccelerationSample(2.0f, 0f, 0f, 16_000L))
  }

  @Test
  fun physicalMotionFilter_rejectsSingleBedBumpAndAcceptsSustainedMovement() {
    val filter = PhysicalMotionFilter()
    // Single impulse should not confirm intentional handling.
    assertFalse(filter.onLinearAccelerationSample(2.0f, 0f, 0f, 1_000L))
    // Another spike too close (< 300ms) is ignored as the same shock.
    assertFalse(filter.onLinearAccelerationSample(2.0f, 0f, 0f, 1_150L))
    // A second distinct impulse is still not enough (requires 3 impulses).
    assertFalse(filter.onLinearAccelerationSample(1.8f, 0.2f, 0f, 1_500L))
    // A third distinct impulse within the burst window confirms human handling.
    assertTrue(filter.onLinearAccelerationSample(1.9f, 0.3f, 0f, 2_000L))
    // Burst resets after confirmation, so next single impulse alone returns false.
    assertFalse(filter.onLinearAccelerationSample(2.0f, 0f, 0f, 2_500L))
  }

  @Test
  fun physicalMotionFilter_detectsTiltAndGyroscopeHandling() {
    val accelFilter = PhysicalMotionFilter()
    // Establish flat gravity baseline.
    assertFalse(accelFilter.onAccelerometerSample(0f, 0f, 9.81f, 1_000L))
    // Pick up and tilt phone significantly across three separated samples.
    assertFalse(accelFilter.onAccelerometerSample(0f, 6.9f, 6.9f, 1_500L))
    assertFalse(accelFilter.onAccelerometerSample(0f, 8.5f, 4.9f, 2_000L))
    assertTrue(accelFilter.onAccelerometerSample(0f, 9.2f, 3.4f, 2_500L))

    val gyroFilter = PhysicalMotionFilter()
    assertFalse(gyroFilter.onGyroscopeSample(0.45f, 0.05f, 0f, 1_000L))
    assertFalse(gyroFilter.onGyroscopeSample(0.75f, 0f, 0f, 1_500L))
    assertFalse(gyroFilter.onGyroscopeSample(0.80f, 0.1f, 0f, 2_000L))
    assertTrue(gyroFilter.onGyroscopeSample(0.70f, 0.1f, 0f, 2_500L))

    gyroFilter.reset()
    assertFalse(gyroFilter.onGyroscopeSample(0.80f, 0f, 0f, 3_000L))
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

    // Vibration suppression lasts for 2 seconds after our own buzz.
    assertTrue(AntiOversleepV2ActivityEvaluator.isSuppressedByVibration(now - 500L, now))
    assertTrue(AntiOversleepV2ActivityEvaluator.isSuppressedByVibration(now - 2_000L, now))
    assertFalse(AntiOversleepV2ActivityEvaluator.isSuppressedByVibration(now - 2_001L, now))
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
  fun stateMachine_physicalOnlyOrSoftwareOnlyDoesNotResetInactivityTimer() {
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

    // Physical movement while phone is locked (no software operation) at t0 + 2m.
    val afterPhysicalOnly = AntiOversleepV2StateMachine.recordPhysicalActivity(
      current = session,
      nowMillis = t0 + 120_000L,
      isSoftwareCurrentlyInteractiveUnlocked = false,
    )!!
    assertEquals(t0 + 120_000L, afterPhysicalOnly.lastPhysicalActivityAtMillis)
    assertEquals(t0, afterPhysicalOnly.lastVerifiedActivityAtMillis)

    // Software interaction much later (t0 + 4m) with no recent physical handling.
    val afterSoftwareOnly = AntiOversleepV2StateMachine.recordSoftwareActivity(
      current = afterPhysicalOnly,
      nowMillis = t0 + 240_000L,
    )!!
    assertEquals(t0 + 240_000L, afterSoftwareOnly.lastSoftwareActivityAtMillis)
    assertEquals(t0, afterSoftwareOnly.lastVerifiedActivityAtMillis)

    // At t0 + 5m, inactivity threshold is still reached -> TriggerWakeCheck!
    val tick = AntiOversleepV2StateMachine.evaluateTick(afterSoftwareOnly, t0 + 300_000L)
    assertTrue(tick is AntiOversleepV2TickResult.TriggerWakeCheck)
    val pending = (tick as AntiOversleepV2TickResult.TriggerWakeCheck).session
    assertEquals(AntiOversleepV2Phase.WAKE_CHECK_PENDING, pending.phase)
    assertEquals(1, pending.wakeCheckCount)
    assertEquals(t0 + 330_000L, pending.confirmDeadlineAtMillis)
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

    // At t0 + 4m, physical motion alone while the screen is merely unlocked must NOT forge
    // software activity or reset the verified inactivity timer.
    session = AntiOversleepV2StateMachine.recordPhysicalActivity(
      current = session,
      nowMillis = t0 + 240_000L,
      isSoftwareCurrentlyInteractiveUnlocked = true,
    )!!
    assertEquals(t0 + 240_000L, session.lastPhysicalActivityAtMillis)
    assertEquals(t0, session.lastSoftwareActivityAtMillis)
    assertEquals(t0, session.lastVerifiedActivityAtMillis)

    // Real software interaction shortly after physical motion DOES verify and reset the timer.
    session = AntiOversleepV2StateMachine.recordSoftwareActivity(
      current = session,
      nowMillis = t0 + 245_000L,
    )!!
    assertEquals(t0 + 245_000L, session.lastVerifiedActivityAtMillis)

    // At t0 + 6m, still well within 5m of lastVerifiedActivityAtMillis (t0 + 4m05s).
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
  fun stateMachine_vibrationPatternIsSingleDoublePulseBuzz() {
    assertArrayEquals(
      longArrayOf(0L, 320L, 180L, 320L),
      AntiOversleepV2StateMachine.WAKE_CHECK_VIBRATION_PATTERN,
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
}
