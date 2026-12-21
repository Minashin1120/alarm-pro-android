package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.math.MathProblemGenerator
import com.example.ui.theme.AmberPrimary
import com.example.ui.theme.CrimsonAlarm
import com.example.ui.theme.CrimsonDark
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.OrangeAccent
import com.example.ui.theme.SkyInfo
import com.example.ui.theme.Slate100
import com.example.ui.theme.Slate200
import com.example.ui.theme.Slate400
import com.example.ui.theme.Slate700
import com.example.ui.theme.Slate800
import com.example.ui.theme.Slate900
import com.example.ui.theme.Slate950
import com.example.util.AntiOversleepManager
import com.example.util.AntiOversleepPhase
import com.example.util.AntiOversleepSession
import com.example.util.AntiOversleepStateMachine
import com.example.util.LockdownPermissionStatus
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Full-screen lock UI shown in [com.example.MainActivity] while an anti-oversleep session is
 * active. Provides read-only status only: there is intentionally no unlock, edit, or cancel control.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AntiOversleepLockScreen(
  session: AntiOversleepSession,
  permissionStatus: LockdownPermissionStatus,
  settingsBlockedNoticeNonce: Long = 0L,
  onResumeRingingAlarm: () -> Unit,
) {
  val context = LocalContext.current
  var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

  LaunchedEffect(session.sessionId, session.currentStep, session.phase) {
    while (true) {
      nowMillis = System.currentTimeMillis()
      if (session.phase == AntiOversleepPhase.WAITING_NEXT) {
        AntiOversleepManager.ensureOverdueFollowupTriggered(context)
      }
      delay(1000L)
    }
  }

  val isRingingPhase = session.phase == AntiOversleepPhase.INITIAL_RINGING ||
    session.phase == AntiOversleepPhase.FOLLOWUP_RINGING
  val remainingMillis = (session.nextTriggerAtMillis - nowMillis).coerceAtLeast(0L)
  val countdownText = AntiOversleepStateMachine.formatCountdown(remainingMillis)
  val nextTimeText = remember(session.nextTriggerAtMillis) {
    if (session.nextTriggerAtMillis > 0L) {
      SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(session.nextTriggerAtMillis))
    } else {
      "--:--:--"
    }
  }
  val difficultyLabel = MathProblemGenerator.getDifficultyLabel(session.difficulty)
  val stageLabel = session.stage.displayName
  val finalStageLabel = if (session.thirdSleepEnabled) "三度寝対策" else "二度寝対策"

  Surface(
    modifier = Modifier
      .fillMaxSize()
      .testTag("anti_oversleep_lock_screen"),
    color = Slate950,
  ) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(
          Brush.verticalGradient(
            colors = listOf(
              Slate950,
              CrimsonDark.copy(alpha = 0.35f),
              Slate900,
            )
          )
        )
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .systemBarsPadding()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Spacer(modifier = Modifier.height(12.dp))

        Box(
          modifier = Modifier
            .size(84.dp)
            .clip(CircleShape)
            .background(CrimsonAlarm.copy(alpha = 0.18f))
            .border(2.dp, CrimsonAlarm.copy(alpha = 0.7f), CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Default.Lock,
            contentDescription = "アプリ完全ロック中",
            tint = CrimsonAlarm,
            modifier = Modifier.size(44.dp),
          )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
          text = "${stageLabel}ロック中",
          style = MaterialTheme.typography.headlineMedium,
          fontWeight = FontWeight.Black,
          color = Slate100,
          textAlign = TextAlign.Center,
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
          text = "初回アラームが鳴動したため、アプリの設定変更を完全ロックしています。\n最後の${finalStageLabel}アラームを停止するまで、アラームの編集・削除・OFF変更や端末の設定・アンインストール操作を制限します。",
          fontSize = 13.sp,
          color = Slate400,
          textAlign = TextAlign.Center,
          lineHeight = 19.sp,
        )

        if (settingsBlockedNoticeNonce > 0L) {
          Spacer(modifier = Modifier.height(14.dp))
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(14.dp))
              .background(CrimsonAlarm.copy(alpha = 0.18f))
              .border(1.dp, CrimsonAlarm.copy(alpha = 0.8f), RoundedCornerShape(14.dp))
              .padding(horizontal = 14.dp, vertical = 10.dp)
              .testTag("settings_blocked_banner"),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = Icons.Default.Block,
              contentDescription = null,
              tint = CrimsonAlarm,
              modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
              text = "${stageLabel}ロック中のため、設定アプリ・ユーザー補助変更・アンインストール画面をブロックしました。",
              fontSize = 12.sp,
              fontWeight = FontWeight.Bold,
              color = Slate100,
              lineHeight = 17.sp,
            )
          }
        }

        Spacer(modifier = Modifier.height(22.dp))

        // Next Alarm / Ringing Status Card
        Card(
          modifier = Modifier.fillMaxWidth(),
          colors = CardDefaults.cardColors(containerColor = Slate900),
          shape = RoundedCornerShape(20.dp),
          border = androidx.compose.foundation.BorderStroke(
            1.5.dp,
            if (isRingingPhase) CrimsonAlarm else OrangeAccent.copy(alpha = 0.7f),
          ),
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            if (isRingingPhase) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                  imageVector = Icons.Default.Alarm,
                  contentDescription = null,
                  tint = CrimsonAlarm,
                  modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                  text = if (session.currentStep == 0) {
                    "初回アラームが鳴動中です"
                  } else {
                    "${stageLabel} ${session.currentStep} / ${session.totalRepeats} 回目が鳴動中です"
                  },
                  fontSize = 14.sp,
                  fontWeight = FontWeight.Bold,
                  color = CrimsonAlarm,
                )
              }

              Spacer(modifier = Modifier.height(14.dp))

              Button(
                onClick = onResumeRingingAlarm,
                modifier = Modifier
                  .fillMaxWidth()
                  .height(50.dp)
                  .testTag("resume_ringing_alarm_button"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                  containerColor = CrimsonAlarm,
                  contentColor = Slate100,
                ),
              ) {
                Icon(
                  imageVector = Icons.Default.Alarm,
                  contentDescription = null,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                  text = "鳴動中のアラーム画面を開く",
                  fontSize = 15.sp,
                  fontWeight = FontWeight.Bold,
                )
              }
            } else {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                  imageVector = Icons.Default.Schedule,
                  contentDescription = null,
                  tint = OrangeAccent,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                  text = "次の${stageLabel}アラーム（${session.currentStep} / ${session.totalRepeats} 回目）",
                  fontSize = 13.sp,
                  fontWeight = FontWeight.Bold,
                  color = OrangeAccent,
                )
              }

              Spacer(modifier = Modifier.height(10.dp))

              Text(
                text = "あと $countdownText",
                fontSize = 40.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                color = AmberPrimary,
                modifier = Modifier.testTag("anti_oversleep_countdown"),
              )

              Spacer(modifier = Modifier.height(4.dp))

              Text(
                text = "再鳴動予定時刻: $nextTimeText",
                fontSize = 13.sp,
                color = Slate200,
                fontFamily = FontFamily.Monospace,
              )
            }
          }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Progress & Locked Alarm Details Card
        Card(
          modifier = Modifier.fillMaxWidth(),
          colors = CardDefaults.cardColors(containerColor = Slate900),
          shape = RoundedCornerShape(20.dp),
          border = androidx.compose.foundation.BorderStroke(1.dp, Slate700),
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(18.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "${stageLabel}の進捗",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = Slate400,
              )
              Text(
                text = "完了 ${session.completedRepeats} / ${session.totalRepeats} 回（残り ${session.remainingRepeats} 回）",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = AmberPrimary,
              )
            }

            Spacer(modifier = Modifier.height(10.dp))

            LinearProgressIndicator(
              progress = {
                if (session.totalRepeats > 0) {
                  session.completedRepeats.toFloat() / session.totalRepeats.toFloat()
                } else {
                  0f
                }
              },
              modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp)),
              color = OrangeAccent,
              trackColor = Slate800,
            )

            Spacer(modifier = Modifier.height(16.dp))

            Text(
              text = session.label.ifBlank { "アラーム" },
              fontSize = 17.sp,
              fontWeight = FontWeight.Bold,
              color = Slate100,
            )

            Spacer(modifier = Modifier.height(8.dp))

            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              BadgeChip(
                text = "停止から ${session.intervalMinutes}分後 × ${session.totalRepeats}回",
                icon = Icons.Default.Replay,
                color = OrangeAccent,
              )
              if (session.hasPendingThirdSleep) {
                BadgeChip(
                  text = "その後 三度寝対策: ${session.thirdSleepIntervalMinutes}分後 × ${session.thirdSleepRepeatCount}回",
                  icon = Icons.Default.Replay,
                  color = CrimsonAlarm,
                )
              }
              BadgeChip(
                text = "難易度: $difficultyLabel",
                color = SkyInfo,
              )
              BadgeChip(
                text = "${session.requiredCorrectCount}問連続正解",
                color = AmberPrimary,
              )
              if (session.qrRequired) {
                BadgeChip(
                  text = "印刷QRスキャン必須",
                  icon = Icons.Default.QrCode2,
                  color = SkyInfo,
                )
              }
              if (session.useDeviceVolume) {
                BadgeChip(
                  text = "音量: 端末設定準拠",
                  icon = Icons.Default.VolumeDown,
                  color = SkyInfo,
                )
              } else {
                BadgeChip(
                  text = "音量固定: ${session.volumePercent}%",
                  icon = Icons.Default.Lock,
                  color = AmberPrimary,
                )
              }
            }
          }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // System Tamper Protection Status Card
        val isAccessibilityRunning = permissionStatus.isAccessibilityServiceRunning
        val isAccessibilityDetached =
          !permissionStatus.isDeviceOwner &&
            !isAccessibilityRunning &&
            permissionStatus.isAccessibilityControlGranted
        val protectionColor = when {
          permissionStatus.isDeviceOwner -> EmeraldSuccess
          isAccessibilityRunning -> EmeraldSuccess
          isAccessibilityDetached -> CrimsonAlarm
          else -> AmberPrimary
        }
        Card(
          modifier = Modifier.fillMaxWidth(),
          colors = CardDefaults.cardColors(containerColor = Slate900),
          shape = RoundedCornerShape(16.dp),
          border = androidx.compose.foundation.BorderStroke(
            1.dp,
            protectionColor.copy(alpha = 0.55f),
          ),
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
          ) {
            Icon(
              imageVector = if (permissionStatus.isDeviceOwner || isAccessibilityRunning) {
                Icons.Default.Security
              } else {
                Icons.Default.Warning
              },
              contentDescription = null,
              tint = protectionColor,
              modifier = Modifier
                .padding(top = 2.dp)
                .size(20.dp),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
              Text(
                text = when {
                  permissionStatus.isDeviceOwner -> "OSレベル設定・アンインストール保護 有効"
                  isAccessibilityRunning -> "設定・アンインストール・電源メニューブロック 有効"
                  isAccessibilityDetached -> "ユーザー補助サービスが動作していません"
                  else -> "端末設定・電源メニューのブロックは未有効"
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = protectionColor,
              )
              Spacer(modifier = Modifier.height(4.dp))
              Text(
                text = when {
                  permissionStatus.isDeviceOwner ->
                    "Device Owner権限により、アンインストール・強制停止・データ消去・権限変更・日時変更・セーフモード起動をOSレベルで禁止中です。完了後に自動解除されます。"
                  isAccessibilityRunning ->
                    "設定アプリ・ユーザー補助設定・アンインストール・権限管理・電源メニューが開かれると即座に閉じます。最後の${finalStageLabel}アラーム解除後に自動でオフになります。"
                  isAccessibilityDetached ->
                    "自動切替権限はありますが、ユーザー補助サービスが起動できていません。Android 13以降では「制限付き設定の許可（ACCESS_RESTRICTED_SETTINGS）」が必要な場合があります。ロック解除後に脱出防止セットアップのADBコマンドを再実行してください。"
                  else ->
                    "Device Ownerまたはユーザー補助が未設定のため、端末の設定画面・アンインストール・電源メニューはブロックできません（ロック解除後に脱出防止セットアップから設定できます）。"
                },
                fontSize = 11.sp,
                color = Slate400,
                lineHeight = 16.sp,
              )
            }
          }
        }

        Spacer(modifier = Modifier.height(18.dp))

        Text(
          text = "※ この画面に解除ボタンはありません。\n再鳴動するアラームをすべてクリアすると自動でロックが解除されます。",
          fontSize = 11.sp,
          color = Slate400,
          textAlign = TextAlign.Center,
          lineHeight = 16.sp,
        )
      }
    }
  }
}
