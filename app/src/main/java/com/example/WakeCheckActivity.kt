package com.example

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.alarm.AlarmScheduler
import com.example.alarm.AlarmService
import com.example.alarm.AlarmTriggerResolver
import com.example.alarm.LockTaskController
import com.example.ui.theme.AmberPrimary
import com.example.ui.theme.CrimsonAlarm
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoDark
import com.example.ui.theme.IndigoDoze
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.Slate100
import com.example.ui.theme.Slate200
import com.example.ui.theme.Slate400
import com.example.ui.theme.Slate800
import com.example.ui.theme.Slate900
import com.example.ui.theme.Slate950
import com.example.ui.theme.TealDark
import com.example.ui.theme.TealV2
import com.example.util.ActivityMonitorMode
import com.example.util.AntiOversleepManager
import com.example.util.AntiOversleepV2Manager
import com.example.util.AntiOversleepV2Phase
import com.example.util.AntiOversleepV2StateMachine
import com.example.util.WakeCheckOverlayController
import kotlinx.coroutines.delay

/**
 * Lock-screen overlay Activity shown by Anti-Oversleep v2 when neither physical movement nor
 * software operation has occurred for the configured inactivity duration.
 *
 * Displays "起きてますか？" over the lock screen after a single "ブーブー" vibration burst.
 * If the user does not tap the confirmation button before the deadline expires, the full alarm
 * re-triggers automatically.
 */
class WakeCheckActivity : ComponentActivity() {

  companion object {
    const val EXTRA_SESSION_ID = "extra_v2_wake_check_session_id"
    const val EXTRA_DEADLINE_AT_MILLIS = "extra_v2_wake_check_deadline_at"
    const val EXTRA_CONFIRM_SECONDS = "extra_v2_wake_check_confirm_seconds"
    const val EXTRA_INACTIVITY_MINUTES = "extra_v2_wake_check_inactivity_minutes"
    const val EXTRA_IS_TEST = "extra_v2_wake_check_is_test"
    const val EXTRA_TRIGGER_VIBRATION = "extra_v2_wake_check_trigger_vibration"
  }

  private data class WakeCheckParams(
    val sessionId: Long,
    val deadlineAtMillis: Long,
    val confirmSeconds: Int,
    val inactivityMinutes: Int,
    val isTest: Boolean,
    val alarmId: Long,
    val label: String,
    val difficulty: String,
    val requiredCount: Int,
    val useDeviceVolume: Boolean,
    val volumePercent: Int,
    val vibrate: Boolean,
    val qrRequired: Boolean,
    val mode: ActivityMonitorMode,
  )

  private var paramsState by mutableStateOf<WakeCheckParams?>(null)
  private var hasResolved: Boolean = false

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    configureShowOverLockScreen()
    WakeCheckOverlayController.dismiss(this)

    applyIncomingIntent(intent)

