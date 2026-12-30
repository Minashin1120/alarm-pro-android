package com.example

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.PowerManager
import android.os.UserManager
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.example.alarm.AccessibilityWatchdogService
import com.example.util.AccessibilityAlertPolicy
import com.example.util.AccessibilityController
import com.example.util.AccessibilityDisabledOverlayController
import com.example.util.AccessibilityWatchdog
import com.example.util.DirectBootStorage
import com.example.util.PermissionManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSettings
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccessibilityWatchdogUnitTest {

  private lateinit var context: Context

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    val userManager = context.getSystemService(Context.USER_SERVICE) as UserManager
    Shadows.shadowOf(userManager).setUserUnlocked(true)
    DirectBootStorage.resetInMemoryCacheForTesting()
    AccessibilityWatchdog.resetForTesting(context)
  }

  @Test
  fun policy_alertsWhenDisabledInNormalMode() {
    assertTrue(
      AccessibilityAlertPolicy.shouldAlertDisabled(
        isDeviceOwner = false,
        hasSecureSettingsPermission = false,
        isAccessibilityEnabled = false,
      )
    )
  }

  @Test
  fun policy_doesNotAlertWhenEnabledAndRunning() {
    assertFalse(
      AccessibilityAlertPolicy.shouldAlertDisabled(
        isDeviceOwner = false,
        hasSecureSettingsPermission = false,
        isAccessibilityEnabled = true,
        isAccessibilityRunning = true,
        checkRunning = true,
      )
    )
  }

  @Test
  fun policy_alertsWhenEnabledInSettingsButStoppedAndCheckRunningIsTrue() {
    assertTrue(
      AccessibilityAlertPolicy.shouldAlertDisabled(
        isDeviceOwner = false,
        hasSecureSettingsPermission = false,
        isAccessibilityEnabled = true,
        isAccessibilityRunning = false,
        checkRunning = true,
      )
    )
    assertFalse(
      AccessibilityAlertPolicy.shouldAlertDisabled(
        isDeviceOwner = false,
        hasSecureSettingsPermission = false,
        isAccessibilityEnabled = true,
        isAccessibilityRunning = false,
        checkRunning = false,
      )
    )
  }

  @Test
  fun policy_neverAlertsWhenDeviceOwnerOrSecureSettingsManagesIdleDisable() {
    assertFalse(
      AccessibilityAlertPolicy.shouldAlertDisabled(
        isDeviceOwner = true,
        hasSecureSettingsPermission = false,
        isAccessibilityEnabled = false,
      )
    )
    assertFalse(
      AccessibilityAlertPolicy.shouldAlertDisabled(
        isDeviceOwner = false,
        hasSecureSettingsPermission = true,
        isAccessibilityEnabled = false,
      )
    )
  }

  @Test
  fun policy_immediateAlertOnlyPostsOncePerDisableTransition() {
    assertTrue(
      AccessibilityAlertPolicy.shouldPostImmediateAlert(
        isDisabledAlertNeeded = true,
        alreadyNotified = false,
      )
    )
    assertFalse(
      AccessibilityAlertPolicy.shouldPostImmediateAlert(
        isDisabledAlertNeeded = true,
        alreadyNotified = true,
      )
    )
    assertFalse(
      AccessibilityAlertPolicy.shouldPostImmediateAlert(
        isDisabledAlertNeeded = false,
        alreadyNotified = false,
      )
    )
  }

  @Test
  fun policy_watchdogServiceRequiresUnlockedAndAtLeastOnePresentationPermission() {
    assertTrue(
      AccessibilityAlertPolicy.shouldRunWatchdogService(
        isDisabledAlertNeeded = true,
        isUserUnlocked = true,
        canDrawOverlays = true,
        hasNotificationPermission = false,
      )
    )
    assertTrue(
      AccessibilityAlertPolicy.shouldRunWatchdogService(
        isDisabledAlertNeeded = true,
        isUserUnlocked = true,
        canDrawOverlays = false,
        hasNotificationPermission = true,
      )
    )
    assertFalse(
      AccessibilityAlertPolicy.shouldRunWatchdogService(
        isDisabledAlertNeeded = true,
        isUserUnlocked = true,
        canDrawOverlays = false,
        hasNotificationPermission = false,
      )
    )
    assertFalse(
      AccessibilityAlertPolicy.shouldRunWatchdogService(
        isDisabledAlertNeeded = true,
        isUserUnlocked = false,
        canDrawOverlays = true,
        hasNotificationPermission = true,
      )
    )
    assertFalse(
      AccessibilityAlertPolicy.shouldRunWatchdogService(
        isDisabledAlertNeeded = false,
        isUserUnlocked = true,
        canDrawOverlays = true,
        hasNotificationPermission = true,
      )
    )
  }

  @Test
  fun policy_unlockOverlayRespectsAlarmWakeCheckLockStateAndOverlayPermission() {
    assertTrue(
      AccessibilityAlertPolicy.shouldShowUnlockOverlay(
        isDisabledAlertNeeded = true,
        isAlarmRinging = false,
        isWakeCheckShowing = false,
        isInteractive = true,
        isKeyguardLocked = false,
        canDrawOverlays = true,
      )
    )
    assertFalse(
      AccessibilityAlertPolicy.shouldShowUnlockOverlay(
        isDisabledAlertNeeded = true,
        isAlarmRinging = true,
        isWakeCheckShowing = false,
        isInteractive = true,
        isKeyguardLocked = false,
        canDrawOverlays = true,
      )
    )
    assertFalse(
      AccessibilityAlertPolicy.shouldShowUnlockOverlay(
        isDisabledAlertNeeded = true,
        isAlarmRinging = false,
        isWakeCheckShowing = true,
        isInteractive = true,
        isKeyguardLocked = false,
        canDrawOverlays = true,
      )
    )
    assertFalse(
      AccessibilityAlertPolicy.shouldShowUnlockOverlay(
        isDisabledAlertNeeded = true,
        isAlarmRinging = false,
        isWakeCheckShowing = false,
        isInteractive = false,
        isKeyguardLocked = false,
        canDrawOverlays = true,
      )
    )
    assertFalse(
      AccessibilityAlertPolicy.shouldShowUnlockOverlay(
        isDisabledAlertNeeded = true,
        isAlarmRinging = false,
        isWakeCheckShowing = false,
        isInteractive = true,
        isKeyguardLocked = true,
        canDrawOverlays = true,
      )
    )
    assertFalse(
      AccessibilityAlertPolicy.shouldShowUnlockOverlay(
        isDisabledAlertNeeded = true,
        isAlarmRinging = false,
        isWakeCheckShowing = false,
        isInteractive = true,
        isKeyguardLocked = false,
        canDrawOverlays = false,
      )
    )
  }

  @Test
  fun accessibilitySettingsIntentTargetsAccessibilitySettingsWithHighlightExtra() {
    val intent = PermissionManager.createAccessibilitySettingsIntent(context)
    assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, intent.action)
    assertTrue((intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    val expectedComponent = AccessibilityController.componentName(context).flattenToString()
    assertEquals(expectedComponent, intent.getStringExtra(":settings:fragment_args_key"))
    val args = intent.getBundleExtra(":settings:show_fragment_args")
    assertNotNull(args)
    assertEquals(expectedComponent, args?.getString(":settings:fragment_args_key"))
  }

  @Test
  fun syncState_postsImmediateNotificationWhenDisabledAndClearsOnConnect() {
    Shadows.shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
    Settings.Secure.putString(
      context.contentResolver,
      Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
      "",
    )

    val notificationManager =
      context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    notificationManager.cancelAll()
    val shadowNm = Shadows.shadowOf(notificationManager)

    AccessibilityWatchdog.syncState(context, checkRunning = false)

    val posted = shadowNm.getNotification(AccessibilityWatchdog.NOTIFICATION_ID)
    assertNotNull(posted)
    assertNotNull(posted?.contentIntent)
    assertTrue((posted?.actions?.size ?: 0) >= 1)

    AccessibilityWatchdog.onAccessibilityConnected(context)
    assertNull(shadowNm.getNotification(AccessibilityWatchdog.NOTIFICATION_ID))
  }

  @Test
  fun watchdogService_isDeclaredNonExportedInManifest() {
    val component = ComponentName(context, AccessibilityWatchdogService::class.java)
    val serviceInfo = context.packageManager.getServiceInfo(component, PackageManager.GET_META_DATA)
    assertFalse(serviceInfo.exported)
  }

  @Test
  fun unlockOverlay_retriesWhenNotYetInteractiveThenShowsAndResetsOnScreenOff() {
    ShadowSettings.setCanDrawOverlays(true)
    Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
    Settings.Secure.putString(
      context.contentResolver,
      Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
      "",
    )
    val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    Shadows.shadowOf(pm).setIsInteractive(false)

    // First unlock broadcast arrives while interactive transition is not yet complete.
    AccessibilityWatchdog.onUserUnlockedScreen(context, fromUserPresent = true)
    assertFalse(AccessibilityDisabledOverlayController.isShowing)

    // Device becomes interactive before the first 150ms retry fires.
    Shadows.shadowOf(pm).setIsInteractive(true)
    ShadowLooper.idleMainLooper(200L, TimeUnit.MILLISECONDS)
    assertTrue(AccessibilityDisabledOverlayController.isShowing)

    // Screen turns off -> overlay is dismissed and rapid next unlock is not blocked by debounce.
    AccessibilityWatchdog.onScreenOff(context)
    assertFalse(AccessibilityDisabledOverlayController.isShowing)

    AccessibilityWatchdog.onUserUnlockedScreen(context, fromUserPresent = true)
    assertTrue(AccessibilityDisabledOverlayController.isShowing)
  }

  @Test
  fun screenOn_whenUnlockedShowsOverlayImmediately() {
    ShadowSettings.setCanDrawOverlays(true)
    Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
    Settings.Secure.putString(
      context.contentResolver,
      Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
      "",
    )
    val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    Shadows.shadowOf(pm).setIsInteractive(true)

    AccessibilityWatchdog.onScreenOn(context)
    assertTrue(AccessibilityDisabledOverlayController.isShowing)
  }
}
