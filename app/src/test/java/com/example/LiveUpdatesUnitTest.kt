package com.example

import com.example.util.LiveUpdatesHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveUpdatesUnitTest {

  @Test
  fun isSupported_requiresApi36OrHigher() {
    assertFalse(LiveUpdatesHelper.isSupported(35))
    assertTrue(LiveUpdatesHelper.isSupported(36))
    assertTrue(LiveUpdatesHelper.isSupported(37))
  }

  @Test
  fun computeTimeProgress_clampsAndCalculatesElapsedPercentage() {
    assertEquals(0, LiveUpdatesHelper.computeTimeProgress(1000L, 11000L, 500L))
    assertEquals(0, LiveUpdatesHelper.computeTimeProgress(1000L, 11000L, 1000L))
    assertEquals(50, LiveUpdatesHelper.computeTimeProgress(1000L, 11000L, 6000L))
    assertEquals(100, LiveUpdatesHelper.computeTimeProgress(1000L, 11000L, 11000L))
    assertEquals(100, LiveUpdatesHelper.computeTimeProgress(1000L, 11000L, 20000L))
    assertEquals(100, LiveUpdatesHelper.computeTimeProgress(1000L, 1000L, 1000L))
  }

  @Test
  fun computeStepProgress_clampsAndHandlesZeroTotal() {
    assertEquals(0, LiveUpdatesHelper.computeStepProgress(0, 3))
    assertEquals(33, LiveUpdatesHelper.computeStepProgress(1, 3))
    assertEquals(66, LiveUpdatesHelper.computeStepProgress(2, 3))
    assertEquals(100, LiveUpdatesHelper.computeStepProgress(3, 3))
    assertEquals(100, LiveUpdatesHelper.computeStepProgress(5, 3))
    assertEquals(0, LiveUpdatesHelper.computeStepProgress(-1, 3))
    assertEquals(100, LiveUpdatesHelper.computeStepProgress(1, 0))
  }

  @Test
  fun formatChipRemaining_formatsCompactly() {
    assertEquals("0:00", LiveUpdatesHelper.formatChipRemaining(0L))
    assertEquals("0:01", LiveUpdatesHelper.formatChipRemaining(100L))
    assertEquals("4:59", LiveUpdatesHelper.formatChipRemaining(299_000L))
    assertEquals("5:00", LiveUpdatesHelper.formatChipRemaining(300_000L))
    assertEquals("1h05m", LiveUpdatesHelper.formatChipRemaining(3_900_000L))
  }

  @Test
  fun formatAlarmChipText_formatsByMode() {
    assertEquals(
      "鳴動中",
      LiveUpdatesHelper.formatAlarmChipText(
        antiOversleepSessionId = 0L,
        antiOversleepStep = 0,
        antiOversleepTotal = 0,
        v2SessionId = 0L,
        v2RetriggerCount = 0,
      )
    )
    assertEquals(
      "2/3",
      LiveUpdatesHelper.formatAlarmChipText(
        antiOversleepSessionId = 10L,
        antiOversleepStep = 2,
        antiOversleepTotal = 3,
        v2SessionId = 0L,
        v2RetriggerCount = 0,
      )
    )
    assertEquals(
      "再鳴動2",
      LiveUpdatesHelper.formatAlarmChipText(
        antiOversleepSessionId = 0L,
        antiOversleepStep = 0,
        antiOversleepTotal = 0,
        v2SessionId = 20L,
        v2RetriggerCount = 2,
      )
    )
  }

  @Test
  fun shouldUseCountdownChronometer_requiresFlagAndFutureTarget() {
    val now = 10_000L
    assertTrue(LiveUpdatesHelper.shouldUseCountdownChronometer(now + 1_000L, true, now))
    assertFalse(LiveUpdatesHelper.shouldUseCountdownChronometer(now, true, now))
    assertFalse(LiveUpdatesHelper.shouldUseCountdownChronometer(now - 1_000L, true, now))
    assertFalse(LiveUpdatesHelper.shouldUseCountdownChronometer(null, true, now))
    assertFalse(LiveUpdatesHelper.shouldUseCountdownChronometer(now + 1_000L, false, now))
  }

  @Test
  fun resolveChipShortCriticalText_clearsTextWhenCountdownChronometerIsActive() {
    val now = 10_000L
    assertNull(
      LiveUpdatesHelper.resolveChipShortCriticalText(
        shortCriticalText = "確認待ち",
        targetWhenMillis = now + 30_000L,
        useCountdownChronometer = true,
        nowMillis = now,
      )
    )
    assertEquals(
      "確認待ち",
      LiveUpdatesHelper.resolveChipShortCriticalText(
        shortCriticalText = "確認待ち",
        targetWhenMillis = now,
        useCountdownChronometer = true,
        nowMillis = now,
      )
    )
    assertEquals(
      "2/3回",
      LiveUpdatesHelper.resolveChipShortCriticalText(
        shortCriticalText = "2/3回",
        targetWhenMillis = null,
        useCountdownChronometer = true,
        nowMillis = now,
      )
    )
    assertEquals(
      "鳴動中",
      LiveUpdatesHelper.resolveChipShortCriticalText(
        shortCriticalText = "鳴動中",
        targetWhenMillis = now + 30_000L,
        useCountdownChronometer = false,
        nowMillis = now,
      )
    )
  }
}