    setContent {
      MyApplicationTheme {
        // Prevent accidental Back dismissal so the check must be explicitly confirmed.
        BackHandler(enabled = true) {}

        val params = paramsState ?: return@MyApplicationTheme
        WakeCheckScreen(
          sessionId = params.sessionId,
          label = params.label,
          inactivityMinutes = params.inactivityMinutes,
          confirmSeconds = params.confirmSeconds,
          deadlineAtMillis = params.deadlineAtMillis,
          isTest = params.isTest,
          mode = params.mode,
          onConfirmAwake = { handleConfirmed(params) },
          onDeadlineExpired = { handleExpired(params) },
          onSessionNoLongerPending = { handleSessionNoLongerPending() },
        )
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    hasResolved = false
    WakeCheckOverlayController.dismiss(this)
    applyIncomingIntent(intent)
    if (paramsState?.isTest == false) {
      LockTaskController.enter(this)
    }
  }

  override fun onResume() {
    super.onResume()
    WakeCheckOverlayController.dismiss(this)
    val params = paramsState
    if (params != null && !params.isTest) {
      val active = AntiOversleepV2Manager.getActiveSession(this)
      if (
        active == null ||
        active.sessionId != params.sessionId ||
        active.phase != AntiOversleepV2Phase.WAKE_CHECK_PENDING
      ) {
        handleSessionNoLongerPending()
        return
      }
      // For real (non-test) wake checks, enter Device Owner lock task mode so the OS disables
      // the power menu while the user is being asked to confirm they are awake.
      LockTaskController.enter(this)
    }
  }

  override fun onWindowFocusChanged(hasFocus: Boolean) {
    super.onWindowFocusChanged(hasFocus)
    if (hasFocus && !hasResolved && paramsState?.isTest == false) {
      LockTaskController.enter(this)
    }
  }

  override fun onDestroy() {
    val isTest = paramsState?.isTest == true
    if (isTest && isFinishing && !hasResolved) {
      AntiOversleepV2Manager.cancelWakeCheckNotification(this)
    }
    if ((isFinishing || hasResolved) && !isAnyAlarmRingingOrStarting()) {
      LockTaskController.exit(this)
    }
    super.onDestroy()
  }

  private fun isAnyAlarmRingingOrStarting(): Boolean {
    return AlarmService.isStartingOrActive() || AntiOversleepV2Manager.isRingingFast(this)
  }

  private fun handleSessionNoLongerPending() {
    if (hasResolved) return
    hasResolved = true
    if (!isAnyAlarmRingingOrStarting()) {
      LockTaskController.exit(this)
    }
    finishAndRemoveTask()
  }

  private fun applyIncomingIntent(source: Intent) {
    val confirmSeconds = AntiOversleepV2StateMachine.clampConfirmSeconds(
      source.getIntExtra(EXTRA_CONFIRM_SECONDS, AntiOversleepV2StateMachine.DEFAULT_CONFIRM_SECONDS)
    )
    val defaultDeadline = System.currentTimeMillis() + confirmSeconds * 1_000L
    val deadline = source.getLongExtra(EXTRA_DEADLINE_AT_MILLIS, defaultDeadline)
      .let { if (it <= 0L) defaultDeadline else it }

    val parsed = WakeCheckParams(
      sessionId = source.getLongExtra(EXTRA_SESSION_ID, 0L),
      deadlineAtMillis = deadline,
      confirmSeconds = confirmSeconds,
      inactivityMinutes = AntiOversleepV2StateMachine.clampInactivityMinutes(
        source.getIntExtra(
          EXTRA_INACTIVITY_MINUTES,
          AntiOversleepV2StateMachine.DEFAULT_INACTIVITY_MINUTES
        )
      ),
      isTest = source.getBooleanExtra(EXTRA_IS_TEST, false),
      alarmId = source.getLongExtra(AlarmScheduler.EXTRA_ALARM_ID, -1L),
      label = source.getStringExtra(AlarmScheduler.EXTRA_ALARM_LABEL) ?: "アラーム",
      difficulty = AlarmTriggerResolver.normalizeDifficulty(
        source.getStringExtra(AlarmScheduler.EXTRA_DIFFICULTY)
      ),
      requiredCount = source.getIntExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, 3).coerceAtLeast(1),
      useDeviceVolume = source.getBooleanExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, false),
      volumePercent = source.getIntExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, 85),
      vibrate = source.getBooleanExtra(AlarmScheduler.EXTRA_VIBRATE, true),
      qrRequired = source.getBooleanExtra(AlarmScheduler.EXTRA_QR_REQUIRED, false),
      mode = ActivityMonitorMode.fromName(source.getStringExtra(AlarmScheduler.EXTRA_MONITOR_MODE)),
    )
    paramsState = parsed

    if (source.getBooleanExtra(EXTRA_TRIGGER_VIBRATION, false)) {
      AntiOversleepV2Manager.triggerSingleBuzzVibration(this)
      AntiOversleepV2Manager.playGentleHeadphoneAlertSoundIfConnected(this)
    }
  }

  private fun configureShowOverLockScreen() {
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
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
  }

  private fun handleConfirmed(params: WakeCheckParams) {
    if (hasResolved) return
    hasResolved = true

    if (params.isTest) {
      AntiOversleepV2Manager.cancelWakeCheckNotification(this)
      Toast.makeText(this, params.mode.testCompleteToast, Toast.LENGTH_SHORT).show()
      if (!isAnyAlarmRingingOrStarting()) {
        LockTaskController.exit(this)
      }
    } else {
      when (AntiOversleepV2Manager.confirmAwakeDetailed(this, params.sessionId)) {
        is AntiOversleepV2Manager.WakeCheckConfirmResult.Confirmed -> {
          Toast.makeText(this, params.mode.confirmedToast, Toast.LENGTH_SHORT).show()
          if (!isAnyAlarmRingingOrStarting()) {
            LockTaskController.exit(this)
          }
        }
        AntiOversleepV2Manager.WakeCheckConfirmResult.Completed -> {
          Toast.makeText(this, params.mode.completedToast, Toast.LENGTH_SHORT).show()
          if (!isAnyAlarmRingingOrStarting()) {
            LockTaskController.exit(this)
          }
        }
        AntiOversleepV2Manager.WakeCheckConfirmResult.AlreadyExpiredOrInactive -> {
          // Re-alarm already started or session ended elsewhere; never exit LockTask while
          // ActiveAlarmActivity is ringing.
          if (!isAnyAlarmRingingOrStarting()) {
            LockTaskController.exit(this)
          }
        }
      }
    }
    finishAndRemoveTask()
  }

  private fun handleExpired(params: WakeCheckParams) {
    if (hasResolved) return
    hasResolved = true

    if (params.isTest) {
      if (!isAnyAlarmRingingOrStarting()) {
        LockTaskController.exit(this)
      }
      AntiOversleepV2Manager.cancelWakeCheckNotification(this)
      launchTestReAlarm(params)
    } else {
      // Keep Device Owner Lock Task Mode intact while handing directly off to ActiveAlarmActivity
      // so a paused WakeCheckActivity countdown can never drop kiosk mode on the ringing alarm.
      AntiOversleepV2Manager.triggerReAlarmNow(this, params.sessionId)
      if (!isAnyAlarmRingingOrStarting()) {
        LockTaskController.exit(this)
      }
    }
    finishAndRemoveTask()
  }

  private fun launchTestReAlarm(params: WakeCheckParams) {
    if (
      AlarmService.isStartingOrActive() ||
      AntiOversleepManager.isLocked(this) ||
      AntiOversleepV2Manager.isActive(this)
    ) {
      return
    }
    val triggerId = AlarmScheduler.nextTriggerId()
    AlarmService.markStartRequested(
      triggerId = triggerId,
      alarmId = AlarmScheduler.LOCK_SCREEN_TEST_ALARM_ID,
      qrRequired = params.qrRequired,
      isTestAlarm = true,
    )
    val serviceIntent = Intent(this, AlarmService::class.java).apply {
      action = AlarmService.ACTION_START_ALARM
      putExtra(AlarmScheduler.EXTRA_TRIGGER_ID, triggerId)
      putExtra(AlarmScheduler.EXTRA_ALARM_ID, AlarmScheduler.LOCK_SCREEN_TEST_ALARM_ID)
      putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, "${params.label} (${params.mode.alarmLabelSuffix})")
      putExtra(AlarmScheduler.EXTRA_DIFFICULTY, params.difficulty)
      putExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, params.requiredCount)
      putExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, params.useDeviceVolume)
      putExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, params.volumePercent)
      putExtra(AlarmScheduler.EXTRA_VIBRATE, params.vibrate)
      putExtra(AlarmScheduler.EXTRA_QR_REQUIRED, params.qrRequired)
      putExtra(AlarmScheduler.EXTRA_MONITOR_MODE, params.mode.name)
      putExtra(AlarmScheduler.EXTRA_IS_TEST_ALARM, true)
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

    val activityIntent = Intent(this, ActiveAlarmActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or
        Intent.FLAG_ACTIVITY_CLEAR_TOP or
        Intent.FLAG_ACTIVITY_SINGLE_TOP
      putExtra(AlarmScheduler.EXTRA_TRIGGER_ID, triggerId)
      putExtra(AlarmScheduler.EXTRA_IS_FOCUS_RECLAIM, false)
      putExtra(AlarmScheduler.EXTRA_ALARM_ID, AlarmScheduler.LOCK_SCREEN_TEST_ALARM_ID)
      putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, "${params.label} (${params.mode.alarmLabelSuffix})")
      putExtra(AlarmScheduler.EXTRA_DIFFICULTY, params.difficulty)
      putExtra(AlarmScheduler.EXTRA_REQUIRED_COUNT, params.requiredCount)
      putExtra(AlarmScheduler.EXTRA_USE_DEVICE_VOLUME, params.useDeviceVolume)
      putExtra(AlarmScheduler.EXTRA_VOLUME_PERCENT, params.volumePercent)
      putExtra(AlarmScheduler.EXTRA_VIBRATE, params.vibrate)
      putExtra(AlarmScheduler.EXTRA_QR_REQUIRED, params.qrRequired)
      putExtra(AlarmScheduler.EXTRA_MONITOR_MODE, params.mode.name)
      putExtra(AlarmScheduler.EXTRA_IS_TEST_ALARM, true)
    }
    try {
      startActivity(activityIntent)
    } catch (_: Exception) {
    }
  }
}

