package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Vibration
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.IndigoDark
import com.example.ui.theme.IndigoDoze
import com.example.ui.theme.OrangeAccent
import com.example.ui.theme.SkyInfo
import com.example.ui.theme.Slate100
import com.example.ui.theme.Slate200
import com.example.ui.theme.Slate400
import com.example.ui.theme.Slate700
import com.example.ui.theme.Slate800
import com.example.ui.theme.Slate900
import com.example.ui.theme.Slate950
import com.example.ui.theme.TealDark
import com.example.ui.theme.TealV2
import com.example.util.AntiOversleepStateMachine
import com.example.util.AntiOversleepV2Manager
import com.example.util.AntiOversleepV2Phase
import com.example.util.AntiOversleepV2Session
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Full-screen live status & lock UI shown in [com.example.MainActivity] while an
 * Anti-Oversleep v2 monitoring session is active.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AntiOversleepV2StatusScreen(
  session: AntiOversleepV2Session,
  settingsBlockedNoticeNonce: Long = 0L,
  onOpenWakeCheck: () -> Unit,
  onResumeRingingAlarm: () -> Unit,
) {
  val context = LocalContext.current
  var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

  LaunchedEffect(session.sessionId, session.phase) {
    while (true) {
      nowMillis = System.currentTimeMillis()
      AntiOversleepV2Manager.evaluateAndAdvance(context, nowMillis)
      delay(1000L)
    }
  }

  val displayNow = maxOf(
    nowMillis,
    session.lastPhysicalActivityAtMillis,
    session.lastSoftwareActivityAtMillis,
  )
  val hasRecentPhysical = session.hasRecentPhysicalActivity(displayNow)
  val hasRecentSoftware = session.hasRecentSoftwareActivity(displayNow)
  val physicalAgoSec = ((displayNow - session.lastPhysicalActivityAtMillis).coerceAtLeast(0L) / 1000L)
  val softwareAgoSec = ((displayNow - session.lastSoftwareActivityAtMillis).coerceAtLeast(0L) / 1000L)

  val inactivityRemainingMs = (session.nextWakeCheckAtMillis - nowMillis).coerceAtLeast(0L)
  val inactivityProgress = (
    inactivityRemainingMs.toFloat() / session.inactivityMillis.coerceAtLeast(1L).toFloat()
  ).coerceIn(0f, 1f)

  val monitorRemainingMs = (session.monitorEndsAtMillis - nowMillis).coerceAtLeast(0L)
  val monitorTotalMs = (session.monitorEndsAtMillis - session.startedAtMillis).coerceAtLeast(1L)
  val monitorElapsedProgress = (
    1f - (monitorRemainingMs.toFloat() / monitorTotalMs.toFloat())
  ).coerceIn(0f, 1f)

  val endTimeText = remember(session.monitorEndsAtMillis) {
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(session.monitorEndsAtMillis))
  }
  val difficultyLabel = MathProblemGenerator.getDifficultyLabel(session.difficulty)
  val mode = session.mode
  val isAntiDoze = session.isAntiDoze
  val accentColor = if (isAntiDoze) IndigoDoze else TealV2
  val accentDark = if (isAntiDoze) IndigoDark else TealDark

  Surface(
    modifier = Modifier
      .fillMaxSize()
      .testTag("anti_oversleep_v2_status_screen"),
    color = Slate950,
  ) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(
          Brush.verticalGradient(
            colors = listOf(
              Slate950,
              when (session.phase) {
                AntiOversleepV2Phase.RETRIGGER_RINGING -> CrimsonAlarm.copy(alpha = 0.25f)
                AntiOversleepV2Phase.WAKE_CHECK_PENDING -> AmberPrimary.copy(alpha = 0.22f)
                AntiOversleepV2Phase.MONITORING -> accentDark.copy(alpha = 0.35f)
              },
              Slate900,
            )
          )
        ),
      contentAlignment = Alignment.TopCenter,
    ) {
      Column(
        modifier = Modifier
          .fillMaxSize()
          .widthIn(max = 560.dp)
          .systemBarsPadding()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 20.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Spacer(modifier = Modifier.height(8.dp))

        Box(
          modifier = Modifier
            .size(80.dp)
            .clip(CircleShape)
            .background(accentColor.copy(alpha = 0.18f))
            .border(2.dp, accentColor.copy(alpha = 0.7f), CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = if (isAntiDoze) Icons.Default.Bedtime else Icons.Default.Sensors,
            contentDescription = "${mode.displayName} 監視中",
            tint = accentColor,
            modifier = Modifier.size(42.dp),
          )
        }

        Spacer(modifier = Modifier.height(14.dp))

        Text(
          text = "${mode.displayName} 監視中",
          style = MaterialTheme.typography.headlineMedium,
          fontWeight = FontWeight.Black,
          color = Slate100,
          textAlign = TextAlign.Center,
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
          text = mode.statusDescription,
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
              .padding(horizontal = 14.dp, vertical = 10.dp),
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
              text = mode.settingsBlockedMessage,
              fontSize = 12.sp,
              fontWeight = FontWeight.Bold,
              color = Slate100,
              lineHeight = 17.sp,
            )
          }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Main Phase Card
        Card(
          modifier = Modifier.fillMaxWidth(),
          colors = CardDefaults.cardColors(containerColor = Slate900),
          shape = RoundedCornerShape(20.dp),
          border = BorderStroke(
            1.5.dp,
            when (session.phase) {
              AntiOversleepV2Phase.RETRIGGER_RINGING -> CrimsonAlarm
              AntiOversleepV2Phase.WAKE_CHECK_PENDING -> AmberPrimary
              AntiOversleepV2Phase.MONITORING -> accentColor.copy(alpha = 0.7f)
            },
          ),
        ) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            when (session.phase) {
              AntiOversleepV2Phase.RETRIGGER_RINGING -> {
                Text(
                  text = mode.retriggerReasonShort,
                  fontSize = 14.sp,
                  fontWeight = FontWeight.Bold,
                  color = CrimsonAlarm,
                  textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(14.dp))
                Button(
                  onClick = onResumeRingingAlarm,
                  modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("v2_resume_ringing_button"),
                  shape = RoundedCornerShape(14.dp),
                  colors = ButtonDefaults.buttonColors(
                    containerColor = CrimsonAlarm,
                    contentColor = Slate100,
                  ),
                ) {
                  Icon(Icons.Default.Alarm, contentDescription = null, modifier = Modifier.size(20.dp))
                  Spacer(modifier = Modifier.width(8.dp))
                  Text("鳴動中のアラーム画面を開く", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
              }

              AntiOversleepV2Phase.WAKE_CHECK_PENDING -> {
                val deadlineRemainingMs = (session.confirmDeadlineAtMillis - nowMillis).coerceAtLeast(0L)
                val secLeft = ((deadlineRemainingMs + 999L) / 1000L).toInt()
                Text(
                  text = "${mode.warningTitle}（確認待ち）",
                  fontSize = 16.sp,
                  fontWeight = FontWeight.Black,
                  color = AmberPrimary,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                  text = "あと ${secLeft} 秒で再鳴動",
                  fontSize = 32.sp,
                  fontWeight = FontWeight.Black,
                  fontFamily = FontFamily.Monospace,
                  color = CrimsonAlarm,
                )
                Spacer(modifier = Modifier.height(14.dp))
                Button(
                  onClick = onOpenWakeCheck,
                  modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("v2_open_wake_check_button"),
                  shape = RoundedCornerShape(14.dp),
                  colors = ButtonDefaults.buttonColors(
                    containerColor = EmeraldSuccess,
                    contentColor = Slate950,
                  ),
                ) {
                  Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(20.dp))
                  Spacer(modifier = Modifier.width(8.dp))
                  Text("確認画面を開いて応答する", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
              }

              AntiOversleepV2Phase.MONITORING -> {
                val finishingWithoutWarning = session.willCompleteWithoutWakeCheck
                val countdownWarn = !finishingWithoutWarning && inactivityRemainingMs <= 60_000L
                Row(verticalAlignment = Alignment.CenterVertically) {
                  Icon(
                    imageVector = if (finishingWithoutWarning) Icons.Default.CheckCircle else Icons.Default.Vibration,
                    contentDescription = null,
                    tint = if (finishingWithoutWarning) EmeraldSuccess else accentColor,
                    modifier = Modifier.size(18.dp),
                  )
                  Spacer(modifier = Modifier.width(6.dp))
                  Text(
                    text = if (finishingWithoutWarning) {
                      "このまま監視終了まで"
                    } else {
                      "このまま無操作が続くと警告まで"
                    },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (finishingWithoutWarning) EmeraldSuccess else accentColor,
                  )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                  text = AntiOversleepStateMachine.formatCountdown(inactivityRemainingMs),
                  fontSize = 44.sp,
                  fontWeight = FontWeight.Black,
                  fontFamily = FontFamily.Monospace,
                  color = if (countdownWarn) AmberPrimary else Slate100,
                  modifier = Modifier.testTag("v2_inactivity_countdown"),
                )

                Spacer(modifier = Modifier.height(10.dp))

                LinearProgressIndicator(
                  progress = { inactivityProgress },
                  modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
                  color = when {
                    finishingWithoutWarning -> EmeraldSuccess
                    countdownWarn -> AmberPrimary
                    else -> accentColor
                  },
                  trackColor = Slate800,
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                  text = if (finishingWithoutWarning) {
                    "このまま時間になると操作監視が自動で完了します"
                  } else {
                    "スマホの動き、または画面タップ操作を検知するとタイマーがリセットされます"
                  },
                  fontSize = 11.sp,
                  color = Slate400,
                  textAlign = TextAlign.Center,
                )
              }
            }
          }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Live Physical + Software Dual-Signal Status
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          SensorSignalCard(
            modifier = Modifier.weight(1f),
            icon = Icons.Default.PhoneAndroid,
            title = "物理操作（センサー）",
            active = hasRecentPhysical,
            statusText = if (hasRecentPhysical) "動きを検知" else "${physicalAgoSec}秒前",
          )
          SensorSignalCard(
            modifier = Modifier.weight(1f),
            icon = Icons.Default.TouchApp,
            title = "ソフト操作（画面）",
            active = hasRecentSoftware,
            statusText = if (hasRecentSoftware) "操作を検知" else "${softwareAgoSec}秒前",
          )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Overall Monitoring Progress & Stats Card
        Card(
          modifier = Modifier.fillMaxWidth(),
          colors = CardDefaults.cardColors(containerColor = Slate900),
          shape = RoundedCornerShape(20.dp),
          border = BorderStroke(1.dp, Slate700),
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
                text = "監視終了まで（予定 $endTimeText）",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = Slate400,
              )
              Text(
                text = "あと ${AntiOversleepStateMachine.formatCountdown(monitorRemainingMs)}",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = AmberPrimary,
              )
            }

            Spacer(modifier = Modifier.height(8.dp))

            LinearProgressIndicator(
              progress = { monitorElapsedProgress },
              modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp)),
              color = EmeraldSuccess,
              trackColor = Slate800,
            )

            Spacer(modifier = Modifier.height(14.dp))

            Text(
              text = session.label.ifBlank { "アラーム" },
              fontSize = 16.sp,
              fontWeight = FontWeight.Bold,
              color = Slate100,
            )

            Spacer(modifier = Modifier.height(8.dp))

            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              BadgeChip(
                text = "無操作 ${session.inactivityMinutes}分 / 猶予 ${session.confirmSeconds}秒",
                icon = if (isAntiDoze) Icons.Default.Bedtime else Icons.Default.Sensors,
                color = accentColor,
              )
              BadgeChip(
                text = "確認クリア ${session.confirmedCheckCount}回",
                color = EmeraldSuccess,
              )
              if (session.retriggerCount > 0) {
                BadgeChip(
                  text = "再鳴動 ${session.retriggerCount}回",
                  color = CrimsonAlarm,
                )
              }
              BadgeChip(
                text = "難易度: $difficultyLabel (${session.requiredCorrectCount}問)",
                color = SkyInfo,
              )
              if (session.qrRequired) {
                BadgeChip(
                  text = "印刷QR必須",
                  icon = Icons.Default.QrCode2,
                  color = OrangeAccent,
                )
              }
            }
          }
        }

        Spacer(modifier = Modifier.height(18.dp))

        Text(
          text = "※監視終了時刻まで自動でバックグラウンド動作します。\n途中で操作が途絶えると「ブーブー」と1回振動し、ロック画面越しに確認画面を表示します。",
          fontSize = 11.sp,
          color = Slate400,
          textAlign = TextAlign.Center,
          lineHeight = 16.sp,
        )
      }
    }
  }
}

@Composable
private fun SensorSignalCard(
  modifier: Modifier = Modifier,
  icon: ImageVector,
  title: String,
  active: Boolean,
  statusText: String,
) {
  val accent: Color = if (active) EmeraldSuccess else Slate400
  Card(
    modifier = modifier,
    colors = CardDefaults.cardColors(containerColor = Slate900),
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(
      1.dp,
      if (active) EmeraldSuccess.copy(alpha = 0.65f) else Slate800,
    ),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = accent,
        modifier = Modifier.size(22.dp),
      )
      Spacer(modifier = Modifier.height(6.dp))
      Text(
        text = title,
        fontSize = 11.sp,
        color = Slate400,
        textAlign = TextAlign.Center,
      )
      Spacer(modifier = Modifier.height(4.dp))
      Text(
        text = statusText,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        color = if (active) EmeraldSuccess else Slate200,
        textAlign = TextAlign.Center,
      )
    }
  }
}
