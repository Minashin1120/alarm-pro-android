package com.example

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.model.AlarmEntity
import com.example.ui.screens.AddEditAlarmDialog
import com.example.ui.screens.AlarmListScreen
import com.example.ui.screens.AntiOversleepLockScreen
import com.example.ui.screens.AntiOversleepV2StatusScreen
import com.example.ui.screens.LockdownSetupDialog
import com.example.ui.screens.MathPracticeScreen
import com.example.ui.screens.QrCodeSetupScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.viewmodel.AlarmViewModel
import com.example.util.AntiOversleepLockdownController
import com.example.util.AntiOversleepManager
import com.example.util.AntiOversleepV2Manager
import com.example.util.PermissionManager
import com.example.util.RebootRecoveryManager

class MainActivity : ComponentActivity() {

  companion object {
    const val EXTRA_SETTINGS_BLOCKED = "com.aistudio.mathwake.EXTRA_SETTINGS_BLOCKED"
  }

  private var settingsBlockedNoticeNonce by mutableLongStateOf(0L)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    handleIncomingIntent(intent)

    setContent {
      MyApplicationTheme {
        MathWakeApp(settingsBlockedNoticeNonce = settingsBlockedNoticeNonce)
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleIncomingIntent(intent)
  }

  override fun onUserInteraction() {
    super.onUserInteraction()
    if (AntiOversleepV2Manager.isActive(this)) {
      AntiOversleepV2Manager.recordSoftwareActivity(this)
    }
  }

  private fun handleIncomingIntent(intent: Intent?) {
    if (intent?.getBooleanExtra(EXTRA_SETTINGS_BLOCKED, false) == true) {
      intent.removeExtra(EXTRA_SETTINGS_BLOCKED)
      settingsBlockedNoticeNonce += 1L
      Toast.makeText(
        this,
        "対策ロック中のため、設定・アンインストール操作をブロックしました",
        Toast.LENGTH_SHORT,
      ).show()
    }
  }
}

enum class CurrentScreen {
  ALARM_LIST,
  MATH_PRACTICE,
  QR_SETUP
}

@Composable
fun MathWakeApp(
  viewModel: AlarmViewModel = viewModel(),
  settingsBlockedNoticeNonce: Long = 0L,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current

  val alarms by viewModel.alarms.collectAsState()
  var currentScreen by remember { mutableStateOf(CurrentScreen.ALARM_LIST) }
  var isAddEditDialogOpen by remember { mutableStateOf(false) }
  var editingAlarm by remember { mutableStateOf<AlarmEntity?>(null) }
  var isEditingAntiDoze by remember { mutableStateOf(false) }
  var isLockdownSetupDialogOpen by remember { mutableStateOf(false) }

  var permissionStatus by remember { mutableStateOf(PermissionManager.checkStatus(context)) }
  var activeAntiOversleepSession by remember {
    mutableStateOf(AntiOversleepManager.getActiveSession(context))
  }
  var activeV2Session by remember {
    mutableStateOf(AntiOversleepV2Manager.getActiveSession(context))
  }

  // Block screenshots / screen recording while the wake-up QR is on screen, otherwise the
  // user could keep a screenshot in the bed and bypass the physical unlock.
  val hostActivity = context as? Activity
  DisposableEffect(currentScreen, activeAntiOversleepSession, activeV2Session, hostActivity) {
    if (activeAntiOversleepSession == null &&
      activeV2Session == null &&
      currentScreen == CurrentScreen.QR_SETUP
    ) {
      hostActivity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    } else {
      hostActivity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    onDispose {
      hostActivity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
  }

  // Refresh permission and anti-oversleep lock status whenever returning to the app
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        RebootRecoveryManager.pruneAfterRebootIfDisabled(context)
        AntiOversleepLockdownController.syncWithSession(context)
        permissionStatus = PermissionManager.checkStatus(context)
        activeAntiOversleepSession = AntiOversleepManager.getActiveSession(context)
        activeV2Session = AntiOversleepV2Manager.getActiveSession(context)
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
    }
  }

  // Device Admin launcher using startActivityForResult so calling package is preserved
  val deviceAdminLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.StartActivityForResult()
  ) { _ ->
    permissionStatus = PermissionManager.checkStatus(context)
  }