@Composable
private fun WakeCheckScreen(
  sessionId: Long,
  label: String,
  inactivityMinutes: Int,
  confirmSeconds: Int,
  deadlineAtMillis: Long,
  isTest: Boolean,
  mode: ActivityMonitorMode = ActivityMonitorMode.ANTI_OVERSLEEP_V2,
  onConfirmAwake: () -> Unit,
  onDeadlineExpired: () -> Unit,
  onSessionNoLongerPending: () -> Unit,
) {
  val context = androidx.compose.ui.platform.LocalContext.current
  val isAntiDoze = mode == ActivityMonitorMode.ANTI_DOZE
  val primaryAccent = if (isAntiDoze) IndigoDoze else TealV2
  val bgAccent = if (isAntiDoze) IndigoDark else TealDark
  var nowMillis by remember(deadlineAtMillis) { mutableLongStateOf(System.currentTimeMillis()) }

  LaunchedEffect(deadlineAtMillis, sessionId, isTest) {
    var pollCount = 0
    while (true) {
      val now = System.currentTimeMillis()
      nowMillis = now
      if (!isTest && pollCount % 5 == 0) {
        val active = AntiOversleepV2Manager.getActiveSession(context)
        if (
          active == null ||
          active.sessionId != sessionId ||
          active.phase != AntiOversleepV2Phase.WAKE_CHECK_PENDING
        ) {
          onSessionNoLongerPending()
          break
        }
      }
      if (now >= deadlineAtMillis) {
        onDeadlineExpired()
        break
      }
      pollCount++
      delay(100L)
    }
  }

  val totalMs = (confirmSeconds * 1_000L).coerceAtLeast(1_000L)
  val remainingMs = (deadlineAtMillis - nowMillis).coerceAtLeast(0L)
  val remainingSeconds = ((remainingMs + 999L) / 1_000L).toInt().coerceAtLeast(0)
  val progress = (remainingMs.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
  val isUrgent = remainingSeconds <= 10

  val ringColor by animateColorAsState(
    targetValue = when {
      remainingSeconds <= 10 -> CrimsonAlarm
      remainingSeconds <= confirmSeconds / 2 -> AmberPrimary
      else -> primaryAccent
    },
    label = "wake_check_ring_color",
  )

  val infiniteTransition = rememberInfiniteTransition(label = "wake_check_pulse")
  val pulseScale by infiniteTransition.animateFloat(
    initialValue = 0.97f,
    targetValue = 1.04f,
    animationSpec = infiniteRepeatable(
      animation = tween(durationMillis = if (isUrgent) 450 else 900, easing = LinearEasing),
      repeatMode = RepeatMode.Reverse,
    ),
    label = "wake_check_pulse_scale",
  )

  Surface(
    modifier = Modifier
      .fillMaxSize()
      .testTag("wake_check_screen"),
    color = Slate950,
  ) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(
          Brush.verticalGradient(
            colors = listOf(
              Slate950,
              if (isUrgent) CrimsonAlarm.copy(alpha = 0.28f) else bgAccent.copy(alpha = 0.35f),
              Slate900,
            )
          )
        ),
      contentAlignment = Alignment.Center,
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .widthIn(max = 560.dp)
          .systemBarsPadding()
          .padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
      ) {
        // Top Status Pill
        Row(
          modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Slate900.copy(alpha = 0.9f))
            .border(1.dp, ringColor.copy(alpha = 0.6f), RoundedCornerShape(50))
            .padding(horizontal = 16.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = if (isAntiDoze) Icons.Default.Bedtime else Icons.Default.Sensors,
            contentDescription = null,
            tint = ringColor,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(8.dp))
          Text(
            text = if (isTest) mode.testBadge else mode.warningBadge,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = Slate100,
          )
        }

        // Centerpiece Countdown Gauge + Headline
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Box(
            modifier = Modifier
              .size(216.dp)
              .scale(if (isUrgent) pulseScale else 1f),
            contentAlignment = Alignment.Center,
          ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
              val strokeWidth = 14.dp.toPx()
              drawArc(
                color = Slate800,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
              )
              drawArc(
                color = ringColor,
                startAngle = -90f,
                sweepAngle = 360f * progress,
                useCenter = false,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
              )
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                  imageVector = Icons.Default.Vibration,
                  contentDescription = null,
                  tint = ringColor,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                  text = "再鳴動まで",
                  fontSize = 12.sp,
                  fontWeight = FontWeight.SemiBold,
                  color = Slate400,
                )
              }
              Spacer(modifier = Modifier.height(4.dp))
              Text(
                text = "${remainingSeconds}",
                fontSize = 62.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                color = Slate100,
                modifier = Modifier.testTag("wake_check_countdown"),
              )
              Text(
                text = "秒",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = ringColor,
              )
            }
          }

          Spacer(modifier = Modifier.height(28.dp))

          Text(
            text = mode.warningTitle,
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Black,
            fontSize = if (isAntiDoze) 28.sp else 36.sp,
            color = Slate100,
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag("wake_check_title"),
          )

          Spacer(modifier = Modifier.height(12.dp))

          Text(
            text = mode.warningBody,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = Slate200,
            textAlign = TextAlign.Center,
            lineHeight = 22.sp,
          )

          Spacer(modifier = Modifier.height(8.dp))

          Text(
            text = if (isTest) {
              "（確認テスト）強いバイブレーションと、イヤホン接続時は優しいアラート音でお知らせします。"
            } else {
              "${inactivityMinutes}分間、スマホの物理的な動きと画面操作の両方が検知されませんでした。"
            },
            fontSize = 13.sp,
            color = Slate400,
            textAlign = TextAlign.Center,
            lineHeight = 19.sp,
          )
        }

        // Bottom Primary Confirmation CTA
        Column(
          modifier = Modifier.fillMaxWidth(),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Button(
            onClick = onConfirmAwake,
            modifier = Modifier
              .fillMaxWidth()
              .height(68.dp)
              .testTag("wake_check_confirm_button"),
            shape = RoundedCornerShape(20.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = EmeraldSuccess,
              contentColor = Slate950,
            ),
          ) {
            Icon(
              imageVector = Icons.Default.CheckCircle,
              contentDescription = null,
              modifier = Modifier.size(26.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
              text = mode.confirmButtonLabel,
              fontSize = 20.sp,
              fontWeight = FontWeight.Black,
            )
          }

          Spacer(modifier = Modifier.height(14.dp))

          Text(
            text = "対象アラーム: ${label.ifBlank { "アラーム" }}",
            fontSize = 12.sp,
            color = Slate400,
            textAlign = TextAlign.Center,
          )
        }
      }
    }
  }
}
