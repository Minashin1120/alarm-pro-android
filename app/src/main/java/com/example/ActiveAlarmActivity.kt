package com.example

import android.Manifest
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.alarm.ActiveAlarmDismissGuard
import com.example.alarm.ActiveAlarmIntentDecider
import com.example.alarm.ActiveAlarmParams
import com.example.alarm.ActiveAlarmProgress
import com.example.alarm.ActiveAlarmProgressKey
import com.example.alarm.ActiveAlarmProgressStore
import com.example.alarm.AlarmScheduler
import com.example.alarm.AlarmService
import com.example.alarm.AlarmServiceStopGuard
import com.example.alarm.AlarmTriggerResolver
import com.example.alarm.LockTaskController
import com.example.alarm.MathAnswerTapGuard
import com.example.alarm.PowerMenuBlockerAccessibilityService
import com.example.alarm.PowerMenuPreemptReason
import com.example.alarm.PowerMenuPreemptionPolicy
import com.example.math.MathProblem
import com.example.math.MathProblemGenerator
import com.example.ui.components.QrScannerView
import com.example.ui.theme.AmberPrimary
import com.example.ui.theme.CrimsonAlarm
import com.example.ui.theme.EmeraldDark
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoDoze
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.OrangeAccent
import com.example.ui.theme.SkyInfo
import com.example.ui.theme.Slate100
import com.example.ui.theme.Slate200
import com.example.ui.theme.Slate400
import com.example.ui.theme.Slate700
import com.example.ui.theme.Slate800
import com.example.ui.theme.Slate900
import com.example.ui.theme.Slate950
import com.example.ui.theme.TealV2
import com.example.util.AccessibilityController
import com.example.util.ActivityMonitorMode
import com.example.util.AntiOversleepManager
import com.example.util.AntiOversleepStage
import com.example.util.AntiOversleepStateMachine
import com.example.util.AntiOversleepV2Manager
import com.example.util.AntiOversleepV2StateMachine
import com.example.util.DirectBootStorage
import com.example.util.QrUnlockManager
import com.example.util.QrUnlockPayload
import com.example.util.RebootRecoveryManager
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

class ActiveAlarmActivity : ComponentActivity() {

  companion object {
    private val launchNonceCounter = AtomicLong(0L)

    private fun nextLaunchNonce(): Long = launchNonceCounter.incrementAndGet()
  }

  private var useDeviceVolume: Boolean = false
  private var statusBarBlockerView: View? = null
  private var focusWatchdogJob: Job? = null
  private var hasDismissed: Boolean = false
  private var isActivityResumed: Boolean = false
  private var isRequestingCameraPermission: Boolean = false
  private var upperTouchShieldActive: Boolean = false
  private var upperTouchShieldSafeTopPx: Int? = null
  private var lastServiceEnsureAtMillis: Long = 0L
  private var alarmParams by mutableStateOf<ActiveAlarmParams?>(null)
  private var onBackGestureAttempt: (() -> Unit)? = null
  private var backInvokedCallback: OnBackInvokedCallback? = null
  private var userUnlockedReceiverRegistered: Boolean = false

