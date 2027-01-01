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
    "com.samsung.android.sm",
    "com.samsung.android.sm_cn",
    "com.xiaomi.misettings",
    "com.miui.securitycenter",
    "com.miui.powerkeeper",
    "com.lbe.security.miui",
    "com.coloros.settings",
    "com.oplus.settings",
    "com.coloros.safecenter",
    "com.oplus.safecenter",
    "com.coloros.securitypermission",
    "com.oplus.securitypermission",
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
    "deviceadmin",
    "uninstaller",
    "uninstallactivity",
    "uninstallalert",
    "uninstalldialog",
    "uninstallconfirm",
    "uninstallapp",
    "uninstallprompt",
    "installedappdetails",
    "applicationdetails",
    "appdetails",
    "appinfodashboard",
    "appmanagement",
    "forcestop",
    "accessibilitysettings",
    "accessibilityservice",
    "installedaccessibility",
    "accessibilitydetails",
    "accessibilitytoggle",
    "toggleaccessibilityservice",
    "manageapplications",
    "datetimesettings",
    "managepermissions",
    "appops",
    "confirmuninstall",
    "deletepackage",
    "removepackage",
    "pkguninstall",
    "clearstorage",
    "cleardata",
    "safemodedialog",
  )

  private val POWER_CLASS_KEYWORDS = listOf(
    "globalactions",
    "globalaction",
    "global_action",
    "powermenu",
    "power_menu",
    "powerdialog",
    "power_dialog",
    "poweroptions",
    "power_option",
    "poweractions",
    "power_action",
    "powerpanel",
    "poweractionsheet",
    "powerkey",
    "longpresspower",
    "shutdowndialog",
    "shutdownmenu",
    "shutdownview",
    "shutdownpanel",
    "shutdownactivity",
    "shutdownui",
    "shut_down",
    "rebootdialog",
    "rebootmenu",
    "rebootpanel",
    "rebootactivity",
    "restartdialog",
    "restartmenu",
    "restartpanel",
    "restartactivity",
    "poweroffdialog",
    "poweroffmenu",
    "poweroffview",
    "poweroffpanel",
    "poweroffactivity",
    "power_off",
    "poweroptionspanel",
    "poweroptionsview",
    "poweroptionsactivity",
    "globalactionsactivity",
    "globalactionsview",
    "globalactionspanel",
    "globalactionssheet",
    "globalactionsdialog",
  )

  private val POWER_PACKAGE_KEYWORDS = listOf(
    "samsung.android.app.power",
    "samsung.android.globalactions",
    "sec.android.app.globalactions",
    "oplus.globalactions",
    "coloros.globalactions",
    "miui.globalactions",
    "globalactions",
    "miui.powermenu",
    "android.powermenu",
    "android.app.power",
    "poweroptions",
    "poweroff",
    "shutdown",
  )

  private val SYSTEM_POWER_UI_TEXT_KEYWORDS = listOf(
    "電源オプション",
    "電源を切る",
    "電源オフ",
    "再起動",
    "シャットダウン",
    "緊急通報",
    "power options",
    "power off",
    "shut down",
    "shutdown",
    "restart",
    "reboot",
    "emergency",
    "lockdown",
  )

  private val SYSTEM_POWER_UI_ACTION_KEYWORDS = listOf(
    "poweroff",
    "power_off",
    "shutdown",
    "shut_down",
    "restart",
    "reboot",
    "power_menu",
    "power_dialog",
    "power_option",
    "global_action",
  )

  private val SYSTEM_POWER_UI_CONTAINER_KEYWORDS = listOf(
    "dialog",
    "menu",
    "view",
    "panel",
    "sheet",
    "activity",
    "layout",
    "window",
    "overlay",
    "popup",
    "screen",
  )

  private val SYSTEM_POWER_UI_GENERIC_CONTAINERS = listOf(
    "dialog",
    "menu",
    "panel",
    "sheet",
    "activity",
  )

  private val SYSTEM_POWER_UI_BENIGN_EXCLUSIONS = listOf(
    "notification",
    "battery",
    "warning",
    "saver",
    "charging",
    "wireless",
    "keeper",
    "stats",
    "usage",
    "estimate",
    "バッテリー",
    "充電",
    "省電力",
    "電池",
  )

  /**
   * Returns true when the given window represents the system power / reboot menu and must be
   * dismissed. Applies both while an alarm is ringing and during an active anti-oversleep /
   * anti-doze lock session so the user cannot bypass alarms via the power menu.
   *
   * On Android 12-16 and several OEM skins, System UI sometimes emits generic dialog classes
   * (e.g. `android.app.Dialog`, `SystemUIDialog`, `FrameLayout`) for the power options menu;
   * in that case [eventTexts] and [contentDescription] from the accessibility event itself
   * (requiring no window-content retrieval) identify the power options dialog.
   */
  fun shouldBlockPowerMenu(
    packageName: CharSequence?,
    className: CharSequence?,
    isRinging: Boolean,
    isAntiOversleepLocked: Boolean,
    eventTexts: List<CharSequence>? = null,
    contentDescription: CharSequence? = null,
  ): Boolean {
    if (!isRinging && !isAntiOversleepLocked) return false

    val pkg = packageName?.toString()?.trim()?.lowercase().orEmpty()
    val cls = className?.toString()?.trim()?.lowercase().orEmpty()
    if (pkg.isEmpty() && cls.isEmpty()) return false

    if (POWER_PACKAGE_KEYWORDS.any { pkg.contains(it) }) return true
    if (POWER_CLASS_KEYWORDS.any { cls.contains(it) }) return true
    if (isSystemUiOrFrameworkPackage(pkg)) {
      if (cls.contains("actionsdialog")) return true
      val hasPowerAction = SYSTEM_POWER_UI_ACTION_KEYWORDS.any { cls.contains(it) }
      val hasContainer = SYSTEM_POWER_UI_CONTAINER_KEYWORDS.any { cls.contains(it) }
      if (hasPowerAction && hasContainer) return true
      if (
        cls.contains("power") &&
        SYSTEM_POWER_UI_GENERIC_CONTAINERS.any { cls.contains(it) } &&
        SYSTEM_POWER_UI_BENIGN_EXCLUSIONS.none { cls.contains(it) }
      ) {
        return true
      }
      if (hasSystemUiPowerMenuText(cls, eventTexts, contentDescription)) {
        return true
      }
    }
    return false
  }

  private fun hasSystemUiPowerMenuText(
    clsLower: String,
    eventTexts: List<CharSequence>?,
    contentDescription: CharSequence?,
  ): Boolean {
    if (SYSTEM_POWER_UI_BENIGN_EXCLUSIONS.any { clsLower.contains(it) }) return false
    val combined = buildString {
      if (!contentDescription.isNullOrBlank()) {
        append(contentDescription.toString().lowercase())
      }
      if (!eventTexts.isNullOrEmpty()) {
        for (item in eventTexts) {
          if (item.isNotBlank()) {
            if (isNotEmpty()) append(' ')
            append(item.toString().lowercase())
          }
        }
      }
    }
    if (combined.isEmpty()) return false
    if (SYSTEM_POWER_UI_BENIGN_EXCLUSIONS.any { combined.contains(it) }) return false
    return SYSTEM_POWER_UI_TEXT_KEYWORDS.any { combined.contains(it) }
  }

  /**
   * Decides whether the accessibility blocker service should stay enabled for the current state.
   *
   * - Non-Device-Owner installs need it both while ringing and during anti-oversleep / anti-doze
   *   sessions.
   * - Device Owner installs use OS-level Lock Task Mode while an alarm is ringing, so a regular
   *   ringing alarm alone does not need accessibility. However, during anti-oversleep / anti-doze
   *   monitoring and waiting periods the user is allowed to use other apps (Lock Task Mode is not
   *   active) and Android DPM has no user restriction that blocks the power menu; keeping the
   *   accessibility blocker active during those sessions closes that gap and disables it again
   *   once the session completes.
   */
  fun shouldKeepAccessibilityEnabled(
    isDeviceOwner: Boolean,
    isRinging: Boolean,
    isAntiOversleepLocked: Boolean,
  ): Boolean = if (isDeviceOwner) {
    isAntiOversleepLocked
  } else {
    isRinging || isAntiOversleepLocked
  }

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
    isRequestingCameraPermission: Boolean = false,
  ): Boolean {
    if (!isRinging && !isAntiOversleepLocked) return false

    val pkg = packageName?.toString()?.trim()?.lowercase().orEmpty()
    val cls = className?.toString()?.trim()?.lowercase().orEmpty()
    if (pkg.isEmpty() && cls.isEmpty()) return false
    if (pkg == ownPackageName.lowercase()) return false

    // Allow runtime permission prompt (e.g. CAMERA for QR unlock) while an alarm is ringing.
    if (isRinging && isRuntimePermissionGrantDialog(pkg, cls, isRequestingCameraPermission)) {
      return false
    }

    // While actively ringing, block package installer windows outright (camera permission prompt
    // is already allowlisted above). During anti-oversleep waiting, allow APK install flows so
    // installing other apps is not blocked, while keeping uninstall/permission screens blocked.
    if (isRinging && pkg.contains("packageinstaller")) {
      return true
    }

    return isBlockedPackage(pkg) || isBlockedClass(cls) || isPackageInstallerBlockedWindow(pkg, cls)
  }

  internal fun isBlockedPackage(pkgLower: String): Boolean {
    if (pkgLower.isEmpty()) return false
    if (pkgLower in EXACT_BLOCKED_PACKAGES) return true
    if (pkgLower.startsWith("com.android.settings.")) return true
    if (pkgLower.startsWith("com.samsung.android.settings.")) return true
    if (pkgLower.contains("uninstaller")) return true
    if (pkgLower.contains("permissioncontroller")) return true
    if (pkgLower.contains("appdetail")) return true
    if (pkgLower.contains("settings") && OEM_SETTINGS_PREFIXES.any { pkgLower.startsWith(it) }) {
      return true
    }
    return false
  }

  private fun isPackageInstallerBlockedWindow(pkgLower: String, clsLower: String): Boolean {
    if (!pkgLower.contains("packageinstaller")) return false
    return clsLower.contains("permission") || clsLower.contains("uninstall")
  }

  internal fun isBlockedClass(clsLower: String): Boolean {
    if (clsLower.isEmpty()) return false
    return BLOCKED_CLASS_KEYWORDS.any { clsLower.contains(it) }
  }

  private fun isSystemUiOrFrameworkPackage(pkgLower: String): Boolean =
    pkgLower == "android" ||
      pkgLower == "com.android.systemui" ||
      pkgLower.contains("systemui")

  private fun isPermissionPromptPackage(pkgLower: String): Boolean =
    pkgLower.contains("permissioncontroller") ||
      pkgLower.contains("packageinstaller") ||
      pkgLower == "com.lbe.security.miui"

  private fun isRuntimePermissionGrantDialog(
    pkgLower: String,
    clsLower: String,
    isRequestingCameraPermission: Boolean,
  ): Boolean {
    if (!isPermissionPromptPackage(pkgLower)) return false
    if (isBlockedClass(clsLower)) return false
    if (clsLower.contains("grantpermissions")) return true
    if (
      isRequestingCameraPermission &&
      (clsLower.contains("dialog") || clsLower.endsWith("framelayout"))
    ) {
      return true
    }
    return false
  }

  /**
   * Destination to bring to the foreground after blocking a Settings/Uninstall/Device-Admin window.
   */
  enum class LockdownReturnTarget {
    NONE,
    RECLAIM_ACTIVE_ALARM,
    RESUME_V1_RINGING,
    RESUME_V2_RINGING,
    ANTI_OVERSLEEP_LOCK_SCREEN,
  }

  /**
   * Pure decision logic for choosing which MathWake screen to return to after blocking a
   * restricted system window.
   *
   * Any ringing alarm (including the brief window after an anti-oversleep session marks itself
   * ringing before [AlarmService.onStartCommand] runs) MUST return to the alarm screen and NEVER
   * launch `MainActivity` ([AntiOversleepLockScreen]) on top of [com.example.ActiveAlarmActivity].
   */
  fun resolveReturnTarget(
    isServiceRinging: Boolean,
    isV1Ringing: Boolean,
    isV2Ringing: Boolean,
    isV1Locked: Boolean,
    isV2Active: Boolean,
  ): LockdownReturnTarget {
    return when {
      isServiceRinging -> LockdownReturnTarget.RECLAIM_ACTIVE_ALARM
      isV1Ringing -> LockdownReturnTarget.RESUME_V1_RINGING
      isV2Ringing -> LockdownReturnTarget.RESUME_V2_RINGING
      isV1Locked || isV2Active -> LockdownReturnTarget.ANTI_OVERSLEEP_LOCK_SCREEN
      else -> LockdownReturnTarget.NONE
    }
  }

  /**
   * Returns true only when it is safe to dispatch `GLOBAL_ACTION_HOME` while dismissing a blocked
   * Settings window. Sending HOME while an alarm is ringing or starting can yank
   * [com.example.ActiveAlarmActivity] to the background.
   */
  fun shouldSendHomeOnSettingsBlock(
    isServiceRinging: Boolean,
    isV1Ringing: Boolean,
    isV2Ringing: Boolean,
  ): Boolean = !isServiceRinging && !isV1Ringing && !isV2Ringing
}
