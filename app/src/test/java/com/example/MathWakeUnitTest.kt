package com.example

import com.example.alarm.ActiveAlarmIntentDecider
import com.example.alarm.ActiveAlarmParams
import com.example.alarm.AlarmPostFireAction
import com.example.alarm.AlarmScheduler
import com.example.alarm.AlarmTriggerDecision
import com.example.alarm.AlarmTriggerPayload
import com.example.alarm.AlarmTriggerResolver
import com.example.alarm.AntiOversleepSettingsBlocker
import com.example.data.model.AlarmEntity
import com.example.math.MathProblemGenerator
import com.example.util.AccessibilityServiceList
import com.example.util.AntiOversleepBootAction
import com.example.util.AntiOversleepPhase
import com.example.util.AntiOversleepStage
import com.example.util.AntiOversleepStateMachine
import com.example.util.QrUnlockPayload
import com.example.util.RebootRecoveryPolicy
import com.example.util.RingingAlarmBootAction
import com.example.util.RingingAlarmSnapshot
import com.example.util.decodeLuminance
import com.example.util.extractLuminance
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.random.Random

class MathWakeUnitTest {

  @Test
  fun testMathProblemGenerator_Easy() {
    for (i in 0 until 50) {
      val problem = MathProblemGenerator.generate(MathProblemGenerator.DIFF_EASY)
      assertNotNull(problem.questionText)
      assertEquals("EASY", problem.difficulty)
      assertEquals(4, problem.options.size)
      assertEquals(4, problem.options.toSet().size)
      assertTrue(problem.options.contains(problem.correctAnswer))
    }
  }

  @Test
  fun testMathProblemGenerator_Medium() {
    for (i in 0 until 50) {
      val problem = MathProblemGenerator.generate(MathProblemGenerator.DIFF_MEDIUM)
      assertNotNull(problem.questionText)
      assertEquals("MEDIUM", problem.difficulty)
      assertEquals(4, problem.options.size)
      assertEquals(4, problem.options.toSet().size)
      assertTrue(problem.options.contains(problem.correctAnswer))
    }
  }

  @Test
  fun testMathProblemGenerator_Hard() {
    for (i in 0 until 50) {
      val problem = MathProblemGenerator.generate(MathProblemGenerator.DIFF_HARD)
      assertNotNull(problem.questionText)
      assertEquals("HARD", problem.difficulty)
      assertEquals(4, problem.options.size)
      assertEquals(4, problem.options.toSet().size)
      assertTrue(problem.options.contains(problem.correctAnswer))
    }
  }

  @Test
  fun testMathProblemGenerator_Expert() {
    for (i in 0 until 50) {
      val problem = MathProblemGenerator.generate(MathProblemGenerator.DIFF_EXPERT)
      assertNotNull(problem.questionText)
      assertEquals("EXPERT", problem.difficulty)
      assertEquals(4, problem.options.size)
      assertEquals(4, problem.options.toSet().size)
      assertTrue(problem.options.contains(problem.correctAnswer))
    }
  }

  @Test
  fun testMathProblemGenerator_Nightmare() {
    for (i in 0 until 50) {
      val problem = MathProblemGenerator.generate(MathProblemGenerator.DIFF_NIGHTMARE)
      assertNotNull(problem.questionText)
      assertEquals("NIGHTMARE", problem.difficulty)
      assertEquals(4, problem.options.size)
      assertEquals(4, problem.options.toSet().size)
      assertTrue(problem.options.contains(problem.correctAnswer))
    }
  }

  @Test
  fun testDifficultyEscalation() {
    assertEquals(MathProblemGenerator.DIFF_MEDIUM, MathProblemGenerator.getNextDifficulty(MathProblemGenerator.DIFF_EASY))
    assertEquals(MathProblemGenerator.DIFF_HARD, MathProblemGenerator.getNextDifficulty(MathProblemGenerator.DIFF_MEDIUM))
    assertEquals(MathProblemGenerator.DIFF_EXPERT, MathProblemGenerator.getNextDifficulty(MathProblemGenerator.DIFF_HARD))
    assertEquals(MathProblemGenerator.DIFF_NIGHTMARE, MathProblemGenerator.getNextDifficulty(MathProblemGenerator.DIFF_EXPERT))
    assertEquals(MathProblemGenerator.DIFF_NIGHTMARE, MathProblemGenerator.getNextDifficulty(MathProblemGenerator.DIFF_NIGHTMARE))
  }

  @Test
  fun testAlarmEntity_formattedTimeAndDays() {
    val alarm = AlarmEntity(
      hour = 6,
      minute = 30,
      daysOfWeek = 31, // Weekdays
      difficulty = "EXPERT"
    )
    assertEquals("06:30", alarm.formattedTime)
    assertEquals("平日（月〜金）", alarm.daysSummary)
    assertEquals("超難問", alarm.difficultyLabel)
    assertTrue(alarm.isDaySelected(0)) // Mon
    assertTrue(alarm.isDaySelected(4)) // Fri
    assertTrue(!alarm.isDaySelected(5)) // Sat

    val dailyAlarm = AlarmEntity(hour = 8, minute = 5, daysOfWeek = 127, difficulty = "NIGHTMARE")
    assertEquals("08:05", dailyAlarm.formattedTime)
    assertEquals("毎日", dailyAlarm.daysSummary)
    assertEquals("鬼畜・極限", dailyAlarm.difficultyLabel)

    val weekendAlarm = AlarmEntity(hour = 9, minute = 0, daysOfWeek = 96)
    assertEquals("休日（土・日）", weekendAlarm.daysSummary)
  }

  @Test
  fun testAlarmScheduler_calculateNextTriggerTime() {
    val alarm = AlarmEntity(
      hour = 7,
      minute = 0,
      daysOfWeek = 127
    )
    val nextTrigger = AlarmScheduler.calculateNextTriggerTime(alarm)
    assertTrue(nextTrigger > System.currentTimeMillis())
  }