  private val userUnlockedReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
      if (intent?.action != Intent.ACTION_USER_UNLOCKED) return
      unregisterUserUnlockedReceiver()
      DirectBootStorage.migrateIfUnlocked(this@ActiveAlarmActivity)
      if (!hasDismissed && isActivityResumed) {
        LockTaskController.enter(this@ActiveAlarmActivity)
        applyDeviceAdminKeyguardLock()
      }
    }
  }

  private fun registerUserUnlockedReceiverIfNeeded() {
    if (userUnlockedReceiverRegistered || DirectBootStorage.isUserUnlocked(this)) return
    val filter = IntentFilter(Intent.ACTION_USER_UNLOCKED)
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        registerReceiver(userUnlockedReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
      } else {
        @Suppress("DEPRECATION")
        registerReceiver(userUnlockedReceiver, filter)
      }
      userUnlockedReceiverRegistered = true
    } catch (_: Exception) {
    }
  }

  private fun unregisterUserUnlockedReceiver() {
    if (!userUnlockedReceiverRegistered) return
    userUnlockedReceiverRegistered = false
    try {
      unregisterReceiver(userUnlockedReceiver)
    } catch (_: Exception) {
    }
  }

  private fun handleBackGesture() {
    // Strictly prevent finishing ActiveAlarmActivity via back gesture or predictive back.
    // If the in-app QR scanner is open, close only the scanner while keeping math completed.
    onBackGestureAttempt?.invoke()
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()

    // Register Activity-level back guards BEFORE setContent so predictive back (Android 14-16)
    // and system back gestures can never finish or background ActiveAlarmActivity and wipe progress.
    onBackPressedDispatcher.addCallback(
      this,
      object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
          handleBackGesture()
        }
      },
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val callback = OnBackInvokedCallback {
        handleBackGesture()
      }
      backInvokedCallback = callback
      try {
        onBackInvokedDispatcher.registerOnBackInvokedCallback(
          OnBackInvokedDispatcher.PRIORITY_OVERLAY,
          callback,
        )
      } catch (_: Exception) {
      }
    }

    configureScreenLockdown()
    setupStatusBarBlocker()
    registerUserUnlockedReceiverIfNeeded()

    applyIntentParams(extractParams(intent))

    setContent {
      MyApplicationTheme {
        // Mirror Activity-level back guard inside Compose so Compose's own back chain agrees.
        BackHandler(enabled = true) {
          handleBackGesture()
        }

        val params = alarmParams ?: return@MyApplicationTheme
        val progressKey = ActiveAlarmProgressKey.build(params)
        key(params.launchNonce) {
          ActiveAlarmScreen(
            progressKey = progressKey,
            label = params.label,
            initialDifficulty = params.baseDifficulty,
            requiredCount = params.requiredCount,
            useDeviceVolume = params.useDeviceVolume,
            volumePercent = params.volumePercent,
            qrRequired = params.qrRequired,
            antiOversleepSessionId = params.antiOversleepSessionId,
            antiOversleepStep = params.antiOversleepStep,
            antiOversleepTotal = params.antiOversleepTotal,
            antiOversleepIntervalMinutes = params.antiOversleepIntervalMinutes,
            antiOversleepStage = params.antiOversleepStage,
            thirdSleepEnabled = params.thirdSleepEnabled,
            thirdSleepIntervalMinutes = params.thirdSleepIntervalMinutes,
            thirdSleepRepeatCount = params.thirdSleepRepeatCount,
            antiOversleepV2Enabled = params.antiOversleepV2Enabled && !params.isTestAlarm,
            antiOversleepV2InactivityMinutes = params.antiOversleepV2InactivityMinutes,
            antiOversleepV2ConfirmSeconds = params.antiOversleepV2ConfirmSeconds,
            antiOversleepV2MonitorMinutes = params.antiOversleepV2MonitorMinutes,
            antiOversleepV2SessionId = params.antiOversleepV2SessionId,
            antiOversleepV2RetriggerCount = params.antiOversleepV2RetriggerCount,
            monitorMode = params.monitorMode,
            onRegisterBackAction = { action ->
              onBackGestureAttempt = action
            },
            onCameraPermissionRequestChanged = { requesting ->
              isRequestingCameraPermission = requesting
              AlarmService.isRequestingCameraPermission = requesting
              LockTaskController.setPermissionPromptAllowlisted(this, requesting)
              syncUpperTouchShield()
            },
            onUpperTouchShieldChanged = { active, safeInteractiveTopPx ->
              upperTouchShieldActive = active
              upperTouchShieldSafeTopPx = safeInteractiveTopPx
              syncUpperTouchShield()
            },
            isDismissed = { hasDismissed },
            onDismissAlarm = { isMathCompleted, isQrVerified ->
              dismissAlarmAndExit(
                isMathCompleted = isMathCompleted,
                isQrVerified = isQrVerified,
              )
            }
          )
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    val incoming = extractParams(intent)
    val isFocusReclaim = intent.getBooleanExtra(AlarmScheduler.EXTRA_IS_FOCUS_RECLAIM, false)
    val current = alarmParams
    if (
      ActiveAlarmIntentDecider.shouldApplyIncoming(
        current = current,
        hasDismissed = hasDismissed,
        incoming = incoming,
        isFocusReclaim = isFocusReclaim,
        activeServiceState = AlarmService.currentRingingState(),
      )
    ) {
      setIntent(intent)
      hasDismissed = false
      applyIntentParams(incoming)
    } else if (
      current != null &&
      ActiveAlarmIntentDecider.shouldSyncTriggerIdOnly(
        current = current,
        hasDismissed = hasDismissed,
        incoming = incoming,
        isFocusReclaim = isFocusReclaim,
        activeServiceTriggerId = AlarmService.currentTriggerId,
      )
    ) {
      // Keep launchNonce and all math/QR progress intact while aligning triggerId with AlarmService.
      val oldKey = ActiveAlarmProgressKey.build(current)
      val updated = current.copy(triggerId = incoming.triggerId)
      val newKey = ActiveAlarmProgressKey.build(updated)
      ActiveAlarmProgressStore.migrateKeyIfPresent(this, oldKey, newKey)
      setIntent(intent)
      applyIntentParams(updated)
    }
  }

  private fun extractParams(source: Intent): ActiveAlarmParams {
    val rawParams = ActiveAlarmParams(
      alarmId = source.getLongExtra(AlarmScheduler.EXTRA_ALARM_ID, -1L),
      triggerId = source.getLongExtra(AlarmScheduler.EXTRA_TRIGGER_ID, 0L),
      label = source.getStringExtra(AlarmScheduler.EXTRA_ALARM_LABEL) ?: "アラーム",
      baseDifficulty = AlarmTriggerResolver.normalizeDifficulty(
        source.getStringExtra(AlarmScheduler.EXTRA_DIFFICULTY)
      ),
      requiredCount = source.getIntExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, 3).coerceAtLeast(1),
      useDeviceVolume = source.getBooleanExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, false),
      volumePercent = source.getIntExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, 85),
      qrRequired = source.getBooleanExtra(AlarmScheduler.EXTRA_QR_REQUIRED, false),
      antiOversleepSessionId = source.getLongExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_SESSION_ID,
        0L
      ),
      antiOversleepStep = source.getIntExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STEP, -1),
      antiOversleepTotal = source.getIntExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_TOTAL, 0),
      antiOversleepIntervalMinutes = source.getIntExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_INTERVAL_MINUTES,
        0
      ),
      antiOversleepStage = try {
        AntiOversleepStage.valueOf(
          source.getStringExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STAGE)
            ?: AntiOversleepStage.SECOND_SLEEP.name
        )
      } catch (_: IllegalArgumentException) {
        AntiOversleepStage.SECOND_SLEEP
      },
      thirdSleepEnabled = source.getBooleanExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_ENABLED, false),
      thirdSleepIntervalMinutes = source.getIntExtra(
        AlarmScheduler.EXTRA_THIRD_SLEEP_INTERVAL_MINUTES,
        AntiOversleepStateMachine.DEFAULT_INTERVAL_MINUTES
      ),
      thirdSleepRepeatCount = source.getIntExtra(
        AlarmScheduler.EXTRA_THIRD_SLEEP_REPEAT_COUNT,
        AntiOversleepStateMachine.DEFAULT_REPEAT_COUNT
      ),
      vibrate = source.getBooleanExtra(AlarmScheduler.EXTRA_VIBRATE, true),
      isTestAlarm = source.getBooleanExtra(AlarmScheduler.EXTRA_IS_TEST_ALARM, false),
      antiOversleepV2Enabled = source.getBooleanExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_ENABLED,
        false
      ),
      antiOversleepV2InactivityMinutes = source.getIntExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_INACTIVITY_MINUTES,
        AntiOversleepV2StateMachine.DEFAULT_INACTIVITY_MINUTES
      ),
      antiOversleepV2ConfirmSeconds = source.getIntExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_CONFIRM_SECONDS,
        AntiOversleepV2StateMachine.DEFAULT_CONFIRM_SECONDS
      ),
      antiOversleepV2MonitorMinutes = source.getIntExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_MONITOR_MINUTES,
        AntiOversleepV2StateMachine.DEFAULT_MONITOR_MINUTES
      ),
      antiOversleepV2SessionId = source.getLongExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_SESSION_ID,
        0L
      ),
      antiOversleepV2RetriggerCount = source.getIntExtra(
        AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_RETRIGGER_COUNT,
        0
      ),
      monitorMode = ActivityMonitorMode.fromName(
        source.getStringExtra(AlarmScheduler.EXTRA_MONITOR_MODE)
      ),
      launchNonce = nextLaunchNonce(),
    )
    return rawParams
      .reconcileWithActiveSession(AntiOversleepManager.getActiveSession(this))
      .reconcileWithActiveV2Session(AntiOversleepV2Manager.getActiveSession(this))
  }

  private fun applyIntentParams(params: ActiveAlarmParams) {
    useDeviceVolume = params.useDeviceVolume
    alarmParams = params
  }

  override fun onResume() {
    super.onResume()
    isActivityResumed = true
    isRequestingCameraPermission = false
    AlarmService.isRequestingCameraPermission = false
    LockTaskController.setPermissionPromptAllowlisted(this, allow = false)
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    if (!hasDismissed) {
      val current = alarmParams
      val reconciled = current
        ?.reconcileWithActiveSession(AntiOversleepManager.getActiveSession(this))
        ?.reconcileWithActiveV2Session(AntiOversleepV2Manager.getActiveSession(this))
      if (current != null && reconciled != null) {
        val serviceQrApplies = AlarmService.isAlarmActive &&
          AlarmService.currentQrRequired &&
          (!AlarmService.currentIsTestAlarm || reconciled.isTestAlarm)
        val qrSynced = if (serviceQrApplies && !reconciled.qrRequired) {
          reconciled.copy(qrRequired = true)
        } else {
          reconciled
        }
        val synced = if (
          AlarmService.isAlarmActive &&
          AlarmService.currentTriggerId > 0L &&
          qrSynced.triggerId != AlarmService.currentTriggerId &&
          ActiveAlarmIntentDecider.isSameRingingAlarmInstance(
            qrSynced,
            qrSynced.copy(
              alarmId = AlarmService.currentAlarmId,
              antiOversleepSessionId = AlarmService.currentAntiOversleepSessionId,
              antiOversleepStage = AlarmService.currentAntiOversleepStage,
              antiOversleepStep = AlarmService.currentAntiOversleepStep,
              antiOversleepV2SessionId = AlarmService.currentAntiOversleepV2SessionId,
              antiOversleepV2RetriggerCount = AlarmService.currentAntiOversleepV2RetriggerCount,
            ),
          )
        ) {
          qrSynced.copy(triggerId = AlarmService.currentTriggerId)
        } else {
          qrSynced
        }
        if (!current.hasSameAlarmConfig(synced) || current.triggerId != synced.triggerId) {
          val oldKey = ActiveAlarmProgressKey.build(current)
          val newKey = ActiveAlarmProgressKey.build(synced)
          ActiveAlarmProgressStore.migrateKeyIfPresent(this, oldKey, newKey)
          // Preserve launchNonce when reconciling in-place so completed math / QR stage is never wiped.
          applyIntentParams(synced.copy(launchNonce = current.launchNonce))
        }
      }
      // Recover AlarmService only if it is neither active nor already starting up; avoids sending
      // a duplicate ACTION_START_ALARM right after AlarmReceiver starts the service asynchronously.
      ensureAlarmServiceRunningIfNeeded()
    }
    // Device Owner: enter fully-locked kiosk mode (blocks power menu, shade and keyguard).
    // Non-Device-Owner installs fall back to the accessibility service.
    LockTaskController.enter(this)
    AlarmService.notifyActivityResumed()
    setupStatusBarBlocker()
    syncUpperTouchShield()
    applyImmersiveSystemBars()
    applyDeviceAdminKeyguardLock()

    focusWatchdogJob?.cancel()
    focusWatchdogJob = lifecycleScope.launch {
      while (isActive) {
        kotlinx.coroutines.delay(250)
        if (!hasWindowFocus()) {
          collapseStatusBar()
        }
        if (!hasDismissed && !AlarmService.isStartingOrActive()) {
          ensureAlarmServiceRunningIfNeeded()
        }
      }
    }
  }

  private fun ensureAlarmServiceRunningIfNeeded() {
    if (hasDismissed || AlarmService.isStartingOrActive()) return
    val params = alarmParams ?: return
    val now = System.currentTimeMillis()
    if (now - lastServiceEnsureAtMillis < 2_500L) return
    lastServiceEnsureAtMillis = now

    val triggerId = if (params.triggerId > 0L) params.triggerId else AlarmScheduler.nextTriggerId()
    if (params.triggerId <= 0L) {
      val oldKey = ActiveAlarmProgressKey.build(params)
      val updated = params.copy(triggerId = triggerId)
      val newKey = ActiveAlarmProgressKey.build(updated)
      ActiveAlarmProgressStore.migrateKeyIfPresent(this, oldKey, newKey)
      applyIntentParams(updated)
    }
    AlarmService.markStartRequested(
      triggerId = triggerId,
      nowMillis = now,
      alarmId = params.alarmId,
      qrRequired = params.qrRequired,
      isTestAlarm = params.isTestAlarm,
    )
    val serviceIntent = Intent(this, AlarmService::class.java).apply {
      action = AlarmService.ACTION_START_ALARM
      putExtra(AlarmScheduler.EXTRA_TRIGGER_ID, triggerId)
      putExtra(AlarmScheduler.EXTRA_ALARM_ID, params.alarmId)
      putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, params.label)
      putExtra(AlarmScheduler.EXTRA_DIFFICULTY, params.baseDifficulty)
      putExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, params.requiredCount)
      putExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, params.useDeviceVolume)
      putExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, params.volumePercent)
      putExtra(AlarmScheduler.EXTRA_VIBRATE, params.vibrate)
      putExtra(AlarmScheduler.EXTRA_QR_REQUIRED, params.qrRequired)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_SESSION_ID, params.antiOversleepSessionId)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STEP, params.antiOversleepStep)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_TOTAL, params.antiOversleepTotal)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_INTERVAL_MINUTES, params.antiOversleepIntervalMinutes)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STAGE, params.antiOversleepStage.name)
      putExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_ENABLED, params.thirdSleepEnabled)
      putExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_INTERVAL_MINUTES, params.thirdSleepIntervalMinutes)
      putExtra(AlarmScheduler.EXTRA_THIRD_SLEEP_REPEAT_COUNT, params.thirdSleepRepeatCount)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_ENABLED, params.antiOversleepV2Enabled)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_INACTIVITY_MINUTES, params.antiOversleepV2InactivityMinutes)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_CONFIRM_SECONDS, params.antiOversleepV2ConfirmSeconds)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_MONITOR_MINUTES, params.antiOversleepV2MonitorMinutes)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_SESSION_ID, params.antiOversleepV2SessionId)
      putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_RETRIGGER_COUNT, params.antiOversleepV2RetriggerCount)
      putExtra(AlarmScheduler.EXTRA_MONITOR_MODE, params.monitorMode.name)
      putExtra(AlarmScheduler.EXTRA_IS_TEST_ALARM, params.isTestAlarm)
    }
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        startForegroundService(serviceIntent)
      } else {
        startService(serviceIntent)
      }
    } catch (_: Exception) {
      AlarmService.clearStartRequested(triggerId)
    }
  }

  override fun onPause() {
    isActivityResumed = false
    super.onPause()
    focusWatchdogJob?.cancel()
    PowerMenuBlockerAccessibilityService.clearUpperTouchShield()
    if (!hasDismissed && !isRequestingCameraPermission) {
      AlarmService.notifyActivityPaused(this)
    }
  }

  override fun onStop() {
    super.onStop()
    // Pressing Home or switching apps while the translucent runtime camera permission dialog is
    // visible moves ActiveAlarmActivity to STOPPED without invoking onPause() again; re-arm focus
    // enforcement immediately so the alarm cannot be bypassed via the permission prompt.
    if (!hasDismissed && !isChangingConfigurations) {
      isRequestingCameraPermission = false
      AlarmService.isRequestingCameraPermission = false
      LockTaskController.setPermissionPromptAllowlisted(this, allow = false)
      AlarmService.notifyActivityPaused(this)
    }
  }

  override fun onDestroy() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      backInvokedCallback?.let { callback ->
        try {
          onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback)
        } catch (_: Exception) {
        }
      }
      backInvokedCallback = null
    }
    onBackGestureAttempt = null
    unregisterUserUnlockedReceiver()
    isRequestingCameraPermission = false
    AlarmService.isRequestingCameraPermission = false
    PowerMenuBlockerAccessibilityService.clearUpperTouchShield()
    LockTaskController.setPermissionPromptAllowlisted(this, allow = false)
    super.onDestroy()
    focusWatchdogJob?.cancel()
    removeStatusBarBlocker()
    if (isFinishing || hasDismissed || !AlarmService.isAlarmActive) {
      LockTaskController.exit(this)
      if (!AlarmService.isAlarmActive) {
        RebootRecoveryManager.clearDeviceAdminKeyguardLock(this)
      }
    }
  }

  private fun setupStatusBarBlocker() {
    if (statusBarBlockerView != null) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Settings.canDrawOverlays(this)) {
      try {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val blocker = View(this).apply {
          setBackgroundColor(android.graphics.Color.TRANSPARENT)
          setOnTouchListener { _, _ ->
            collapseStatusBar()
            true
          }
        }
        val heightPx = (resources.displayMetrics.density * 56).toInt().coerceAtLeast(120)
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
          @Suppress("DEPRECATION")
          WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
          WindowManager.LayoutParams.MATCH_PARENT,
          heightPx,
          overlayType,
          WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
          PixelFormat.TRANSLUCENT
        ).apply {
          gravity = Gravity.TOP
        }
        wm.addView(blocker, params)
        statusBarBlockerView = blocker
      } catch (_: Exception) {}
    }
  }

  private fun syncUpperTouchShield() {
    PowerMenuBlockerAccessibilityService.setUpperTouchShieldState(
      active = isActivityResumed && upperTouchShieldActive && !hasDismissed && !isRequestingCameraPermission,
      safeInteractiveTopPx = upperTouchShieldSafeTopPx,
    )
  }

  private fun removeStatusBarBlocker() {
    statusBarBlockerView?.let { blocker ->
      try {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        wm.removeView(blocker)
      } catch (_: Exception) {}
      statusBarBlockerView = null
    }
  }

  private fun applyDeviceAdminKeyguardLock() {
    val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as? android.app.admin.DevicePolicyManager
    val comp = android.content.ComponentName(this, com.example.alarm.MathWakeDeviceAdminReceiver::class.java)
    if (dpm?.isAdminActive(comp) == true) {
      try {
        dpm.setKeyguardDisabledFeatures(
          comp,
          android.app.admin.DevicePolicyManager.KEYGUARD_DISABLE_FEATURES_ALL
        )
      } catch (_: Exception) {}
    }
  }

  private fun clearDeviceAdminKeyguardLock() {
    val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as? android.app.admin.DevicePolicyManager
    val comp = android.content.ComponentName(this, com.example.alarm.MathWakeDeviceAdminReceiver::class.java)
    if (dpm?.isAdminActive(comp) == true) {
      try {
        dpm.setKeyguardDisabledFeatures(
          comp,
          android.app.admin.DevicePolicyManager.KEYGUARD_DISABLE_FEATURES_NONE
        )
      } catch (_: Exception) {}
    }
  }

  private fun collapseStatusBar() {
    try {
      val statusBarService = getSystemService("statusbar")
      val statusBarManager = Class.forName("android.app.StatusBarManager")
      val collapseMethod = statusBarManager.getMethod("collapsePanels")
      collapseMethod.invoke(statusBarService)
    } catch (_: Exception) {
      try {
        val statusBarService = getSystemService("statusbar")
        val statusBarManager = Class.forName("android.app.StatusBarManager")
        val collapseMethod = statusBarManager.getMethod("collapse")
        collapseMethod.invoke(statusBarService)
      } catch (_: Exception) {
        try {
          @Suppress("DEPRECATION")
          val closeDialogs = Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
          sendBroadcast(closeDialogs)
        } catch (_: Exception) {}
      }
    }
  }

  private fun configureScreenLockdown() {
    // Keep device locked behind the activity - do NOT dismiss keyguard!
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
      setShowWhenLocked(true)
      setTurnScreenOn(true)
    } else {
      @Suppress("DEPRECATION")
      window.addFlags(
        WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
        WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
      )
    }
    window.addFlags(
      WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
      WindowManager.LayoutParams.FLAG_FULLSCREEN or
      WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
      WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      window.attributes.layoutInDisplayCutoutMode =
        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
    }
    applyImmersiveSystemBars()
  }

  private fun applyImmersiveSystemBars() {
    androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
    val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
    controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
  }

  override fun onWindowFocusChanged(hasFocus: Boolean) {
    super.onWindowFocusChanged(hasFocus)
    if (hasFocus) {
      if (!hasDismissed) {
        AlarmService.notifyActivityResumed()
      }
      PowerMenuBlockerAccessibilityService.notifyActivityFocusRegained()
      applyImmersiveSystemBars()
    } else if (!hasDismissed && !isRequestingCameraPermission) {
      if (
        PowerMenuPreemptionPolicy.shouldTriggerFocusLossPreempt(
          isRinging = AlarmService.isStartingOrActive(),
          isDismissed = hasDismissed,
          isRequestingCameraPermission = isRequestingCameraPermission,
          isDeviceOwner = AccessibilityController.isDeviceOwner(this),
        )
      ) {
        PowerMenuBlockerAccessibilityService.triggerPreemptivePowerBlock(
          PowerMenuPreemptReason.WINDOW_FOCUS_LOSS,
        )
      }
      // Immediately collapse status bar / quick settings multiple times during pull down.
      collapseStatusBar()
      window.decorView.postDelayed({ collapseStatusBar() }, 50)
      window.decorView.postDelayed({ collapseStatusBar() }, 150)
      window.decorView.postDelayed({ collapseStatusBar() }, 300)
      applyImmersiveSystemBars()
      // Only request an Activity relaunch when this Activity has actually been paused/covered by
      // another app. Transient window-focus blips while still RESUMED (e.g. system bars, camera
      // indicator pill, toast, or PreviewView surface changes) must NOT relaunch ActiveAlarmActivity
      // with an open animation.
      if (!isActivityResumed) {
        AlarmService.notifyActivityPaused(this)
      }
    }
  }

  override fun dispatchKeyEvent(event: KeyEvent): Boolean {
    if (event.keyCode == KeyEvent.KEYCODE_BACK) {
      if (event.action == KeyEvent.ACTION_UP) {
        handleBackGesture()
      }
      return true
    }
    // Always consume power button to prevent power menu
    if (event.keyCode == KeyEvent.KEYCODE_POWER) {
      return true
    }
    if (!useDeviceVolume) {
      if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP && event.action == KeyEvent.ACTION_DOWN) {
        if (
          PowerMenuPreemptionPolicy.shouldTriggerVolumeUpPreempt(
            isRinging = AlarmService.isStartingOrActive(),
            useDeviceVolume = useDeviceVolume,
            isDismissed = hasDismissed,
            isRequestingCameraPermission = isRequestingCameraPermission,
            isDeviceOwner = AccessibilityController.isDeviceOwner(this),
          )
        ) {
          PowerMenuBlockerAccessibilityService.triggerPreemptivePowerBlock(
            PowerMenuPreemptReason.VOLUME_UP_COMBO,
          )
        }
        return true
      }
      if (event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
        // Consume the volume button event to block muting
        return true
      }
    }
    return super.dispatchKeyEvent(event)
  }

  override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
    if (keyCode == KeyEvent.KEYCODE_BACK) {
      return true
    }
    if (keyCode == KeyEvent.KEYCODE_POWER) {
      event?.startTracking()
      return true
    }
    return super.onKeyDown(keyCode, event)
  }

  override fun onKeyLongPress(keyCode: Int, event: KeyEvent?): Boolean {
    if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_POWER) {
      return true
    }
    return super.onKeyLongPress(keyCode, event)
  }

  override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
    if (keyCode == KeyEvent.KEYCODE_BACK) {
      handleBackGesture()
      return true
    }
    if (keyCode == KeyEvent.KEYCODE_POWER) {
      return true
    }
    return super.onKeyUp(keyCode, event)
  }

  private fun dismissAlarmAndExit(
    isMathCompleted: Boolean,
    isQrVerified: Boolean,
  ) {
    if (hasDismissed) return

    val activeSession = AntiOversleepManager.getActiveSession(this)
    val activeV2Session = AntiOversleepV2Manager.getActiveSession(this)
    val currentParams = alarmParams
    val reconciledParams = currentParams
      ?.reconcileWithActiveSession(activeSession)
      ?.reconcileWithActiveV2Session(activeV2Session)
    val hasIssuedQrToken = QrUnlockManager.getToken(this) != null
    val isServiceQrRequired = AlarmService.isAlarmActive &&
      AlarmService.currentQrRequired &&
      (!AlarmService.currentIsTestAlarm || reconciledParams?.isTestAlarm == true)
    if (
      !ActiveAlarmDismissGuard.canDismiss(
        params = reconciledParams,
        activeSession = activeSession,
        hasIssuedQrToken = hasIssuedQrToken,
        isMathCompleted = isMathCompleted,
        isQrVerified = isQrVerified,
        isServiceQrRequired = isServiceQrRequired,
      )
    ) {
      val upgradedParams = if (reconciledParams != null && isServiceQrRequired && !reconciledParams.qrRequired) {
        reconciledParams.copy(qrRequired = true)
      } else {
        reconciledParams
      }
      if (
        currentParams != null &&
        upgradedParams != null &&
        !currentParams.hasSameAlarmConfig(upgradedParams)
      ) {
        val oldKey = ActiveAlarmProgressKey.build(currentParams)
        val newKey = ActiveAlarmProgressKey.build(upgradedParams)
        ActiveAlarmProgressStore.migrateKeyIfPresent(this, oldKey, newKey)
        // Preserve launchNonce so completed math progress stays intact while entering QR stage.
        applyIntentParams(upgradedParams.copy(launchNonce = currentParams.launchNonce))
      }
      return
    }

    val params = reconciledParams ?: currentParams
    val activeTriggerId = params?.triggerId ?: 0L
    if (
      AlarmService.isAlarmActive &&
      !AlarmServiceStopGuard.shouldStopForDismiss(
        current = AlarmService.currentRingingState(),
        stopTriggerId = activeTriggerId,
        stopAlarmId = params?.alarmId ?: -1L,
        stopAntiOversleepSessionId = params?.antiOversleepSessionId ?: 0L,
        stopAntiOversleepStage = params?.antiOversleepStage ?: AntiOversleepStage.SECOND_SLEEP,
        stopAntiOversleepStep = params?.antiOversleepStep ?: -1,
        stopAntiOversleepV2SessionId = params?.antiOversleepV2SessionId ?: 0L,
        stopAntiOversleepV2RetriggerCount = params?.antiOversleepV2RetriggerCount ?: 0,
      )
    ) {
      // AlarmService is already ringing a genuinely different alarm; do not clear progress or
      // finish while the newer alarm is still active.
      return
    }

    hasDismissed = true
    PowerMenuBlockerAccessibilityService.clearUpperTouchShield()
    ActiveAlarmProgressStore.clear(this)

    if (params != null && params.antiOversleepV2SessionId > 0L) {
      AntiOversleepV2Manager.handleRetriggerAlarmDismissed(
        context = this,
        sessionId = params.antiOversleepV2SessionId,
      )
    } else if (params != null && params.antiOversleepSessionId > 0L && params.antiOversleepStep >= 0) {
      AntiOversleepManager.handleAlarmDismissed(
        context = this,
        sessionId = params.antiOversleepSessionId,
        dismissedStep = params.antiOversleepStep,
      )
    } else if (
      params != null &&
      !params.isTestAlarm &&
      params.antiOversleepV2Enabled &&
      !AntiOversleepManager.isLocked(this) &&
      !AntiOversleepV2Manager.isActive(this)
    ) {
      AntiOversleepV2Manager.startFromAlarmDismissal(
        context = this,
        sourceAlarmId = params.alarmId,
        label = params.label,
        difficulty = params.baseDifficulty,
        requiredCorrectCount = params.requiredCount,
        useDeviceVolume = params.useDeviceVolume,
        volumePercent = params.volumePercent,
        vibrate = params.vibrate,
        qrRequired = params.qrRequired,
        inactivityMinutes = params.antiOversleepV2InactivityMinutes,
        confirmSeconds = params.antiOversleepV2ConfirmSeconds,
        monitorMinutes = params.antiOversleepV2MonitorMinutes,
      )
    }

    clearDeviceAdminKeyguardLock()
    removeStatusBarBlocker()

    LockTaskController.exit(this)

    // Synchronously mark and execute dismissal stop BEFORE finishAndRemoveTask() so no in-flight
    // focus-reclaim or foreground watchdog can relaunch ActiveAlarmActivity and force math again.
    AlarmService.requestDismissStopSync(
      context = this,
      stopTriggerId = activeTriggerId,
      stopAlarmId = params?.alarmId ?: -1L,
      stopAntiOversleepSessionId = params?.antiOversleepSessionId ?: 0L,
      stopAntiOversleepStage = params?.antiOversleepStage ?: AntiOversleepStage.SECOND_SLEEP,
      stopAntiOversleepStep = params?.antiOversleepStep ?: -1,
      stopAntiOversleepV2SessionId = params?.antiOversleepV2SessionId ?: 0L,
      stopAntiOversleepV2RetriggerCount = params?.antiOversleepV2RetriggerCount ?: 0,
    )

    if (AlarmService.isAlarmActive) {
      val stopIntent = Intent(this, AlarmService::class.java).apply {
        action = AlarmService.ACTION_STOP_ALARM
        if (activeTriggerId > 0L) {
          putExtra(AlarmScheduler.EXTRA_TRIGGER_ID, activeTriggerId)
        }
        if (params != null) {
          putExtra(AlarmScheduler.EXTRA_ALARM_ID, params.alarmId)
          putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_SESSION_ID, params.antiOversleepSessionId)
          putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STAGE, params.antiOversleepStage.name)
          putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_STEP, params.antiOversleepStep)
          putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_SESSION_ID, params.antiOversleepV2SessionId)
          putExtra(AlarmScheduler.EXTRA_ANTI_OVERSLEEP_V2_RETRIGGER_COUNT, params.antiOversleepV2RetriggerCount)
        }
      }
      try {
        startService(stopIntent)
      } catch (_: Exception) {
        if (
          params == null ||
          params.triggerId <= 0L ||
          AlarmService.currentTriggerId == params.triggerId
        ) {
          stopService(Intent(this, AlarmService::class.java))
        }
      }
    }
    finishAndRemoveTask()
  }
}

