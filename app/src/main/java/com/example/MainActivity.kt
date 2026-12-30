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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.alarm.AlarmService
import com.example.ui.screens.AddEditAlarmDialog
import com.example.ui.screens.AlarmListScreen
import com.example.ui.screens.AntiOversleepLockScreen
import com.example.ui.screens.AntiOversleepV2StatusScreen
import com.example.ui.screens.LockdownSetupDialog
import com.example.ui.screens.MathPracticeScreen
import com.example.ui.screens.QrCodeSetupScreen
import com.example.ui.theme.CrimsonAlarm
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.Slate100
import com.example.ui.theme.Slate400
import com.example.ui.theme.Slate950
import com.example.ui.viewmodel.AlarmViewModel
import com.example.util.AccessibilityWatchdog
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
        MathWakeApp(
          settingsBlockedNoticeNonce = settingsBlockedNoticeNonce,
          onResetSettingsBlockedNotice = { settingsBlockedNoticeNonce = 0L },
        )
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
  onResetSettingsBlockedNotice: () -> Unit = {},
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current

  val alarms by viewModel.alarms.collectAsState()
  var currentScreen by rememberSaveable { mutableStateOf(CurrentScreen.ALARM_LIST) }
  var isAddEditDialogOpen by rememberSaveable { mutableStateOf(false) }
  var editingAlarmId by rememberSaveable { mutableStateOf<Long?>(null) }
  var isEditingAntiDoze by rememberSaveable { mutableStateOf(false) }
  var isLockdownSetupDialogOpen by rememberSaveable { mutableStateOf(false) }
  var hasAutoPromptedLaunch by rememberSaveable { mutableStateOf(false) }
  var hasRequestedNotificationPermission by rememberSaveable { mutableStateOf(false) }
  var awaitingManualNotificationRequest by remember { mutableStateOf(false) }

  val editingAlarm = remember(editingAlarmId, alarms) {
    editingAlarmId?.let { id -> alarms.firstOrNull { it.id == id } }
  }

  var permissionStatus by remember { mutableStateOf(PermissionManager.checkStatus(context)) }
  var activeAntiOversleepSession by remember {
    mutableStateOf(AntiOversleepManager.getActiveSession(context))
  }
  var activeV2Session by remember {
    mutableStateOf(AntiOversleepV2Manager.getActiveSession(context))
  }
  var isRegularAlarmRinging by remember {
    mutableStateOf(AlarmService.isStartingOrActive())
  }

  // Block screenshots / screen recording while the wake-up QR is on screen, otherwise the
  // user could keep a screenshot in the bed and bypass the physical unlock.
  val hostActivity = context as? Activity
  DisposableEffect(
    currentScreen,
    activeAntiOversleepSession,
    activeV2Session,
    isRegularAlarmRinging,
    hostActivity,
  ) {
    if (activeAntiOversleepSession == null &&
      activeV2Session == null &&
      !isRegularAlarmRinging &&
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

  // Clear stale settings-blocked banner once no anti-oversleep lock session is active.
  LaunchedEffect(activeAntiOversleepSession == null && activeV2Session == null) {
    if (activeAntiOversleepSession == null && activeV2Session == null && settingsBlockedNoticeNonce > 0L) {
      onResetSettingsBlockedNotice()
    }
  }

  // Refresh permission and anti-oversleep lock status whenever returning to the app
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        RebootRecoveryManager.pruneAfterRebootIfDisabled(context)
        AntiOversleepLockdownController.syncWithSession(context)
        AccessibilityWatchdog.syncState(context, checkRunning = false)
        permissionStatus = PermissionManager.checkStatus(context)
        activeAntiOversleepSession = AntiOversleepManager.getActiveSession(context)
        activeV2Session = AntiOversleepV2Manager.getActiveSession(context)
        isRegularAlarmRinging = AlarmService.isStartingOrActive()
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
  ) { granted ->
    val wasManual = awaitingManualNotificationRequest
    awaitingManualNotificationRequest = false
    hasRequestedNotificationPermission = true
    val latest = PermissionManager.checkStatus(context)
    permissionStatus = latest
    if (wasManual && !granted && !latest.isNotificationGranted) {
      // System dialog was denied or permanently suppressed; guide directly to app notification settings.
      PermissionManager.openAppNotificationSettings(context)
    }
  }

  // One-time startup permission check (persisted across config changes via rememberSaveable)
  LaunchedEffect(Unit) {
    if (!hasAutoPromptedLaunch) {
      hasAutoPromptedLaunch = true
      val isLockedOrRinging = AntiOversleepManager.getActiveSession(context) != null ||
        AntiOversleepV2Manager.getActiveSession(context) != null ||
        AlarmService.isStartingOrActive()
      if (!isLockedOrRinging) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
          ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
          ) != PackageManager.PERMISSION_GRANTED
        ) {
          hasRequestedNotificationPermission = true
          permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        // Prompt lockdown setup if any critical permission is missing (matching allCriticalGranted / missingCount).
        val current = PermissionManager.checkStatus(context)
        if (!current.allCriticalGranted) {
          isLockdownSetupDialogOpen = true
        }
      }
    }
  }

  // Lifecycle-scoped status poll: pauses automatically when MainActivity stops/backgrounds.
  LaunchedEffect(lifecycleOwner) {
    lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
      while (true) {
        kotlinx.coroutines.delay(400)
        val latestSession = AntiOversleepManager.getActiveSession(context)
        val latestV2 = AntiOversleepV2Manager.getActiveSession(context)
        val latestRinging = AlarmService.isStartingOrActive()
        val sessionChanged = latestSession != activeAntiOversleepSession || latestV2 != activeV2Session
        if (sessionChanged) {
          activeAntiOversleepSession = latestSession
          activeV2Session = latestV2
          AntiOversleepLockdownController.syncWithSession(context)
        }
        if (latestRinging != isRegularAlarmRinging) {
          isRegularAlarmRinging = latestRinging
        }
        val latest = PermissionManager.checkStatus(context)
        if ((latestSession != null || latestV2 != null) &&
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
  }

  // While anti-oversleep lock is active, forcefully dismiss all dialogs and lock the entire app
  // until the final follow-up alarm is dismissed.
  val lockedSession = activeAntiOversleepSession
  if (lockedSession != null) {
    if (isAddEditDialogOpen || isLockdownSetupDialogOpen || currentScreen != CurrentScreen.ALARM_LIST) {
      LaunchedEffect(lockedSession.sessionId) {
        isAddEditDialogOpen = false
        editingAlarmId = null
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
        editingAlarmId = null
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

  // While a regular/test alarm is actively ringing, never expose AlarmListScreen or QrCodeSetupScreen
  // (which would allow viewing/sharing/regenerating the wake-up QR code or modifying alarms).
  if (isRegularAlarmRinging) {
    LaunchedEffect(Unit) {
      isAddEditDialogOpen = false
      editingAlarmId = null
      isLockdownSetupDialogOpen = false
      currentScreen = CurrentScreen.ALARM_LIST
      AlarmService.bringAlarmToFront(context)
    }
    ActiveRingingLockScreen(
      onReturnToAlarm = { AlarmService.bringAlarmToFront(context) }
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
          editingAlarmId = null
          currentScreen = CurrentScreen.QR_SETUP
        },
        onAddAlarmClick = {
          editingAlarmId = null
          isEditingAntiDoze = false
          isAddEditDialogOpen = true
        },
        onAddAntiDozeClick = {
          editingAlarmId = null
          isEditingAntiDoze = true
          isAddEditDialogOpen = true
        },
        onEditAlarmClick = { alarm ->
          editingAlarmId = alarm.id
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

  if (isAddEditDialogOpen && (editingAlarmId == null || editingAlarm != null)) {
    AddEditAlarmDialog(
      initialAlarm = editingAlarm,
      isAntiDozeMode = isEditingAntiDoze,
      onDismiss = {
        isAddEditDialogOpen = false
        editingAlarmId = null
        isEditingAntiDoze = false
      },
      onSave = { alarm ->
        viewModel.saveAlarm(alarm)
        isAddEditDialogOpen = false
        editingAlarmId = null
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
          val runtimeGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
          ) == PackageManager.PERMISSION_GRANTED
          val showRationale = hostActivity?.let {
            ActivityCompat.shouldShowRequestPermissionRationale(
              it,
              Manifest.permission.POST_NOTIFICATIONS
            )
          } ?: false
          if (runtimeGranted || (hasRequestedNotificationPermission && !showRationale)) {
            PermissionManager.openAppNotificationSettings(context)
          } else {
            awaitingManualNotificationRequest = true
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
          }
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

@Composable
private fun ActiveRingingLockScreen(onReturnToAlarm: () -> Unit) {
  Surface(
    modifier = Modifier
      .fillMaxSize()
      .testTag("active_ringing_lock_screen"),
    color = Slate950,
  ) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .systemBarsPadding()
        .padding(24.dp),
      contentAlignment = Alignment.Center,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .widthIn(max = 440.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        Box(
          modifier = Modifier
            .size(84.dp)
            .clip(CircleShape)
            .background(CrimsonAlarm.copy(alpha = 0.2f))
            .border(2.dp, CrimsonAlarm, CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Default.Alarm,
            contentDescription = "アラーム鳴動中",
            tint = CrimsonAlarm,
            modifier = Modifier.size(44.dp),
          )
        }
        Spacer(modifier = Modifier.height(20.dp))
        Text(
          text = "アラーム鳴動中",
          style = MaterialTheme.typography.headlineMedium,
          fontWeight = FontWeight.Black,
          color = Slate100,
          textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
          text = "アラームを停止するまで、設定変更やQRコードの表示はロックされています。",
          fontSize = 13.sp,
          color = Slate400,
          textAlign = TextAlign.Center,
          lineHeight = 19.sp,
        )
        Spacer(modifier = Modifier.height(24.dp))
        Button(
          onClick = onReturnToAlarm,
          modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .testTag("return_to_active_alarm_button"),
          shape = RoundedCornerShape(16.dp),
          colors = ButtonDefaults.buttonColors(
            containerColor = CrimsonAlarm,
            contentColor = Slate100,
          ),
        ) {
          Icon(Icons.Default.Alarm, contentDescription = null, modifier = Modifier.size(20.dp))
          Spacer(modifier = Modifier.width(8.dp))
          Text("アラーム画面に戻る", fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
      }
    }
  }
}
