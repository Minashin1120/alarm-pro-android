package com.example.alarm

import android.content.Context

/**
 * Persisted progress snapshot for the currently ringing [com.example.ActiveAlarmActivity].
 *
 * Keeps math completion (`isMathCompleted`), streak count, QR verification, and scanner open
 * state intact across Activity recreations, screen timeouts, focus bounces, or relaunches from
 * [AlarmService] until the alarm is explicitly dismissed.
 */
data class ActiveAlarmProgress(
  val progressKey: String,
  val streak: Int,
  val isMathCompleted: Boolean,
  val isQrVerified: Boolean,
  val isScannerOpen: Boolean,
  val updatedAtMillis: Long,
)

/**
 * Pure key builder identifying the currently ringing alarm instance.
 *
 * - Anti-oversleep v1/v2 sessions key on `(sessionId, stage, step)` or `(sessionId, retriggerCount)`
 *   so re-launches with a freshly generated `triggerId` still restore the user's completed math
 *   and QR stage.
 * - Regular/test alarms key on `triggerId` when present, falling back to stable alarm config.
 */
object ActiveAlarmProgressKey {
  fun build(params: ActiveAlarmParams): String = buildFromComponents(
    alarmId = params.alarmId,
    triggerId = params.triggerId,
    qrRequired = params.qrRequired,
    requiredCount = params.requiredCount,
    baseDifficulty = params.baseDifficulty,
    antiOversleepSessionId = params.antiOversleepSessionId,
    antiOversleepStage = params.antiOversleepStage,
    antiOversleepStep = params.antiOversleepStep,
    antiOversleepV2SessionId = params.antiOversleepV2SessionId,
    antiOversleepV2RetriggerCount = params.antiOversleepV2RetriggerCount,
  )

  fun buildFromComponents(
    alarmId: Long,
    triggerId: Long,
    qrRequired: Boolean,
    requiredCount: Int,
    baseDifficulty: String,
    antiOversleepSessionId: Long = 0L,
    antiOversleepStage: com.example.util.AntiOversleepStage = com.example.util.AntiOversleepStage.SECOND_SLEEP,
    antiOversleepStep: Int = -1,
    antiOversleepV2SessionId: Long = 0L,
    antiOversleepV2RetriggerCount: Int = 0,
  ): String {
    return when {
      antiOversleepSessionId > 0L ->
        "v1:$antiOversleepSessionId:${antiOversleepStage.name}:$antiOversleepStep"
      antiOversleepV2SessionId > 0L ->
        "v2:$antiOversleepV2SessionId:$antiOversleepV2RetriggerCount"
      triggerId > 0L ->
        "trigger:$triggerId"
      else ->
        "alarm:$alarmId:$qrRequired:$requiredCount:$baseDifficulty"
    }
  }
}

/**
 * Pure validation logic for restoring [ActiveAlarmProgress], free of Android dependencies for JVM tests.
 */
object ActiveAlarmProgressResolver {
  const val DEFAULT_MAX_AGE_MILLIS: Long = 3L * 60L * 60L * 1000L
  const val MAX_BACKWARD_CLOCK_SKEW_MILLIS: Long = 60_000L

  fun resolveInitialProgress(
    saved: ActiveAlarmProgress?,
    currentKey: String,
    nowMillis: Long,
    maxAgeMillis: Long = DEFAULT_MAX_AGE_MILLIS,
  ): ActiveAlarmProgress? {
    if (saved == null || currentKey.isBlank()) return null
    if (saved.progressKey != currentKey) return null
    val age = nowMillis - saved.updatedAtMillis
    if (age < -MAX_BACKWARD_CLOCK_SKEW_MILLIS || age > maxAgeMillis) return null
    return saved
  }
}

/**
 * SharedPreferences + in-memory store for [ActiveAlarmProgress].
 *
 * Cleared only on explicit alarm dismissal (never on OS service/activity teardown) so walking to
 * the printed QR code or experiencing a lifecycle recreation never sends the user back to math.
 */
