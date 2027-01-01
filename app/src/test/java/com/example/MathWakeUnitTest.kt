package com.example

import com.example.alarm.ActiveAlarmDismissGuard
import com.example.alarm.ActiveAlarmIntentDecider
import com.example.alarm.ActiveAlarmParams
import com.example.alarm.ActiveAlarmProgress
import com.example.alarm.ActiveAlarmProgressKey
import com.example.alarm.ActiveAlarmProgressResolver
import com.example.alarm.ActiveRingingAlarmState
import com.example.alarm.AlarmPostFireAction
import com.example.alarm.AlarmScheduler
import com.example.alarm.AlarmServiceStartDecider
import com.example.alarm.AlarmServiceStartDecision
import com.example.alarm.AlarmServiceStopGuard
import com.example.alarm.AlarmTriggerDecision
import com.example.alarm.AlarmTriggerPayload
import com.example.alarm.AlarmTriggerResolver
import com.example.alarm.AntiOversleepSettingsBlocker
import com.example.alarm.MathAnswerTapGuard
import com.example.alarm.PowerMenuPreemptReason
import com.example.alarm.PowerMenuPreemptionPolicy
import com.example.data.model.AlarmEntity
import com.example.math.MathProblemGenerator
import com.example.util.AccessibilityServiceList
import com.example.util.ActivityMonitorMode
import com.example.util.AntiOversleepBootAction
import com.example.util.AntiOversleepPhase
import com.example.util.AntiOversleepStage
import com.example.util.AntiOversleepStateMachine
import com.example.util.AntiOversleepV2Phase
import com.example.util.AntiOversleepV2StateMachine
import com.example.util.LockdownPermissionStatus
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
import java.util.Calendar
import java.util.TimeZone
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
    val currentHardNoQr = ActiveAlarmParams(
      alarmId = 1L,
      triggerId = 1001L,
      label = "朝の起床",
      baseDifficulty = MathProblemGenerator.DIFF_HARD,
      requiredCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      qrRequired = false,
      antiOversleepSessionId = 0L,
      antiOversleepStep = -1,
      antiOversleepTotal = 0,
      antiOversleepIntervalMinutes = 0,
      launchNonce = 1L,
    )
    val incomingEasyNoQr = currentHardNoQr.copy(
      alarmId = 2L,
      triggerId = 1002L,
      baseDifficulty = MathProblemGenerator.DIFF_EASY,
      qrRequired = false,
      launchNonce = 2L,
    )
    val incomingEasyQr = incomingEasyNoQr.copy(qrRequired = true)

    // New trigger with the same default label ("朝の起床") MUST replace old params when it does
    // not downgrade an active QR-required alarm.
    assertTrue(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = currentHardNoQr,
        hasDismissed = false,
        incoming = incomingEasyNoQr,
        isFocusReclaim = false,
      )
    )
    assertTrue(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = currentHardNoQr,
        hasDismissed = false,
        incoming = incomingEasyQr,
        isFocusReclaim = false,
      )
    )

    // Duplicate delivery of the exact same trigger (e.g. startActivity + fullScreenIntent) keeps streak.
    assertFalse(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = currentHardNoQr,
        hasDismissed = false,
        incoming = currentHardNoQr.copy(launchNonce = 3L),
        isFocusReclaim = false,
      )
    )

    // Focus-reclaim relaunch must never reset progress or overwrite a newer alarm with stale extras.
    assertFalse(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = incomingEasyNoQr,
        hasDismissed = false,
        incoming = currentHardNoQr,
        isFocusReclaim = true,
      )
    )

    // After dismissal, a genuinely new alarm trigger must still be applied.
    assertTrue(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = currentHardNoQr.copy(qrRequired = true),
        hasDismissed = true,
        incoming = incomingEasyNoQr.copy(launchNonce = 4L),
        isFocusReclaim = false,
      )
    )

    // Legacy/external intent without triggerId still updates when difficulty or QR differs.
    assertTrue(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = currentHardNoQr.copy(triggerId = 0L),
        hasDismissed = false,
        incoming = incomingEasyQr.copy(triggerId = 0L),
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

  @Test
  fun testAlarmTriggerResolver_blocksOverlappingNonQrAlarmWhileAntiOversleepRings() {
    val initial = AntiOversleepStateMachine.startInitialSession(
      existing = null,
      sessionId = 500L,
      sourceAlarmId = 1L,
      label = "朝の起床",
      difficulty = MathProblemGenerator.DIFF_HARD,
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 90,
      vibrate = true,
      qrRequired = true,
      intervalMinutes = 5,
      repeatCount = 2,
      nowMillis = 10_000L,
    )!!
    val waiting = AntiOversleepStateMachine.onAlarmDismissed(initial, 500L, 0, 20_000L)!!
    val followupRinging = AntiOversleepStateMachine.onFollowupTriggered(waiting, 500L, 1)!!

    val regularNoQrAlarm = AlarmEntity(
      id = 2L,
      hour = 7,
      minute = 5,
      label = "サブアラーム",
      isEnabled = true,
      daysOfWeek = 127,
      difficulty = MathProblemGenerator.DIFF_EASY,
      requiredCorrectCount = 1,
      qrRequired = false,
      antiOversleepEnabled = false,
    )
    val regularIntent = AlarmTriggerPayload.fromAlarmEntity(regularNoQrAlarm)

    // While initial alarm is ringing, another non-QR alarm must NOT hijack it,
    // while still returning RescheduleRepeating so the secondary alarm stays scheduled.
    val whileInitialRinging = AlarmTriggerResolver.resolve(
      intentPayload = regularIntent,
      isLockScreenTest = false,
      isExistingSessionTrigger = false,
      dbAlarm = regularNoQrAlarm,
      dbLookupSucceeded = true,
      activeSession = initial,
    )
    assertEquals(
      AlarmTriggerDecision.IgnoreWhileAntiOversleepRinging(
        AlarmPostFireAction.RescheduleRepeating(regularNoQrAlarm)
      ),
      whileInitialRinging,
    )

    // While follow-up is ringing, a one-time non-QR alarm must also NOT hijack it.
    val oneTimeNoQr = regularNoQrAlarm.copy(id = 3L, daysOfWeek = 0)
    val whileFollowupRinging = AlarmTriggerResolver.resolve(
      intentPayload = AlarmTriggerPayload.fromAlarmEntity(oneTimeNoQr),
      isLockScreenTest = false,
      isExistingSessionTrigger = false,
      dbAlarm = oneTimeNoQr,
      dbLookupSucceeded = true,
      activeSession = followupRinging,
    )
    assertEquals(
      AlarmTriggerDecision.IgnoreWhileAntiOversleepRinging(
        AlarmPostFireAction.DisableOneTime(oneTimeNoQr)
      ),
      whileFollowupRinging,
    )

    // While waiting between follow-ups (not ringing), a regular alarm may still fire
    // without starting a second anti-oversleep session.
    val whileWaiting = AlarmTriggerResolver.resolve(
      intentPayload = regularIntent,
      isLockScreenTest = false,
      isExistingSessionTrigger = false,
      dbAlarm = regularNoQrAlarm.copy(antiOversleepEnabled = true),
      dbLookupSucceeded = true,
      activeSession = waiting,
    )
    assertTrue(whileWaiting is AlarmTriggerDecision.Fire)
    assertFalse((whileWaiting as AlarmTriggerDecision.Fire).shouldStartAntiOversleepSession)
  }

  @Test
  fun testAlarmTriggerResolver_rejectsStaleOrOutOfRangeFollowupSteps() {
    val initial = AntiOversleepStateMachine.startInitialSession(
      existing = null,
      sessionId = 600L,
      sourceAlarmId = 1L,
      label = "起床",
      difficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      vibrate = true,
      qrRequired = true,
      intervalMinutes = 5,
      repeatCount = 2,
      nowMillis = 10_000L,
    )!!
    val waitingStep2 = AntiOversleepStateMachine.onAlarmDismissed(
      AntiOversleepStateMachine.onFollowupTriggered(
        AntiOversleepStateMachine.onAlarmDismissed(initial, 600L, 0, 20_000L)!!,
        600L,
        1,
      )!!,
      600L,
      1,
      30_000L,
    )!!
    assertEquals(2, waitingStep2.currentStep)

    val staleStep1Intent = AlarmTriggerPayload.fromAntiOversleepSession(waitingStep2, step = 1)
    assertEquals(
      AlarmTriggerDecision.IgnoreAndCancelFollowup,
      AlarmTriggerResolver.resolve(
        intentPayload = staleStep1Intent,
        isLockScreenTest = false,
        isExistingSessionTrigger = true,
        dbAlarm = null,
        dbLookupSucceeded = false,
        activeSession = waitingStep2,
      ),
    )

    val outOfRangeStep3Intent = AlarmTriggerPayload.fromAntiOversleepSession(waitingStep2, step = 3)
    assertEquals(
      AlarmTriggerDecision.IgnoreAndCancelFollowup,
      AlarmTriggerResolver.resolve(
        intentPayload = outOfRangeStep3Intent,
        isLockScreenTest = false,
        isExistingSessionTrigger = true,
        dbAlarm = null,
        dbLookupSucceeded = false,
        activeSession = waitingStep2,
      ),
    )

    // Matching step 2 must fire with qrRequired=true preserved from activeSession even if intent had false.
    val matchingIntentWithStaleQrFalse =
      AlarmTriggerPayload.fromAntiOversleepSession(waitingStep2, step = 2).copy(qrRequired = false)
    val decision = AlarmTriggerResolver.resolve(
      intentPayload = matchingIntentWithStaleQrFalse,
      isLockScreenTest = false,
      isExistingSessionTrigger = true,
      dbAlarm = null,
      dbLookupSucceeded = false,
      activeSession = waitingStep2,
    )
    assertTrue(decision is AlarmTriggerDecision.Fire)
    assertTrue((decision as AlarmTriggerDecision.Fire).payload.qrRequired)
  }

  @Test
  fun testActiveAlarmIntentDecider_protectsActiveAntiOversleepQrAlarmFromDowngrade() {
    val activeQrFollowup = ActiveAlarmParams(
      alarmId = 1L,
      triggerId = 2001L,
      label = "朝の起床",
      baseDifficulty = MathProblemGenerator.DIFF_HARD,
      requiredCount = 3,
      useDeviceVolume = false,
      volumePercent = 90,
      qrRequired = true,
      antiOversleepSessionId = 900L,
      antiOversleepStep = 1,
      antiOversleepTotal = 3,
      antiOversleepIntervalMinutes = 5,
      launchNonce = 1L,
    )

    // Unrelated non-QR alarm cannot replace active anti-oversleep alarm.
    val unrelatedNoQr = activeQrFollowup.copy(
      alarmId = 2L,
      triggerId = 2002L,
      qrRequired = false,
      antiOversleepSessionId = 0L,
      antiOversleepStep = -1,
      launchNonce = 2L,
    )
    assertFalse(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = activeQrFollowup,
        hasDismissed = false,
        incoming = unrelatedNoQr,
        isFocusReclaim = false,
      )
    )

    // Same session intent that drops qrRequired to false must be rejected.
    val downgradedQr = activeQrFollowup.copy(
      triggerId = 2003L,
      qrRequired = false,
      launchNonce = 3L,
    )
    assertFalse(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = activeQrFollowup,
        hasDismissed = false,
        incoming = downgradedQr,
        isFocusReclaim = false,
      )
    )

    // Stale earlier step of the same session must be rejected.
    val staleStep0 = activeQrFollowup.copy(
      triggerId = 2004L,
      antiOversleepStep = 0,
      launchNonce = 4L,
    )
    assertFalse(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = activeQrFollowup,
        hasDismissed = false,
        incoming = staleStep0,
        isFocusReclaim = false,
      )
    )
  }

  @Test
  fun testReconcileWithActiveSession_restoresQrRequiredFromRingingAntiOversleepSession() {
    val ringingSession = AntiOversleepStateMachine.onFollowupTriggered(
      AntiOversleepStateMachine.onAlarmDismissed(
        AntiOversleepStateMachine.startInitialSession(
          existing = null,
          sessionId = 808L,
          sourceAlarmId = 4L,
          label = "起床",
          difficulty = MathProblemGenerator.DIFF_EXPERT,
          requiredCorrectCount = 4,
          useDeviceVolume = false,
          volumePercent = 95,
          vibrate = true,
          qrRequired = true,
          intervalMinutes = 5,
          repeatCount = 3,
          nowMillis = 1_000L,
        )!!,
        808L,
        0,
        2_000L,
      )!!,
      808L,
      1,
    )!!

    val staleParams = ActiveAlarmParams(
      alarmId = 99L,
      triggerId = 3001L,
      label = "古いアラーム",
      baseDifficulty = MathProblemGenerator.DIFF_EASY,
      requiredCount = 1,
      useDeviceVolume = true,
      volumePercent = 30,
      qrRequired = false,
      antiOversleepSessionId = 0L,
      antiOversleepStep = -1,
      antiOversleepTotal = 0,
      antiOversleepIntervalMinutes = 0,
      launchNonce = 10L,
    )
    val reconciledParams = staleParams.reconcileWithActiveSession(ringingSession)
    assertTrue(reconciledParams.qrRequired)
    assertEquals(808L, reconciledParams.antiOversleepSessionId)
    assertEquals(1, reconciledParams.antiOversleepStep)
    assertEquals(3, reconciledParams.antiOversleepTotal)
    assertEquals(MathProblemGenerator.DIFF_EXPERT, reconciledParams.baseDifficulty)
    assertEquals(4, reconciledParams.requiredCount)

    val staleServicePayload = AlarmTriggerPayload(
      alarmId = 99L,
      label = "古いアラーム",
      difficulty = MathProblemGenerator.DIFF_EASY,
      requiredCorrectCount = 1,
      useDeviceVolume = true,
      volumePercent = 30,
      vibrate = false,
      qrRequired = false,
    )
    val reconciledPayload = staleServicePayload.reconcileWithActiveSession(ringingSession)
    assertTrue(reconciledPayload.qrRequired)
    assertEquals(808L, reconciledPayload.antiOversleepSessionId)
    assertEquals(1, reconciledPayload.antiOversleepStep)
  }

  @Test
  fun testActiveAlarmDismissGuard_refusesDismissalWithoutVerifiedQr() {
    val ringingQrSession = AntiOversleepStateMachine.startInitialSession(
      existing = null,
      sessionId = 909L,
      sourceAlarmId = 7L,
      label = "起床",
      difficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      vibrate = true,
      qrRequired = true,
      intervalMinutes = 5,
      repeatCount = 2,
      nowMillis = 5_000L,
    )!!
    val paramsWithMissingQrFlag = ActiveAlarmParams(
      alarmId = 7L,
      triggerId = 4001L,
      label = "起床",
      baseDifficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      qrRequired = false,
      antiOversleepSessionId = 909L,
      antiOversleepStep = 0,
      antiOversleepTotal = 2,
      antiOversleepIntervalMinutes = 5,
      launchNonce = 1L,
    )

    // Even if params.qrRequired was false, the ringing anti-oversleep session requires QR:
    // dismissal must be refused until QR is verified.
    assertFalse(
      ActiveAlarmDismissGuard.canDismiss(
        params = paramsWithMissingQrFlag,
        activeSession = ringingQrSession,
        hasIssuedQrToken = true,
        isMathCompleted = true,
        isQrVerified = false,
      )
    )

    // Math not completed -> refused even if QR verified.
    assertFalse(
      ActiveAlarmDismissGuard.canDismiss(
        params = paramsWithMissingQrFlag.copy(qrRequired = true),
        activeSession = ringingQrSession,
        hasIssuedQrToken = true,
        isMathCompleted = false,
        isQrVerified = true,
      )
    )

    // Both math and QR verified -> allowed.
    assertTrue(
      ActiveAlarmDismissGuard.canDismiss(
        params = paramsWithMissingQrFlag.copy(qrRequired = true),
        activeSession = ringingQrSession,
        hasIssuedQrToken = true,
        isMathCompleted = true,
        isQrVerified = true,
      )
    )

    // Safety fallback when no QR token has ever been issued on the device -> math-only allowed.
    assertTrue(
      ActiveAlarmDismissGuard.canDismiss(
        params = paramsWithMissingQrFlag.copy(qrRequired = true),
        activeSession = ringingQrSession,
        hasIssuedQrToken = false,
        isMathCompleted = true,
        isQrVerified = false,
      )
    )
  }

  @Test
  fun testThirdSleepStage_preservesQrEnforcementAndRejectsStaleSecondSleepTrigger() {
    val initial = AntiOversleepStateMachine.startInitialSession(
      existing = null,
      sessionId = 950L,
      sourceAlarmId = 8L,
      label = "起床",
      difficulty = MathProblemGenerator.DIFF_HARD,
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 90,
      vibrate = true,
      qrRequired = true,
      intervalMinutes = 5,
      repeatCount = 1,
      nowMillis = 1_000L,
      thirdSleepEnabled = true,
      thirdSleepIntervalMinutes = 10,
      thirdSleepRepeatCount = 2,
    )!!
    val waitingSecond1 = AntiOversleepStateMachine.onAlarmDismissed(initial, 950L, 0, 2_000L)!!
    val ringingSecond1 = AntiOversleepStateMachine.onFollowupTriggered(waitingSecond1, 950L, 1)!!
    val waitingThird1 = AntiOversleepStateMachine.onAlarmDismissed(ringingSecond1, 950L, 1, 3_000L)!!
    assertEquals(AntiOversleepStage.THIRD_SLEEP, waitingThird1.stage)
    assertTrue(waitingThird1.qrRequired)

    // Stale SECOND_SLEEP trigger must be rejected once session has transitioned to THIRD_SLEEP.
    val staleSecondIntent = AlarmTriggerPayload.fromAntiOversleepSession(waitingThird1, step = 1).copy(
      antiOversleepStage = AntiOversleepStage.SECOND_SLEEP,
    )
    assertEquals(
      AlarmTriggerDecision.IgnoreAndCancelFollowup,
      AlarmTriggerResolver.resolve(
        intentPayload = staleSecondIntent,
        isLockScreenTest = false,
        isExistingSessionTrigger = true,
        dbAlarm = null,
        dbLookupSucceeded = false,
        activeSession = waitingThird1,
      ),
    )

    // Matching THIRD_SLEEP trigger with stale qrRequired=false must preserve qrRequired=true and stage.
    val thirdTrigger = AlarmTriggerPayload.fromAntiOversleepSession(waitingThird1, step = 1).copy(
      qrRequired = false,
    )
    val decision = AlarmTriggerResolver.resolve(
      intentPayload = thirdTrigger,
      isLockScreenTest = false,
      isExistingSessionTrigger = true,
      dbAlarm = null,
      dbLookupSucceeded = false,
      activeSession = waitingThird1,
    )
    assertTrue(decision is AlarmTriggerDecision.Fire)
    val fire = decision as AlarmTriggerDecision.Fire
    assertTrue(fire.payload.qrRequired)
    assertEquals(AntiOversleepStage.THIRD_SLEEP, fire.payload.antiOversleepStage)

    // Reconciling stale activity params against ringing THIRD_SLEEP session restores QR and stage.
    val ringingThird1 = AntiOversleepStateMachine.onFollowupTriggered(waitingThird1, 950L, 1)!!
    val staleParams = ActiveAlarmParams(
      alarmId = 99L,
      triggerId = 5001L,
      label = "古いアラーム",
      baseDifficulty = MathProblemGenerator.DIFF_EASY,
      requiredCount = 1,
      useDeviceVolume = true,
      volumePercent = 40,
      qrRequired = false,
      antiOversleepSessionId = 0L,
      antiOversleepStep = -1,
      antiOversleepTotal = 0,
      antiOversleepIntervalMinutes = 0,
      launchNonce = 1L,
      antiOversleepStage = AntiOversleepStage.SECOND_SLEEP,
    )
    val reconciled = staleParams.reconcileWithActiveSession(ringingThird1)
    assertTrue(reconciled.qrRequired)
    assertEquals(AntiOversleepStage.THIRD_SLEEP, reconciled.antiOversleepStage)
    assertEquals(10, reconciled.antiOversleepIntervalMinutes)
    assertEquals(2, reconciled.antiOversleepTotal)
    assertTrue(reconciled.thirdSleepEnabled)

    // Active THIRD_SLEEP screen must reject backward SECOND_SLEEP incoming intent.
    assertFalse(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = reconciled,
        hasDismissed = false,
        incoming = reconciled.copy(
          triggerId = 5002L,
          antiOversleepStage = AntiOversleepStage.SECOND_SLEEP,
          launchNonce = 2L,
        ),
        isFocusReclaim = false,
      )
    )
  }

  @Test
  fun testAntiOversleepSettingsBlocker_blocksPowerMenuDuringAntiOversleepWaitingAndRinging() {
    val powerWindows = listOf(
      "com.android.systemui" to "com.android.systemui.globalactions.GlobalActionsDialogLite\$ActionsDialogLite",
      "com.android.systemui" to "com.android.systemui.globalactions.ActionsDialogLite",
      "com.samsung.android.globalactions" to "android.app.Dialog",
      "com.samsung.android.app.power" to "android.app.Dialog",
      "com.oplus.globalactions" to "android.app.Dialog",
      "com.coloros.globalactions" to "android.app.Dialog",
      "android" to "com.android.server.power.ShutdownDialog",
      "com.unknown.oem" to "com.unknown.oem.PowerMenuDialog",
      "com.unknown.oem" to "com.unknown.oem.RebootDialog",
      "com.unknown.oem" to "com.unknown.oem.GlobalActionDialog",
      "com.unknown.oem" to "com.unknown.oem.PowerOptionsDialog",
      "com.unknown.oem" to "com.unknown.oem.RestartMenu",
      "com.unknown.oem" to "com.unknown.oem.PowerOffView",
      "com.oplus.globalactions" to "com.oplus.globalactions.GlobalActionsActivity",
      "com.android.systemui" to "com.android.systemui.power.PowerOffPanel",
      "com.android.systemui" to "com.android.systemui.power.PowerDialog",
      "com.android.systemui" to "com.android.systemui.power.OplusPowerPanel",
      "com.android.systemui" to "com.android.systemui.power.PowerActionSheet",
      "com.android.systemui" to "com.android.systemui.power.Power_Menu",
      "com.unknown.oem" to "com.unknown.oem.ShutdownActivity",
      "com.unknown.oem" to "com.unknown.oem.Power_Off_Dialog",
    )

    for ((pkg, cls) in powerWindows) {
      // Must NOT block when idle.
      assertFalse(
        "Expected $pkg / $cls to be allowed when idle",
        AntiOversleepSettingsBlocker.shouldBlockPowerMenu(
          packageName = pkg,
          className = cls,
          isRinging = false,
          isAntiOversleepLocked = false,
        )
      )
      // Must block during anti-oversleep waiting period (even when not ringing).
      assertTrue(
        "Expected $pkg / $cls to be blocked during anti-oversleep wait",
        AntiOversleepSettingsBlocker.shouldBlockPowerMenu(
          packageName = pkg,
          className = cls,
          isRinging = false,
          isAntiOversleepLocked = true,
        )
      )
      // Must also block while ringing.
      assertTrue(
        "Expected $pkg / $cls to be blocked while ringing",
        AntiOversleepSettingsBlocker.shouldBlockPowerMenu(
          packageName = pkg,
          className = cls,
          isRinging = true,
          isAntiOversleepLocked = false,
        )
      )
    }

    // Normal apps and notification shade must NOT trigger power-menu blocking.
    val nonPowerWindows = listOf(
      "com.android.systemui" to "com.android.systemui.shade.NotificationShadeWindowView",
      "com.android.systemui" to "com.android.systemui.power.PowerNotificationWarnings",
      "com.android.systemui" to "com.android.systemui.power.BatterySaverDialog",
      "com.google.android.apps.nexuslauncher" to "com.android.launcher3.uioverrides.QuickstepLauncher",
      "com.example.game" to "com.example.game.ActionsDialog",
      "com.android.chrome" to "org.chromium.chrome.browser.ChromeTabbedActivity",
    )
    for ((pkg, cls) in nonPowerWindows) {
      assertFalse(
        "Expected $pkg / $cls not to be treated as power menu",
        AntiOversleepSettingsBlocker.shouldBlockPowerMenu(
          packageName = pkg,
          className = cls,
          isRinging = false,
          isAntiOversleepLocked = true,
        )
      )
    }
  }

  @Test
  fun testAntiOversleepSettingsBlocker_blocksGenericSystemUiPowerDialogByEventText() {
    // Android 12-16 / OEM System UI may emit generic dialog classes with localized labels in event.text.
    val genericPowerEvents = listOf(
      Triple("com.android.systemui", "android.app.Dialog", listOf<CharSequence>("電源オプション")),
      Triple("com.android.systemui", "android.widget.FrameLayout", listOf<CharSequence>("電源を切る", "再起動")),
      Triple("com.android.systemui", "com.android.systemui.statusbar.phone.SystemUIDialog", listOf<CharSequence>("Power options")),
      Triple("android", "android.app.Dialog", listOf<CharSequence>("Restart", "Power off")),
    )
    for ((pkg, cls, texts) in genericPowerEvents) {
      assertTrue(
        "Expected $pkg / $cls ($texts) to be blocked during anti-doze / anti-oversleep",
        AntiOversleepSettingsBlocker.shouldBlockPowerMenu(
          packageName = pkg,
          className = cls,
          isRinging = false,
          isAntiOversleepLocked = true,
          eventTexts = texts,
        )
      )
      assertFalse(
        "Expected $pkg / $cls ($texts) not to be blocked when idle",
        AntiOversleepSettingsBlocker.shouldBlockPowerMenu(
          packageName = pkg,
          className = cls,
          isRinging = false,
          isAntiOversleepLocked = false,
          eventTexts = texts,
        )
      )
    }

    // Content description fallback on System UI.
    assertTrue(
      AntiOversleepSettingsBlocker.shouldBlockPowerMenu(
        packageName = "com.android.systemui",
        className = "android.widget.LinearLayout",
        isRinging = false,
        isAntiOversleepLocked = true,
        contentDescription = "電源オプション",
      )
    )

    // Normal apps mentioning "電源を切る" or "Restart" must NEVER trigger power menu blocking.
    assertFalse(
      AntiOversleepSettingsBlocker.shouldBlockPowerMenu(
        packageName = "com.android.chrome",
        className = "android.app.Dialog",
        isRinging = false,
        isAntiOversleepLocked = true,
        eventTexts = listOf("電源を切る", "再起動"),
      )
    )

    // Benign System UI battery/charging dialogs must NOT be blocked.
    assertFalse(
      AntiOversleepSettingsBlocker.shouldBlockPowerMenu(
        packageName = "com.android.systemui",
        className = "android.app.Dialog",
        isRinging = false,
        isAntiOversleepLocked = true,
        eventTexts = listOf("バッテリー残量が低下しています", "省電力モード"),
      )
    )
  }

  @Test
  fun testAntiOversleepSettingsBlocker_shouldKeepAccessibilityEnabledPolicy() {
    // Non-Device-Owner: active while ringing or during anti-oversleep / anti-doze; off when idle.
    assertFalse(
      AntiOversleepSettingsBlocker.shouldKeepAccessibilityEnabled(
        isDeviceOwner = false,
        isRinging = false,
        isAntiOversleepLocked = false,
      )
    )
    assertTrue(
      AntiOversleepSettingsBlocker.shouldKeepAccessibilityEnabled(
        isDeviceOwner = false,
        isRinging = true,
        isAntiOversleepLocked = false,
      )
    )
    assertTrue(
      AntiOversleepSettingsBlocker.shouldKeepAccessibilityEnabled(
        isDeviceOwner = false,
        isRinging = false,
        isAntiOversleepLocked = true,
      )
    )

    // Device Owner: off when idle or regular ringing (Lock Task handles ringing),
    // but enabled during anti-oversleep / anti-doze sessions to block the power menu while waiting.
    assertFalse(
      AntiOversleepSettingsBlocker.shouldKeepAccessibilityEnabled(
        isDeviceOwner = true,
        isRinging = false,
        isAntiOversleepLocked = false,
      )
    )
    assertFalse(
      AntiOversleepSettingsBlocker.shouldKeepAccessibilityEnabled(
        isDeviceOwner = true,
        isRinging = true,
        isAntiOversleepLocked = false,
      )
    )
    assertTrue(
      AntiOversleepSettingsBlocker.shouldKeepAccessibilityEnabled(
        isDeviceOwner = true,
        isRinging = false,
        isAntiOversleepLocked = true,
      )
    )
    assertTrue(
      AntiOversleepSettingsBlocker.shouldKeepAccessibilityEnabled(
        isDeviceOwner = true,
        isRinging = true,
        isAntiOversleepLocked = true,
      )
    )
  }

  @Test
  fun testAntiOversleepSettingsBlocker_blocksOemLauncherUninstallDialogsAndSecurityPackages() {
    val ownPkg = "com.aistudio.mathwake.qvxn"
    val extraBlockedCases = listOf(
      "com.sec.android.app.launcher" to "com.android.launcher3.UninstallDialog",
      "com.miui.home" to "com.miui.home.launcher.uninstall.UninstallConfirmDialog",
      "com.samsung.android.sm" to "com.samsung.android.sm.ui.AppManagementActivity",
      "com.oplus.securitypermission" to "com.oplus.securitypermission.PermissionActivity",
      "com.miui.powerkeeper" to "com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
      "com.unknown.oem" to "com.unknown.oem.DeviceAdminUninstaller",
      "com.unknown.oem" to "com.unknown.oem.AccessibilityServiceSettings",
      "com.unknown.oem" to "com.unknown.oem.ForceStopDialog",
      "com.unknown.oem" to "com.unknown.oem.ConfirmUninstallActivity",
      "com.unknown.oem" to "com.unknown.oem.ClearStorageDialog",
      "com.unknown.oem" to "com.unknown.oem.SafeModeDialog",
    )
    for ((pkg, cls) in extraBlockedCases) {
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
  }

  @Test
  fun testAntiOversleepSettingsBlocker_allowsPackageInstallerInstallFlowWhileWaiting() {
    val ownPkg = "com.aistudio.mathwake.qvxn"
    val allowedInstallCases = listOf(
      "com.google.android.packageinstaller" to "com.android.packageinstaller.InstallStart",
      "com.google.android.packageinstaller" to "com.android.packageinstaller.InstallStaging",
      "com.google.android.packageinstaller" to "com.android.packageinstaller.DeleteStagedFileOnResult",
      "com.google.android.packageinstaller" to "com.android.packageinstaller.PackageInstallerActivity",
      "com.google.android.packageinstaller" to "com.android.packageinstaller.InstallInstalling",
      "com.google.android.packageinstaller" to "com.android.packageinstaller.InstallSuccess",
      "com.google.android.packageinstaller" to "com.android.packageinstaller.InstallFailed",
      "com.google.android.packageinstaller" to "android.app.AlertDialog",
      "com.android.packageinstaller" to "com.android.packageinstaller.PackageInstallerActivity",
    )
    for ((pkg, cls) in allowedInstallCases) {
      assertFalse(
        "Expected $pkg / $cls to be allowed during anti-oversleep waiting",
        AntiOversleepSettingsBlocker.shouldBlockWindow(
          packageName = pkg,
          className = cls,
          ownPackageName = ownPkg,
          isRinging = false,
          isAntiOversleepLocked = true,
        )
      )
    }

    val blockedInstallerCases = listOf(
      "com.google.android.packageinstaller" to "com.android.packageinstaller.UninstallerActivity",
      "com.google.android.packageinstaller" to "com.android.packageinstaller.UninstallUninstalling",
      "com.google.android.packageinstaller" to "com.android.packageinstaller.UninstallFinish",
      "com.google.android.packageinstaller" to "com.android.packageinstaller.permission.ui.ManagePermissionsActivity",
      "com.google.android.packageinstaller" to "com.android.packageinstaller.permission.ui.GrantPermissionsActivity",
      "com.android.packageinstaller" to "com.android.packageinstaller.UninstallerActivity",
    )
    for ((pkg, cls) in blockedInstallerCases) {
      assertTrue(
        "Expected $pkg / $cls to stay blocked during anti-oversleep waiting",
        AntiOversleepSettingsBlocker.shouldBlockWindow(
          packageName = pkg,
          className = cls,
          ownPackageName = ownPkg,
          isRinging = false,
          isAntiOversleepLocked = true,
        )
      )
    }

    // While actively ringing, package installer install windows remain blocked.
    assertTrue(
      AntiOversleepSettingsBlocker.shouldBlockWindow(
        packageName = "com.google.android.packageinstaller",
        className = "com.android.packageinstaller.PackageInstallerActivity",
        ownPackageName = ownPkg,
        isRinging = true,
        isAntiOversleepLocked = true,
      )
    )
  }

  @Test
  fun testAccessibilityServiceList_matchesShortAndFullComponentForms() {
    val shortForm = "com.google.android.marvin.talkback/.TalkBackService"
    val fullForm = "com.google.android.marvin.talkback/com.google.android.marvin.talkback.TalkBackService"

    assertTrue(AccessibilityServiceList.contains(shortForm, fullForm))
    assertTrue(AccessibilityServiceList.contains(fullForm, shortForm))
    assertEquals(fullForm, AccessibilityServiceList.add(" $shortForm ", fullForm))
    assertEquals("", AccessibilityServiceList.remove(shortForm, fullForm))
  }

  @Test
  fun testNightmareDivisionProblems_alwaysDivideEvenlyWithExactAnswer() {
    val divisionPattern = Regex("""^\((\d+) × (\d+) - (\d+)\) ÷ (\d+) \+ (\d+) = \?$""")
    var divisionCount = 0

    repeat(300) {
      val problem = MathProblemGenerator.generate(MathProblemGenerator.DIFF_NIGHTMARE)
      val match = divisionPattern.matchEntire(problem.questionText)
      if (match != null) {
        divisionCount++
        val a = match.groupValues[1].toInt()
        val b = match.groupValues[2].toInt()
        val c = match.groupValues[3].toInt()
        val d = match.groupValues[4].toInt()
        val e = match.groupValues[5].toInt()
        val numerator = a * b - c
        assertTrue("Numerator must be positive: ${problem.questionText}", numerator > 0)
        assertEquals(
          "Division must be exact with zero remainder: ${problem.questionText}",
          0,
          numerator % d
        )
        assertEquals(
          "Correct answer must match exact evaluation: ${problem.questionText}",
          numerator / d + e,
          problem.correctAnswer
        )
      }
    }

    assertTrue("Expected NIGHTMARE division problems to be exercised", divisionCount > 0)
  }

  @Test
  fun testAntiOversleepStateMachine_ignoresStaleOrDuplicateDismissWhileWaitingOrMismatchedStep() {
    val initial = AntiOversleepStateMachine.startInitialSession(
      existing = null,
      sessionId = 777L,
      sourceAlarmId = 10L,
      label = "起床",
      difficulty = MathProblemGenerator.DIFF_HARD,
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 90,
      vibrate = true,
      qrRequired = false,
      intervalMinutes = 5,
      repeatCount = 2,
      nowMillis = 1_000L,
    )!!

    // Mismatched step while initial (step 0) is ringing must not prematurely finish or jump steps.
    val afterWrongStep = AntiOversleepStateMachine.onAlarmDismissed(initial, 777L, 2, 2_000L)
    assertEquals(initial, afterWrongStep)

    // Valid dismissal of step 0 transitions to WAITING_NEXT for step 1.
    val waitingStep1 = AntiOversleepStateMachine.onAlarmDismissed(initial, 777L, 0, 2_000L)!!
    assertEquals(AntiOversleepPhase.WAITING_NEXT, waitingStep1.phase)
    assertEquals(1, waitingStep1.currentStep)

    // Duplicate/stale dismissal while WAITING_NEXT must be ignored (must not skip step 1 or clear lock).
    val afterDuplicateWhileWaiting =
      AntiOversleepStateMachine.onAlarmDismissed(waitingStep1, 777L, 1, 3_000L)
    assertEquals(waitingStep1, afterDuplicateWhileWaiting)

    val afterStaleStep0WhileWaiting =
      AntiOversleepStateMachine.onAlarmDismissed(waitingStep1, 777L, 0, 3_000L)
    assertEquals(waitingStep1, afterStaleStep0WhileWaiting)
  }

  @Test
  fun testRegularQrAlarm_isProtectedFromNonQrOverwriteAndDowngrade() {
    val nonQrRepeatingAlarm = AlarmEntity(
      id = 20L,
      hour = 7,
      minute = 1,
      label = "予備アラーム",
      isEnabled = true,
      daysOfWeek = 127,
      difficulty = MathProblemGenerator.DIFF_EASY,
      requiredCorrectCount = 1,
      useDeviceVolume = true,
      volumePercent = 50,
      vibrate = false,
      qrRequired = false,
      antiOversleepEnabled = false,
    )
    val nonQrPayload = AlarmTriggerPayload.fromAlarmEntity(nonQrRepeatingAlarm)

    // While a regular QR alarm is ringing, a non-QR DB alarm must be ignored without hijacking,
    // while still returning its RescheduleRepeating post-fire housekeeping action.
    val dbDecision = AlarmTriggerResolver.resolve(
      intentPayload = nonQrPayload,
      isLockScreenTest = false,
      isExistingSessionTrigger = false,
      dbAlarm = nonQrRepeatingAlarm,
      dbLookupSucceeded = true,
      activeSession = null,
      isQrAlarmCurrentlyRinging = true,
    )
    assertEquals(
      AlarmTriggerDecision.IgnoreWhileQrAlarmRinging(
        AlarmPostFireAction.RescheduleRepeating(nonQrRepeatingAlarm)
      ),
      dbDecision,
    )

    // Non-QR lock-screen test alarm must also be ignored while a regular QR alarm is ringing.
    val testDecision = AlarmTriggerResolver.resolve(
      intentPayload = nonQrPayload.copy(alarmId = AlarmScheduler.LOCK_SCREEN_TEST_ALARM_ID),
      isLockScreenTest = true,
      isExistingSessionTrigger = false,
      dbAlarm = null,
      dbLookupSucceeded = false,
      activeSession = null,
      isQrAlarmCurrentlyRinging = true,
    )
    assertEquals(
      AlarmTriggerDecision.IgnoreWhileQrAlarmRinging(AlarmPostFireAction.None),
      testDecision,
    )

    // ActiveAlarmIntentDecider must block replacing an active regular (non-anti-oversleep) QR alarm
    // with a non-QR incoming intent, but still allow a new non-QR alarm after dismissal.
    val activeRegularQr = ActiveAlarmParams(
      alarmId = 10L,
      triggerId = 6001L,
      label = "メイン起床",
      baseDifficulty = MathProblemGenerator.DIFF_HARD,
      requiredCount = 3,
      useDeviceVolume = false,
      volumePercent = 90,
      qrRequired = true,
      antiOversleepSessionId = 0L,
      antiOversleepStep = -1,
      antiOversleepTotal = 0,
      antiOversleepIntervalMinutes = 0,
      launchNonce = 1L,
    )
    val incomingNonQr = activeRegularQr.copy(
      alarmId = 20L,
      triggerId = 6002L,
      label = "予備アラーム",
      qrRequired = false,
      launchNonce = 2L,
    )
    assertFalse(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = activeRegularQr,
        hasDismissed = false,
        incoming = incomingNonQr,
        isFocusReclaim = false,
      )
    )
    assertTrue(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = activeRegularQr,
        hasDismissed = true,
        incoming = incomingNonQr,
        isFocusReclaim = false,
      )
    )

    // ActiveAlarmDismissGuard must refuse dismissal when active service requires QR and QR is unverified.
    assertFalse(
      ActiveAlarmDismissGuard.canDismiss(
        params = incomingNonQr,
        activeSession = null,
        hasIssuedQrToken = true,
        isMathCompleted = true,
        isQrVerified = false,
        isServiceQrRequired = true,
      )
    )
    assertTrue(
      ActiveAlarmDismissGuard.canDismiss(
        params = incomingNonQr,
        activeSession = null,
        hasIssuedQrToken = true,
        isMathCompleted = true,
        isQrVerified = true,
        isServiceQrRequired = true,
      )
    )
  }

  @Test
  fun testAlarmServiceStopGuard_ignoresStaleTriggerStopAndStopsMatchingTrigger() {
    // A late ACTION_STOP_ALARM from trigger 100 must NOT stop newly started trigger 200.
    assertFalse(
      AlarmServiceStopGuard.shouldStop(
        stopTriggerId = 100L,
        currentTriggerId = 200L,
        isAlarmActive = true,
      )
    )

    // Matching trigger ID must stop cleanly.
    assertTrue(
      AlarmServiceStopGuard.shouldStop(
        stopTriggerId = 200L,
        currentTriggerId = 200L,
        isAlarmActive = true,
      )
    )

    // Legacy stop intents without triggerId (0L) still stop when requested.
    assertTrue(
      AlarmServiceStopGuard.shouldStop(
        stopTriggerId = 0L,
        currentTriggerId = 200L,
        isAlarmActive = true,
      )
    )

    // Inactive service always allows cleanup stop.
    assertTrue(
      AlarmServiceStopGuard.shouldStop(
        stopTriggerId = 100L,
        currentTriggerId = 200L,
        isAlarmActive = false,
      )
    )
  }

  @Test
  fun testAntiOversleepSettingsBlocker_neverRoutesRingingAlarmToLockScreenOrHome() {
    // Active service ringing always reclaims ActiveAlarmActivity and suppresses HOME.
    assertEquals(
      AntiOversleepSettingsBlocker.LockdownReturnTarget.RECLAIM_ACTIVE_ALARM,
      AntiOversleepSettingsBlocker.resolveReturnTarget(
        isServiceRinging = true,
        isV1Ringing = true,
        isV2Ringing = false,
        isV1Locked = true,
        isV2Active = false,
      )
    )
    assertFalse(
      AntiOversleepSettingsBlocker.shouldSendHomeOnSettingsBlock(
        isServiceRinging = true,
        isV1Ringing = false,
        isV2Ringing = false,
      )
    )

    // Race window: v1 session already marked INITIAL_RINGING/FOLLOWUP_RINGING before AlarmService
    // sets isAlarmActive=true -> MUST resume v1 ringing alarm, NOT launch AntiOversleepLockScreen!
    assertEquals(
      AntiOversleepSettingsBlocker.LockdownReturnTarget.RESUME_V1_RINGING,
      AntiOversleepSettingsBlocker.resolveReturnTarget(
        isServiceRinging = false,
        isV1Ringing = true,
        isV2Ringing = false,
        isV1Locked = true,
        isV2Active = false,
      )
    )
    assertFalse(
      AntiOversleepSettingsBlocker.shouldSendHomeOnSettingsBlock(
        isServiceRinging = false,
        isV1Ringing = true,
        isV2Ringing = false,
      )
    )

    // Race window for v2 RETRIGGER_RINGING before AlarmService starts -> resume v2 ringing.
    assertEquals(
      AntiOversleepSettingsBlocker.LockdownReturnTarget.RESUME_V2_RINGING,
      AntiOversleepSettingsBlocker.resolveReturnTarget(
        isServiceRinging = false,
        isV1Ringing = false,
        isV2Ringing = true,
        isV1Locked = false,
        isV2Active = true,
      )
    )
    assertFalse(
      AntiOversleepSettingsBlocker.shouldSendHomeOnSettingsBlock(
        isServiceRinging = false,
        isV1Ringing = false,
        isV2Ringing = true,
      )
    )

    // Waiting between follow-ups (not ringing) -> return to AntiOversleepLockScreen and allow HOME.
    assertEquals(
      AntiOversleepSettingsBlocker.LockdownReturnTarget.ANTI_OVERSLEEP_LOCK_SCREEN,
      AntiOversleepSettingsBlocker.resolveReturnTarget(
        isServiceRinging = false,
        isV1Ringing = false,
        isV2Ringing = false,
        isV1Locked = true,
        isV2Active = false,
      )
    )
    assertTrue(
      AntiOversleepSettingsBlocker.shouldSendHomeOnSettingsBlock(
        isServiceRinging = false,
        isV1Ringing = false,
        isV2Ringing = false,
      )
    )

    // Completely idle -> NONE.
    assertEquals(
      AntiOversleepSettingsBlocker.LockdownReturnTarget.NONE,
      AntiOversleepSettingsBlocker.resolveReturnTarget(
        isServiceRinging = false,
        isV1Ringing = false,
        isV2Ringing = false,
        isV1Locked = false,
        isV2Active = false,
      )
    )
  }

  @Test
  fun testActiveAlarmProgressKeyAndResolver_preservesCompletedMathForSameAlarmAndResetsForNext() {
    val v1Step0TriggerA = ActiveAlarmParams(
      alarmId = 10L,
      triggerId = 1001L,
      label = "朝",
      baseDifficulty = MathProblemGenerator.DIFF_HARD,
      requiredCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      qrRequired = true,
      antiOversleepSessionId = 55L,
      antiOversleepStep = 0,
      antiOversleepTotal = 3,
      antiOversleepIntervalMinutes = 5,
      launchNonce = 1L,
      antiOversleepStage = AntiOversleepStage.SECOND_SLEEP,
    )
    val v1Step0TriggerB = v1Step0TriggerA.copy(triggerId = 1002L, launchNonce = 2L)
    val v1Step1 = v1Step0TriggerA.copy(triggerId = 1003L, antiOversleepStep = 1, launchNonce = 3L)
    val v1ThirdSleepStep1 = v1Step1.copy(
      triggerId = 1004L,
      launchNonce = 4L,
      antiOversleepStage = AntiOversleepStage.THIRD_SLEEP,
    )

    val keyStep0A = ActiveAlarmProgressKey.build(v1Step0TriggerA)
    val keyStep0B = ActiveAlarmProgressKey.build(v1Step0TriggerB)
    val keyStep1 = ActiveAlarmProgressKey.build(v1Step1)
    val keyThirdStep1 = ActiveAlarmProgressKey.build(v1ThirdSleepStep1)

    // Same v1 (sessionId, stage, step) maps to the exact same key even with a new triggerId.
    assertEquals(keyStep0A, keyStep0B)
    assertFalse(keyStep0A == keyStep1)
    assertFalse(keyStep1 == keyThirdStep1)

    // v2 retrigger keys remain stable across triggerId changes and advance on retriggerCount.
    val v2Retrigger1A = ActiveAlarmParams(
      alarmId = 11L,
      triggerId = 2001L,
      label = "v2",
      baseDifficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      qrRequired = true,
      antiOversleepSessionId = 0L,
      antiOversleepStep = -1,
      antiOversleepTotal = 0,
      antiOversleepIntervalMinutes = 0,
      launchNonce = 10L,
      antiOversleepV2SessionId = 88L,
      antiOversleepV2RetriggerCount = 1,
    )
    val v2Retrigger1B = v2Retrigger1A.copy(triggerId = 2002L, launchNonce = 11L)
    val v2Retrigger2 = v2Retrigger1A.copy(
      triggerId = 2003L,
      launchNonce = 12L,
      antiOversleepV2RetriggerCount = 2,
    )
    assertEquals(
      ActiveAlarmProgressKey.build(v2Retrigger1A),
      ActiveAlarmProgressKey.build(v2Retrigger1B),
    )
    assertFalse(
      ActiveAlarmProgressKey.build(v2Retrigger1A) == ActiveAlarmProgressKey.build(v2Retrigger2)
    )

    // Regular alarms key on triggerId so a subsequent alarm run always starts fresh.
    val regularRun1 = ActiveAlarmParams(
      alarmId = 12L,
      triggerId = 3001L,
      label = "通常QR",
      baseDifficulty = MathProblemGenerator.DIFF_EASY,
      requiredCount = 2,
      useDeviceVolume = false,
      volumePercent = 85,
      qrRequired = true,
      antiOversleepSessionId = 0L,
      antiOversleepStep = -1,
      antiOversleepTotal = 0,
      antiOversleepIntervalMinutes = 0,
      launchNonce = 20L,
    )
    val regularRun2 = regularRun1.copy(triggerId = 3002L, launchNonce = 21L)
    assertFalse(
      ActiveAlarmProgressKey.build(regularRun1) == ActiveAlarmProgressKey.build(regularRun2)
    )

    // Resolver restores completed math / QR stage when key matches and snapshot is fresh.
    val now = 1_700_000_000_000L
    val savedQrStage = ActiveAlarmProgress(
      progressKey = keyStep0A,
      streak = 3,
      isMathCompleted = true,
      isQrVerified = false,
      isScannerOpen = true,
      updatedAtMillis = now - 60_000L,
    )
    val restored = ActiveAlarmProgressResolver.resolveInitialProgress(
      saved = savedQrStage,
      currentKey = keyStep0B,
      nowMillis = now,
    )
    assertNotNull(restored)
    assertTrue(restored!!.isMathCompleted)
    assertTrue(restored.isScannerOpen)
    assertEquals(3, restored.streak)

    // Next step must NOT inherit completed math from step 0.
    assertNull(
      ActiveAlarmProgressResolver.resolveInitialProgress(
        saved = savedQrStage,
        currentKey = keyStep1,
        nowMillis = now,
      )
    )

    // Expired progress (> 3 hours) must be ignored.
    assertNull(
      ActiveAlarmProgressResolver.resolveInitialProgress(
        saved = savedQrStage,
        currentKey = keyStep0B,
        nowMillis = now + ActiveAlarmProgressResolver.DEFAULT_MAX_AGE_MILLIS + 1L,
      )
    )
  }

  @Test
  fun testActiveAlarmIntentDecider_preservesProgressOnDuplicateSameAlarmOrStepWithNewTriggerId() {
    val currentV1 = ActiveAlarmParams(
      alarmId = 20L,
      triggerId = 4001L,
      label = "二度寝QR",
      baseDifficulty = MathProblemGenerator.DIFF_HARD,
      requiredCount = 3,
      useDeviceVolume = false,
      volumePercent = 90,
      qrRequired = true,
      antiOversleepSessionId = 77L,
      antiOversleepStep = 0,
      antiOversleepTotal = 2,
      antiOversleepIntervalMinutes = 5,
      launchNonce = 1L,
      antiOversleepStage = AntiOversleepStage.SECOND_SLEEP,
    )

    // Re-delivery of the same v1 step with a new triggerId must NOT reset the QR screen.
    assertFalse(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = currentV1,
        hasDismissed = false,
        incoming = currentV1.copy(triggerId = 4002L, launchNonce = 2L),
        isFocusReclaim = false,
      )
    )
    // Advancing to the next v1 step MUST apply.
    assertTrue(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = currentV1,
        hasDismissed = false,
        incoming = currentV1.copy(triggerId = 4003L, antiOversleepStep = 1, launchNonce = 3L),
        isFocusReclaim = false,
      )
    )

    val currentV2 = ActiveAlarmParams(
      alarmId = 21L,
      triggerId = 5001L,
      label = "v2 QR",
      baseDifficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      qrRequired = true,
      antiOversleepSessionId = 0L,
      antiOversleepStep = -1,
      antiOversleepTotal = 0,
      antiOversleepIntervalMinutes = 0,
      launchNonce = 10L,
      antiOversleepV2SessionId = 99L,
      antiOversleepV2RetriggerCount = 1,
    )
    // Same v2 retrigger count with new triggerId must NOT reset progress.
    assertFalse(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = currentV2,
        hasDismissed = false,
        incoming = currentV2.copy(triggerId = 5002L, launchNonce = 11L),
        isFocusReclaim = false,
      )
    )
    // Next v2 retrigger count MUST apply.
    assertTrue(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = currentV2,
        hasDismissed = false,
        incoming = currentV2.copy(
          triggerId = 5003L,
          launchNonce = 12L,
          antiOversleepV2RetriggerCount = 2,
        ),
        isFocusReclaim = false,
      )
    )

    val currentRegularQr = ActiveAlarmParams(
      alarmId = 22L,
      triggerId = 6001L,
      label = "通常QR",
      baseDifficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      qrRequired = true,
      antiOversleepSessionId = 0L,
      antiOversleepStep = -1,
      antiOversleepTotal = 0,
      antiOversleepIntervalMinutes = 0,
      launchNonce = 20L,
    )
    // Duplicate delivery of the exact same actively ringing regular QR alarm must NOT reset progress.
    assertFalse(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = currentRegularQr,
        hasDismissed = false,
        incoming = currentRegularQr.copy(triggerId = 6002L, launchNonce = 21L),
        isFocusReclaim = false,
      )
    )
  }

  @Test
  fun testAlarmServiceStartDecider_keepsExistingAudioAndTriggerOnDuplicateOrConcurrentTrigger() {
    val qrPayload = AlarmTriggerPayload(
      alarmId = 10L,
      label = "起床QR",
      difficulty = MathProblemGenerator.DIFF_HARD,
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      vibrate = true,
      qrRequired = true,
    )

    // Idle service always starts.
    assertEquals(
      AlarmServiceStartDecision.START_OR_REPLACE,
      AlarmServiceStartDecider.resolve(
        current = ActiveRingingAlarmState(isAlarmActive = false),
        incoming = qrPayload,
        incomingTriggerId = 1001L,
      )
    )

    // Active regular QR alarm: duplicate same triggerId, duplicate same alarm with new triggerId,
    // or another concurrent QR alarm must KEEP_EXISTING so audio is never cut and triggerId stays aligned.
    val activeQrState = ActiveRingingAlarmState(
      isAlarmActive = true,
      alarmId = 10L,
      triggerId = 1001L,
      qrRequired = true,
    )
    assertEquals(
      AlarmServiceStartDecision.KEEP_EXISTING,
      AlarmServiceStartDecider.resolve(activeQrState, qrPayload, incomingTriggerId = 1001L)
    )
    assertEquals(
      AlarmServiceStartDecision.KEEP_EXISTING,
      AlarmServiceStartDecider.resolve(activeQrState, qrPayload, incomingTriggerId = 1002L)
    )
    assertEquals(
      AlarmServiceStartDecision.KEEP_EXISTING,
      AlarmServiceStartDecider.resolve(
        activeQrState,
        qrPayload.copy(alarmId = 20L, label = "別QR"),
        incomingTriggerId = 1003L,
      )
    )

    // Active v1 anti-oversleep step 1: duplicate step 1 (even with new triggerId) keeps existing;
    // advancing to step 2 or THIRD_SLEEP replaces.
    val activeV1Step1 = ActiveRingingAlarmState(
      isAlarmActive = true,
      alarmId = 10L,
      triggerId = 2001L,
      qrRequired = true,
      antiOversleepSessionId = 500L,
      antiOversleepStage = AntiOversleepStage.SECOND_SLEEP,
      antiOversleepStep = 1,
    )
    val v1Step1Payload = qrPayload.copy(
      antiOversleepSessionId = 500L,
      antiOversleepStage = AntiOversleepStage.SECOND_SLEEP,
      antiOversleepStep = 1,
    )
    assertEquals(
      AlarmServiceStartDecision.KEEP_EXISTING,
      AlarmServiceStartDecider.resolve(activeV1Step1, v1Step1Payload, incomingTriggerId = 2002L)
    )
    assertEquals(
      AlarmServiceStartDecision.KEEP_EXISTING,
      AlarmServiceStartDecider.resolve(activeV1Step1, qrPayload.copy(alarmId = 99L), incomingTriggerId = 2003L)
    )
    assertEquals(
      AlarmServiceStartDecision.START_OR_REPLACE,
      AlarmServiceStartDecider.resolve(
        activeV1Step1,
        v1Step1Payload.copy(antiOversleepStep = 2),
        incomingTriggerId = 2004L,
      )
    )
    assertEquals(
      AlarmServiceStartDecision.START_OR_REPLACE,
      AlarmServiceStartDecider.resolve(
        activeV1Step1,
        v1Step1Payload.copy(antiOversleepStage = AntiOversleepStage.THIRD_SLEEP, antiOversleepStep = 1),
        incomingTriggerId = 2005L,
      )
    )

    // Active v2 re-trigger: duplicate retriggerCount keeps existing; next retriggerCount replaces.
    val activeV2 = ActiveRingingAlarmState(
      isAlarmActive = true,
      alarmId = 12L,
      triggerId = 3001L,
      qrRequired = true,
      antiOversleepV2SessionId = 700L,
      antiOversleepV2RetriggerCount = 1,
    )
    val v2Payload = qrPayload.copy(
      alarmId = 12L,
      antiOversleepV2SessionId = 700L,
      antiOversleepV2RetriggerCount = 1,
    )
    assertEquals(
      AlarmServiceStartDecision.KEEP_EXISTING,
      AlarmServiceStartDecider.resolve(activeV2, v2Payload, incomingTriggerId = 3002L)
    )
    assertEquals(
      AlarmServiceStartDecision.KEEP_EXISTING,
      AlarmServiceStartDecider.resolve(activeV2, qrPayload.copy(alarmId = 55L), incomingTriggerId = 3003L)
    )
    assertEquals(
      AlarmServiceStartDecision.START_OR_REPLACE,
      AlarmServiceStartDecider.resolve(
        activeV2,
        v2Payload.copy(antiOversleepV2RetriggerCount = 2),
        incomingTriggerId = 3004L,
      )
    )

    // Active non-QR regular alarm: another non-QR alarm keeps existing (no audio cut),
    // while a QR-required alarm upgrades cleanly.
    val activeNonQr = ActiveRingingAlarmState(
      isAlarmActive = true,
      alarmId = 30L,
      triggerId = 4001L,
      qrRequired = false,
    )
    assertEquals(
      AlarmServiceStartDecision.KEEP_EXISTING,
      AlarmServiceStartDecider.resolve(
        activeNonQr,
        qrPayload.copy(alarmId = 31L, qrRequired = false),
        incomingTriggerId = 4002L,
      )
    )
    assertEquals(
      AlarmServiceStartDecision.START_OR_REPLACE,
      AlarmServiceStartDecider.resolve(activeNonQr, qrPayload, incomingTriggerId = 4003L)
    )
  }

  @Test
  fun testAlarmServiceStopGuard_shouldStopForDismiss_handlesMismatchedTriggerIdForSameAlarmOnly() {
    val activeRegular = ActiveRingingAlarmState(
      isAlarmActive = true,
      alarmId = 42L,
      triggerId = 9002L,
      qrRequired = true,
    )
    // Same regular alarm stops even if triggerId drifted, preventing a math restart loop after QR scan.
    assertTrue(
      AlarmServiceStopGuard.shouldStopForDismiss(
        current = activeRegular,
        stopTriggerId = 9001L,
        stopAlarmId = 42L,
      )
    )
    // Stale stop from a different alarm must still be rejected.
    assertFalse(
      AlarmServiceStopGuard.shouldStopForDismiss(
        current = activeRegular,
        stopTriggerId = 9001L,
        stopAlarmId = 99L,
      )
    )

    val activeV1 = ActiveRingingAlarmState(
      isAlarmActive = true,
      alarmId = 42L,
      triggerId = 9102L,
      qrRequired = true,
      antiOversleepSessionId = 800L,
      antiOversleepStage = AntiOversleepStage.SECOND_SLEEP,
      antiOversleepStep = 1,
    )
    assertTrue(
      AlarmServiceStopGuard.shouldStopForDismiss(
        current = activeV1,
        stopTriggerId = 9101L,
        stopAlarmId = 42L,
        stopAntiOversleepSessionId = 800L,
        stopAntiOversleepStage = AntiOversleepStage.SECOND_SLEEP,
        stopAntiOversleepStep = 1,
      )
    )
    // Stale step 0 stop must NOT silence step 1.
    assertFalse(
      AlarmServiceStopGuard.shouldStopForDismiss(
        current = activeV1,
        stopTriggerId = 9101L,
        stopAlarmId = 42L,
        stopAntiOversleepSessionId = 800L,
        stopAntiOversleepStage = AntiOversleepStage.SECOND_SLEEP,
        stopAntiOversleepStep = 0,
      )
    )

    val activeV2 = ActiveRingingAlarmState(
      isAlarmActive = true,
      alarmId = 42L,
      triggerId = 9202L,
      qrRequired = true,
      antiOversleepV2SessionId = 850L,
      antiOversleepV2RetriggerCount = 2,
    )
    assertTrue(
      AlarmServiceStopGuard.shouldStopForDismiss(
        current = activeV2,
        stopTriggerId = 9201L,
        stopAlarmId = 42L,
        stopAntiOversleepV2SessionId = 850L,
        stopAntiOversleepV2RetriggerCount = 2,
      )
    )
    assertFalse(
      AlarmServiceStopGuard.shouldStopForDismiss(
        current = activeV2,
        stopTriggerId = 9201L,
        stopAlarmId = 42L,
        stopAntiOversleepV2SessionId = 850L,
        stopAntiOversleepV2RetriggerCount = 1,
      )
    )
  }

  @Test
  fun testActiveAlarmIntentDecider_shouldSyncTriggerIdOnly_alignsSameAlarmWithoutReset() {
    val current = ActiveAlarmParams(
      alarmId = 22L,
      triggerId = 6001L,
      label = "通常QR",
      baseDifficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      qrRequired = true,
      antiOversleepSessionId = 0L,
      antiOversleepStep = -1,
      antiOversleepTotal = 0,
      antiOversleepIntervalMinutes = 0,
      launchNonce = 20L,
    )

    // Matching active service triggerId on duplicate same-alarm intent -> sync triggerId only.
    assertTrue(
      ActiveAlarmIntentDecider.shouldSyncTriggerIdOnly(
        current = current,
        hasDismissed = false,
        incoming = current.copy(triggerId = 6002L, launchNonce = 21L),
        isFocusReclaim = false,
        activeServiceTriggerId = 6002L,
      )
    )

    // Stale triggerId not matching AlarmService -> do NOT overwrite.
    assertFalse(
      ActiveAlarmIntentDecider.shouldSyncTriggerIdOnly(
        current = current,
        hasDismissed = false,
        incoming = current.copy(triggerId = 5999L, launchNonce = 22L),
        isFocusReclaim = false,
        activeServiceTriggerId = 6002L,
      )
    )

    // Different alarm -> never sync triggerId onto the wrong alarm.
    assertFalse(
      ActiveAlarmIntentDecider.shouldSyncTriggerIdOnly(
        current = current,
        hasDismissed = false,
        incoming = current.copy(alarmId = 99L, triggerId = 6002L, launchNonce = 23L),
        isFocusReclaim = false,
        activeServiceTriggerId = 6002L,
      )
    )
  }

  @Test
  fun testActiveAlarmParams_reconcileWithActiveV2Session_restoresV2RetriggerState() {
    val started = AntiOversleepV2StateMachine.startSession(
      sessionId = 999L,
      sourceAlarmId = 15L,
      label = "寝落ち対策QR",
      difficulty = MathProblemGenerator.DIFF_HARD,
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 90,
      vibrate = true,
      qrRequired = true,
      inactivityMinutes = 5,
      confirmSeconds = 30,
      monitorMinutes = 30,
      nowMillis = 1_000L,
      mode = ActivityMonitorMode.ANTI_DOZE,
    )
    val ringingV2 = started.copy(
      phase = AntiOversleepV2Phase.RETRIGGER_RINGING,
      retriggerCount = 2,
    )

    val staleParams = ActiveAlarmParams(
      alarmId = 15L,
      triggerId = 7001L,
      label = "寝落ち対策QR",
      baseDifficulty = MathProblemGenerator.DIFF_EASY,
      requiredCount = 1,
      useDeviceVolume = true,
      volumePercent = 50,
      qrRequired = false,
      antiOversleepSessionId = 0L,
      antiOversleepStep = -1,
      antiOversleepTotal = 0,
      antiOversleepIntervalMinutes = 0,
      launchNonce = 1L,
      isTestAlarm = true,
      antiOversleepV2SessionId = 0L,
      antiOversleepV2RetriggerCount = 0,
    )

    // Non-ringing v2 session leaves params unchanged.
    assertEquals(staleParams, staleParams.reconcileWithActiveV2Session(started))

    // Ringing v2 session restores sessionId, retriggerCount, QR flag, and monitorMode so
    // dismissal always calls handleRetriggerAlarmDismissed and stops the alarm cleanly.
    val reconciled = staleParams.reconcileWithActiveV2Session(ringingV2)
    assertEquals(999L, reconciled.antiOversleepV2SessionId)
    assertEquals(2, reconciled.antiOversleepV2RetriggerCount)
    assertTrue(reconciled.qrRequired)
    assertFalse(reconciled.isTestAlarm)
    assertEquals(ActivityMonitorMode.ANTI_DOZE, reconciled.monitorMode)
    assertEquals(MathProblemGenerator.DIFF_HARD, reconciled.baseDifficulty)
    assertEquals(3, reconciled.requiredCount)
  }

  @Test
  fun testAlarmTriggerResolver_blocksDuplicateFollowupV2HijackAndConcurrentQrAlarm() {
    val initialV1 = AntiOversleepStateMachine.startInitialSession(
      existing = null,
      sessionId = 700L,
      sourceAlarmId = 10L,
      label = "二度寝QR",
      difficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      vibrate = true,
      qrRequired = true,
      intervalMinutes = 5,
      repeatCount = 2,
      nowMillis = 1_000L,
    )!!
    val waitingStep1 = AntiOversleepStateMachine.onAlarmDismissed(initialV1, 700L, 0, 2_000L)!!
    val ringingStep1 = AntiOversleepStateMachine.onFollowupTriggered(waitingStep1, 700L, 1)!!
    val dupFollowupPayload = AlarmTriggerPayload.fromAntiOversleepSession(ringingStep1, step = 1)

    // Duplicate delivery of already-ringing v1 step must NOT re-fire with a new triggerId.
    assertEquals(
      AlarmTriggerDecision.IgnoreWhileAntiOversleepRinging(AlarmPostFireAction.None),
      AlarmTriggerResolver.resolve(
        intentPayload = dupFollowupPayload,
        isLockScreenTest = false,
        isExistingSessionTrigger = true,
        dbAlarm = null,
        dbLookupSucceeded = false,
        activeSession = ringingStep1,
        isSameFollowupCurrentlyRinging = true,
      )
    )

    // Another QR-required DB alarm arriving while a QR alarm is already ringing must NOT hijack it.
    val secondQrAlarm = AlarmEntity(
      id = 25L,
      hour = 7,
      minute = 2,
      label = "2つ目のQRアラーム",
      isEnabled = true,
      daysOfWeek = 127,
      difficulty = MathProblemGenerator.DIFF_HARD,
      requiredCorrectCount = 3,
      qrRequired = true,
    )
    assertEquals(
      AlarmTriggerDecision.IgnoreWhileQrAlarmRinging(
        AlarmPostFireAction.RescheduleRepeating(secondQrAlarm)
      ),
      AlarmTriggerResolver.resolve(
        intentPayload = AlarmTriggerPayload.fromAlarmEntity(secondQrAlarm),
        isLockScreenTest = false,
        isExistingSessionTrigger = false,
        dbAlarm = secondQrAlarm,
        dbLookupSucceeded = true,
        activeSession = null,
        isQrAlarmCurrentlyRinging = true,
      )
    )

    // A regular DB alarm arriving while v2 is RETRIGGER_RINGING must NOT hijack the v2 alarm.
    val ringingV2 = AntiOversleepV2StateMachine.startSession(
      sessionId = 888L,
      sourceAlarmId = 30L,
      label = "v2",
      difficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      vibrate = true,
      qrRequired = true,
      inactivityMinutes = 5,
      confirmSeconds = 30,
      monitorMinutes = 30,
      nowMillis = 1_000L,
    ).copy(phase = AntiOversleepV2Phase.RETRIGGER_RINGING, retriggerCount = 1)
    assertEquals(
      AlarmTriggerDecision.IgnoreWhileAntiOversleepRinging(
        AlarmPostFireAction.RescheduleRepeating(secondQrAlarm)
      ),
      AlarmTriggerResolver.resolve(
        intentPayload = AlarmTriggerPayload.fromAlarmEntity(secondQrAlarm),
        isLockScreenTest = false,
        isExistingSessionTrigger = false,
        dbAlarm = secondQrAlarm,
        dbLookupSucceeded = true,
        activeSession = null,
        activeV2Session = ringingV2,
      )
    )
  }

  @Test
  fun testMathAnswerTapGuard_blocksDuplicateTokenAndRapidBurstTaps() {
    // First tap on problem 0 succeeds.
    assertTrue(
      MathAnswerTapGuard.shouldAcceptTap(
        isMathCompleted = false,
        tappedProblemToken = 0,
        currentProblemToken = 0,
        lastAcceptedAtMillis = 0L,
        nowMillis = 1_000L,
      )
    )

    // Stale duplicate tap for problem 0 after problem moved to 1 is rejected.
    assertFalse(
      MathAnswerTapGuard.shouldAcceptTap(
        isMathCompleted = false,
        tappedProblemToken = 0,
        currentProblemToken = 1,
        lastAcceptedAtMillis = 1_000L,
        nowMillis = 1_500L,
      )
    )

    // Rapid ghost/queued tap on newly rendered problem 1 (< 180ms) is rejected.
    assertFalse(
      MathAnswerTapGuard.shouldAcceptTap(
        isMathCompleted = false,
        tappedProblemToken = 1,
        currentProblemToken = 1,
        lastAcceptedAtMillis = 1_000L,
        nowMillis = 1_120L,
      )
    )

    // Normal deliberate tap after cooldown on problem 1 is accepted.
    assertTrue(
      MathAnswerTapGuard.shouldAcceptTap(
        isMathCompleted = false,
        tappedProblemToken = 1,
        currentProblemToken = 1,
        lastAcceptedAtMillis = 1_000L,
        nowMillis = 1_250L,
      )
    )

    // Once math is completed, no further taps are accepted.
    assertFalse(
      MathAnswerTapGuard.shouldAcceptTap(
        isMathCompleted = true,
        tappedProblemToken = 2,
        currentProblemToken = 2,
        lastAcceptedAtMillis = 1_000L,
        nowMillis = 5_000L,
      )
    )
  }

  @Test
  fun testAlarmTriggerResolver_preventsNonQrSplitBrainAndAllowsRealAlarmOverTest() {
    val nonQrAlarm2 = AlarmEntity(
      id = 2L,
      hour = 7,
      minute = 1,
      label = "通常アラーム2",
      isEnabled = true,
      daysOfWeek = 127,
      difficulty = MathProblemGenerator.DIFF_EASY,
      requiredCorrectCount = 2,
      qrRequired = false,
    )

    // Overlapping non-QR alarm while another real non-QR alarm is ringing must be ignored so
    // Activity and AlarmService never split-brain on different alarm IDs.
    assertEquals(
      AlarmTriggerDecision.IgnoreWhileQrAlarmRinging(
        AlarmPostFireAction.RescheduleRepeating(nonQrAlarm2)
      ),
      AlarmTriggerResolver.resolve(
        intentPayload = AlarmTriggerPayload.fromAlarmEntity(nonQrAlarm2),
        isLockScreenTest = false,
        isExistingSessionTrigger = false,
        dbAlarm = nonQrAlarm2,
        dbLookupSucceeded = true,
        activeSession = null,
        isAnyAlarmCurrentlyRinging = true,
        currentlyRingingAlarmId = 1L,
        isCurrentAlarmTest = false,
      )
    )

    // If the currently ringing alarm is a test alarm, a real scheduled alarm MUST supersede it.
    val overTestDecision = AlarmTriggerResolver.resolve(
      intentPayload = AlarmTriggerPayload.fromAlarmEntity(nonQrAlarm2),
      isLockScreenTest = false,
      isExistingSessionTrigger = false,
      dbAlarm = nonQrAlarm2,
      dbLookupSucceeded = true,
      activeSession = null,
      isAnyAlarmCurrentlyRinging = true,
      currentlyRingingAlarmId = AlarmScheduler.IMMEDIATE_TEST_ALARM_ID,
      isCurrentAlarmTest = true,
    )
    assertTrue(overTestDecision is AlarmTriggerDecision.Fire)

    // AlarmServiceStartDecider also supersedes a ringing test alarm for any real incoming alarm.
    val ringingTestState = ActiveRingingAlarmState(
      isAlarmActive = true,
      alarmId = AlarmScheduler.IMMEDIATE_TEST_ALARM_ID,
      triggerId = 100L,
      qrRequired = true,
      isTestAlarm = true,
    )
    assertEquals(
      AlarmServiceStartDecision.START_OR_REPLACE,
      AlarmServiceStartDecider.resolve(
        current = ringingTestState,
        incoming = AlarmTriggerPayload.fromAlarmEntity(nonQrAlarm2),
        incomingTriggerId = 101L,
        incomingIsTest = false,
      )
    )

    // ActiveAlarmIntentDecider rejects an incoming non-QR alarm when AlarmService keeps existing.
    val currentAlarm1 = ActiveAlarmParams(
      alarmId = 1L,
      triggerId = 500L,
      label = "通常1",
      baseDifficulty = MathProblemGenerator.DIFF_HARD,
      requiredCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      qrRequired = false,
      antiOversleepSessionId = 0L,
      antiOversleepStep = -1,
      antiOversleepTotal = 0,
      antiOversleepIntervalMinutes = 0,
      launchNonce = 1L,
    )
    val incomingAlarm2 = currentAlarm1.copy(alarmId = 2L, triggerId = 501L, launchNonce = 2L)
    val activeServiceAlarm1 = ActiveRingingAlarmState(
      isAlarmActive = true,
      alarmId = 1L,
      triggerId = 500L,
      qrRequired = false,
      isTestAlarm = false,
    )
    assertFalse(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = currentAlarm1,
        hasDismissed = false,
        incoming = incomingAlarm2,
        isFocusReclaim = false,
        activeServiceState = activeServiceAlarm1,
      )
    )

    // When AlarmService.onStartCommand already transitioned to a legitimate replacement alarm
    // (e.g. QR alarm upgrading non-QR alarm, or real alarm replacing a QR test alarm),
    // activeServiceState.triggerId already equals incoming.triggerId and Activity MUST apply it.
    val incomingQrUpgrade = incomingAlarm2.copy(triggerId = 502L, qrRequired = true, launchNonce = 3L)
    val serviceAlreadyOnQrUpgrade = ActiveRingingAlarmState(
      isAlarmActive = true,
      alarmId = 2L,
      triggerId = 502L,
      qrRequired = true,
      isTestAlarm = false,
    )
    assertTrue(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = currentAlarm1,
        hasDismissed = false,
        incoming = incomingQrUpgrade,
        isFocusReclaim = false,
        activeServiceState = serviceAlreadyOnQrUpgrade,
      )
    )

    // A real non-QR alarm MUST supersede a ringing QR test alarm in Activity as well.
    val currentQrTest = currentAlarm1.copy(
      alarmId = AlarmScheduler.IMMEDIATE_TEST_ALARM_ID,
      triggerId = 600L,
      qrRequired = true,
      isTestAlarm = true,
    )
    val realNonQrIncoming = incomingAlarm2.copy(
      triggerId = 601L,
      qrRequired = false,
      isTestAlarm = false,
    )
    val serviceAlreadyOnRealNonQr = ActiveRingingAlarmState(
      isAlarmActive = true,
      alarmId = 2L,
      triggerId = 601L,
      qrRequired = false,
      isTestAlarm = false,
    )
    assertTrue(
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = currentQrTest,
        hasDismissed = false,
        incoming = realNonQrIncoming,
        isFocusReclaim = false,
        activeServiceState = serviceAlreadyOnRealNonQr,
      )
    )
  }

  @Test
  fun testReconcileWithActiveSessions_preservesUpgradedQrAndClearsStaleV2Ids() {
    val nonQrV1 = AntiOversleepStateMachine.startInitialSession(
      existing = null,
      sessionId = 400L,
      sourceAlarmId = 5L,
      label = "非QR二度寝",
      difficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      vibrate = true,
      qrRequired = false,
      intervalMinutes = 5,
      repeatCount = 2,
      nowMillis = 1_000L,
    )!!

    val qrPayload = AlarmTriggerPayload(
      alarmId = 5L,
      label = "昇格QR",
      difficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      vibrate = true,
      qrRequired = true,
    )
    assertTrue(qrPayload.reconcileWithActiveSession(nonQrV1).qrRequired)

    val paramsWithStaleV2 = ActiveAlarmParams(
      alarmId = 5L,
      triggerId = 700L,
      label = "昇格QR",
      baseDifficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      qrRequired = true,
      antiOversleepSessionId = 0L,
      antiOversleepStep = -1,
      antiOversleepTotal = 0,
      antiOversleepIntervalMinutes = 0,
      launchNonce = 1L,
      antiOversleepV2SessionId = 999L,
      antiOversleepV2RetriggerCount = 2,
    )
    val reconciledV1 = paramsWithStaleV2.reconcileWithActiveSession(nonQrV1)
    assertTrue(reconciledV1.qrRequired)
    assertEquals(400L, reconciledV1.antiOversleepSessionId)
    assertEquals(0L, reconciledV1.antiOversleepV2SessionId)
    assertEquals(0, reconciledV1.antiOversleepV2RetriggerCount)

    val nonQrV2 = AntiOversleepV2StateMachine.startSession(
      sessionId = 800L,
      sourceAlarmId = 6L,
      label = "非QRv2",
      difficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      vibrate = true,
      qrRequired = false,
      inactivityMinutes = 5,
      confirmSeconds = 30,
      monitorMinutes = 30,
      nowMillis = 1_000L,
    ).copy(phase = AntiOversleepV2Phase.RETRIGGER_RINGING, retriggerCount = 1)
    val reconciledV2 = paramsWithStaleV2
      .copy(antiOversleepV2SessionId = 0L, antiOversleepV2RetriggerCount = 0)
      .reconcileWithActiveV2Session(nonQrV2)
    assertTrue(reconciledV2.qrRequired)
    assertEquals(800L, reconciledV2.antiOversleepV2SessionId)
  }

  @Test
  fun testAlarmTriggerResolver_preventsV1V2Coexistence() {
    val v1Alarm = AlarmEntity(
      id = 15L,
      hour = 7,
      minute = 0,
      label = "二度寝アラーム",
      isEnabled = true,
      daysOfWeek = 127,
      difficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCorrectCount = 3,
      antiOversleepEnabled = true,
      antiOversleepIntervalMinutes = 5,
      antiOversleepRepeatCount = 2,
    )
    val monitoringV2 = AntiOversleepV2StateMachine.startSession(
      sessionId = 900L,
      sourceAlarmId = 20L,
      label = "監視中v2",
      difficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      vibrate = true,
      qrRequired = false,
      inactivityMinutes = 5,
      confirmSeconds = 30,
      monitorMinutes = 30,
      nowMillis = 1_000L,
    )

    // While v2 is MONITORING, firing a v1 alarm must not start a simultaneous v1 session.
    val decision = AlarmTriggerResolver.resolve(
      intentPayload = AlarmTriggerPayload.fromAlarmEntity(v1Alarm),
      isLockScreenTest = false,
      isExistingSessionTrigger = false,
      dbAlarm = v1Alarm,
      dbLookupSucceeded = true,
      activeSession = null,
      activeV2Session = monitoringV2,
    )
    assertTrue(decision is AlarmTriggerDecision.Fire)
    assertFalse((decision as AlarmTriggerDecision.Fire).shouldStartAntiOversleepSession)

    // While v2 is RETRIGGER_RINGING, an existing v1 follow-up trigger must not hijack it.
    val activeV1 = AntiOversleepStateMachine.startInitialSession(
      existing = null,
      sessionId = 901L,
      sourceAlarmId = 15L,
      label = "v1",
      difficulty = MathProblemGenerator.DIFF_MEDIUM,
      requiredCorrectCount = 3,
      useDeviceVolume = false,
      volumePercent = 85,
      vibrate = true,
      qrRequired = false,
      intervalMinutes = 5,
      repeatCount = 2,
      nowMillis = 1_000L,
    )!!
    val waitingV1 = AntiOversleepStateMachine.onAlarmDismissed(activeV1, 901L, 0, 2_000L)!!
    val ringingV2 = monitoringV2.copy(phase = AntiOversleepV2Phase.RETRIGGER_RINGING, retriggerCount = 1)
    assertEquals(
      AlarmTriggerDecision.IgnoreWhileAntiOversleepRinging(AlarmPostFireAction.None),
      AlarmTriggerResolver.resolve(
        intentPayload = AlarmTriggerPayload.fromAntiOversleepSession(waitingV1, step = 1),
        isLockScreenTest = false,
        isExistingSessionTrigger = true,
        dbAlarm = null,
        dbLookupSucceeded = false,
        activeSession = waitingV1,
        activeV2Session = ringingV2,
      )
    )
  }

  @Test
  fun testAntiOversleepSettingsBlocker_allowsCameraPromptAcrossAndroidVersionsAndOems() {
    val ownPkg = "com.aistudio.mathwake.qvxn"

    // Android 7-9 packageinstaller & MIUI runtime GrantPermissionsActivity allowed while ringing.
    assertFalse(
      AntiOversleepSettingsBlocker.shouldBlockWindow(
        packageName = "com.google.android.packageinstaller",
        className = "com.android.packageinstaller.permission.ui.GrantPermissionsActivity",
        ownPackageName = ownPkg,
        isRinging = true,
        isAntiOversleepLocked = true,
      )
    )
    assertFalse(
      AntiOversleepSettingsBlocker.shouldBlockWindow(
        packageName = "com.lbe.security.miui",
        className = "com.android.packageinstaller.permission.ui.GrantPermissionsActivity",
        ownPackageName = ownPkg,
        isRinging = true,
        isAntiOversleepLocked = true,
      )
    )
    // Android 10-16 modal AlertDialog inside permissioncontroller allowed while actively requesting CAMERA.
    assertFalse(
      AntiOversleepSettingsBlocker.shouldBlockWindow(
        packageName = "com.google.android.permissioncontroller",
        className = "android.app.AlertDialog",
        ownPackageName = ownPkg,
        isRinging = true,
        isAntiOversleepLocked = true,
        isRequestingCameraPermission = true,
      )
    )
    // Without active CAMERA request, generic permissioncontroller AlertDialog stays blocked.
    assertTrue(
      AntiOversleepSettingsBlocker.shouldBlockWindow(
        packageName = "com.google.android.permissioncontroller",
        className = "android.app.AlertDialog",
        ownPackageName = ownPkg,
        isRinging = true,
        isAntiOversleepLocked = true,
        isRequestingCameraPermission = false,
      )
    )
    // Even during CAMERA request, UninstallerActivity and ManagePermissionsActivity stay blocked.
    assertTrue(
      AntiOversleepSettingsBlocker.shouldBlockWindow(
        packageName = "com.google.android.packageinstaller",
        className = "com.android.packageinstaller.UninstallerActivity",
        ownPackageName = ownPkg,
        isRinging = true,
        isAntiOversleepLocked = true,
        isRequestingCameraPermission = true,
      )
    )
    assertTrue(
      AntiOversleepSettingsBlocker.shouldBlockWindow(
        packageName = "com.google.android.permissioncontroller",
        className = "com.android.permissioncontroller.permission.ui.ManagePermissionsActivity",
        ownPackageName = ownPkg,
        isRinging = true,
        isAntiOversleepLocked = true,
        isRequestingCameraPermission = true,
      )
    )
  }

  @Test
  fun testAlarmScheduler_calculateNextTriggerTime_handlesDstSpringForwardAndMinTriggerGuard() {
    val laTz = TimeZone.getTimeZone("America/Los_Angeles")
    // 2026-03-08 is US DST spring-forward Sunday (02:00 -> 03:00). At 04:00 local, a 02:30 daily
    // alarm must schedule for Monday 2026-03-09 at 02:30 (NOT 03:30).
    val dstSundayAfterJump = Calendar.getInstance(laTz).apply {
      set(2026, Calendar.MARCH, 8, 4, 0, 0)
      set(Calendar.MILLISECOND, 0)
    }
    val daily0230 = AlarmEntity(
      id = 1L,
      hour = 2,
      minute = 30,
      isEnabled = true,
      daysOfWeek = 127,
    )
    val nextDstMillis = AlarmScheduler.calculateNextTriggerTime(daily0230, now = dstSundayAfterJump)
    val nextDstCal = Calendar.getInstance(laTz).apply { timeInMillis = nextDstMillis }
    assertEquals(2026, nextDstCal.get(Calendar.YEAR))
    assertEquals(Calendar.MARCH, nextDstCal.get(Calendar.MONTH))
    assertEquals(9, nextDstCal.get(Calendar.DAY_OF_MONTH))
    assertEquals(2, nextDstCal.get(Calendar.HOUR_OF_DAY))
    assertEquals(30, nextDstCal.get(Calendar.MINUTE))

    // Early broadcast delivery at 06:59:59.950 for a repeating 07:00 alarm with +65s guard must
    // schedule for tomorrow instead of double-firing today's 07:00 occurrence.
    val justBefore7 = Calendar.getInstance(laTz).apply {
      set(2026, Calendar.MARCH, 10, 6, 59, 59)
      set(Calendar.MILLISECOND, 950)
    }
    val daily0700 = AlarmEntity(id = 2L, hour = 7, minute = 0, isEnabled = true, daysOfWeek = 127)
    val guardedMillis = AlarmScheduler.calculateNextTriggerTime(
      alarm = daily0700,
      now = justBefore7,
      minTriggerAtMillis = justBefore7.timeInMillis + 65_000L,
    )
    val guardedCal = Calendar.getInstance(laTz).apply { timeInMillis = guardedMillis }
    assertEquals(11, guardedCal.get(Calendar.DAY_OF_MONTH))
    assertEquals(7, guardedCal.get(Calendar.HOUR_OF_DAY))
    assertEquals(0, guardedCal.get(Calendar.MINUTE))
  }

  @Test
  fun testActiveAlarmProgressResolver_toleratesMinorBackwardClockSkew() {
    val saved = ActiveAlarmProgress(
      progressKey = "trigger:1234",
      streak = 3,
      isMathCompleted = true,
      isQrVerified = false,
      isScannerOpen = false,
      updatedAtMillis = 1_700_000_000_000L,
    )
    // 5-second backward NTP adjustment must NOT discard completed math progress.
    assertNotNull(
      ActiveAlarmProgressResolver.resolveInitialProgress(
        saved = saved,
        currentKey = "trigger:1234",
        nowMillis = 1_700_000_000_000L - 5_000L,
      )
    )
    // Large backward jump beyond skew tolerance is rejected.
    assertNull(
      ActiveAlarmProgressResolver.resolveInitialProgress(
        saved = saved,
        currentKey = "trigger:1234",
        nowMillis = 1_700_000_000_000L - 120_000L,
      )
    )
  }

  @Test
  fun testLockdownPermissionStatus_missingCountMatchesAllCriticalGranted() {
    val criticalOnly = LockdownPermissionStatus(
      isOverlayGranted = true,
      isExactAlarmGranted = true,
      isNotificationGranted = true,
      isBatteryOptimizationIgnored = true,
      isDeviceAdminActive = false,
      isAccessibilityEnabled = false,
      isAccessibilityControlGranted = false,
      isDeviceOwner = false,
    )
    assertTrue(criticalOnly.allCriticalGranted)
    assertEquals(0, criticalOnly.missingCount)
    assertFalse(criticalOnly.isFullLockdownGranted)

    val missingNotification = criticalOnly.copy(isNotificationGranted = false)
    assertFalse(missingNotification.allCriticalGranted)
    assertEquals(1, missingNotification.missingCount)
  }

  @Test
  fun testRingingAlarmSnapshot_preservesAntiOversleepV2Settings() {
    val snapshot = RingingAlarmSnapshot(
      alarmId = 77L,
      label = "朝v2",
      difficulty = MathProblemGenerator.DIFF_HARD,
      requiredCorrectCount = 4,
      useDeviceVolume = false,
      volumePercent = 90,
      vibrate = true,
      qrRequired = true,
      bootCount = 12,
      antiOversleepV2Enabled = true,
      antiOversleepV2InactivityMinutes = 6,
      antiOversleepV2ConfirmSeconds = 45,
      antiOversleepV2MonitorMinutes = 40,
    )
    val payload = AlarmTriggerPayload.fromRingingAlarmSnapshot(snapshot)
    assertTrue(payload.antiOversleepV2Enabled)
    assertEquals(6, payload.antiOversleepV2InactivityMinutes)
    assertEquals(45, payload.antiOversleepV2ConfirmSeconds)
    assertEquals(40, payload.antiOversleepV2MonitorMinutes)
  }

  @Test
  fun testPowerMenuPreemptionPolicy_volumeUpAndFocusLossGuards() {
    // Active ringing, fixed-volume, non-Device-Owner -> both Volume-Up and focus loss preempt.
    assertTrue(
      PowerMenuPreemptionPolicy.shouldTriggerVolumeUpPreempt(
        isRinging = true,
        useDeviceVolume = false,
        isDismissed = false,
        isRequestingCameraPermission = false,
        isDeviceOwner = false,
      )
    )
    assertTrue(
      PowerMenuPreemptionPolicy.shouldTriggerFocusLossPreempt(
        isRinging = true,
        isDismissed = false,
        isRequestingCameraPermission = false,
        isDeviceOwner = false,
      )
    )

    // Device-volume mode must not hijack Volume-Up, but focus loss still preempts.
    assertFalse(
      PowerMenuPreemptionPolicy.shouldTriggerVolumeUpPreempt(
        isRinging = true,
        useDeviceVolume = true,
        isDismissed = false,
        isRequestingCameraPermission = false,
        isDeviceOwner = false,
      )
    )

    // Never preempt when idle, already dismissed, requesting camera permission, or Device Owner.
    assertFalse(
      PowerMenuPreemptionPolicy.shouldTriggerVolumeUpPreempt(
        isRinging = false,
        useDeviceVolume = false,
        isDismissed = false,
        isRequestingCameraPermission = false,
        isDeviceOwner = false,
      )
    )
    assertFalse(
      PowerMenuPreemptionPolicy.shouldTriggerFocusLossPreempt(
        isRinging = true,
        isDismissed = true,
        isRequestingCameraPermission = false,
        isDeviceOwner = false,
      )
    )
    assertFalse(
      PowerMenuPreemptionPolicy.shouldTriggerFocusLossPreempt(
        isRinging = true,
        isDismissed = false,
        isRequestingCameraPermission = true,
        isDeviceOwner = false,
      )
    )
    assertFalse(
      PowerMenuPreemptionPolicy.shouldTriggerFocusLossPreempt(
        isRinging = true,
        isDismissed = false,
        isRequestingCameraPermission = false,
        isDeviceOwner = true,
      )
    )

    // Volume-Up preempt only shields without sending BACK so the QR scanner is not closed accidentally.
    assertFalse(PowerMenuPreemptionPolicy.shouldSendBackOnPreempt(PowerMenuPreemptReason.VOLUME_UP_COMBO))
    assertTrue(PowerMenuPreemptionPolicy.shouldSendBackOnPreempt(PowerMenuPreemptReason.WINDOW_FOCUS_LOSS))
  }

  @Test
  fun testPowerMenuPreemptionPolicy_upperTouchShieldGuardsAndHeightBounds() {
    assertTrue(
      PowerMenuPreemptionPolicy.shouldEnableUpperTouchShield(
        isRinging = true,
        isAlarmScreenActive = true,
        isRequestingCameraPermission = false,
        isDeviceOwner = false,
      )
    )
    assertFalse(
      PowerMenuPreemptionPolicy.shouldEnableUpperTouchShield(
        isRinging = true,
        isAlarmScreenActive = false,
        isRequestingCameraPermission = false,
        isDeviceOwner = false,
      )
    )
    assertFalse(
      PowerMenuPreemptionPolicy.shouldEnableUpperTouchShield(
        isRinging = true,
        isAlarmScreenActive = true,
        isRequestingCameraPermission = true,
        isDeviceOwner = false,
      )
    )
    assertFalse(
      PowerMenuPreemptionPolicy.shouldEnableUpperTouchShield(
        isRinging = true,
        isAlarmScreenActive = true,
        isRequestingCameraPermission = false,
        isDeviceOwner = true,
      )
    )

    // Default (unmeasured, e.g. QR camera) caps at 62% -> 1488px on a 2400px display.
    assertEquals(
      1488,
      PowerMenuPreemptionPolicy.computeUpperTouchShieldHeightPx(
        screenHeightPx = 2400,
        safeInteractiveTopPx = null,
        density = 3.0f,
      )
    )

    // When math options or QR prompt button sits at y=1300px, clamp to 1300 - 12*3 = 1264px.
    assertEquals(
      1264,
      PowerMenuPreemptionPolicy.computeUpperTouchShieldHeightPx(
        screenHeightPx = 2400,
        safeInteractiveTopPx = 1300,
        density = 3.0f,
      )
    )

    // When interactive buttons sit near the bottom (e.g. y=1800px), allow up to 72% (1728px).
    assertEquals(
      1728,
      PowerMenuPreemptionPolicy.computeUpperTouchShieldHeightPx(
        screenHeightPx = 2400,
        safeInteractiveTopPx = 1800,
        density = 3.0f,
      )
    )

    // If available space above the button is smaller than 80dp (240px at density 3.0), disable shield.
    assertEquals(
      0,
      PowerMenuPreemptionPolicy.computeUpperTouchShieldHeightPx(
        screenHeightPx = 2400,
        safeInteractiveTopPx = 250,
        density = 3.0f,
      )
    )
    assertEquals(
      0,
      PowerMenuPreemptionPolicy.computeUpperTouchShieldHeightPx(
        screenHeightPx = 0,
        safeInteractiveTopPx = null,
        density = 3.0f,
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