@Composable
fun ActiveAlarmScreen(
  progressKey: String = "",
  label: String,
  initialDifficulty: String,
  requiredCount: Int,
  useDeviceVolume: Boolean,
  volumePercent: Int,
  qrRequired: Boolean,
  antiOversleepSessionId: Long = 0L,
  antiOversleepStep: Int = -1,
  antiOversleepTotal: Int = 0,
  antiOversleepIntervalMinutes: Int = 0,
  antiOversleepStage: AntiOversleepStage = AntiOversleepStage.SECOND_SLEEP,
  thirdSleepEnabled: Boolean = false,
  thirdSleepIntervalMinutes: Int = AntiOversleepStateMachine.DEFAULT_INTERVAL_MINUTES,
  thirdSleepRepeatCount: Int = AntiOversleepStateMachine.DEFAULT_REPEAT_COUNT,
  antiOversleepV2Enabled: Boolean = false,
  antiOversleepV2InactivityMinutes: Int = AntiOversleepV2StateMachine.DEFAULT_INACTIVITY_MINUTES,
  antiOversleepV2ConfirmSeconds: Int = AntiOversleepV2StateMachine.DEFAULT_CONFIRM_SECONDS,
  antiOversleepV2MonitorMinutes: Int = AntiOversleepV2StateMachine.DEFAULT_MONITOR_MINUTES,
  antiOversleepV2SessionId: Long = 0L,
  antiOversleepV2RetriggerCount: Int = 0,
  monitorMode: ActivityMonitorMode = ActivityMonitorMode.ANTI_OVERSLEEP_V2,
  onRegisterBackAction: ((() -> Unit)?) -> Unit = {},
  onCameraPermissionRequestChanged: (Boolean) -> Unit = {},
  onUpperTouchShieldChanged: (active: Boolean, safeInteractiveTopPx: Int?) -> Unit = { _, _ -> },
  isDismissed: () -> Boolean = { false },
  onDismissAlarm: (isMathCompleted: Boolean, isQrVerified: Boolean) -> Unit
) {
  val context = LocalContext.current
  val difficulty = remember(initialDifficulty) {
    AlarmTriggerResolver.normalizeDifficulty(initialDifficulty)
  }
  val restoredProgress = remember(progressKey) {
    if (progressKey.isNotBlank()) {
      ActiveAlarmProgressStore.load(context, progressKey)
    } else {
      null
    }
  }
  var streak by rememberSaveable(progressKey) {
    mutableIntStateOf((restoredProgress?.streak ?: 0).coerceIn(0, requiredCount))
  }
  var currentProblem by remember { mutableStateOf(MathProblemGenerator.generate(difficulty)) }
  var problemToken by remember { mutableIntStateOf(0) }
  var lastAnswerAcceptedAtMs by remember { mutableLongStateOf(0L) }

  // Two-stage dismissal: solve the math streak, then scan the printed QR sheet.
  // If no QR has ever been issued (no token on this device), no printable sheet can exist,
  // so fall back to math-only instead of trapping the user in an undismissable alarm.
  val qrToken = remember(qrRequired) { QrUnlockManager.getToken(context) }
  val isQrStageRequired = qrRequired && qrToken != null
  var isMathCompleted by rememberSaveable(progressKey) {
    mutableStateOf(restoredProgress?.isMathCompleted ?: false)
  }
  var isQrVerified by rememberSaveable(progressKey) {
    mutableStateOf(restoredProgress?.isQrVerified ?: false)
  }
  var isScannerOpen by rememberSaveable(progressKey) {
    mutableStateOf(restoredProgress?.isScannerOpen ?: false)
  }
  var qrFeedbackMessage by remember { mutableStateOf<String?>(null) }
  var isCameraDenied by remember { mutableStateOf(false) }
  var quizOptionsTopPx by remember { mutableStateOf<Int?>(null) }
  var qrPromptButtonTopPx by remember { mutableStateOf<Int?>(null) }
  var dismissButtonTopPx by remember { mutableStateOf<Int?>(null) }

  val isQrStageActive = isMathCompleted && isQrStageRequired && !isQrVerified
  val isScreenCompleted = isMathCompleted && (!isQrStageRequired || isQrVerified)
  LaunchedEffect(
    isScreenCompleted,
    isQrStageActive,
    isScannerOpen,
    quizOptionsTopPx,
    qrPromptButtonTopPx,
    dismissButtonTopPx,
  ) {
    val safeTop = when {
      isScreenCompleted -> dismissButtonTopPx
      isQrStageActive && isScannerOpen -> null
      isQrStageActive -> qrPromptButtonTopPx
      else -> quizOptionsTopPx
    }
    onUpperTouchShieldChanged(true, safeTop)
  }
  DisposableEffect(Unit) {
    onDispose {
      onUpperTouchShieldChanged(false, null)
    }
  }

  fun persistProgressNow(
    nextStreak: Int = streak,
    nextMathCompleted: Boolean = isMathCompleted,
    nextQrVerified: Boolean = isQrVerified,
    nextScannerOpen: Boolean = isScannerOpen,
  ) {
    if (isDismissed() || progressKey.isBlank()) return
    ActiveAlarmProgressStore.save(
      context = context,
      progress = ActiveAlarmProgress(
        progressKey = progressKey,
        streak = nextStreak,
        isMathCompleted = nextMathCompleted,
        isQrVerified = nextQrVerified,
        isScannerOpen = nextScannerOpen,
        updatedAtMillis = System.currentTimeMillis(),
      ),
    )
  }

  LaunchedEffect(progressKey, streak, isMathCompleted, isQrVerified, isScannerOpen) {
    persistProgressNow()
  }

  DisposableEffect(progressKey) {
    onRegisterBackAction {
      // Back gesture inside the QR camera scanner closes only the scanner back to the QR prompt
      // without ever leaving the alarm screen or resetting completed math progress.
      if (isScannerOpen) {
        isScannerOpen = false
        persistProgressNow(nextScannerOpen = false)
      }
    }
    onDispose {
      onRegisterBackAction(null)
    }
  }

  val isCompleted = isMathCompleted && (!isQrStageRequired || isQrVerified)
  // Brief guard so an accidental double-tap on the final math answer cannot immediately tap
  // through to the dismiss button and jump straight to the anti-oversleep screen.
  var isDismissButtonArmed by remember { mutableStateOf(false) }
  LaunchedEffect(isCompleted) {
    if (isCompleted) {
      isDismissButtonArmed = false
      delay(450L)
      isDismissButtonArmed = true
    } else {
      isDismissButtonArmed = false
    }
  }
  val isAntiOversleepActive =
    antiOversleepSessionId > 0L && antiOversleepStep >= 0 && antiOversleepTotal > 0
  val isStageLastStep = isAntiOversleepActive && antiOversleepStep >= antiOversleepTotal
  val willEnterThirdSleep =
    isStageLastStep && antiOversleepStage == AntiOversleepStage.SECOND_SLEEP && thirdSleepEnabled
  val isFinalAntiOversleep = isStageLastStep && !willEnterThirdSleep
  val isV2Retrigger = antiOversleepV2SessionId > 0L
  val isAntiDozeSession = isV2Retrigger && monitorMode == ActivityMonitorMode.ANTI_DOZE
  val monitorAccent = if (isAntiDozeSession) IndigoDoze else TealV2
  val monitorName = monitorMode.displayName
  val willStartV2AfterDismiss = isV2Retrigger ||
    (antiOversleepV2Enabled && (!isAntiOversleepActive || isFinalAntiOversleep))
  val stageLabel = antiOversleepStage.displayName
  val nextFollowupStep = (antiOversleepStep + 1).coerceAtLeast(1)

  val cameraPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission()
  ) { granted ->
    onCameraPermissionRequestChanged(false)
    if (granted) {
      isCameraDenied = false
      isScannerOpen = true
      persistProgressNow(nextScannerOpen = true)
    } else {
      isCameraDenied = true
      qrFeedbackMessage = "カメラ権限が許可されていません"
    }
  }

  fun startQrScan() {
    var granted = ContextCompat.checkSelfPermission(
      context,
      Manifest.permission.CAMERA
    ) == PackageManager.PERMISSION_GRANTED
    if (!granted && LockTaskController.tryGrantCameraPermissionViaDeviceOwner(context)) {
      granted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.CAMERA
      ) == PackageManager.PERMISSION_GRANTED
    }
    if (granted) {
      isCameraDenied = false
      isScannerOpen = true
      persistProgressNow(nextScannerOpen = true)
    } else {
      onCameraPermissionRequestChanged(true)
      cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }
  }

  // Realtime clock
  var currentTimeString by remember { mutableStateOf("") }
  LaunchedEffect(Unit) {
    val formatter = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    while (true) {
      currentTimeString = formatter.format(Date())
      delay(1000)
    }
  }

  // Header pulse animation
  val infiniteTransition = rememberInfiniteTransition(label = "alarm_pulse")
  val pulseScale by infiniteTransition.animateFloat(
    initialValue = 0.95f,
    targetValue = 1.05f,
    animationSpec = infiniteRepeatable(
      animation = tween(600, easing = LinearEasing),
      repeatMode = RepeatMode.Reverse
    ),
    label = "pulse_scale"
  )

  fun triggerHapticError() {
    try {
      val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        manager?.defaultVibrator
      } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
      }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val effect = VibrationEffect.createOneShot(350, VibrationEffect.DEFAULT_AMPLITUDE)
        val attrs = VibrationAttributes.Builder()
          .setUsage(VibrationAttributes.USAGE_ALARM)
          .build()
        vibrator?.vibrate(effect, attrs)
      } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val effect = VibrationEffect.createOneShot(350, VibrationEffect.DEFAULT_AMPLITUDE)
        val audioAttrs = AudioAttributes.Builder()
          .setUsage(AudioAttributes.USAGE_ALARM)
          .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
          .build()
        @Suppress("DEPRECATION")
        vibrator?.vibrate(effect, audioAttrs)
      } else {
        @Suppress("DEPRECATION")
        vibrator?.vibrate(350)
      }
      // One-shot error feedback overrides AlarmService's repeating vibration on Android;
      // restore alarm vibration right after the brief error buzz finishes.
      android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
        { AlarmService.ensureVibrationRunning() },
        400L,
      )
    } catch (_: Exception) {}
  }

  Surface(
    modifier = Modifier.fillMaxSize(),
    color = Slate950
  ) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(
          Brush.verticalGradient(
            colors = listOf(
              Slate950,
              if (isCompleted) EmeraldDark.copy(alpha = 0.35f) else CrimsonAlarm.copy(alpha = 0.2f),
              Slate900
            )
          )
        )
    ) {
      if (isCompleted) {
        // Completion / Celebration Screen
        Column(
          modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp)
            .testTag("alarm_cleared_screen"),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center
        ) {
          Icon(
            imageVector = Icons.Default.CheckCircle,
            contentDescription = "Cleared",
            tint = EmeraldSuccess,
            modifier = Modifier.size(96.dp)
          )
          Spacer(modifier = Modifier.height(20.dp))
          Text(
            text = when {
              isFinalAntiOversleep -> "完全起床成功！"
              willEnterThirdSleep -> "${stageLabel} 全 $antiOversleepTotal 回 クリア！"
              isAntiOversleepActive && antiOversleepStep > 0 ->
                "${stageLabel} $antiOversleepStep / $antiOversleepTotal 回目 クリア！"
              else -> "起床成功！"
            },
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Black,
            color = Slate100,
            textAlign = TextAlign.Center
          )
          Spacer(modifier = Modifier.height(8.dp))
          Text(
            text = if (isQrStageRequired) {
              "計算難問 $requiredCount 問を連続正解し、\n印刷QRコードのスキャンも完了しました！"
            } else {
              "計算難問 $requiredCount 問を連続正解しました！\n脳が完全に覚醒しました。"
            },
            style = MaterialTheme.typography.bodyLarge,
            color = Slate400,
            textAlign = TextAlign.Center
          )
          if (isAntiOversleepActive) {
            Spacer(modifier = Modifier.height(14.dp))
            Row(
              modifier = Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(14.dp))
                .background(
                  if (isFinalAntiOversleep && !willStartV2AfterDismiss) EmeraldDark.copy(alpha = 0.35f)
                  else OrangeAccent.copy(alpha = 0.16f)
                )
                .border(
                  1.dp,
                  if (isFinalAntiOversleep && !willStartV2AfterDismiss) EmeraldSuccess.copy(alpha = 0.6f)
                  else OrangeAccent.copy(alpha = 0.6f),
                  RoundedCornerShape(14.dp)
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Icon(
                imageVector = if (isFinalAntiOversleep && !willStartV2AfterDismiss) Icons.Default.CheckCircle else Icons.Default.Lock,
                contentDescription = null,
                tint = if (isFinalAntiOversleep && !willStartV2AfterDismiss) EmeraldSuccess else OrangeAccent,
                modifier = Modifier.size(20.dp)
              )
              Spacer(modifier = Modifier.width(10.dp))
              Text(
                text = when {
                  isFinalAntiOversleep && willStartV2AfterDismiss ->
                    "${stageLabel}（全 $antiOversleepTotal 回）をクリアしました。停止すると続けて二度寝対策v2（${antiOversleepV2InactivityMinutes}分無操作で警告・監視${antiOversleepV2MonitorMinutes}分）を開始します。"
                  isFinalAntiOversleep ->
                    "${stageLabel}（全 $antiOversleepTotal 回）をすべてクリアしました。停止するとアプリロックが解除されます。"
                  willEnterThirdSleep ->
                    "停止してから ${thirdSleepIntervalMinutes} 分後に三度寝対策アラーム（1/$thirdSleepRepeatCount 回目）が開始します。最後の三度寝対策アラームを停止するまでアプリはロックされます。"
                  else ->
                    "停止してから ${antiOversleepIntervalMinutes} 分後に${stageLabel}アラーム（$nextFollowupStep/$antiOversleepTotal 回目）が再鳴動します。最後のアラームを停止するまでアプリはロックされます。"
                },
                fontSize = 12.sp,
                color = Slate200,
                lineHeight = 17.sp
              )
            }
          } else if (willStartV2AfterDismiss) {
            Spacer(modifier = Modifier.height(14.dp))
            Row(
              modifier = Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(14.dp))
                .background(monitorAccent.copy(alpha = 0.16f))
                .border(1.dp, monitorAccent.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Icon(
                imageVector = Icons.Default.Sensors,
                contentDescription = null,
                tint = monitorAccent,
                modifier = Modifier.size(20.dp)
              )
              Spacer(modifier = Modifier.width(10.dp))
              Text(
                text = if (isV2Retrigger) {
                  "停止すると${monitorName}の操作監視を再開します。${antiOversleepV2InactivityMinutes}分間、物理的な動きと画面操作がないと再度「${monitorMode.warningTitle}」警告が出ます。"
                } else {
                  "停止すると二度寝対策v2（監視${antiOversleepV2MonitorMinutes}分間）を開始します。${antiOversleepV2InactivityMinutes}分間、物理的な動きと画面操作がないとロック画面越しに警告します。"
                },
                fontSize = 12.sp,
                color = Slate200,
                lineHeight = 17.sp
              )
            }
          }
          Spacer(modifier = Modifier.height(32.dp))
          Button(
            onClick = { onDismissAlarm(isMathCompleted, isQrVerified) },
            enabled = isDismissButtonArmed,
            modifier = Modifier
              .fillMaxWidth(0.85f)
              .height(56.dp)
              .onGloballyPositioned { coords ->
                dismissButtonTopPx = coords.positionInWindow().y.toInt()
              }
              .testTag("confirm_dismiss_button"),
            colors = ButtonDefaults.buttonColors(
              containerColor = EmeraldSuccess,
              contentColor = Slate950
            ),
            shape = RoundedCornerShape(16.dp)
          ) {
            Text(
              text = when {
                isV2Retrigger -> "停止して${monitorName}を再開"
                isFinalAntiOversleep && willStartV2AfterDismiss -> "停止して二度寝対策v2を開始"
                isFinalAntiOversleep -> "停止してアプリロックを解除"
                willEnterThirdSleep -> "停止して三度寝対策（${thirdSleepIntervalMinutes}分後）を待機"
                isAntiOversleepActive -> "停止して次回（${antiOversleepIntervalMinutes}分後）を待機"
                willStartV2AfterDismiss -> "停止して二度寝対策v2を開始"
                else -> "アラームを停止して完了"
              },
              fontSize = 16.sp,
              fontWeight = FontWeight.Bold
            )
          }
        }
      } else if (isMathCompleted) {
        // 2nd stage: scan the printed wake-up QR code.
        Column(
          modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp),
          horizontalAlignment = Alignment.CenterHorizontally
        ) {
          if (isScannerOpen) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Slate900)
                .border(1.dp, SkyInfo.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Icon(
                imageVector = Icons.Default.QrCode2,
                contentDescription = null,
                tint = SkyInfo,
                modifier = Modifier.size(22.dp)
              )
              Spacer(modifier = Modifier.width(10.dp))
              Column {
                Text(
                  text = "印刷QRコードをスキャン",
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold,
                  color = Slate100
                )
                Text(
                  text = "QRコードを枠内に映してください",
                  style = MaterialTheme.typography.bodySmall,
                  color = Slate400
                )
              }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Box(
              modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(20.dp))
                .background(Color.Black)
            ) {
              QrScannerView(
                modifier = Modifier.fillMaxSize(),
                onQrDetected = { scanned ->
                  if (isQrVerified || isDismissed()) return@QrScannerView
                  if (QrUnlockPayload.isValid(scanned, qrToken)) {
                    isQrVerified = true
                    isScannerOpen = false
                    qrFeedbackMessage = null
                    persistProgressNow(
                      nextMathCompleted = true,
                      nextQrVerified = true,
                      nextScannerOpen = false,
                    )
                  } else {
                    qrFeedbackMessage = "このQRコードはMathWakeの起床QRではありません"
                  }
                }
              )
            }

            Spacer(modifier = Modifier.height(10.dp))

            qrFeedbackMessage?.let { message ->
              Text(
                text = message,
                fontSize = 12.sp,
                color = CrimsonAlarm,
                textAlign = TextAlign.Center,
                modifier = Modifier
                  .fillMaxWidth()
                  .padding(bottom = 6.dp)
              )
            }

            OutlinedButton(
              onClick = {
                isScannerOpen = false
                persistProgressNow(nextScannerOpen = false)
              },
              modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
              shape = RoundedCornerShape(14.dp),
              border = androidx.compose.foundation.BorderStroke(1.dp, Slate700),
              colors = ButtonDefaults.outlinedButtonColors(contentColor = Slate200)
            ) {
              Text("スキャンをやめる", fontSize = 13.sp)
            }
          } else {
            Spacer(modifier = Modifier.weight(1f))

            Box(
              modifier = Modifier
                .size(96.dp)
                .clip(CircleShape)
                .background(SkyInfo.copy(alpha = 0.18f)),
              contentAlignment = Alignment.Center
            ) {
              Icon(
                imageVector = Icons.Default.QrCode2,
                contentDescription = "QRコード解除",
                tint = SkyInfo,
                modifier = Modifier.size(54.dp)
              )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
              text = "あと1ステップ：QRコード",
              style = MaterialTheme.typography.headlineSmall,
              fontWeight = FontWeight.Black,
              color = Slate100,
              textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
              text = "計算クリア！\n印刷したQRコードをスキャンすると解除できます。\nベッドから離れてスキャンしてください。",
              style = MaterialTheme.typography.bodyMedium,
              color = Slate400,
              textAlign = TextAlign.Center,
              lineHeight = 20.sp
            )

            Spacer(modifier = Modifier.height(24.dp))

            Button(
              onClick = { startQrScan() },
              modifier = Modifier
                .fillMaxWidth(0.92f)
                .height(56.dp)
                .onGloballyPositioned { coords ->
                  qrPromptButtonTopPx = coords.positionInWindow().y.toInt()
                }
                .testTag("start_qr_scan_button"),
              colors = ButtonDefaults.buttonColors(
                containerColor = SkyInfo,
                contentColor = Slate950
              ),
              shape = RoundedCornerShape(16.dp)
            ) {
              Icon(
                imageVector = Icons.Default.CameraAlt,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = "カメラでQRをスキャン",
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
              )
            }

            qrFeedbackMessage?.let { message ->
              Spacer(modifier = Modifier.height(10.dp))
              Text(
                text = message,
                fontSize = 12.sp,
                color = CrimsonAlarm,
                textAlign = TextAlign.Center
              )
            }

            if (isCameraDenied) {
              Spacer(modifier = Modifier.height(8.dp))
              Text(
                text = "カメラ権限がないと解除できません。\nMathWake のカメラ権限を許可してから、もう一度お試しください。",
                fontSize = 11.sp,
                color = Slate400,
                textAlign = TextAlign.Center,
                lineHeight = 15.sp
              )
            }

            Spacer(modifier = Modifier.height(24.dp))

            Text(
              text = "※ このアラームはQRスキャンなしでは停止できません。",
              fontSize = 11.sp,
              color = Slate400,
              textAlign = TextAlign.Center,
              modifier = Modifier.padding(bottom = 6.dp)
            )
          }
        }
      } else {
        // Active Quiz & Lockdown Content
        Column(
          modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp),
          horizontalAlignment = Alignment.CenterHorizontally
        ) {
          // 1. Alarm Ringing Header
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(16.dp))
              .background(Slate900)
              .border(1.dp, CrimsonAlarm.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
              .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Box(
                modifier = Modifier
                  .size(38.dp)
                  .scale(pulseScale)
                  .clip(CircleShape)
                  .background(CrimsonAlarm),
                contentAlignment = Alignment.Center
              ) {
                Icon(
                  imageVector = Icons.Default.Alarm,
                  contentDescription = "Alarm Ringing",
                  tint = Color.White,
                  modifier = Modifier.size(22.dp)
                )
              }
              Spacer(modifier = Modifier.width(10.dp))
              Column {
                Text(
                  text = label.ifBlank { "目覚ましアラーム" },
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold,
                  color = Slate100
                )
                Text(
                  text = if (useDeviceVolume) "デバイス音量を使用" else "音量ロック中 ($volumePercent%)",
                  style = MaterialTheme.typography.bodySmall,
                  color = Slate400
                )
              }
            }
            Text(
              text = currentTimeString,
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
              color = AmberPrimary,
              fontFamily = FontFamily.Monospace
            )
          }

          if (isAntiOversleepActive) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(OrangeAccent.copy(alpha = 0.16f))
                .border(1.dp, OrangeAccent.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = OrangeAccent,
                modifier = Modifier.size(16.dp)
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = if (antiOversleepStep == 0) {
                  if (thirdSleepEnabled) {
                    "二度寝対策ON：停止の${antiOversleepIntervalMinutes}分後から再鳴動（全${antiOversleepTotal}回）＋三度寝対策（${thirdSleepIntervalMinutes}分後×${thirdSleepRepeatCount}回）"
                  } else {
                    "二度寝対策ON：停止の${antiOversleepIntervalMinutes}分後から再鳴動（全${antiOversleepTotal}回）・アプリロック中"
                  }
                } else {
                  "${stageLabel} ${antiOversleepStep}/${antiOversleepTotal} 回目（全回完了までアプリロック中）"
                },
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = OrangeAccent
              )
            }
          } else if (isV2Retrigger || antiOversleepV2Enabled) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(monitorAccent.copy(alpha = 0.16f))
                .border(1.dp, monitorAccent.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Icon(
                imageVector = Icons.Default.Sensors,
                contentDescription = null,
                tint = monitorAccent,
                modifier = Modifier.size(16.dp)
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = if (isV2Retrigger) {
                  "${monitorName}：${monitorMode.retriggerReasonShort}（${antiOversleepV2RetriggerCount.coerceAtLeast(1)}回目）"
                } else {
                  "二度寝対策v2 ON：停止後に${antiOversleepV2MonitorMinutes}分間、物理＋画面操作を監視（${antiOversleepV2InactivityMinutes}分無操作で警告）"
                },
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = monitorAccent
              )
            }
          }

          Spacer(modifier = Modifier.height(12.dp))

          // 2. Progress / Streak
          Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
          ) {
            Text(
              text = "解答ストリーク: $streak / $requiredCount",
              style = MaterialTheme.typography.titleMedium,
              fontWeight = FontWeight.Bold,
              color = AmberPrimary
            )
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
              progress = { streak.toFloat() / requiredCount.toFloat() },
              modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
              color = AmberPrimary,
              trackColor = Slate800
            )
          }

          Spacer(modifier = Modifier.height(12.dp))

          // 3. Math Problem
          Card(
            modifier = Modifier
              .fillMaxWidth()
              .testTag("math_problem_card"),
            colors = CardDefaults.cardColors(containerColor = Slate900),
            shape = RoundedCornerShape(20.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Slate700)
          ) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
              horizontalAlignment = Alignment.CenterHorizontally
            ) {
              Text(
                text = currentProblem.questionText,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = Slate100,
                textAlign = TextAlign.Center,
                fontFamily = FontFamily.Monospace
              )
              Spacer(modifier = Modifier.height(8.dp))
              Text(
                text = "難易度: ${MathProblemGenerator.getDifficultyLabel(difficulty)} (${difficulty.uppercase()})",
                style = MaterialTheme.typography.bodySmall,
                color = Slate400
              )
            }
          }

          Spacer(modifier = Modifier.weight(1f))

          // 4. Options Grid
          val activeProblem = currentProblem
          val activeProblemToken = problemToken
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .onGloballyPositioned { coords ->
                quizOptionsTopPx = coords.positionInWindow().y.toInt()
              },
            verticalArrangement = Arrangement.spacedBy(10.dp)
          ) {
            activeProblem.options.chunked(2).forEach { rowOptions ->
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
              ) {
                rowOptions.forEach { option ->
                  QuizOptionCard(
                    modifier = Modifier.weight(1f),
                    value = option,
                    onClick = {
                      val nowMs = SystemClock.uptimeMillis()
                      if (
                        !MathAnswerTapGuard.shouldAcceptTap(
                          isMathCompleted = isMathCompleted,
                          tappedProblemToken = activeProblemToken,
                          currentProblemToken = problemToken,
                          lastAcceptedAtMillis = lastAnswerAcceptedAtMs,
                          nowMillis = nowMs,
                        )
                      ) {
                        return@QuizOptionCard
                      }
                      lastAnswerAcceptedAtMs = nowMs
                      problemToken += 1
                      if (option == activeProblem.correctAnswer) {
                        val nextStreak = streak + 1
                        streak = nextStreak
                        if (nextStreak >= requiredCount) {
                          isMathCompleted = true
                          persistProgressNow(
                            nextStreak = nextStreak,
                            nextMathCompleted = true,
                          )
                        } else {
                          currentProblem = MathProblemGenerator.generate(difficulty)
                          persistProgressNow(nextStreak = nextStreak)
                        }
                      } else {
                        // INCORRECT: reset streak while keeping the configured difficulty.
                        triggerHapticError()
                        streak = 0
                        currentProblem = MathProblemGenerator.generate(difficulty)
                        persistProgressNow(nextStreak = 0)
                      }
                    }
                  )
                }
              }
            }
          }

          Spacer(modifier = Modifier.height(14.dp))

          Text(
            text = if (isQrStageRequired) {
              "※誤答するとカウントが0にリセットされます。\n※全問正解のあと、印刷したQRコードのスキャンが必要です。"
            } else {
              "※誤答するとカウントが0にリセットされます。"
            },
            fontSize = 11.sp,
            color = Slate400,
            textAlign = TextAlign.Center,
            lineHeight = 15.sp,
            modifier = Modifier.padding(bottom = 6.dp)
          )
        }
      }

      // Top status bar pull-down shield: intercepts swipe gestures from top edge
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(72.dp)
          .align(Alignment.TopCenter)
          .pointerInput(Unit) {
            awaitPointerEventScope {
              while (true) {
                val event = awaitPointerEvent()
                event.changes.forEach { it.consume() }
                try {
                  val statusBarService = context.getSystemService("statusbar")
                  val statusBarManager = Class.forName("android.app.StatusBarManager")
                  val collapseMethod = statusBarManager.getMethod("collapsePanels")
                  collapseMethod.invoke(statusBarService)
                } catch (_: Exception) {}
              }
            }
          }
      )
    }
  }
}

@Composable
fun QuizOptionCard(
  modifier: Modifier = Modifier,
  value: Int,
  onClick: () -> Unit
) {
  Box(
    modifier = modifier
      .heightIn(min = 64.dp)
      .clip(RoundedCornerShape(16.dp))
      .background(Slate900)
      .border(1.5.dp, Slate700, RoundedCornerShape(16.dp))
      .clickable { onClick() },
    contentAlignment = Alignment.Center
  ) {
    Text(
      text = value.toString(),
      fontSize = if (value.toString().length > 4) 22.sp else 26.sp,
      fontWeight = FontWeight.ExtraBold,
      fontFamily = FontFamily.Monospace,
      color = AmberPrimary
    )
  }
}
