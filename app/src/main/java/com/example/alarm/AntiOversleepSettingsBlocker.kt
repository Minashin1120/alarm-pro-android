package com.example.alarm

/**
 * Pure decision logic for deciding whether an Android window (identified only by packageName
 * and className, without reading screen contents) belongs to system settings, app management,
 * uninstallation, permission revocation, or device admin deactivation and must be blocked while
 * an alarm is ringing or an anti-oversleep lock session is active.
 */
object AntiOversleepSettingsBlocker {

  private val EXACT_BLOCKED_PACKAGES = setOf(
    "com.android.settings",
    "com.android.settings.intelligence",
    "com.google.android.settings.intelligence",
    "com.samsung.android.settings",
    "com.samsung.accessibility",
    "com.samsung.android.lool",
    "com.xiaomi.misettings",
    "com.miui.securitycenter",
    "com.lbe.security.miui",
    "com.coloros.settings",
    "com.oplus.settings",
    "com.coloros.safecenter",
    "com.oplus.safecenter",
    "com.oplus.battery",
    "com.coloros.appmanager",
    "com.oplus.appmanager",
    "com.huawei.systemmanager",
    "com.hihonor.systemmanager",
    "com.vivo.permissionmanager",
    "com.iqoo.secure",
    "com.asus.mobilemanager",
    "com.oneplus.security",
  )

  private val OEM_SETTINGS_PREFIXES = listOf(
    "com.android.",
    "com.google.android.",
    "com.samsung.",
    "com.sec.android.",
    "com.miui.",
    "com.xiaomi.",
    "com.oplus.",
    "com.coloros.",
    "com.huawei.",
    "com.hihonor.",
    "com.vivo.",
    "com.iqoo.",
    "com.oneplus.",
    "com.asus.",
    "com.sony",
    "com.motorola.",
    "jp.co.sharp.",
    "com.kyocera.",
    "com.fujitsu.",
  )

  private val BLOCKED_CLASS_KEYWORDS = listOf(
    "deviceadminadd",
    "deviceadminsettings",
    "uninstalleractivity",
    "uninstallalert",
    "installedappdetails",
    "appinfodashboard",
    "accessibilitysettings",
    "toggleaccessibilityservice",
    "manageapplications",
    "datetimesettings",
    "managepermissions",
    "appops",
  )

  /**
   * Returns true when the given window should be blocked.
   *
   * - Never blocks when neither ringing nor anti-oversleep locked.
   * - Never blocks our own package.
   * - While ringing, allows the runtime permission grant dialog (`GrantPermissionsActivity`)
   *   inside `permissioncontroller` so a user can still grant CAMERA permission for QR unlock.
   */
  fun shouldBlockWindow(
    packageName: CharSequence?,
    className: CharSequence?,
    ownPackageName: String,
    isRinging: Boolean,
    isAntiOversleepLocked: Boolean,
  ): Boolean {
    if (!isRinging && !isAntiOversleepLocked) return false

    val pkg = packageName?.toString()?.trim()?.lowercase().orEmpty()
    val cls = className?.toString()?.trim()?.lowercase().orEmpty()
    if (pkg.isEmpty() && cls.isEmpty()) return false
    if (pkg == ownPackageName.lowercase()) return false

    // Allow runtime permission prompt (e.g. CAMERA for QR unlock) while an alarm is ringing.
    if (isRinging && isRuntimePermissionGrantDialog(pkg, cls)) {
      return false
    }

    return isBlockedPackage(pkg) || isBlockedClass(cls)
  }

  internal fun isBlockedPackage(pkgLower: String): Boolean {
    if (pkgLower.isEmpty()) return false
    if (pkgLower in EXACT_BLOCKED_PACKAGES) return true
    if (pkgLower.startsWith("com.android.settings.")) return true
    if (pkgLower.startsWith("com.samsung.android.settings.")) return true
    if (pkgLower.contains("packageinstaller")) return true
    if (pkgLower.contains("permissioncontroller")) return true
    if (pkgLower.contains("appdetail")) return true
    if (pkgLower.contains("settings") && OEM_SETTINGS_PREFIXES.any { pkgLower.startsWith(it) }) {
      return true
    }
    return false
  }

  internal fun isBlockedClass(clsLower: String): Boolean {
    if (clsLower.isEmpty()) return false
    return BLOCKED_CLASS_KEYWORDS.any { clsLower.contains(it) }
  }

  private fun isRuntimePermissionGrantDialog(pkgLower: String, clsLower: String): Boolean =
    pkgLower.contains("permissioncontroller") && clsLower.contains("grantpermissions")
}
