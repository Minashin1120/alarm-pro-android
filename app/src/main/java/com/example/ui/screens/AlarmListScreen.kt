package com.example.ui.screens

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AlarmOff
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.model.AlarmEntity
import com.example.ui.theme.AmberPrimary
import com.example.ui.theme.CrimsonAlarm
import com.example.ui.theme.CrimsonDark
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoDoze
import com.example.ui.theme.OrangeAccent
import com.example.ui.theme.SkyInfo
import com.example.ui.theme.Slate100
import com.example.ui.theme.Slate200
import com.example.ui.theme.Slate400
import com.example.ui.theme.Slate600
import com.example.ui.theme.Slate700
import com.example.ui.theme.Slate800
import com.example.ui.theme.Slate900
import com.example.ui.theme.Slate950
import com.example.ui.theme.TealV2
import com.example.util.ActivityMonitorMode
import com.example.util.CameraPermission
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlarmListScreen(
  alarms: List<AlarmEntity>,
  permissionStatus: com.example.util.LockdownPermissionStatus,
  onOpenLockdownSetup: () -> Unit,
  onOpenQrSetup: () -> Unit,
  onAddAlarmClick: () -> Unit,
  onAddAntiDozeClick: () -> Unit = {},
  onEditAlarmClick: (AlarmEntity) -> Unit,
  onToggleAlarm: (AlarmEntity, Boolean) -> Unit,
  onDeleteAlarm: (AlarmEntity) -> Unit,
  onRestoreAlarm: (AlarmEntity) -> Unit = {},
  onTestAlarmClick: (Context, AlarmEntity) -> Unit,
  onTestLockScreenAlarmClick: (Context, AlarmEntity) -> Unit = { _, _ -> },
  onTestV2WakeCheckClick: (Context, AlarmEntity) -> Unit = { _, _ -> },
  onStartAntiDozeNowClick: (Context, AlarmEntity) -> Unit = { _, _ -> },
  onPracticeClick: () -> Unit
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val snackbarHostState = remember { SnackbarHostState() }
  val coroutineScope = rememberCoroutineScope()
  val fullyLocked = permissionStatus.isFullLockdownGranted
  val fallbackReady = permissionStatus.allCriticalGranted
  var selectedTab by rememberSaveable { mutableStateOf(0) } // 0 = Alarms, 1 = Anti-Doze
  val isAntiDozeTab = selectedTab == 1
  val regularAlarms = remember(alarms) { alarms.filter { !it.isAntiDoze } }
  val antiDozeAlarms = remember(alarms) { alarms.filter { it.isAntiDoze } }
  val visibleAlarms = if (isAntiDozeTab) antiDozeAlarms else regularAlarms
  // Safety net: a QR alarm cannot be dismissed if the camera permission was revoked later.
  var isCameraGranted by remember { mutableStateOf(CameraPermission.isGranted(context)) }
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        isCameraGranted = CameraPermission.isGranted(context)
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }
  val hasQrAlarm = alarms.any { it.qrRequired }
  val needsCameraPermission = hasQrAlarm && !isCameraGranted
  val qrAccent = if (needsCameraPermission) CrimsonAlarm else SkyInfo
  var alarmToDelete by remember { mutableStateOf<AlarmEntity?>(null) }
  var testAlarmTarget by remember { mutableStateOf<AlarmEntity?>(null) }

  fun deleteWithUndo(alarm: AlarmEntity) {
    val itemKind = if (alarm.isAntiDoze) "寝落ち対策" else "アラーム"
    val itemTitle = if (alarm.isAntiDoze) alarm.label else "${alarm.formattedTime} の${itemKind}"
    onDeleteAlarm(alarm)
    coroutineScope.launch {
      snackbarHostState.currentSnackbarData?.dismiss()
      val result = snackbarHostState.showSnackbar(
        message = "${itemTitle}を削除しました",
        actionLabel = "元に戻す",
        duration = SnackbarDuration.Short
      )
      if (result == SnackbarResult.ActionPerformed) {
        onRestoreAlarm(alarm)
      }
    }
  }

  Scaffold(
    snackbarHost = {
      SnackbarHost(hostState = snackbarHostState) { data ->
        Snackbar(
          snackbarData = data,
          containerColor = Slate800,
          contentColor = Slate100,
          actionColor = AmberPrimary,
          shape = RoundedCornerShape(14.dp)
        )
      }
    },
    topBar = {
      TopAppBar(
        title = {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
              modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(AmberPrimary),
              contentAlignment = Alignment.Center
            ) {
              Icon(
                imageVector = Icons.Default.Alarm,
                contentDescription = null,
                tint = Slate950,
                modifier = Modifier.size(20.dp)
              )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column {
              Text(
                text = "MathWake",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Black,
                color = Slate100
              )
              Text(
                text = "算数覚醒アラーム",
                fontSize = 11.sp,
                color = Slate400
              )
            }
          }
        },
        actions = {
          // Printed wake-up QR sheet (issued once, printed by the user)
          IconButton(
            onClick = onOpenQrSetup,
            modifier = Modifier.testTag("qr_setup_button")
          ) {
            Icon(
              imageVector = Icons.Default.QrCode2,
              contentDescription = "起床QRコードの印刷",
              tint = SkyInfo
            )
          }

          // Lockdown Setup Button
          IconButton(
            onClick = onOpenLockdownSetup,
            modifier = Modifier.testTag("lockdown_setup_button")
          ) {
            Icon(
              imageVector = Icons.Default.Security,
              contentDescription = "脱出防止設定",
              tint = when {
                fullyLocked -> EmeraldSuccess
                fallbackReady -> AmberPrimary
                else -> CrimsonAlarm
              }
            )
          }

          // Brain training / Practice mode button
          OutlinedButton(
            onClick = onPracticeClick,
            modifier = Modifier
              .padding(end = 8.dp)
              .testTag("practice_mode_button"),
            shape = RoundedCornerShape(20.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = AmberPrimary),
            border = androidx.compose.foundation.BorderStroke(1.dp, AmberPrimary.copy(alpha = 0.6f))
          ) {
            Icon(
              imageVector = Icons.Default.Psychology,
              contentDescription = null,
              modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
              text = "計算練習",
              fontSize = 12.sp,
              fontWeight = FontWeight.Bold
            )
          }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Slate950)
      )
    },
    floatingActionButton = {
      FloatingActionButton(
        onClick = { if (isAntiDozeTab) onAddAntiDozeClick() else onAddAlarmClick() },
        containerColor = if (isAntiDozeTab) IndigoDoze else AmberPrimary,
        contentColor = Slate950,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.testTag(if (isAntiDozeTab) "add_anti_doze_fab" else "add_alarm_fab")
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 16.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Icon(Icons.Default.Add, contentDescription = if (isAntiDozeTab) "寝落ち対策を追加" else "アラームを追加")
          Spacer(modifier = Modifier.width(6.dp))
          Text(
            text = if (isAntiDozeTab) "寝落ち対策追加" else "アラーム追加",
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp
          )
        }
      }
    },
    containerColor = Slate950
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
    ) {
      // Interactive Lockdown & Defense setup banner
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 8.dp)
          .clip(RoundedCornerShape(16.dp))
          .background(
            when {
              fullyLocked -> Slate900
              fallbackReady -> AmberPrimary.copy(alpha = 0.12f)
              else -> CrimsonAlarm.copy(alpha = 0.2f)
            }
          )
          .border(
            1.5.dp,
            when {
              fullyLocked -> EmeraldSuccess.copy(alpha = 0.5f)
              fallbackReady -> AmberPrimary
              else -> CrimsonAlarm
            },
            RoundedCornerShape(16.dp)
          )
          .clickable { onOpenLockdownSetup() }
          .padding(14.dp)
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.fillMaxWidth()
        ) {
          Box(
            modifier = Modifier
              .size(38.dp)
              .clip(CircleShape)
              .background(
                when {
                  fullyLocked -> EmeraldSuccess.copy(alpha = 0.2f)
                  fallbackReady -> AmberPrimary.copy(alpha = 0.2f)
                  else -> CrimsonAlarm.copy(alpha = 0.3f)
                }
              ),
            contentAlignment = Alignment.Center
          ) {
            Icon(
              imageVector = if (fullyLocked || fallbackReady) Icons.Default.Security else Icons.Default.Warning,
              contentDescription = null,
              tint = when {
                fullyLocked -> EmeraldSuccess
                fallbackReady -> AmberPrimary
                else -> CrimsonAlarm
              },
              modifier = Modifier.size(22.dp)
            )
          }
          Spacer(modifier = Modifier.width(12.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = when {
                fullyLocked -> "完全脱出防止システム: 有効（Device Owner）"
                fallbackReady -> "簡易遮断モード: 有効（Device Owner未設定）"
                else -> "⚠️ 脱出防止の権限設定が必要です（${permissionStatus.missingCount}件未設定）"
              },
              fontSize = 13.sp,
              fontWeight = FontWeight.Bold,
              color = if (fullyLocked || fallbackReady) Slate100 else Color.White
            )
            Text(
              text = when {
                fullyLocked -> "電源メニュー・通知シェード・ロック画面をOSレベルで遮断中（タップで詳細）"
                fallbackReady && permissionStatus.isAccessibilityAlwaysOn ->
                  "ユーザー補助が常時オンです。決済アプリが警告する場合はタップして「鳴動中のみ」に変更"
                fallbackReady && permissionStatus.isAccessibilityFallbackActive ->
                  "ユーザー補助は鳴動中だけ自動で有効。完全固定にはADBでDevice Owner設定が必要（タップで詳細）"
                fallbackReady ->
                  "ユーザー補助による遮断はオフ（任意）。完全固定にはADBでDevice Owner設定が必要（タップで詳細）"
                else -> "【タップして今すぐ設定】画面重ねて表示などを許可しないとロック画面で強制起動できません"
              },
              fontSize = 11.sp,
              color = if (fullyLocked) Slate400 else AmberPrimary,
              lineHeight = 15.sp
            )
          }
        }
      }

      // Printed wake-up QR entry point (physical defence against sleeping in again)
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 2.dp)
          .clip(RoundedCornerShape(14.dp))
          .background(qrAccent.copy(alpha = 0.10f))
          .border(1.dp, qrAccent.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
          .clickable { onOpenQrSetup() }
          .padding(horizontal = 14.dp, vertical = 10.dp)
          .testTag("qr_banner"),
        verticalAlignment = Alignment.CenterVertically
      ) {
        Icon(
          imageVector = Icons.Default.QrCode2,
          contentDescription = null,
          tint = qrAccent,
          modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = if (needsCameraPermission) {
              "⚠️ QR解除アラームにカメラ権限がありません"
            } else {
              "起床QRコード（二度寝対策）"
            },
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = Slate100
          )
          Text(
            text = if (needsCameraPermission) {
              "このままだとアラームを止められません。タップして許可してください"
            } else {
              "印刷してベッドから離れた場所に置くと、QRをスキャンしないと解除できません"
            },
            fontSize = 10.sp,
            color = Slate400,
            lineHeight = 13.sp
          )
        }
        Text(
          text = if (needsCameraPermission) "許可する" else "設定",
          fontSize = 11.sp,
          fontWeight = FontWeight.Bold,
          color = qrAccent
        )
      }

      // Mode Switcher: Regular Alarms vs. Standalone Anti-Doze Mode
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 8.dp)
          .clip(RoundedCornerShape(14.dp))
          .background(Slate900)
          .border(1.dp, Slate800, RoundedCornerShape(14.dp))
          .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
      ) {
        ModeTabButton(
          modifier = Modifier
            .weight(1f)
            .testTag("tab_regular_alarms"),
          label = "アラーム (${regularAlarms.size})",
          icon = Icons.Default.Alarm,
          selected = !isAntiDozeTab,
          accentColor = AmberPrimary,
          onClick = { selectedTab = 0 },
        )
        ModeTabButton(
          modifier = Modifier
            .weight(1f)
            .testTag("tab_anti_doze"),
          label = "寝落ち対策 (${antiDozeAlarms.size})",
          icon = Icons.Default.Bedtime,
          selected = isAntiDozeTab,
          accentColor = IndigoDoze,
          onClick = { selectedTab = 1 },
        )
      }

      if (visibleAlarms.isEmpty()) {
        // Empty State
        Column(
          modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center
        ) {
          Icon(
            imageVector = if (isAntiDozeTab) Icons.Default.Bedtime else Icons.Default.AlarmOff,
            contentDescription = null,
            tint = if (isAntiDozeTab) IndigoDoze.copy(alpha = 0.55f) else Slate600,
            modifier = Modifier.size(72.dp)
          )
          Spacer(modifier = Modifier.height(16.dp))
          Text(
            text = if (isAntiDozeTab) "寝落ち対策がありません" else "アラームがありません",
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = Slate200
          )
          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text = if (isAntiDozeTab) {
              "右下の「寝落ち対策追加」ボタンを押して\n追加した時点からすぐに操作監視を始める\n寝落ち対策を作成しましょう。"
            } else {
              "右下の「アラーム追加」ボタンを押して\n計算パズル付きのアラームを作成しましょう。"
            },
            fontSize = 13.sp,
            color = Slate400,
            textAlign = TextAlign.Center,
            lineHeight = 19.sp
          )
        }
      } else {
        // Alarms / Anti-Doze List
        LazyColumn(
          modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
          verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
          item {
            Text(
              text = if (isAntiDozeTab) {
                "追加した時点からすぐに操作監視を開始します。無操作を検知すると警告後に設定したアラームが鳴ります"
              } else {
                "← 左にスワイプでアラームを削除"
              },
              fontSize = 11.sp,
              color = if (isAntiDozeTab) IndigoDoze.copy(alpha = 0.85f) else Slate600,
              textAlign = if (isAntiDozeTab) TextAlign.Start else TextAlign.End,
              modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, end = 4.dp)
            )
          }

          items(visibleAlarms, key = { it.id }) { alarm ->
            SwipeToDeleteAlarmCard(
              alarm = alarm,
              modifier = Modifier.animateItem(),
              onSwipeDelete = { deleteWithUndo(alarm) },
              onToggle = { onToggleAlarm(alarm, it) },
              onEdit = { onEditAlarmClick(alarm) },
              onDelete = { alarmToDelete = alarm },
              onTest = { testAlarmTarget = alarm },
              onStartNow = { onStartAntiDozeNowClick(context, alarm) },
            )
          }

          item {
            Spacer(modifier = Modifier.height(80.dp))
          }
        }
      }
    }
  }

  // Delete Confirmation Dialog
  alarmToDelete?.let { alarm ->
    val itemKind = if (alarm.isAntiDoze) "寝落ち対策" else "アラーム"
    AlertDialog(
      onDismissRequest = { alarmToDelete = null },
      title = { Text("${itemKind}を削除しますか？", color = Slate100, fontWeight = FontWeight.Bold) },
      text = {
        Text(
          if (alarm.isAntiDoze) {
            "「${alarm.label}」の${itemKind}を削除します。"
          } else {
            "${alarm.formattedTime} (${alarm.label}) の${itemKind}を削除します。"
          },
          color = Slate400
        )
      },
      confirmButton = {
        Button(
          onClick = {
            onDeleteAlarm(alarm)
            alarmToDelete = null
          },
          colors = ButtonDefaults.buttonColors(containerColor = CrimsonAlarm)
        ) {
          Text("削除", fontWeight = FontWeight.Bold)
        }
      },
      dismissButton = {
        TextButton(onClick = { alarmToDelete = null }) {
          Text("キャンセル", color = Slate400)
        }
      },
      containerColor = Slate900
    )
  }

  // Test Mode Selection Dialog
  testAlarmTarget?.let { alarm ->
    androidx.compose.ui.window.Dialog(
      onDismissRequest = { testAlarmTarget = null }
    ) {
      Surface(
        shape = RoundedCornerShape(20.dp),
        color = Slate900,
        border = androidx.compose.foundation.BorderStroke(1.dp, Slate700),
        modifier = Modifier.fillMaxWidth().padding(16.dp)
      ) {
        Column(
          modifier = Modifier
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
          horizontalAlignment = Alignment.CenterHorizontally
        ) {
          Icon(
            imageVector = Icons.Default.PlayArrow,
            contentDescription = null,
            tint = AmberPrimary,
            modifier = Modifier.size(36.dp)
          )
          Spacer(modifier = Modifier.height(10.dp))
          Text(
            text = "テスト鳴動のモード選択",
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = Slate100
          )
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = if (alarm.isAntiDoze) alarm.label else "${alarm.formattedTime} (${alarm.label})",
            fontSize = 13.sp,
            color = Slate400
          )

          if (alarm.isAntiDoze || alarm.antiOversleepEnabled || alarm.antiOversleepV2Enabled) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text = when {
                alarm.isAntiDoze ->
                  "※テストでは寝落ち対策の監視ロックは発動しません（下の確認テストで警告画面を確認できます）"
                alarm.antiOversleepEnabled && alarm.thirdSleepEnabled ->
                  "※テスト鳴動では二度寝・三度寝対策の再鳴動・アプリ完全ロックは発動しません"
                alarm.antiOversleepEnabled ->
                  "※テスト鳴動では二度寝対策の再鳴動・アプリ完全ロックは発動しません"
                else ->
                  "※テスト鳴動では二度寝対策v2の監視ロックは発動しません（下のv2テストで確認できます）"
              },
              fontSize = 11.sp,
              color = when {
                alarm.isAntiDoze -> IndigoDoze
                alarm.antiOversleepEnabled -> OrangeAccent
                else -> TealV2
              },
              textAlign = TextAlign.Center
            )
          }

          Spacer(modifier = Modifier.height(18.dp))

          // Option 1: Lock Screen Test (5s delay)
          Button(
            onClick = {
              val target = alarm
              testAlarmTarget = null
              onTestLockScreenAlarmClick(context, target)
              android.widget.Toast.makeText(
                context,
                "🔒 5秒後に鳴動します！今すぐ電源ボタンを押して画面をロックしてください",
                android.widget.Toast.LENGTH_LONG
              ).show()
            },
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = AmberPrimary,
              contentColor = Slate950
            )
          ) {
            Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("5秒後にロック画面テスト（推奨）", fontWeight = FontWeight.Bold, fontSize = 13.sp)
          }

          Spacer(modifier = Modifier.height(6.dp))
          Text(
            text = "※タップ後すぐに電源ボタンで画面をロックしてください。ロック画面で通知欄・ホームキーが完全に遮断されることを実機確認できます。",
            fontSize = 11.sp,
            color = Slate400,
            lineHeight = 15.sp,
            modifier = Modifier.padding(horizontal = 4.dp)
          )

          Spacer(modifier = Modifier.height(14.dp))

          // Option 2: Immediate App Test
          OutlinedButton(
            onClick = {
              val target = alarm
              testAlarmTarget = null
              onTestAlarmClick(context, target)
            },
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(12.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Slate700),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Slate200)
          ) {
            Text("今すぐアプリ内でテスト", fontSize = 13.sp)
          }

          if (alarm.isAntiDoze || alarm.antiOversleepV2Enabled) {
            val testMode = if (alarm.isAntiDoze) {
              ActivityMonitorMode.ANTI_DOZE
            } else {
              ActivityMonitorMode.ANTI_OVERSLEEP_V2
            }
            val testAccent = if (alarm.isAntiDoze) IndigoDoze else TealV2
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
              onClick = {
                val target = alarm
                testAlarmTarget = null
                onTestV2WakeCheckClick(context, target)
                android.widget.Toast.makeText(
                  context,
                  testMode.testAlarmStartToast,
                  android.widget.Toast.LENGTH_LONG
                ).show()
              },
              modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("test_v2_wake_check_button"),
              shape = RoundedCornerShape(12.dp),
              border = androidx.compose.foundation.BorderStroke(1.dp, testAccent.copy(alpha = 0.7f)),
              colors = ButtonDefaults.outlinedButtonColors(contentColor = testAccent)
            ) {
              Icon(
                imageVector = if (alarm.isAntiDoze) Icons.Default.Bedtime else Icons.Default.Sensors,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(testMode.testAlarmButtonLabel, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
          }

          Spacer(modifier = Modifier.height(8.dp))

          TextButton(
            onClick = { testAlarmTarget = null }
          ) {
            Text("閉じる", color = Slate400)
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeToDeleteAlarmCard(
  alarm: AlarmEntity,
  onSwipeDelete: () -> Unit,
  onToggle: (Boolean) -> Unit,
  onEdit: () -> Unit,
  onDelete: () -> Unit,
  onTest: () -> Unit,
  onStartNow: () -> Unit = {},
  modifier: Modifier = Modifier
) {
  val hapticFeedback = LocalHapticFeedback.current
  val currentOnSwipeDelete by rememberUpdatedState(onSwipeDelete)
  val dismissState = rememberSwipeToDismissBoxState(
    confirmValueChange = { targetValue ->
      targetValue == SwipeToDismissBoxValue.EndToStart
    },
    positionalThreshold = { totalDistance -> totalDistance * 0.35f }
  )

  LaunchedEffect(dismissState.targetValue) {
    if (dismissState.targetValue == SwipeToDismissBoxValue.EndToStart) {
      hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
    }
  }

  LaunchedEffect(dismissState.currentValue) {
    if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) {
      currentOnSwipeDelete()
    }
  }

  val isSwipingToDelete = dismissState.dismissDirection == SwipeToDismissBoxValue.EndToStart
  val isArmedForDelete = dismissState.targetValue == SwipeToDismissBoxValue.EndToStart

  val backgroundColor by animateColorAsState(
    targetValue = when {
      !isSwipingToDelete -> Color.Transparent
      isArmedForDelete -> CrimsonAlarm
      else -> CrimsonDark.copy(alpha = 0.85f)
    },
    label = "swipe_delete_bg"
  )

  val iconScale by animateFloatAsState(
    targetValue = if (isArmedForDelete) 1.15f else 0.9f,
    animationSpec = spring(
      dampingRatio = Spring.DampingRatioMediumBouncy,
      stiffness = Spring.StiffnessMedium
    ),
    label = "swipe_delete_icon_scale"
  )

  SwipeToDismissBox(
    state = dismissState,
    modifier = modifier
      .fillMaxWidth()
      .testTag("swipe_dismiss_alarm_${alarm.id}"),
    enableDismissFromStartToEnd = false,
    enableDismissFromEndToStart = true,
    backgroundContent = {
      Box(
        modifier = Modifier
          .fillMaxSize()
          .clip(RoundedCornerShape(20.dp))
          .background(backgroundColor)
          .padding(horizontal = 24.dp),
        contentAlignment = Alignment.CenterEnd
      ) {
        if (isSwipingToDelete) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.scale(iconScale)
          ) {
            Text(
              text = "削除",
              color = Color.White,
              fontSize = 14.sp,
              fontWeight = FontWeight.Bold
            )
            Icon(
              imageVector = Icons.Default.Delete,
              contentDescription = "スワイプで削除",
              tint = Color.White,
              modifier = Modifier.size(24.dp)
            )
          }
        }
      }
    }
  ) {
    AlarmCard(
      alarm = alarm,
      onToggle = onToggle,
      onEdit = onEdit,
      onDelete = onDelete,
      onTest = onTest,
      onStartNow = onStartNow,
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AlarmCard(
  alarm: AlarmEntity,
  onToggle: (Boolean) -> Unit,
  onEdit: () -> Unit,
  onDelete: () -> Unit,
  onTest: () -> Unit,
  onStartNow: () -> Unit = {},
) {
  val accentColor = if (alarm.isAntiDoze) IndigoDoze else AmberPrimary
  val isCardActive = if (alarm.isAntiDoze) true else alarm.isEnabled
  Card(
    modifier = Modifier
      .fillMaxWidth()
      .testTag("alarm_card_${alarm.id}"),
    colors = CardDefaults.cardColors(
      containerColor = if (isCardActive) Slate900 else Slate900.copy(alpha = 0.6f)
    ),
    shape = RoundedCornerShape(20.dp),
    border = androidx.compose.foundation.BorderStroke(
      1.dp,
      if (isCardActive) accentColor.copy(alpha = 0.4f) else Slate800
    )
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(18.dp)
    ) {
      // Row 1: Header (Anti-doze has no scheduled time/days and starts immediately on add/tap)
      if (alarm.isAntiDoze) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Box(
            modifier = Modifier
              .size(40.dp)
              .clip(CircleShape)
              .background(IndigoDoze.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
          ) {
            Icon(
              imageVector = Icons.Default.Bedtime,
              contentDescription = null,
              tint = IndigoDoze,
              modifier = Modifier.size(22.dp)
            )
          }
          Spacer(modifier = Modifier.width(12.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = alarm.label.ifBlank { "寝落ち対策" },
              fontSize = 18.sp,
              fontWeight = FontWeight.Black,
              color = Slate100
            )
            Text(
              text = "事前予約なし・追加/開始ですぐに監視オン",
              fontSize = 11.sp,
              color = IndigoDoze,
              fontWeight = FontWeight.SemiBold
            )
          }
        }
      } else {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column(
            modifier = Modifier
              .weight(1f)
              .padding(end = 8.dp)
          ) {
            Row(verticalAlignment = Alignment.Bottom) {
              Text(
                text = alarm.formattedTime,
                fontSize = 38.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                color = if (alarm.isEnabled) Slate100 else Slate600
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = alarm.daysSummary,
                fontSize = 12.sp,
                color = if (alarm.isEnabled) accentColor else Slate600,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                  .weight(1f, fill = false)
                  .padding(bottom = 6.dp)
              )
            }

            Text(
              text = alarm.label.ifBlank { "アラーム" },
              fontSize = 14.sp,
              fontWeight = FontWeight.Medium,
              color = if (alarm.isEnabled) Slate200 else Slate600,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
          }

          Switch(
            checked = alarm.isEnabled,
            onCheckedChange = onToggle,
            modifier = Modifier.testTag("alarm_switch_${alarm.id}"),
            colors = SwitchDefaults.colors(
              checkedThumbColor = accentColor,
              checkedTrackColor = Slate800,
              uncheckedThumbColor = Slate600,
              uncheckedTrackColor = Slate800
            )
          )
        }
      }

      Spacer(modifier = Modifier.height(12.dp))

      // Row 2: Badges (Difficulty, Streak, Volume Mode)
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
      ) {
        // Difficulty badge
        BadgeChip(
          text = "難易度: ${alarm.difficultyLabel}",
          color = when (alarm.difficulty) {
            "EASY" -> EmeraldSuccess
            "HARD" -> AmberPrimary
            "EXPERT" -> OrangeAccent
            "NIGHTMARE" -> CrimsonAlarm
            else -> SkyInfo
          }
        )

        // Consecutive streak badge
        BadgeChip(
          text = "${alarm.requiredCorrectCount}問連続正解で解除",
          color = AmberPrimary
        )

        // Printed QR requirement badge
        if (alarm.qrRequired) {
          BadgeChip(
            text = "印刷QRスキャン必須",
            icon = Icons.Default.QrCode2,
            color = SkyInfo
          )
        }

        // Anti-doze standalone monitoring badge (or Anti-oversleep v2 badge for regular alarms)
        if (alarm.isAntiDoze) {
          BadgeChip(
            text = "無操作${alarm.antiOversleepV2InactivityMinutes}分で警告 / 猶予${alarm.antiOversleepV2ConfirmSeconds}秒（監視${alarm.antiOversleepV2MonitorMinutes}分）",
            icon = Icons.Default.Bedtime,
            color = IndigoDoze
          )
        } else {
          // Anti-oversleep repeated follow-up badge
          if (alarm.antiOversleepEnabled) {
            BadgeChip(
              text = "二度寝対策: ${alarm.antiOversleepIntervalMinutes}分後 × ${alarm.antiOversleepRepeatCount}回",
              icon = Icons.Default.Replay,
              color = OrangeAccent
            )
            if (alarm.thirdSleepEnabled) {
              BadgeChip(
                text = "三度寝対策: ${alarm.thirdSleepIntervalMinutes}分後 × ${alarm.thirdSleepRepeatCount}回",
                icon = Icons.Default.Replay,
                color = CrimsonAlarm
              )
            }
          }

          // Anti-oversleep v2 (physical + software inactivity wake-check) badge
          if (alarm.antiOversleepV2Enabled) {
            BadgeChip(
              text = "二度寝対策v2: ${alarm.antiOversleepV2InactivityMinutes}分無操作で警告（監視${alarm.antiOversleepV2MonitorMinutes}分）",
              icon = Icons.Default.Sensors,
              color = TealV2
            )
          }
        }

        // Volume Mode Badge
        if (alarm.useDeviceVolume) {
          BadgeChip(
            text = "音量: 端末設定準拠",
            icon = Icons.Default.VolumeDown,
            color = SkyInfo
          )
        } else {
          BadgeChip(
            text = "音量固定: ${alarm.volumePercent}% (ロック)",
            icon = Icons.Default.Lock,
            color = AmberPrimary
          )
        }
      }

      Spacer(modifier = Modifier.height(14.dp))

      // Row 3: Actions (Start Now for anti-doze, Test, Edit, Delete)
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          if (alarm.isAntiDoze) {
            Button(
              onClick = onStartNow,
              modifier = Modifier.testTag("start_anti_doze_button_${alarm.id}"),
              shape = RoundedCornerShape(12.dp),
              colors = ButtonDefaults.buttonColors(
                containerColor = IndigoDoze,
                contentColor = Slate950
              ),
              contentPadding = androidx.compose.foundation.layout.PaddingValues(
                horizontal = 12.dp,
                vertical = 6.dp
              )
            ) {
              Icon(
                imageVector = Icons.Default.Bedtime,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
              )
              Spacer(modifier = Modifier.width(5.dp))
              Text(
                text = "今すぐ開始",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
              )
            }
          }

          // Test Run Button
          Button(
            onClick = onTest,
            modifier = Modifier.testTag("test_alarm_button_${alarm.id}"),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = Slate800,
              contentColor = if (alarm.isAntiDoze) Slate200 else AmberPrimary
            ),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
              horizontal = 12.dp,
              vertical = 6.dp
            )
          ) {
            Icon(
              imageVector = Icons.Default.PlayArrow,
              contentDescription = null,
              modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
              text = if (alarm.isAntiDoze) "テスト" else "テスト鳴動",
              fontSize = 12.sp,
              fontWeight = FontWeight.Bold
            )
          }
        }

        Row {
          IconButton(
            onClick = onEdit,
            modifier = Modifier.testTag("edit_alarm_button_${alarm.id}")
          ) {
            Icon(
              imageVector = Icons.Default.Edit,
              contentDescription = "編集",
              tint = Slate400,
              modifier = Modifier.size(20.dp)
            )
          }

          IconButton(
            onClick = onDelete,
            modifier = Modifier.testTag("delete_alarm_button_${alarm.id}")
          ) {
            Icon(
              imageVector = Icons.Default.Delete,
              contentDescription = "削除",
              tint = Slate400,
              modifier = Modifier.size(20.dp)
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ModeTabButton(
  label: String,
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  selected: Boolean,
  accentColor: Color,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier
      .clip(RoundedCornerShape(10.dp))
      .background(if (selected) accentColor.copy(alpha = 0.2f) else Color.Transparent)
      .border(
        width = 1.dp,
        color = if (selected) accentColor.copy(alpha = 0.7f) else Color.Transparent,
        shape = RoundedCornerShape(10.dp),
      )
      .clickable { onClick() }
      .padding(vertical = 9.dp, horizontal = 10.dp),
    horizontalArrangement = Arrangement.Center,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = if (selected) accentColor else Slate400,
      modifier = Modifier.size(16.dp),
    )
    Spacer(modifier = Modifier.width(6.dp))
    Text(
      text = label,
      fontSize = 13.sp,
      fontWeight = FontWeight.Bold,
      color = if (selected) Slate100 else Slate400,
    )
  }
}

@Composable
fun BadgeChip(
  text: String,
  color: Color,
  icon: androidx.compose.ui.graphics.vector.ImageVector? = null
) {
  Row(
    modifier = Modifier
      .clip(RoundedCornerShape(8.dp))
      .background(color.copy(alpha = 0.15f))
      .padding(horizontal = 8.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    if (icon != null) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = color,
        modifier = Modifier.size(12.dp)
      )
      Spacer(modifier = Modifier.width(4.dp))
    }
    Text(
      text = text,
      fontSize = 11.sp,
      fontWeight = FontWeight.SemiBold,
      color = color
    )
  }
}
