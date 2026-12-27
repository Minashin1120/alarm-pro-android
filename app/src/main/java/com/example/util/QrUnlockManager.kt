package com.example.util

import android.content.Context
import com.example.alarm.AlarmService

/**
 * Stores the single device-wide "wake-up QR" token.
 *
 * A single token keeps the feature practical: the user prints one sheet and can enable
 * the QR requirement on any alarm. Regenerating the token invalidates every printed sheet,
 * so the setup screen asks for confirmation first.
 */
object QrUnlockManager {

  private const val PREFS_NAME = "mathwake_qr_unlock"
  private const val KEY_TOKEN = "qr_token"

  private fun isTokenMutationLocked(context: Context): Boolean {
    val appContext = context.applicationContext
    return AlarmService.isStartingOrActive() ||
      AntiOversleepManager.isLocked(appContext) ||
      AntiOversleepV2Manager.isActive(appContext)
  }

  fun getToken(context: Context): String? {
    val prefs = context.applicationContext
      .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val token = prefs.getString(KEY_TOKEN, null)
    return if (QrUnlockPayload.isTokenWellFormed(token)) token else null
  }

  /** Returns the current token, creating (and persisting) one on first use. */
  fun getOrCreateToken(context: Context): String {
    getToken(context)?.let { return it }
    return regenerate(context)
  }

  fun getOrCreatePayload(context: Context): String =
    QrUnlockPayload.encode(getOrCreateToken(context))

  fun regenerate(context: Context): String {
    if (isTokenMutationLocked(context)) {
      getToken(context)?.let { return it }
    }
    val token = QrUnlockPayload.generateToken()
    saveToken(context, token)
    return token
  }

  /**
   * Replaces the stored token with an already-validated [token].
   * Returns the saved token, or null if [token] is malformed or token changes are locked.
   */
  fun importToken(context: Context, token: String): String? {
    if (isTokenMutationLocked(context)) return null
    if (!QrUnlockPayload.isTokenWellFormed(token)) return null
    saveToken(context, token)
    return token
  }

  /**
   * Parses a scanned/imported `MATHWAKE1:...` payload and persists its token.
   * Returns the saved token, or null if [scannedPayload] is not a valid MathWake QR code.
   */
  fun importPayload(context: Context, scannedPayload: String?): String? {
    val token = QrUnlockPayload.extractToken(scannedPayload) ?: return null
    return importToken(context, token)
  }

  private fun saveToken(context: Context, token: String) {
    context.applicationContext
      .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      .edit()
      .putString(KEY_TOKEN, token)
      .commit()
    QrCodeExporter.clearCachedExport(context)
  }
}