  @Test
  fun testAlarmEntity_qrRequiredDefaultsOff() {
    val alarm = AlarmEntity(hour = 6, minute = 45)
    assertFalse(alarm.qrRequired)

    val withQr = alarm.copy(qrRequired = true)
    assertTrue(withQr.qrRequired)
  }

  @Test
  fun testQrUnlockPayload_generatesWellFormedToken() {
    val token = QrUnlockPayload.generateToken(Random(1234))
    assertEquals(QrUnlockPayload.TOKEN_LENGTH, token.length)
    assertTrue(QrUnlockPayload.isTokenWellFormed(token))
    assertTrue(token.all { it in QrUnlockPayload.ALPHABET })

    val anotherToken = QrUnlockPayload.generateToken(Random(5678))
    assertFalse(token == anotherToken)
  }

  @Test
  fun testQrUnlockPayload_onlyAcceptsIssuedPayload() {
    val token = QrUnlockPayload.generateToken(Random(42))
    val payload = QrUnlockPayload.encode(token)

    assertTrue(QrUnlockPayload.isValid(payload, token))
    assertTrue(QrUnlockPayload.isValid("  $payload\n", token))

    assertFalse(QrUnlockPayload.isValid("MATHWAKE1:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", token))
    assertFalse(QrUnlockPayload.isValid(payload, QrUnlockPayload.generateToken(Random(43))))
    assertFalse(QrUnlockPayload.isValid(null, token))
    assertFalse(QrUnlockPayload.isValid(payload, null))
    assertFalse(QrUnlockPayload.isValid("", token))
    assertFalse(QrUnlockPayload.isValid(payload, "short"))
  }

  /**
   * Round-trip guard: the payload size must stay small enough for a printed QR code,
   * and the generated image must decode back to exactly the issued payload.
   */
  @Test
  fun testQrCodePayload_roundTripsThroughZxing() {
    val token = QrUnlockPayload.generateToken(Random(7))
    val payload = QrUnlockPayload.encode(token)
    val size = 480

    val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, size, size)
    val pixels = IntArray(size * size)
    for (y in 0 until size) {
      for (x in 0 until size) {
        pixels[y * size + x] = if (matrix[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
      }
    }

    val decoded = MultiFormatReader().decode(
      BinaryBitmap(HybridBinarizer(RGBLuminanceSource(size, size, pixels)))
    )
    assertEquals(payload, decoded.text)
    assertTrue(QrUnlockPayload.isValid(decoded.text, token))
  }

  /**
   * Regression guard for the alarm-time scanner: camera Y planes are padded
   * (`rowStride > width`), and the decoder used to rotate the luminance source with
   * `rotateCounterClockwise()`, which ZXing's `PlanarYUVLuminanceSource` does not support.
   * That threw for every frame on portrait phones, so the QR was never decoded.
   */
  @Test
  fun testQrCodeDecoder_readsPaddedCameraPlane() {
    val payload = QrUnlockPayload.encode(QrUnlockPayload.generateToken(Random(21)))
    val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, QR_TEST_SIZE, QR_TEST_SIZE)
    val frame = buildCameraFrame(matrix)

    val luminance = extractLuminance(frame.buffer, frame.rowStride, 1, frame.width, frame.height)
      ?: error("padded Y plane extraction failed")
    assertEquals(frame.width * frame.height, luminance.size)
    assertEquals(payload, decodeLuminance(luminance, frame.width, frame.height))
  }

  /** Portrait phones deliver the frame rotated by 90 degrees; it must still decode. */
  @Test
  fun testQrCodeDecoder_decodesRotatedCameraFrame() {
    val payload = QrUnlockPayload.encode(QrUnlockPayload.generateToken(Random(22)))
    val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, QR_TEST_SIZE, QR_TEST_SIZE)
    matrix.rotate90()
    val frame = buildCameraFrame(matrix)