object ActiveAlarmProgressStore {

  private const val PREFS_NAME = "mathwake_active_alarm_progress"
  private const val KEY_PROGRESS_KEY = "progress_key"
  private const val KEY_STREAK = "streak"
  private const val KEY_MATH_COMPLETED = "math_completed"
  private const val KEY_QR_VERIFIED = "qr_verified"
  private const val KEY_SCANNER_OPEN = "scanner_open"
  private const val KEY_UPDATED_AT = "updated_at"

  @Volatile
  private var cached: ActiveAlarmProgress? = null

  @Synchronized
  fun save(context: Context, progress: ActiveAlarmProgress) {
    cached = progress
    try {
      context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putString(KEY_PROGRESS_KEY, progress.progressKey)
        .putInt(KEY_STREAK, progress.streak.coerceAtLeast(0))
        .putBoolean(KEY_MATH_COMPLETED, progress.isMathCompleted)
        .putBoolean(KEY_QR_VERIFIED, progress.isQrVerified)
        .putBoolean(KEY_SCANNER_OPEN, progress.isScannerOpen)
        .putLong(KEY_UPDATED_AT, progress.updatedAtMillis)
        .commit()
    } catch (_: Exception) {
    }
  }

  @Synchronized
  fun load(
    context: Context,
    progressKey: String,
    nowMillis: Long = System.currentTimeMillis(),
  ): ActiveAlarmProgress? {
    val inMemory = ActiveAlarmProgressResolver.resolveInitialProgress(
      saved = cached,
      currentKey = progressKey,
      nowMillis = nowMillis,
    )
    if (inMemory != null) return inMemory

    val persisted = readFromPrefs(context.applicationContext) ?: return null
    val resolved = ActiveAlarmProgressResolver.resolveInitialProgress(
      saved = persisted,
      currentKey = progressKey,
      nowMillis = nowMillis,
    )
    if (resolved != null) {
      cached = resolved
    }
    return resolved
  }

  /**
   * Migrates saved progress from [oldKey] to [newKey] when the same ringing alarm's params are
   * reconciled in-place (for example, attaching a newly observed anti-oversleep session ID).
   */
  @Synchronized
  fun migrateKeyIfPresent(
    context: Context,
    oldKey: String,
    newKey: String,
    nowMillis: Long = System.currentTimeMillis(),
  ) {
    if (oldKey.isBlank() || newKey.isBlank() || oldKey == newKey) return
    val existing = load(context, oldKey, nowMillis) ?: return
    save(context, existing.copy(progressKey = newKey, updatedAtMillis = nowMillis))
  }

  @Synchronized
  fun clearIfDifferentKey(context: Context, expectedKey: String) {
    val current = cached ?: readFromPrefs(context.applicationContext)
    if (current != null && current.progressKey != expectedKey) {
      clear(context)
    }
  }

  @Synchronized
  fun clear(context: Context) {
    cached = null
    try {
      context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .clear()
        .commit()
    } catch (_: Exception) {
    }
  }

  private fun readFromPrefs(appContext: Context): ActiveAlarmProgress? {
    return try {
      val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      val key = prefs.getString(KEY_PROGRESS_KEY, null)
      if (key.isNullOrBlank()) return null
      ActiveAlarmProgress(
        progressKey = key,
        streak = prefs.getInt(KEY_STREAK, 0).coerceAtLeast(0),
        isMathCompleted = prefs.getBoolean(KEY_MATH_COMPLETED, false),
        isQrVerified = prefs.getBoolean(KEY_QR_VERIFIED, false),
        isScannerOpen = prefs.getBoolean(KEY_SCANNER_OPEN, false),
        updatedAtMillis = prefs.getLong(KEY_UPDATED_AT, 0L),
      )
    } catch (_: Exception) {
      null
    }
  }
}
