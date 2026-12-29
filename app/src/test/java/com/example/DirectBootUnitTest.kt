package com.example

import android.app.AlarmManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.UserManager
import androidx.camera.core.CameraXConfig
import androidx.test.core.app.ApplicationProvider
import com.example.alarm.ActiveAlarmProgress
import com.example.alarm.ActiveAlarmProgressStore
import com.example.alarm.AlarmReceiver
import com.example.alarm.AlarmService
import com.example.alarm.AntiOversleepV2MonitorService
import com.example.alarm.AntiOversleepV2Receiver
import com.example.alarm.BootReceiver
import com.example.alarm.MathWakeDeviceAdminReceiver
import com.example.alarm.PowerMenuBlockerAccessibilityService
import com.example.util.BootEventKind
import com.example.util.DirectBootPolicy
import com.example.util.DirectBootStorage
import com.example.util.PrefsMigrationStrategy
import com.example.util.QrUnlockManager
import com.example.util.QrUnlockPayload
import com.example.util.RebootRecoveryManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DirectBootUnitTest {

  private lateinit var context: Context
  private lateinit var userManager: UserManager

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    userManager = context.getSystemService(Context.USER_SERVICE) as UserManager
    Shadows.shadowOf(userManager).setUserUnlocked(true)
    DirectBootStorage.resetInMemoryCacheForTesting()
    DirectBootStorage.storageContext(context)
      .getSharedPreferences("mathwake_direct_boot_migration", Context.MODE_PRIVATE)
      .edit()
      .clear()
      .commit()
  }

  @Test
  fun policy_classifiesLockedUnlockedAndRescheduleActions() {
    assertEquals(
      BootEventKind.LOCKED_BOOT,
      DirectBootPolicy.resolveBootEvent(Intent.ACTION_LOCKED_BOOT_COMPLETED, Build.VERSION_CODES.UPSIDE_DOWN_CAKE),
    )
    assertEquals(
      BootEventKind.UNLOCKED_BOOT,
      DirectBootPolicy.resolveBootEvent(Intent.ACTION_BOOT_COMPLETED, Build.VERSION_CODES.UPSIDE_DOWN_CAKE),
    )
    assertEquals(
      BootEventKind.UNLOCKED_BOOT,
      DirectBootPolicy.resolveBootEvent(DirectBootPolicy.ACTION_QUICKBOOT_POWERON, Build.VERSION_CODES.UPSIDE_DOWN_CAKE),
    )
    assertEquals(
      BootEventKind.UNLOCKED_BOOT,
      DirectBootPolicy.resolveBootEvent(DirectBootPolicy.ACTION_HTC_QUICKBOOT_POWERON, Build.VERSION_CODES.UPSIDE_DOWN_CAKE),
    )
    assertEquals(
      BootEventKind.RESCHEDULE_ONLY,
      DirectBootPolicy.resolveBootEvent(Intent.ACTION_MY_PACKAGE_REPLACED, Build.VERSION_CODES.UPSIDE_DOWN_CAKE),
    )
    assertEquals(
      BootEventKind.RESCHEDULE_ONLY,
      DirectBootPolicy.resolveBootEvent(Intent.ACTION_TIME_CHANGED, Build.VERSION_CODES.UPSIDE_DOWN_CAKE),
    )
    assertEquals(
      BootEventKind.RESCHEDULE_ONLY,
      DirectBootPolicy.resolveBootEvent(Intent.ACTION_TIMEZONE_CHANGED, Build.VERSION_CODES.UPSIDE_DOWN_CAKE),
    )
    assertEquals(
      BootEventKind.RESCHEDULE_ONLY,
      DirectBootPolicy.resolveBootEvent(
        AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        Build.VERSION_CODES.S,
      ),
    )
    assertEquals(
      BootEventKind.IGNORE,
      DirectBootPolicy.resolveBootEvent(
        AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        Build.VERSION_CODES.R,
      ),
    )
    assertEquals(BootEventKind.IGNORE, DirectBootPolicy.resolveBootEvent(null))
    assertEquals(BootEventKind.IGNORE, DirectBootPolicy.resolveBootEvent(""))
    assertEquals(BootEventKind.IGNORE, DirectBootPolicy.resolveBootEvent("com.example.UNKNOWN"))

    assertTrue(DirectBootPolicy.shouldRunBootRecovery(BootEventKind.LOCKED_BOOT))
    assertTrue(DirectBootPolicy.shouldRunBootRecovery(BootEventKind.UNLOCKED_BOOT))
    assertFalse(DirectBootPolicy.shouldRunBootRecovery(BootEventKind.RESCHEDULE_ONLY))
    assertFalse(DirectBootPolicy.shouldRunBootRecovery(BootEventKind.IGNORE))
  }

  @Test
  fun policy_guardsDatabaseOpenAndMigrationWhileLocked() {
    assertFalse(
      DirectBootPolicy.shouldOpenDatabase(
        isUserUnlocked = false,
        hasDeviceProtectedDatabase = false,
      )
    )
    assertTrue(
      DirectBootPolicy.shouldOpenDatabase(
        isUserUnlocked = false,
        hasDeviceProtectedDatabase = true,
      )
    )
    assertTrue(
      DirectBootPolicy.shouldOpenDatabase(
        isUserUnlocked = true,
        hasDeviceProtectedDatabase = false,
      )
    )

    assertEquals(
      PrefsMigrationStrategy.SKIP,
      DirectBootPolicy.resolvePrefsMigrationStrategy(
        isUserUnlocked = false,
        alreadyMigrated = false,
        ceIsDistinctFromDe = true,
      ),
    )
    assertEquals(
      PrefsMigrationStrategy.SKIP,
      DirectBootPolicy.resolvePrefsMigrationStrategy(
        isUserUnlocked = true,
        alreadyMigrated = true,
        ceIsDistinctFromDe = true,
      ),
    )
    assertEquals(
      PrefsMigrationStrategy.SKIP,
      DirectBootPolicy.resolvePrefsMigrationStrategy(
        isUserUnlocked = true,
        alreadyMigrated = false,
        ceIsDistinctFromDe = false,
      ),
    )
    assertEquals(
      PrefsMigrationStrategy.COPY_MISSING_AND_CLEAN_CE,
      DirectBootPolicy.resolvePrefsMigrationStrategy(
        isUserUnlocked = true,
        alreadyMigrated = false,
        ceIsDistinctFromDe = true,
      ),
    )
  }

  @Test
  fun storage_migratesLegacyCePrefsOnUnlockWithoutOverwritingNewDeKeys() {
    val qrToken = QrUnlockPayload.generateToken(Random(777))
    val restrictions = setOf("no_uninstall_apps", "no_safe_boot")

    // Populate legacy CE SharedPreferences directly (simulating pre-Direct-Boot install).
    context.getSharedPreferences("mathwake_reboot_recovery_settings", Context.MODE_PRIVATE)
      .edit()
      .putBoolean("resume_after_reboot", true)
      .commit()
    context.getSharedPreferences("mathwake_qr_unlock", Context.MODE_PRIVATE)
      .edit()
      .putString("qr_token", qrToken)
      .commit()
    context.getSharedPreferences("mathwake_anti_oversleep_lockdown", Context.MODE_PRIVATE)
      .edit()
      .putBoolean("do_restrictions_applied", true)
      .putStringSet("added_restrictions", restrictions)
      .commit()

    // Also pre-write a newer DE key while locked to verify merge preserves DE keys.
    Shadows.shadowOf(userManager).setUserUnlocked(false)
    assertFalse(DirectBootStorage.isUserUnlocked(context))
    DirectBootStorage.getSharedPreferences(context, "mathwake_reboot_recovery_settings")
      .edit()
      .putString("bfu_marker", "written_while_locked")
      .commit()

    // Calling migrateIfUnlocked while locked must be a no-op.
    DirectBootStorage.migrateIfUnlocked(context)
    assertFalse(RebootRecoveryManager.isResumeAfterRebootEnabled(context))

    // Unlock and migrate: CE data moves into DE while preserving the BFU marker.
    Shadows.shadowOf(userManager).setUserUnlocked(true)
    DirectBootStorage.migrateIfUnlocked(context)

    assertTrue(RebootRecoveryManager.isResumeAfterRebootEnabled(context))
    assertEquals(
      "written_while_locked",
      DirectBootStorage.getSharedPreferences(context, "mathwake_reboot_recovery_settings")
        .getString("bfu_marker", null),
    )
    assertEquals(qrToken, QrUnlockManager.getToken(context))
    assertEquals(
      restrictions,
      DirectBootStorage.getSharedPreferences(context, "mathwake_anti_oversleep_lockdown")
        .getStringSet("added_restrictions", emptySet()),
    )
  }

  @Test
  fun storage_readsAlarmRecoveryQrAndProgressWhileLockedInDirectBoot() {
    val qrToken = QrUnlockPayload.generateToken(Random(888))
    RebootRecoveryManager.setResumeAfterRebootEnabled(context, true)
    RebootRecoveryManager.recordRingingAlarm(
      context = context,
      alarmId = 42L,
      label = "朝の起床",
      difficulty = "HARD",
      requiredCorrectCount = 4,
      useDeviceVolume = false,
      volumePercent = 90,
      vibrate = true,
      qrRequired = true,
    )
    QrUnlockManager.importToken(context, qrToken)
    ActiveAlarmProgressStore.save(
      context,
      ActiveAlarmProgress(
        progressKey = "trigger:12345",
        streak = 2,
        isMathCompleted = false,
        isQrVerified = false,
        isScannerOpen = false,
        updatedAtMillis = 100_000L,
      ),
    )

    // Enter Direct Boot (BFU) state.
    Shadows.shadowOf(userManager).setUserUnlocked(false)
    assertFalse(DirectBootStorage.isUserUnlocked(context))

    assertTrue(RebootRecoveryManager.isResumeAfterRebootEnabled(context))
    val snapshot = RebootRecoveryManager.getPendingRingingAlarm(context)
    assertNotNull(snapshot)
    assertEquals(42L, snapshot?.alarmId)
    assertEquals("HARD", snapshot?.difficulty)
    assertEquals(true, snapshot?.qrRequired)
    assertEquals(qrToken, QrUnlockManager.getToken(context))

    val restored = ActiveAlarmProgressStore.load(
      context = context,
      progressKey = "trigger:12345",
      nowMillis = 105_000L,
    )
    assertNotNull(restored)
    assertEquals(2, restored?.streak)
  }

  @Test
  fun application_providesCameraXConfigForDirectBootQrScanning() {
    val app = ApplicationProvider.getApplicationContext<Context>()
    assertTrue(app is CameraXConfig.Provider)
    val provider = app as CameraXConfig.Provider
    assertNotNull(provider.getCameraXConfig())
  }

  @Test
  fun manifest_marksAllAlarmAndBootComponentsDirectBootAware() {
    val pm = context.packageManager
    val flags = PackageManager.MATCH_DIRECT_BOOT_AWARE or PackageManager.MATCH_DIRECT_BOOT_UNAWARE

    val directBootActivities = listOf(
      ActiveAlarmActivity::class.java,
      WakeCheckActivity::class.java,
    )
    for (activityClass in directBootActivities) {
      val info = pm.getActivityInfo(ComponentName(context, activityClass), flags)
      assertTrue("${activityClass.simpleName} must be directBootAware", info.directBootAware)
    }

    val mainInfo = pm.getActivityInfo(ComponentName(context, MainActivity::class.java), flags)
    assertFalse("MainActivity should remain unlocked-only", mainInfo.directBootAware)

    val directBootServices = listOf(
      AlarmService::class.java,
      AntiOversleepV2MonitorService::class.java,
      PowerMenuBlockerAccessibilityService::class.java,
    )
    for (serviceClass in directBootServices) {
      val info = pm.getServiceInfo(ComponentName(context, serviceClass), flags)
      assertTrue("${serviceClass.simpleName} must be directBootAware", info.directBootAware)
    }

    val directBootReceivers = listOf(
      AlarmReceiver::class.java,
      AntiOversleepV2Receiver::class.java,
      BootReceiver::class.java,
      MathWakeDeviceAdminReceiver::class.java,
    )
    for (receiverClass in directBootReceivers) {
      val info = pm.getReceiverInfo(ComponentName(context, receiverClass), flags)
      assertTrue("${receiverClass.simpleName} must be directBootAware", info.directBootAware)
    }
  }
}