    val luminance = extractLuminance(frame.buffer, frame.rowStride, 1, frame.width, frame.height)
      ?: error("padded Y plane extraction failed")
    assertEquals(payload, decodeLuminance(luminance, frame.width, frame.height))
  }

  @Test
  fun testQrCodeDecoder_blankFrameReturnsNullWithoutThrowing() {
    val width = 64
    val height = 48
    val buffer = ByteBuffer.allocate(width * height)

    val luminance = extractLuminance(buffer, width, 1, width, height)
      ?: error("Y plane extraction failed")
    assertNull(decodeLuminance(luminance, width, height))
  }

  @Test
  fun testAccessibilityServiceList_addPreservesOtherServices() {
    val ours = "com.aistudio.mathwake.qvxn/com.example.alarm.PowerMenuBlockerAccessibilityService"
    val talkback = "com.google.android.marvin.talkback/.TalkBackService"

    val result = AccessibilityServiceList.add(talkback, ours)

    assertEquals("$talkback:$ours", result)
    assertEquals(listOf(talkback, ours), AccessibilityServiceList.parse(result))
  }

  @Test
  fun testAccessibilityServiceList_addDoesNotDuplicate() {
    val ours = "com.aistudio.mathwake.qvxn/com.example.alarm.PowerMenuBlockerAccessibilityService"

    val result = AccessibilityServiceList.add(ours, ours)

    assertEquals(ours, result)
    assertEquals(listOf(ours), AccessibilityServiceList.parse(result))
  }

  @Test
  fun testAccessibilityServiceList_removeOnlyOurService() {
    val ours = "com.aistudio.mathwake.qvxn/com.example.alarm.PowerMenuBlockerAccessibilityService"
    val talkback = "com.google.android.marvin.talkback/.TalkBackService"

    val result = AccessibilityServiceList.remove("$talkback:$ours", ours)

    assertEquals(talkback, result)
    assertEquals(listOf(talkback), AccessibilityServiceList.parse(result))
  }

  @Test
  fun testAccessibilityServiceList_handlesEmptySettings() {
    val ours = "com.aistudio.mathwake.qvxn/com.example.alarm.PowerMenuBlockerAccessibilityService"

    assertEquals(emptyList<String>(), AccessibilityServiceList.parse(null))
    assertEquals(emptyList<String>(), AccessibilityServiceList.parse(""))
    assertEquals(ours, AccessibilityServiceList.add(null, ours))
    assertEquals("", AccessibilityServiceList.remove(ours, ours))
  }

  @Test
  fun testAlarmEntity_antiOversleepDefaults() {
    val alarm = AlarmEntity(hour = 7, minute = 0)
    assertFalse(alarm.antiOversleepEnabled)
    assertEquals(5, alarm.antiOversleepIntervalMinutes)
    assertEquals(3, alarm.antiOversleepRepeatCount)
  }

  @Test
  fun testAntiOversleepStateMachine_clampsBounds() {
    assertEquals(1, AntiOversleepStateMachine.clampIntervalMinutes(0))
    assertEquals(1, AntiOversleepStateMachine.clampIntervalMinutes(-5))
    assertEquals(60, AntiOversleepStateMachine.clampIntervalMinutes(120))
    assertEquals(15, AntiOversleepStateMachine.clampIntervalMinutes(15))

    assertEquals(1, AntiOversleepStateMachine.clampRepeatCount(0))
    assertEquals(10, AntiOversleepStateMachine.clampRepeatCount(99))
    assertEquals(4, AntiOversleepStateMachine.clampRepeatCount(4))
  }

  @Test
  fun testAntiOversleepStateMachine_fullLifecycleLocksUntilFinalDismissal() {
    val startMillis = 1_000_000L
    val initial = AntiOversleepStateMachine.startInitialSession(
      existing = null,
      sessionId = 42L,
      sourceAlarmId = 7L,
      label = "朝の起床",
      difficulty = "HARD",
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 90,
      vibrate = true,
      qrRequired = true,
      intervalMinutes = 5,
      repeatCount = 2,
      nowMillis = startMillis,
    )
    assertNotNull(initial)
    assertEquals(AntiOversleepPhase.INITIAL_RINGING, initial!!.phase)
    assertEquals(0, initial.currentStep)
    assertEquals(0, initial.completedRepeats)
    assertEquals(2, initial.remainingRepeats)

    // Dismissing initial alarm schedules follow-up #1 at dismissTime + 5 minutes.
    val dismissInitialAt = startMillis + 90_000L
    val wait1 = AntiOversleepStateMachine.onAlarmDismissed(initial, 42L, 0, dismissInitialAt)
    assertNotNull(wait1)
    assertEquals(AntiOversleepPhase.WAITING_NEXT, wait1!!.phase)
    assertEquals(1, wait1.currentStep)
    assertEquals(0, wait1.completedRepeats)
    assertEquals(2, wait1.remainingRepeats)
    assertEquals(dismissInitialAt + 5 * 60_000L, wait1.nextTriggerAtMillis)

    // Follow-up #1 rings with identical alarm settings preserved.
    val ring1 = AntiOversleepStateMachine.onFollowupTriggered(wait1, 42L, 1)
    assertNotNull(ring1)
    assertEquals(AntiOversleepPhase.FOLLOWUP_RINGING, ring1!!.phase)
    assertEquals("HARD", ring1.difficulty)
    assertEquals(3, ring1.requiredCorrectCount)
    assertTrue(ring1.qrRequired)
    assertEquals(90, ring1.volumePercent)

    // Dismissing follow-up #1 schedules follow-up #2 (final).
    val dismiss1At = dismissInitialAt + 6 * 60_000L
    val wait2 = AntiOversleepStateMachine.onAlarmDismissed(ring1, 42L, 1, dismiss1At)
    assertNotNull(wait2)
    assertEquals(AntiOversleepPhase.WAITING_NEXT, wait2!!.phase)
    assertEquals(2, wait2.currentStep)
    assertEquals(1, wait2.completedRepeats)
    assertEquals(1, wait2.remainingRepeats)
    assertEquals(dismiss1At + 5 * 60_000L, wait2.nextTriggerAtMillis)

    // Follow-up #2 rings and dismissing it unlocks the app (returns null).
    val ring2 = AntiOversleepStateMachine.onFollowupTriggered(wait2, 42L, 2)
    assertNotNull(ring2)
    assertEquals(AntiOversleepPhase.FOLLOWUP_RINGING, ring2!!.phase)
    assertEquals(1, ring2.remainingRepeats)

    val finished = AntiOversleepStateMachine.onAlarmDismissed(ring2, 42L, 2, dismiss1At + 7 * 60_000L)
    assertNull(finished)
  }

  @Test
  fun testAntiOversleepStateMachine_ignoresUnrelatedAlarmAndPreservesActiveLock() {
    val active = AntiOversleepStateMachine.startInitialSession(
      existing = null,
      sessionId = 100L,
      sourceAlarmId = 1L,
      label = "起床",
      difficulty = "MEDIUM",
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      vibrate = true,
      qrRequired = false,
      intervalMinutes = 10,
      repeatCount = 3,
      nowMillis = 50_000L,
    )!!

    // A second anti-oversleep alarm cannot overwrite an active locked session.
    val overlapping = AntiOversleepStateMachine.startInitialSession(
      existing = active,
      sessionId = 200L,
      sourceAlarmId = 2L,
      label = "別アラーム",
      difficulty = "EASY",
      requiredCorrectCount = 1,
      useDeviceVolume = true,
      volumePercent = 50,
      vibrate = false,
      qrRequired = false,
      intervalMinutes = 1,
      repeatCount = 1,
      nowMillis = 60_000L,
    )
    assertNull(overlapping)

    // Dismissing an unrelated alarm leaves the locked session untouched.
    val afterUnrelatedDismiss = AntiOversleepStateMachine.onAlarmDismissed(active, 999L, 3, 70_000L)
    assertEquals(active, afterUnrelatedDismiss)
  }

  @Test
  fun testAntiOversleepStateMachine_bootRecoveryDefaultsToClearAndSupportsOptIn() {
    val initial = AntiOversleepStateMachine.startInitialSession(
      existing = null,
      sessionId = 55L,
      sourceAlarmId = 3L,
      label = "起床",
      difficulty = "MEDIUM",
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      vibrate = true,
      qrRequired = false,
      intervalMinutes = 5,
      repeatCount = 2,
      nowMillis = 10_000L,
      bootCount = 10,
    )!!

    val waiting = AntiOversleepStateMachine.onAlarmDismissed(initial, 55L, 0, 20_000L)!!

    // Default (resumeAfterReboot = false): clear session without retrying for every active phase.
    assertFalse(RebootRecoveryPolicy.DEFAULT_RESUME_AFTER_REBOOT)
    assertEquals(
      AntiOversleepBootAction.ClearSession,
      AntiOversleepStateMachine.resolveBootAction(initial, 15_000L),
    )
    assertEquals(
      AntiOversleepBootAction.ClearSession,
      AntiOversleepStateMachine.resolveBootAction(waiting, 20_000L + 60_000L),
    )
    assertEquals(
      AntiOversleepBootAction.ClearSession,
      AntiOversleepStateMachine.resolveBootAction(waiting, waiting.nextTriggerAtMillis + 1_000L),
    )
    assertEquals(AntiOversleepBootAction.None, AntiOversleepStateMachine.resolveBootAction(null, 100L))

    // Opt-in (resumeAfterReboot = true): rebooted while initial alarm was ringing -> trigger immediately.
    val ringingAction = AntiOversleepStateMachine.resolveBootAction(
      initial,
      15_000L,
      resumeAfterReboot = true,
    )
    assertTrue(ringingAction is AntiOversleepBootAction.TriggerImmediately)

    // Opt-in: rebooted while waiting and scheduled time is still in the future -> reschedule.
    val futureAction = AntiOversleepStateMachine.resolveBootAction(
      waiting,
      20_000L + 60_000L,
      resumeAfterReboot = true,
    )
    assertTrue(futureAction is AntiOversleepBootAction.ScheduleFollowup)
    assertEquals(
      waiting.nextTriggerAtMillis,
      (futureAction as AntiOversleepBootAction.ScheduleFollowup).triggerAtMillis,
    )

    // Opt-in: rebooted after scheduled follow-up time already passed -> trigger immediately.
    val overdueAction = AntiOversleepStateMachine.resolveBootAction(
      waiting,
      waiting.nextTriggerAtMillis + 1_000L,
      resumeAfterReboot = true,
    )
    assertTrue(overdueAction is AntiOversleepBootAction.TriggerImmediately)

    assertEquals(
      AntiOversleepBootAction.None,
      AntiOversleepStateMachine.resolveBootAction(null, 100L, resumeAfterReboot = true),
    )
  }

  @Test
  fun testAntiOversleepStateMachine_thirdSleepLifecycle() {
    val startNow = 1_000_000L
    val initial = AntiOversleepStateMachine.startInitialSession(
      existing = null,
      sessionId = 321L,
      sourceAlarmId = 7L,
      label = "起床",
      difficulty = "HARD",
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 90,
      vibrate = true,
      qrRequired = true,
      intervalMinutes = 5,
      repeatCount = 2,
      nowMillis = startNow,
      thirdSleepEnabled = true,
      thirdSleepIntervalMinutes = 10,
      thirdSleepRepeatCount = 2,
    )!!

    assertEquals(AntiOversleepStage.SECOND_SLEEP, initial.stage)
    assertTrue(initial.hasPendingThirdSleep)
    assertEquals(5, initial.intervalMinutes)
    assertEquals(2, initial.totalRepeats)

    // Dismiss initial alarm -> wait for second-sleep 1/2
    val waitSecond1 = AntiOversleepStateMachine.onAlarmDismissed(initial, 321L, 0, startNow + 10_000L)!!
    assertEquals(AntiOversleepStage.SECOND_SLEEP, waitSecond1.stage)
    assertEquals(1, waitSecond1.currentStep)
    assertEquals(startNow + 10_000L + 5 * 60_000L, waitSecond1.nextTriggerAtMillis)

    // Trigger and dismiss second-sleep 1/2 -> wait for second-sleep 2/2
    val ringSecond1 = AntiOversleepStateMachine.onFollowupTriggered(waitSecond1, 321L, 1)!!
    val waitSecond2 = AntiOversleepStateMachine.onAlarmDismissed(ringSecond1, 321L, 1, startNow + 20_000L)!!
    assertEquals(AntiOversleepStage.SECOND_SLEEP, waitSecond2.stage)
    assertEquals(2, waitSecond2.currentStep)

    // Dismiss final second-sleep 2/2 -> transitions into THIRD_SLEEP instead of unlocking
    val ringSecond2 = AntiOversleepStateMachine.onFollowupTriggered(waitSecond2, 321L, 2)!!
    val waitThird1 = AntiOversleepStateMachine.onAlarmDismissed(ringSecond2, 321L, 2, startNow + 30_000L)!!
    assertEquals(AntiOversleepStage.THIRD_SLEEP, waitThird1.stage)
    assertFalse(waitThird1.hasPendingThirdSleep)
    assertEquals(AntiOversleepPhase.WAITING_NEXT, waitThird1.phase)
    assertEquals(1, waitThird1.currentStep)
    assertEquals(10, waitThird1.intervalMinutes)
    assertEquals(2, waitThird1.totalRepeats)
    assertEquals(startNow + 30_000L + 10 * 60_000L, waitThird1.nextTriggerAtMillis)

    // Trigger and dismiss third-sleep 1/2 -> wait for third-sleep 2/2
    val ringThird1 = AntiOversleepStateMachine.onFollowupTriggered(waitThird1, 321L, 1)!!
    val waitThird2 = AntiOversleepStateMachine.onAlarmDismissed(ringThird1, 321L, 1, startNow + 40_000L)!!
    assertEquals(AntiOversleepStage.THIRD_SLEEP, waitThird2.stage)
    assertEquals(2, waitThird2.currentStep)

    // Dismiss final third-sleep 2/2 -> session cleared (app unlocked)
    val ringThird2 = AntiOversleepStateMachine.onFollowupTriggered(waitThird2, 321L, 2)!!
    val cleared = AntiOversleepStateMachine.onAlarmDismissed(ringThird2, 321L, 2, startNow + 50_000L)
    assertNull(cleared)
  }

  @Test
  fun testAlarmTriggerPayload_thirdSleepRequiresAntiOversleep() {
    val disabledParent = AlarmEntity(
      id = 10L,
      hour = 7,
      minute = 0,
      antiOversleepEnabled = false,
      thirdSleepEnabled = true,
      thirdSleepIntervalMinutes = 15,
      thirdSleepRepeatCount = 4,
    )
    val payloadOff = AlarmTriggerPayload.fromAlarmEntity(disabledParent)
    assertFalse(payloadOff.thirdSleepEnabled)

    val enabledParent = disabledParent.copy(antiOversleepEnabled = true)
    val payloadOn = AlarmTriggerPayload.fromAlarmEntity(enabledParent)
    assertTrue(payloadOn.thirdSleepEnabled)
    assertEquals(AntiOversleepStage.SECOND_SLEEP, payloadOn.antiOversleepStage)
    assertEquals(15, payloadOn.thirdSleepIntervalMinutes)
    assertEquals(4, payloadOn.thirdSleepRepeatCount)
  }

  @Test
  fun testAntiOversleepStateMachine_discardsStaleSessionOnlyAfterRebootWhenDisabled() {
    val session = AntiOversleepStateMachine.startInitialSession(
      existing = null,
      sessionId = 88L,
      sourceAlarmId = 4L,
      label = "起床",
      difficulty = "MEDIUM",
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      vibrate = true,
      qrRequired = false,
      intervalMinutes = 5,
      repeatCount = 2,
      nowMillis = 10_000L,
      bootCount = 12,
    )!!

    // Same boot (e.g. app process killed without reboot): never discard.
    assertFalse(
      AntiOversleepStateMachine.shouldDiscardStaleSession(
        session = session,
        currentBootCount = 12,
        resumeAfterReboot = false,
      )
    )
    // Reboot occurred and recovery is off (default): discard immediately.
    assertTrue(
      AntiOversleepStateMachine.shouldDiscardStaleSession(
        session = session,
        currentBootCount = 13,
        resumeAfterReboot = false,
      )
    )
    // Reboot occurred but user opted in: keep session.
    assertFalse(
      AntiOversleepStateMachine.shouldDiscardStaleSession(
        session = session,
        currentBootCount = 13,
        resumeAfterReboot = true,
      )
    )
    // Unknown boot count (-1): do not falsely discard.
    assertFalse(
      AntiOversleepStateMachine.shouldDiscardStaleSession(
        session = session.copy(bootCount = -1),
        currentBootCount = 13,
        resumeAfterReboot = false,
      )
    )
    assertFalse(
      AntiOversleepStateMachine.shouldDiscardStaleSession(
        session = session,
        currentBootCount = -1,
        resumeAfterReboot = false,
      )
    )
  }

  @Test
  fun testRebootRecoveryPolicy_regularRingingAlarmDefaultsToDiscardAndSupportsOptIn() {
    val snapshot = RingingAlarmSnapshot(
      alarmId = 9L,
      label = "朝の起床",
      difficulty = MathProblemGenerator.DIFF_HARD,
      requiredCorrectCount = 4,
      useDeviceVolume = false,
      volumePercent = 90,
      vibrate = true,
      qrRequired = true,
      bootCount = 5,
    )

    assertEquals(
      RingingAlarmBootAction.None,
      RebootRecoveryPolicy.resolveRingingAlarmBootAction(null, resumeAfterReboot = false),
    )
    assertEquals(
      RingingAlarmBootAction.None,
      RebootRecoveryPolicy.resolveRingingAlarmBootAction(null, resumeAfterReboot = true),
    )
    assertEquals(
      RingingAlarmBootAction.Discard,
      RebootRecoveryPolicy.resolveRingingAlarmBootAction(snapshot, resumeAfterReboot = false),
    )
    assertEquals(
      RingingAlarmBootAction.RetryImmediately(snapshot),
      RebootRecoveryPolicy.resolveRingingAlarmBootAction(snapshot, resumeAfterReboot = true),
    )

    assertFalse(
      RebootRecoveryPolicy.shouldDiscardStaleRingingAlarm(
        snapshot = snapshot,
        currentBootCount = 5,
        resumeAfterReboot = false,
      )
    )
    assertTrue(
      RebootRecoveryPolicy.shouldDiscardStaleRingingAlarm(
        snapshot = snapshot,
        currentBootCount = 6,
        resumeAfterReboot = false,
      )
    )
    assertFalse(
      RebootRecoveryPolicy.shouldDiscardStaleRingingAlarm(
        snapshot = snapshot,
        currentBootCount = 6,
        resumeAfterReboot = true,
      )
    )
  }

  @Test
  fun testAlarmTriggerResolver_bootRecoveryFiresOnlyWhenEnabledAndPending() {
    val snapshot = RingingAlarmSnapshot(
      alarmId = 15L,
      label = "平日アラーム",
      difficulty = MathProblemGenerator.DIFF_EXPERT,
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      vibrate = true,
      qrRequired = false,
      bootCount = 7,
    )
    val dummyPayload = AlarmTriggerPayload.fromRingingAlarmSnapshot(snapshot)

    // Recovery disabled -> ignore and cancel.
    assertEquals(
      AlarmTriggerDecision.IgnoreAndCancelBootRecovery,
      AlarmTriggerResolver.resolve(
        intentPayload = dummyPayload,
        isLockScreenTest = false,
        isExistingSessionTrigger = false,
        dbAlarm = null,
        dbLookupSucceeded = false,
        activeSession = null,
        isBootRecovery = true,
        pendingBootRecovery = snapshot,
        resumeAfterRebootEnabled = false,
      ),
    )

    // Recovery enabled but no pending snapshot -> ignore and cancel.
    assertEquals(
      AlarmTriggerDecision.IgnoreAndCancelBootRecovery,
      AlarmTriggerResolver.resolve(
        intentPayload = dummyPayload,
        isLockScreenTest = false,
        isExistingSessionTrigger = false,
        dbAlarm = null,
        dbLookupSucceeded = false,
        activeSession = null,
        isBootRecovery = true,
        pendingBootRecovery = null,
        resumeAfterRebootEnabled = true,
      ),
    )

    // Recovery enabled with pending snapshot -> fire without modifying DB or starting a new session.
    val decision = AlarmTriggerResolver.resolve(
      intentPayload = dummyPayload,
      isLockScreenTest = false,
      isExistingSessionTrigger = false,
      dbAlarm = null,
      dbLookupSucceeded = false,
      activeSession = null,
      isBootRecovery = true,
      pendingBootRecovery = snapshot,
      resumeAfterRebootEnabled = true,
    )
    assertTrue(decision is AlarmTriggerDecision.Fire)
    val fire = decision as AlarmTriggerDecision.Fire
    assertEquals(15L, fire.payload.alarmId)
    assertEquals(MathProblemGenerator.DIFF_EXPERT, fire.payload.difficulty)
    assertFalse(fire.shouldStartAntiOversleepSession)
    assertEquals(AlarmPostFireAction.None, fire.postFireAction)
  }

  @Test
  fun testAntiOversleepStateMachine_formatCountdown() {
    assertEquals("00:00", AntiOversleepStateMachine.formatCountdown(0L))
    assertEquals("00:00", AntiOversleepStateMachine.formatCountdown(-1000L))
    assertEquals("00:01", AntiOversleepStateMachine.formatCountdown(1L))
    assertEquals("01:00", AntiOversleepStateMachine.formatCountdown(60_000L))
    assertEquals("05:00", AntiOversleepStateMachine.formatCountdown(300_000L))
  }

  @Test
  fun testAlarmTriggerResolver_prefersLatestDbSettingsOverStaleIntentExtras() {
    val staleIntent = AlarmTriggerPayload(
      alarmId = 10L,
      label = "朝の起床",
      difficulty = MathProblemGenerator.DIFF_HARD,
      requiredCorrectCount = 5,
      useDeviceVolume = false,
      volumePercent = 100,
      vibrate = true,
      qrRequired = true,
      antiOversleepEnabled = true,
      antiOversleepIntervalMinutes = 5,
      antiOversleepRepeatCount = 3,
    )
    val latestDbAlarm = AlarmEntity(
      id = 10L,
      hour = 7,
      minute = 0,
      label = "朝の起床",
      isEnabled = true,
      daysOfWeek = 127,
      difficulty = MathProblemGenerator.DIFF_EASY,
      requiredCorrectCount = 1,
      useDeviceVolume = true,
      volumePercent = 40,
      vibrate = false,
      qrRequired = false,
      antiOversleepEnabled = false,
    )

    val decision = AlarmTriggerResolver.resolve(
      intentPayload = staleIntent,
      isLockScreenTest = false,
      isExistingSessionTrigger = false,
      dbAlarm = latestDbAlarm,
      dbLookupSucceeded = true,
      activeSession = null,
    )

    assertTrue(decision is AlarmTriggerDecision.Fire)
    val fire = decision as AlarmTriggerDecision.Fire
    assertEquals(MathProblemGenerator.DIFF_EASY, fire.payload.difficulty)
    assertFalse(fire.payload.qrRequired)
    assertEquals(1, fire.payload.requiredCorrectCount)
    assertTrue(fire.payload.useDeviceVolume)
    assertFalse(fire.payload.vibrate)
    assertFalse(fire.shouldStartAntiOversleepSession)
    assertTrue(fire.postFireAction is AlarmPostFireAction.RescheduleRepeating)
  }

  @Test
  fun testAlarmTriggerResolver_ignoresDisabledOrDeletedRegularAlarm() {
    val payload = AlarmTriggerPayload(
      alarmId = 11L,
      label = "朝の起床",
      difficulty = MathProblemGenerator.DIFF_HARD,
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      vibrate = true,
      qrRequired = true,
    )

    val deletedDecision = AlarmTriggerResolver.resolve(
      intentPayload = payload,
      isLockScreenTest = false,
      isExistingSessionTrigger = false,
      dbAlarm = null,
      dbLookupSucceeded = true,
      activeSession = null,
    )
    assertEquals(AlarmTriggerDecision.IgnoreAndCancelAlarm(11L), deletedDecision)

    val disabledDecision = AlarmTriggerResolver.resolve(
      intentPayload = payload,
      isLockScreenTest = false,
      isExistingSessionTrigger = false,
      dbAlarm = AlarmEntity(id = 11L, hour = 7, minute = 0, isEnabled = false),
      dbLookupSucceeded = true,
      activeSession = null,
    )
    assertEquals(AlarmTriggerDecision.IgnoreAndCancelAlarm(11L), disabledDecision)
  }

  @Test
  fun testAlarmTriggerResolver_validatesFollowupAgainstActiveSession() {
    val active = AntiOversleepStateMachine.startInitialSession(
      existing = null,
      sessionId = 777L,
      sourceAlarmId = 5L,
      label = "起床",
      difficulty = MathProblemGenerator.DIFF_EASY,
      requiredCorrectCount = 2,
      useDeviceVolume = false,
      volumePercent = 80,
      vibrate = true,
      qrRequired = false,
      intervalMinutes = 5,
      repeatCount = 2,
      nowMillis = 10_000L,
    )!!

    val staleFollowupIntent = AlarmTriggerPayload(
      alarmId = 5L,
      label = "起床",
      difficulty = MathProblemGenerator.DIFF_HARD,
      requiredCorrectCount = 5,
      useDeviceVolume = false,
      volumePercent = 100,
      vibrate = true,
      qrRequired = true,
      antiOversleepSessionId = 777L,
      antiOversleepStep = 1,
      antiOversleepTotal = 2,
    )

    val matched = AlarmTriggerResolver.resolve(
      intentPayload = staleFollowupIntent,
      isLockScreenTest = false,
      isExistingSessionTrigger = true,
      dbAlarm = null,
      dbLookupSucceeded = false,
      activeSession = active,
    )
    assertTrue(matched is AlarmTriggerDecision.Fire)
    val fire = matched as AlarmTriggerDecision.Fire
    assertEquals(MathProblemGenerator.DIFF_EASY, fire.payload.difficulty)
    assertFalse(fire.payload.qrRequired)
    assertEquals(AlarmPostFireAction.MarkFollowupRinging(777L, 1), fire.postFireAction)

    val expired = AlarmTriggerResolver.resolve(
      intentPayload = staleFollowupIntent.copy(antiOversleepSessionId = 999L),
      isLockScreenTest = false,
      isExistingSessionTrigger = true,
      dbAlarm = null,
      dbLookupSucceeded = false,
      activeSession = active,
    )
    assertEquals(AlarmTriggerDecision.IgnoreAndCancelFollowup, expired)
  }

  @Test
  fun testAlarmTriggerResolver_lockScreenTestUsesIntentPayloadWithoutDbCheck() {
    val testPayload = AlarmTriggerPayload(
      alarmId = AlarmScheduler.LOCK_SCREEN_TEST_ALARM_ID,
      label = "朝の起床 (ロック画面テスト)",
      difficulty = MathProblemGenerator.DIFF_EASY,
      requiredCorrectCount = 1,
      useDeviceVolume = false,
      volumePercent = 70,
      vibrate = true,
      qrRequired = false,
      antiOversleepEnabled = true,
    )

    val decision = AlarmTriggerResolver.resolve(
      intentPayload = testPayload,
      isLockScreenTest = true,
      isExistingSessionTrigger = false,
      dbAlarm = null,
      dbLookupSucceeded = false,
      activeSession = null,
    )
    assertTrue(decision is AlarmTriggerDecision.Fire)
    val fire = decision as AlarmTriggerDecision.Fire
    assertEquals(MathProblemGenerator.DIFF_EASY, fire.payload.difficulty)
    assertFalse(fire.payload.qrRequired)
    assertFalse(fire.shouldStartAntiOversleepSession)
    assertEquals(AlarmPostFireAction.None, fire.postFireAction)
  }

  @Test
  fun testActiveAlarmIntentDecider_appliesNewAlarmWithSameLabelAndIgnoresFocusReclaim() {
    val currentHardQr = ActiveAlarmParams(
      alarmId = 1L,
      triggerId = 1001L,
      label = "朝の起床",
      baseDifficulty = MathProblemGenerator.DIFF_HARD,
      requiredCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      qrRequired = true,
      antiOversleepSessionId = 0L,
      antiOversleepStep = -1,
      antiOversleepTotal = 0,
      antiOversleepIntervalMinutes = 0,
      launchNonce = 1L,
    )
    val incomingEasyNoQr = currentHardQr.copy(
      alarmId = 2L,
      triggerId = 1002L,
      baseDifficulty = MathProblemGenerator.DIFF_EASY,
      qrRequired = false,
      launchNonce = 2L,
    )

    // New trigger with the same default label ("朝の起床") MUST replace old HARD/QR params.
    assertTrue(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = currentHardQr,
        hasDismissed = false,
        incoming = incomingEasyNoQr,
        isFocusReclaim = false,
      )
    )

    // Duplicate delivery of the exact same trigger (e.g. startActivity + fullScreenIntent) keeps streak.
    assertFalse(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = currentHardQr,
        hasDismissed = false,
        incoming = currentHardQr.copy(launchNonce = 3L),
        isFocusReclaim = false,
      )
    )

    // Focus-reclaim relaunch must never reset progress or overwrite a newer alarm with stale extras.
    assertFalse(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = incomingEasyNoQr,
        hasDismissed = false,
        incoming = currentHardQr,
        isFocusReclaim = true,
      )
    )

    // After dismissal, a genuinely new alarm trigger must still be applied.
    assertTrue(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = currentHardQr,
        hasDismissed = true,
        incoming = currentHardQr.copy(launchNonce = 4L),
        isFocusReclaim = false,
      )
    )

    // Legacy/external intent without triggerId still updates when difficulty or QR differs.
    assertTrue(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = currentHardQr.copy(triggerId = 0L),
        hasDismissed = false,
        incoming = incomingEasyNoQr.copy(triggerId = 0L),
        isFocusReclaim = false,
      )
    )
  }

  @Test
  fun testAntiOversleepSettingsBlocker_blocksSettingsUninstallAndAdminWhileLocked() {
    val ownPkg = "com.aistudio.mathwake.qvxn"

    // Idle state (neither ringing nor anti-oversleep locked) must never block anything.
    assertFalse(
      AntiOversleepSettingsBlocker.shouldBlockWindow(
        packageName = "com.android.settings",
        className = "com.android.settings.SubSettings",
        ownPackageName = ownPkg,
        isRinging = false,
        isAntiOversleepLocked = false,
      )
    )

    // During anti-oversleep lock, system settings, accessibility settings, uninstallers,
    // permission controllers, and OEM security centers must all be blocked.
    val blockedCases = listOf(
      "com.android.settings" to "com.android.settings.Settings",
      "com.android.settings" to "com.android.settings.SubSettings",
      "com.android.settings" to "com.android.settings.applications.InstalledAppDetails",
      "com.android.settings" to "com.android.settings.accessibility.ToggleAccessibilityServicePreferenceFragment",
      "com.android.settings" to "com.android.settings.DeviceAdminAdd",
      "com.android.settings.intelligence" to "com.android.settings.intelligence.search.SearchActivity",
      "com.samsung.android.settings" to "com.samsung.android.settings.Settings",
      "com.samsung.accessibility" to "com.samsung.accessibility.Settings",
      "com.samsung.android.lool" to "com.samsung.android.sm.ui.BatteryActivity",
      "com.miui.securitycenter" to "com.miui.appmanager.ApplicationsDetailsActivity",
      "com.lbe.security.miui" to "com.android.packageinstaller.permission.ui.ManagePermissionsActivity",
      "com.oplus.safecenter" to "com.oplus.safecenter.MainActivity",
      "com.google.android.packageinstaller" to "com.android.packageinstaller.UninstallerActivity",
      "com.android.packageinstaller" to "com.android.packageinstaller.UninstallerActivity",
      "com.google.android.permissioncontroller" to "com.android.permissioncontroller.permission.ui.ManagePermissionsActivity",
      "com.unknown.oem.wrapper" to "com.unknown.oem.DeviceAdminAddActivity",
      "com.unknown.oem.wrapper" to "com.unknown.oem.UninstallerActivity",
    )
    for ((pkg, cls) in blockedCases) {
      assertTrue(
        "Expected $pkg / $cls to be blocked during anti-oversleep lock",
        AntiOversleepSettingsBlocker.shouldBlockWindow(
          packageName = pkg,
          className = cls,
          ownPackageName = ownPkg,
          isRinging = false,
          isAntiOversleepLocked = true,
        )
      )
    }

    // Own app and unrelated normal apps must NOT be blocked while waiting for follow-up.
    val allowedCases = listOf(
      ownPkg to "com.example.MainActivity",
      "com.google.android.apps.nexuslauncher" to "com.android.launcher3.uioverrides.QuickstepLauncher",
      "jp.naver.line.android" to "jp.naver.line.android.activity.MainActivity",
      "com.android.chrome" to "org.chromium.chrome.browser.ChromeTabbedActivity",
      "com.android.systemui" to "com.android.systemui.shade.NotificationShadeWindowView",
    )
    for ((pkg, cls) in allowedCases) {
      assertFalse(
        "Expected $pkg / $cls to be allowed during anti-oversleep wait",
        AntiOversleepSettingsBlocker.shouldBlockWindow(
          packageName = pkg,
          className = cls,
          ownPackageName = ownPkg,
          isRinging = false,
          isAntiOversleepLocked = true,
        )
      )
    }
  }

  @Test
  fun testAntiOversleepSettingsBlocker_allowsCameraPermissionPromptOnlyWhileRinging() {
    val ownPkg = "com.aistudio.mathwake.qvxn"

    // While ringing, allow GrantPermissionsActivity so QR camera permission can still be granted.
    assertFalse(
      AntiOversleepSettingsBlocker.shouldBlockWindow(
        packageName = "com.google.android.permissioncontroller",
        className = "com.android.permissioncontroller.permission.ui.GrantPermissionsActivity",
        ownPackageName = ownPkg,
        isRinging = true,
        isAntiOversleepLocked = true,
      )
    )

    // While waiting between follow-up alarms (not ringing), permissioncontroller is blocked.
    assertTrue(
      AntiOversleepSettingsBlocker.shouldBlockWindow(
        packageName = "com.google.android.permissioncontroller",
        className = "com.android.permissioncontroller.permission.ui.GrantPermissionsActivity",
        ownPackageName = ownPkg,
        isRinging = false,
        isAntiOversleepLocked = true,
      )
    )

    // Even while ringing, ManagePermissionsActivity and Settings remain blocked.
    assertTrue(
      AntiOversleepSettingsBlocker.shouldBlockWindow(
        packageName = "com.google.android.permissioncontroller",
        className = "com.android.permissioncontroller.permission.ui.ManagePermissionsActivity",
        ownPackageName = ownPkg,
        isRinging = true,
        isAntiOversleepLocked = false,
      )
    )
    assertTrue(
      AntiOversleepSettingsBlocker.shouldBlockWindow(
        packageName = "com.android.settings",
        className = "com.android.settings.Settings",
        ownPackageName = ownPkg,
        isRinging = true,
        isAntiOversleepLocked = false,
      )
    )
  }
}

private const val QR_TEST_SIZE = 480

private class CameraFrame(
  val buffer: ByteBuffer,
  val width: Int,
  val height: Int,
  val rowStride: Int,
)

/** Builds a padded camera Y plane (white page, black modules) the way CameraX delivers it. */
private fun buildCameraFrame(matrix: BitMatrix): CameraFrame {
  val padding = 24
  val width = matrix.width + padding * 2
  val height = matrix.height + padding * 2
  val rowStride = width + padding
  val buffer = ByteBuffer.allocate(rowStride * height)

  for (y in 0 until height) {
    for (x in 0 until rowStride) {
      buffer.put(y * rowStride + x, 0xFF.toByte())
    }
  }

  val left = (width - matrix.width) / 2
  val top = (height - matrix.height) / 2
  for (y in 0 until matrix.height) {
    for (x in 0 until matrix.width) {
      val value = if (matrix[x, y]) 0x00.toByte() else 0xFF.toByte()
      buffer.put((top + y) * rowStride + left + x, value)
    }
  }
  return CameraFrame(buffer, width, height, rowStride)
}
