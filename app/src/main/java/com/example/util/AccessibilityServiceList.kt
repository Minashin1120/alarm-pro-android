package com.example.util

/**
 * Pure helpers for the colon-separated list stored in
 * [android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES].
 *
 * Keeping the parsing separate makes it unit-testable without Android.
 */
object AccessibilityServiceList {

  private const val SEPARATOR = ':'

  fun parse(raw: String?): List<String> =
    raw.orEmpty()
      .split(SEPARATOR)
      .map { it.trim() }
      .filter { it.isNotEmpty() }

  /** Returns true if [raw] contains [component] in either full or short (`pkg/.Class`) form. */
  fun contains(raw: String?, component: String): Boolean {
    val target = canonicalize(component)
    return parse(raw).any { canonicalize(it).equals(target, ignoreCase = true) }
  }

  /** Adds [component] while preserving every other enabled service. */
  fun add(raw: String?, component: String): String {
    val target = canonicalize(component)
    val services = parse(raw).filterNot { canonicalize(it).equals(target, ignoreCase = true) }
    return (services + component.trim()).joinToString(SEPARATOR.toString())
  }

  /** Removes only [component]; other services stay enabled. */
  fun remove(raw: String?, component: String): String {
    val target = canonicalize(component)
    return parse(raw)
      .filterNot { canonicalize(it).equals(target, ignoreCase = true) }
      .joinToString(SEPARATOR.toString())
  }

  internal fun canonicalize(entry: String): String {
    val trimmed = entry.trim()
    val slash = trimmed.indexOf('/')
    if (slash <= 0 || slash >= trimmed.lastIndex) return trimmed
    val pkg = trimmed.substring(0, slash)
    val cls = trimmed.substring(slash + 1)
    return if (cls.startsWith(".")) "$pkg/$pkg$cls" else "$pkg/$cls"
  }
}