  // Notification permission request for Android 13+
  val permissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission()
  ) { _ ->
    permissionStatus = PermissionManager.checkStatus(context)
  }

  // Active status poll to guarantee instant UI update on returning from Settings
  LaunchedEffect(Unit) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
      AntiOversleepManager.getActiveSession(context) == null &&
      AntiOversleepV2Manager.getActiveSession(context) == null &&
      ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS
      ) != PackageManager.PERMISSION_GRANTED
    ) {
      permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    // Prompt lockdown setup if a required permission is missing.
    // Device Owner is a manual ADB step, so it is shown in the dialog but not auto-prompted.
    // The accessibility service is optional; it is only enabled while an alarm rings, so never
    // force the user to keep it on for banking/payment apps to keep working.
    val current = PermissionManager.checkStatus(context)
    if (AntiOversleepManager.getActiveSession(context) == null &&
      AntiOversleepV2Manager.getActiveSession(context) == null &&
      (!current.isOverlayGranted ||
        !current.isExactAlarmGranted ||
        !current.isDeviceAdminActive)
    ) {
      isLockdownSetupDialogOpen = true
    }

    while (true) {
      kotlinx.coroutines.delay(400)
      val latestSession = AntiOversleepManager.getActiveSession(context)
      val latestV2 = AntiOversleepV2Manager.getActiveSession(context)
      val sessionChanged = latestSession != activeAntiOversleepSession || latestV2 != activeV2Session
      if (sessionChanged) {
        activeAntiOversleepSession = latestSession
        activeV2Session = latestV2
        AntiOversleepLockdownController.syncWithSession(context)
      }
      val latest = PermissionManager.checkStatus(context)
      if ((latestSession != null || latestV2 != null) &&
        !latest.isDeviceOwner &&
        latest.isAccessibilityControlGranted &&
        (!latest.isAccessibilityEnabled || !latest.isAccessibilityServiceRunning)
      ) {
        AntiOversleepLockdownController.syncWithSession(context)
      }
      if (latest != permissionStatus) {
        permissionStatus = latest
      }
    }
  }

  // While anti-oversleep lock is active, forcefully dismiss all dialogs and lock the entire app
  // until the final follow-up alarm is dismissed.
  val lockedSession = activeAntiOversleepSession
  if (lockedSession != null) {
    if (isAddEditDialogOpen || isLockdownSetupDialogOpen || currentScreen != CurrentScreen.ALARM_LIST) {
      LaunchedEffect(lockedSession.sessionId) {
        isAddEditDialogOpen = false
        editingAlarm = null
        isLockdownSetupDialogOpen = false
        currentScreen = CurrentScreen.ALARM_LIST
      }
    }
    AntiOversleepLockScreen(
      session = lockedSession,
      permissionStatus = permissionStatus,
      settingsBlockedNoticeNonce = settingsBlockedNoticeNonce,
      onResumeRingingAlarm = {
        AntiOversleepManager.resumeRingingAlarm(context)
      },
    )
    return
  }

  // While Anti-Oversleep v2 monitoring is active, show live physical + software monitoring status
  // and lock alarm settings until the monitoring window completes.
  val lockedV2Session = activeV2Session
  if (lockedV2Session != null) {
    if (isAddEditDialogOpen || isLockdownSetupDialogOpen || currentScreen != CurrentScreen.ALARM_LIST) {
      LaunchedEffect(lockedV2Session.sessionId) {
        isAddEditDialogOpen = false
        editingAlarm = null
        isLockdownSetupDialogOpen = false
        currentScreen = CurrentScreen.ALARM_LIST
      }
    }
    AntiOversleepV2StatusScreen(
      session = lockedV2Session,
      settingsBlockedNoticeNonce = settingsBlockedNoticeNonce,
      onOpenWakeCheck = {
        AntiOversleepV2Manager.resumePendingWakeCheck(context)
      },
      onResumeRingingAlarm = {
        AntiOversleepV2Manager.resumeRingingAlarm(context)
      },
    )
    return
  }

  // Handle back button for sub-screen
  if (currentScreen == CurrentScreen.MATH_PRACTICE || currentScreen == CurrentScreen.QR_SETUP) {
    BackHandler {
      currentScreen = CurrentScreen.ALARM_LIST
    }
  }

  when (currentScreen) {
    CurrentScreen.ALARM_LIST -> {
      AlarmListScreen(
        alarms = alarms,
        permissionStatus = permissionStatus,
        onOpenLockdownSetup = { isLockdownSetupDialogOpen = true },
        onOpenQrSetup = {
          isAddEditDialogOpen = false
          editingAlarm = null
          currentScreen = CurrentScreen.QR_SETUP
        },
        onAddAlarmClick = {
          editingAlarm = null
          isEditingAntiDoze = false
          isAddEditDialogOpen = true
        },
        onAddAntiDozeClick = {
          editingAlarm = null
          isEditingAntiDoze = true
          isAddEditDialogOpen = true
        },
        onEditAlarmClick = { alarm ->
          editingAlarm = alarm
          isEditingAntiDoze = alarm.isAntiDoze
          isAddEditDialogOpen = true
        },
        onToggleAlarm = { alarm, enabled ->
          viewModel.toggleAlarm(alarm, enabled)
        },
        onDeleteAlarm = { alarm ->
          viewModel.deleteAlarm(alarm)
        },
        onRestoreAlarm = { alarm ->
          viewModel.restoreAlarm(alarm)
        },
        onTestAlarmClick = { ctx, alarm ->
          viewModel.testAlarm(ctx, alarm)
        },
        onTestLockScreenAlarmClick = { ctx, alarm ->
          viewModel.testLockScreenAlarm(ctx, alarm)
        },
        onTestV2WakeCheckClick = { ctx, alarm ->
          viewModel.testAntiOversleepV2WakeCheck(ctx, alarm)
        },
        onStartAntiDozeNowClick = { ctx, alarm ->
          viewModel.startAntiDozeNow(ctx, alarm)
        },
        onPracticeClick = {
          currentScreen = CurrentScreen.MATH_PRACTICE
        }
      )
    }

    CurrentScreen.MATH_PRACTICE -> {
      MathPracticeScreen(
        onBack = { currentScreen = CurrentScreen.ALARM_LIST }
      )
    }

    CurrentScreen.QR_SETUP -> {
      QrCodeSetupScreen(
        onBack = { currentScreen = CurrentScreen.ALARM_LIST }
      )
    }
  }

  if (isAddEditDialogOpen) {
    AddEditAlarmDialog(
      initialAlarm = editingAlarm,
      isAntiDozeMode = isEditingAntiDoze,
      onDismiss = {
        isAddEditDialogOpen = false
        editingAlarm = null
        isEditingAntiDoze = false
      },
      onSave = { alarm ->
        viewModel.saveAlarm(alarm)
        isAddEditDialogOpen = false
        editingAlarm = null
        isEditingAntiDoze = false
      }
    )
  }

  if (isLockdownSetupDialogOpen) {
    LockdownSetupDialog(
      onDismiss = {
        isLockdownSetupDialogOpen = false
        permissionStatus = PermissionManager.checkStatus(context)
      },
      onRequestNotificationPermission = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
          PermissionManager.openAppNotificationSettings(context)
        }
      },
      onRequestDeviceAdmin = {
        val intent = PermissionManager.createDeviceAdminIntent(context)
        try {
          deviceAdminLauncher.launch(intent)
        } catch (_: Exception) {
          PermissionManager.requestDeviceAdmin(context)
        }
      }
    )
  }
}
