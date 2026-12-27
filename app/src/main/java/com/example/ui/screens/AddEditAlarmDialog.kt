package com.example.ui.screens

import android.Manifest
import android.app.TimePickerDialog
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.AlarmEntity
import com.example.ui.theme.AmberPrimary
import com.example.ui.theme.CrimsonAlarm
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
import com.example.util.AntiOversleepStateMachine
import com.example.util.AntiOversleepV2StateMachine
import com.example.util.CameraPermission
import com.example.util.QrUnlockManager

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddEditAlarmDialog(
  initialAlarm: AlarmEntity?,
  isAntiDozeMode: Boolean = initialAlarm?.isAntiDoze ?: false,
  onDismiss: () -> Unit,
  onSave: (AlarmEntity) -> Unit
) {
  val isAntiDoze = isAntiDozeMode || (initialAlarm?.isAntiDoze == true)
  val headerAccent = if (isAntiDoze) IndigoDoze else AmberPrimary
  val alarmKey = initialAlarm?.id
  var hour by rememberSaveable(alarmKey, isAntiDoze) {
    mutableIntStateOf(initialAlarm?.hour ?: if (isAntiDoze) 23 else 7)
  }
  var minute by rememberSaveable(alarmKey, isAntiDoze) { mutableIntStateOf(initialAlarm?.minute ?: 0) }
  var showTimePicker by remember(alarmKey) { mutableStateOf(false) }
  var label by rememberSaveable(alarmKey, isAntiDoze) {
    mutableStateOf(initialAlarm?.label ?: if (isAntiDoze) "寝落ち対策" else "朝の起床")
  }
  var daysOfWeek by rememberSaveable(alarmKey) { mutableIntStateOf(initialAlarm?.daysOfWeek ?: 127) }
  var difficulty by rememberSaveable(alarmKey) { mutableStateOf(initialAlarm?.difficulty ?: "MEDIUM") }
  var requiredCount by rememberSaveable(alarmKey) { mutableIntStateOf(initialAlarm?.requiredCorrectCount ?: 3) }
  var useDeviceVolume by rememberSaveable(alarmKey) { mutableStateOf(initialAlarm?.useDeviceVolume ?: false) }
  var volumePercent by rememberSaveable(alarmKey) { mutableFloatStateOf(initialAlarm?.volumePercent?.toFloat() ?: 85f) }
  var vibrate by rememberSaveable(alarmKey) { mutableStateOf(initialAlarm?.vibrate ?: true) }
  var qrRequired by rememberSaveable(alarmKey) { mutableStateOf(initialAlarm?.qrRequired ?: false) }
  var antiOversleepEnabled by rememberSaveable(alarmKey) {
    mutableStateOf(initialAlarm?.antiOversleepEnabled ?: false)
  }
  var antiOversleepIntervalMinutes by rememberSaveable(alarmKey) {
    mutableIntStateOf(
      AntiOversleepStateMachine.clampIntervalMinutes(
        initialAlarm?.antiOversleepIntervalMinutes
          ?: AntiOversleepStateMachine.DEFAULT_INTERVAL_MINUTES
      )
    )
  }
  var antiOversleepRepeatCount by rememberSaveable(alarmKey) {
    mutableIntStateOf(
      AntiOversleepStateMachine.clampRepeatCount(
        initialAlarm?.antiOversleepRepeatCount
          ?: AntiOversleepStateMachine.DEFAULT_REPEAT_COUNT
      )
    )
  }
  var thirdSleepEnabled by rememberSaveable(alarmKey) {
    mutableStateOf(initialAlarm?.thirdSleepEnabled ?: false)
  }
  var thirdSleepIntervalMinutes by rememberSaveable(alarmKey) {
    mutableIntStateOf(
      AntiOversleepStateMachine.clampIntervalMinutes(
        initialAlarm?.thirdSleepIntervalMinutes
          ?: AntiOversleepStateMachine.DEFAULT_INTERVAL_MINUTES
      )
    )
  }
  var thirdSleepRepeatCount by rememberSaveable(alarmKey) {
    mutableIntStateOf(
      AntiOversleepStateMachine.clampRepeatCount(
        initialAlarm?.thirdSleepRepeatCount
          ?: AntiOversleepStateMachine.DEFAULT_REPEAT_COUNT
      )
    )
  }
  var antiOversleepV2Enabled by rememberSaveable(alarmKey) {
    mutableStateOf(initialAlarm?.antiOversleepV2Enabled ?: false)
  }
  var antiOversleepV2InactivityMinutes by rememberSaveable(alarmKey) {
    mutableIntStateOf(
      AntiOversleepV2StateMachine.clampInactivityMinutes(
        initialAlarm?.antiOversleepV2InactivityMinutes
          ?: AntiOversleepV2StateMachine.DEFAULT_INACTIVITY_MINUTES
      )
    )
  }
  var antiOversleepV2ConfirmSeconds by rememberSaveable(alarmKey) {
    mutableIntStateOf(
      AntiOversleepV2StateMachine.clampConfirmSeconds(
        initialAlarm?.antiOversleepV2ConfirmSeconds
          ?: AntiOversleepV2StateMachine.DEFAULT_CONFIRM_SECONDS
      )
    )
  }
  var antiOversleepV2MonitorMinutes by rememberSaveable(alarmKey) {
    mutableIntStateOf(
      AntiOversleepV2StateMachine.clampMonitorMinutes(
        initialAlarm?.antiOversleepV2MonitorMinutes
          ?: AntiOversleepV2StateMachine.DEFAULT_MONITOR_MINUTES
      )
    )
  }

  val context = LocalContext.current
  if (showTimePicker) {
    DisposableEffect(context) {
      val dialog = TimePickerDialog(
        context,
        { _, selectedHour, selectedMinute ->
          hour = selectedHour
          minute = selectedMinute
        },
        hour,
        minute,
        DateFormat.is24HourFormat(context)
      )
      dialog.setOnDismissListener {
        showTimePicker = false
      }
      dialog.show()
      onDispose {
        dialog.dismiss()
      }
    }
  }
  val cameraPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission()
  ) { granted ->
    qrRequired = granted
    if (!granted) {
      Toast.makeText(
        context,
        "カメラが許可されないとQRコード解除を使えません",
        Toast.LENGTH_LONG
      ).show()
    }
  }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false)
  ) {
    Surface(
      modifier = Modifier
        .fillMaxWidth(0.94f)
        .padding(vertical = 16.dp),
      shape = RoundedCornerShape(24.dp),
      color = Slate900,
      border = androidx.compose.foundation.BorderStroke(1.dp, Slate700)
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(20.dp)
          .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        // Title
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Box(
            modifier = Modifier
              .size(36.dp)
              .clip(CircleShape)
              .background(headerAccent.copy(alpha = 0.2f)),
            contentAlignment = Alignment.Center
          ) {
            Icon(
              imageVector = if (isAntiDoze) Icons.Default.Bedtime else Icons.Default.Alarm,
              contentDescription = null,
              tint = headerAccent,
              modifier = Modifier.size(20.dp)
            )
          }
          Spacer(modifier = Modifier.width(10.dp))
          Text(
            text = when {
              isAntiDoze && initialAlarm == null -> "新しい寝落ち対策を追加"
              isAntiDoze -> "寝落ち対策を編集"
              initialAlarm == null -> "新しいアラームを追加"
              else -> "アラームを編集"
            },
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = Slate100
          )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 1. Time Selector (regular alarms only; anti-doze starts immediately when added)
        if (!isAntiDoze) {
          Card(
            modifier = Modifier
              .fillMaxWidth()
              .testTag("time_picker_button")
              .clickable { showTimePicker = true },
            colors = CardDefaults.cardColors(containerColor = Slate950),
            shape = RoundedCornerShape(16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Slate800)
          ) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 18.dp, horizontal = 16.dp),
              horizontalAlignment = Alignment.CenterHorizontally
            ) {
              Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
              ) {
                Text(
                  text = "%02d".format(hour),
                  fontSize = 48.sp,
                  fontWeight = FontWeight.Black,
                  fontFamily = FontFamily.Monospace,
                  color = Slate100
                )

                Text(
                  text = ":",
                  fontSize = 40.sp,
                  fontWeight = FontWeight.Bold,
                  color = AmberPrimary,
                  modifier = Modifier.padding(horizontal = 6.dp)
                )

                Text(
                  text = "%02d".format(minute),
                  fontSize = 48.sp,
                  fontWeight = FontWeight.Black,
                  fontFamily = FontFamily.Monospace,
                  color = Slate100
                )
              }

              Spacer(modifier = Modifier.height(6.dp))

              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
              ) {
                Icon(
                  imageVector = Icons.Default.Schedule,
                  contentDescription = null,
                  tint = AmberPrimary,
                  modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                  text = "タップして時刻を変更",
                  fontSize = 12.sp,
                  fontWeight = FontWeight.Medium,
                  color = Slate400
                )
              }
            }
          }

          Spacer(modifier = Modifier.height(14.dp))
        } else {
          Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = IndigoDoze.copy(alpha = 0.12f)),
            shape = RoundedCornerShape(14.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, IndigoDoze.copy(alpha = 0.45f))
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Icon(
                imageVector = Icons.Default.Bedtime,
                contentDescription = null,
                tint = IndigoDoze,
                modifier = Modifier.size(18.dp)
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = if (initialAlarm == null) {
                  "追加した時点からすぐに操作監視を開始します。事前予約はありません。無操作を検知して警告に応答がなければ、下の設定でアラームが鳴ります。"
                } else {
                  "時刻予約はありません。一覧の「今すぐ開始」を押すとこの設定ですぐに監視を開始します。"
                },
                fontSize = 11.sp,
                color = Slate200,
                lineHeight = 16.sp
              )
            }
          }

          Spacer(modifier = Modifier.height(14.dp))
        }

        // 2. Label Input
        OutlinedTextField(
          value = label,
          onValueChange = { label = it },
          label = { Text(if (isAntiDoze) "寝落ち対策名 / メモ" else "アラーム名 / メモ") },
          singleLine = true,
          modifier = Modifier
            .fillMaxWidth()
            .testTag("alarm_label_input"),
          colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = headerAccent,
            unfocusedBorderColor = Slate700,
            focusedTextColor = Slate100,
            unfocusedTextColor = Slate200,
            focusedLabelColor = headerAccent,
            unfocusedLabelColor = Slate400
          ),
          shape = RoundedCornerShape(12.dp)
        )

        Spacer(modifier = Modifier.height(14.dp))

        // 3. Repeat Days Selector (regular alarms only)
        if (!isAntiDoze) {
          Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Slate950),
            shape = RoundedCornerShape(16.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Slate800)
          ) {
            Column(modifier = Modifier.padding(14.dp)) {
              Text(
                text = "繰り返し曜日",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = Slate400
              )

              Spacer(modifier = Modifier.height(8.dp))

              // Quick Preset Chips
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
              ) {
                QuickDayPresetChip(
                  label = "毎日",
                  isSelected = daysOfWeek == 127,
                  onClick = { daysOfWeek = 127 }
                )
                QuickDayPresetChip(
                  label = "平日",
                  isSelected = daysOfWeek == 31,
                  onClick = { daysOfWeek = 31 }
                )
                QuickDayPresetChip(
                  label = "休日",
                  isSelected = daysOfWeek == 96,
                  onClick = { daysOfWeek = 96 }
                )
                QuickDayPresetChip(
                  label = "1回",
                  isSelected = daysOfWeek == 0,
                  onClick = { daysOfWeek = 0 }
                )
              }

              Spacer(modifier = Modifier.height(10.dp))

              // Individual Day Buttons (Mon-Sun)
              val dayNames = listOf("月", "火", "水", "木", "金", "土", "日")
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
              ) {
                for (i in 0..6) {
                  val isSelected = (daysOfWeek and (1 shl i)) != 0
                  Box(
                    modifier = Modifier
                      .size(36.dp)
                      .clip(CircleShape)
                      .background(if (isSelected) AmberPrimary else Slate800)
                      .clickable {
                        daysOfWeek = if (isSelected) {
                          daysOfWeek and (1 shl i).inv()
                        } else {
                          daysOfWeek or (1 shl i)
                        }
                      },
                    contentAlignment = Alignment.Center
                  ) {
                    Text(
                      text = dayNames[i],
                      fontSize = 13.sp,
                      fontWeight = FontWeight.Bold,
                      color = if (isSelected) Slate950 else Slate200
                    )
                  }
                }
              }
            }
          }

          Spacer(modifier = Modifier.height(14.dp))
        }

        // 4. Math Difficulty & Consecutive Count
        Card(
          modifier = Modifier.fillMaxWidth(),
          colors = CardDefaults.cardColors(containerColor = Slate950),
          shape = RoundedCornerShape(16.dp),
          border = androidx.compose.foundation.BorderStroke(1.dp, Slate800)
        ) {
          Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(
                imageVector = Icons.Default.Psychology,
                contentDescription = null,
                tint = AmberPrimary,
                modifier = Modifier.size(18.dp)
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(
                text = "算数パズル設定",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = Slate100
              )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
              text = "難易度を選択",
              fontSize = 12.sp,
              color = Slate400
            )

            Spacer(modifier = Modifier.height(6.dp))

            // Row 1: EASY, MEDIUM, HARD
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              DifficultyButton(
                label = "簡単",
                sample = "例: 8 + 7",
                isSelected = difficulty == "EASY",
                modifier = Modifier.weight(1f),
                onClick = { difficulty = "EASY" }
              )
              DifficultyButton(
                label = "普通",
                sample = "例: 34 + 48",
                isSelected = difficulty == "MEDIUM",
                modifier = Modifier.weight(1f),
                onClick = { difficulty = "MEDIUM" }
              )
              DifficultyButton(
                label = "難しい",
                sample = "例: 14 × 13",
                isSelected = difficulty == "HARD",
                modifier = Modifier.weight(1f),
                onClick = { difficulty = "HARD" }
              )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Row 2: EXPERT, NIGHTMARE
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              DifficultyButton(
                label = "超難問",
                sample = "例: 23×34-185",
                isSelected = difficulty == "EXPERT",
                modifier = Modifier.weight(1f),
                onClick = { difficulty = "EXPERT" }
              )
              DifficultyButton(
                label = "鬼畜・極限",
                sample = "例: 36×28+19×44",
                isSelected = difficulty == "NIGHTMARE",
                modifier = Modifier.weight(1f),
                onClick = { difficulty = "NIGHTMARE" }
              )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
              text = "アラーム解除に必要な連続正解数",
              fontSize = 12.sp,
              color = Slate400
            )

            Spacer(modifier = Modifier.height(6.dp))

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              listOf(1, 3, 5).forEach { count ->
                val isSelected = requiredCount == count
                Box(
                  modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isSelected) OrangeAccent else Slate800)
                    .clickable { requiredCount = count }
                    .padding(vertical = 8.dp),
                  contentAlignment = Alignment.Center
                ) {
                  Text(
                    text = "$count 問連続",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isSelected) Color.White else Slate200
                  )
                }
              }
            }
          }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 5. Printed QR unlock (physical wake-up proof)
        Card(
          modifier = Modifier.fillMaxWidth(),
          colors = CardDefaults.cardColors(containerColor = Slate950),
          shape = RoundedCornerShape(16.dp),
          border = androidx.compose.foundation.BorderStroke(1.dp, Slate800)
        ) {
          Column(modifier = Modifier.padding(14.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
              ) {
                Icon(
                  imageVector = Icons.Default.QrCode2,
                  contentDescription = null,
                  tint = SkyInfo,
                  modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                  Text(
                    text = "印刷QRコードで解除",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Slate100
                  )
                  Text(
                    text = if (qrRequired) "数学＋QRスキャンの両方が必要" else "数学の問題だけで解除",
                    fontSize = 11.sp,
                    color = Slate400
                  )
                }
              }
              Switch(
                checked = qrRequired,
                onCheckedChange = { wanted ->
                  if (!wanted) {
                    qrRequired = false
                  } else if (!CameraPermission.hasCamera(context)) {
                    Toast.makeText(
                      context,
                      "この端末にはカメラがないためQRコード解除を使えません",
                      Toast.LENGTH_LONG
                    ).show()
                  } else if (QrUnlockManager.getToken(context) == null) {
                    qrRequired = false
                    Toast.makeText(
                      context,
                      "先にアラーム一覧右上のQRボタンから、QRコードを発行またはインポートしてください",
                      Toast.LENGTH_LONG
                    ).show()
                  } else if (CameraPermission.isGranted(context)) {
                    qrRequired = true
                  } else {
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                  }
                },
                modifier = Modifier.testTag("qr_required_switch"),
                colors = SwitchDefaults.colors(
                  checkedThumbColor = SkyInfo,
                  checkedTrackColor = Slate800
                )
              )
            }

            if (qrRequired) {
              Spacer(modifier = Modifier.height(8.dp))
              Text(
                text = "解除時に、印刷したQRコードをカメラでスキャンする必要があります。QRはベッドから離れた場所（洗面所など）に貼ってください。未印刷のまま有効にするとアラームを止められなくなります。",
                fontSize = 11.sp,
                color = Slate400,
                lineHeight = 15.sp
              )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
              text = "QRコードの発行・印刷・既存QRのインポートは、アラーム一覧右上のQRボタンから行えます。",
              fontSize = 10.sp,
              color = Slate400,
              lineHeight = 14.sp
            )
          }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 5.5. Anti-oversleep repeated follow-up & full app lock (regular alarms only)
        if (!isAntiDoze) Card(
          modifier = Modifier.fillMaxWidth(),
          colors = CardDefaults.cardColors(containerColor = Slate950),
          shape = RoundedCornerShape(16.dp),
          border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (antiOversleepEnabled) OrangeAccent.copy(alpha = 0.65f) else Slate800
          )
        ) {
          Column(modifier = Modifier.padding(14.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
              ) {
                Icon(
                  imageVector = Icons.Default.Replay,
                  contentDescription = null,
                  tint = OrangeAccent,
                  modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                  Text(
                    text = "二度寝対策（再鳴動＋ロック）",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Slate100
                  )
                  Text(
                    text = if (antiOversleepEnabled) {
                      "停止の${antiOversleepIntervalMinutes}分後に同じ設定で再鳴動 × ${antiOversleepRepeatCount}回"
                    } else {
                      "オフ（初回のアラーム停止で終了）"
                    },
                    fontSize = 11.sp,
                    color = if (antiOversleepEnabled) OrangeAccent else Slate400
                  )
                }
              }
              Switch(
                checked = antiOversleepEnabled,
                onCheckedChange = { antiOversleepEnabled = it },
                modifier = Modifier.testTag("anti_oversleep_switch"),
                colors = SwitchDefaults.colors(
                  checkedThumbColor = OrangeAccent,
                  checkedTrackColor = Slate800
                )
              )
            }

            AnimatedVisibility(visible = antiOversleepEnabled) {
              Column(modifier = Modifier.padding(top = 12.dp)) {
                // Follow-up interval (minutes)
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Text(
                    text = "再鳴動までの時間",
                    fontSize = 12.sp,
                    color = Slate200
                  )
                  Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                      onClick = {
                        antiOversleepIntervalMinutes = AntiOversleepStateMachine
                          .clampIntervalMinutes(antiOversleepIntervalMinutes - 1)
                      },
                      modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Slate800)
                    ) {
                      Icon(
                        imageVector = Icons.Default.Remove,
                        contentDescription = "間隔を減らす",
                        tint = Slate200,
                        modifier = Modifier.size(16.dp)
                      )
                    }
                    Text(
                      text = "${antiOversleepIntervalMinutes}分後",
                      fontSize = 15.sp,
                      fontWeight = FontWeight.Bold,
                      color = OrangeAccent,
                      modifier = Modifier.padding(horizontal = 12.dp)
                    )
                    IconButton(
                      onClick = {
                        antiOversleepIntervalMinutes = AntiOversleepStateMachine
                          .clampIntervalMinutes(antiOversleepIntervalMinutes + 1)
                      },
                      modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Slate800)
                    ) {
                      Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "間隔を増やす",
                        tint = Slate200,
                        modifier = Modifier.size(16.dp)
                      )
                    }
                  }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                  listOf(3, 5, 10, 15, 30).forEach { mins ->
                    val isSelected = antiOversleepIntervalMinutes == mins
                    Box(
                      modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) OrangeAccent else Slate800)
                        .clickable { antiOversleepIntervalMinutes = mins }
                        .padding(vertical = 6.dp),
                      contentAlignment = Alignment.Center
                    ) {
                      Text(
                        text = "${mins}分",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isSelected) Color.White else Slate200
                      )
                    }
                  }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Repeat count
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Text(
                    text = "再鳴動の繰り返し回数",
                    fontSize = 12.sp,
                    color = Slate200
                  )
                  Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                      onClick = {
                        antiOversleepRepeatCount = AntiOversleepStateMachine
                          .clampRepeatCount(antiOversleepRepeatCount - 1)
                      },
                      modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Slate800)
                    ) {
                      Icon(
                        imageVector = Icons.Default.Remove,
                        contentDescription = "回数を減らす",
                        tint = Slate200,
                        modifier = Modifier.size(16.dp)
                      )
                    }
                    Text(
                      text = "${antiOversleepRepeatCount}回",
                      fontSize = 15.sp,
                      fontWeight = FontWeight.Bold,
                      color = OrangeAccent,
                      modifier = Modifier.padding(horizontal = 12.dp)
                    )
                    IconButton(
                      onClick = {
                        antiOversleepRepeatCount = AntiOversleepStateMachine
                          .clampRepeatCount(antiOversleepRepeatCount + 1)
                      },
                      modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Slate800)
                    ) {
                      Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "回数を増やす",
                        tint = Slate200,
                        modifier = Modifier.size(16.dp)
                      )
                    }
                  }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                  listOf(1, 2, 3, 5).forEach { count ->
                    val isSelected = antiOversleepRepeatCount == count
                    Box(
                      modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) OrangeAccent else Slate800)
                        .clickable { antiOversleepRepeatCount = count }
                        .padding(vertical = 6.dp),
                      contentAlignment = Alignment.Center
                    ) {
                      Text(
                        text = "${count}回",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isSelected) Color.White else Slate200
                      )
                    }
                  }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                  text = "※初回アラームが鳴ったあと、アプリを完全ロックします。停止してから${antiOversleepIntervalMinutes}分ごとに同じ設定（計算・QR・音量）で再鳴動し、最後の${antiOversleepRepeatCount}回目を停止するまでアラーム変更・削除・OFF切替だけでなく、設定アプリ・ユーザー補助解除・アンインストールもブロックします（Device Ownerまたはユーザー補助有効時）。",
                  fontSize = 11.sp,
                  color = Slate400,
                  lineHeight = 15.sp
                )

                Spacer(modifier = Modifier.height(14.dp))

                // Third-sleep prevention (nested under anti-oversleep)
                Column(
                  modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Slate900)
                    .border(
                      1.dp,
                      if (thirdSleepEnabled) CrimsonAlarm.copy(alpha = 0.6f) else Slate800,
                      RoundedCornerShape(12.dp)
                    )
                    .padding(12.dp)
                ) {
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                  ) {
                    Column(modifier = Modifier.weight(1f)) {
                      Text(
                        text = "三度寝対策（二度寝対策後に実行）",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = Slate100
                      )
                      Text(
                        text = if (thirdSleepEnabled) {
                          "完了の${thirdSleepIntervalMinutes}分後に同じ設定で再鳴動 × ${thirdSleepRepeatCount}回"
                        } else {
                          "オフ（二度寝対策の完了でロック解除）"
                        },
                        fontSize = 11.sp,
                        color = if (thirdSleepEnabled) CrimsonAlarm else Slate400
                      )
                    }
                    Switch(
                      checked = thirdSleepEnabled,
                      onCheckedChange = { thirdSleepEnabled = it },
                      modifier = Modifier.testTag("third_sleep_switch"),
                      colors = SwitchDefaults.colors(
                        checkedThumbColor = CrimsonAlarm,
                        checkedTrackColor = Slate800
                      )
                    )
                  }

                  AnimatedVisibility(visible = thirdSleepEnabled) {
                    Column(modifier = Modifier.padding(top = 12.dp)) {
                      Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                      ) {
                        Text(
                          text = "三度寝対策までの時間",
                          fontSize = 12.sp,
                          color = Slate200
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                          IconButton(
                            onClick = {
                              thirdSleepIntervalMinutes = AntiOversleepStateMachine
                                .clampIntervalMinutes(thirdSleepIntervalMinutes - 1)
                            },
                            modifier = Modifier
                              .size(30.dp)
                              .clip(CircleShape)
                              .background(Slate800)
                          ) {
                            Icon(
                              imageVector = Icons.Default.Remove,
                              contentDescription = "間隔を減らす",
                              tint = Slate200,
                              modifier = Modifier.size(16.dp)
                            )
                          }
                          Text(
                            text = "${thirdSleepIntervalMinutes}分後",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = CrimsonAlarm,
                            modifier = Modifier.padding(horizontal = 12.dp)
                          )
                          IconButton(
                            onClick = {
                              thirdSleepIntervalMinutes = AntiOversleepStateMachine
                                .clampIntervalMinutes(thirdSleepIntervalMinutes + 1)
                            },
                            modifier = Modifier
                              .size(30.dp)
                              .clip(CircleShape)
                              .background(Slate800)
                          ) {
                            Icon(
                              imageVector = Icons.Default.Add,
                              contentDescription = "間隔を増やす",
                              tint = Slate200,
                              modifier = Modifier.size(16.dp)
                            )
                          }
                        }
                      }

                      Spacer(modifier = Modifier.height(8.dp))

                      Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                      ) {
                        listOf(3, 5, 10, 15, 30).forEach { mins ->
                          val isSelected = thirdSleepIntervalMinutes == mins
                          Box(
                            modifier = Modifier
                              .weight(1f)
                              .clip(RoundedCornerShape(8.dp))
                              .background(if (isSelected) CrimsonAlarm else Slate800)
                              .clickable { thirdSleepIntervalMinutes = mins }
                              .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                          ) {
                            Text(
                              text = "${mins}分",
                              fontSize = 11.sp,
                              fontWeight = FontWeight.Bold,
                              color = if (isSelected) Color.White else Slate200
                            )
                          }
                        }
                      }

                      Spacer(modifier = Modifier.height(14.dp))

                      Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                      ) {
                        Text(
                          text = "三度寝対策の繰り返し回数",
                          fontSize = 12.sp,
                          color = Slate200
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                          IconButton(
                            onClick = {
                              thirdSleepRepeatCount = AntiOversleepStateMachine
                                .clampRepeatCount(thirdSleepRepeatCount - 1)
                            },
                            modifier = Modifier
                              .size(30.dp)
                              .clip(CircleShape)
                              .background(Slate800)
                          ) {
                            Icon(
                              imageVector = Icons.Default.Remove,
                              contentDescription = "回数を減らす",
                              tint = Slate200,
                              modifier = Modifier.size(16.dp)
                            )
                          }
                          Text(
                            text = "${thirdSleepRepeatCount}回",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = CrimsonAlarm,
                            modifier = Modifier.padding(horizontal = 12.dp)
                          )
                          IconButton(
                            onClick = {
                              thirdSleepRepeatCount = AntiOversleepStateMachine
                                .clampRepeatCount(thirdSleepRepeatCount + 1)
                            },
                            modifier = Modifier
                              .size(30.dp)
                              .clip(CircleShape)
                              .background(Slate800)
                          ) {
                            Icon(
                              imageVector = Icons.Default.Add,
                              contentDescription = "回数を増やす",
                              tint = Slate200,
                              modifier = Modifier.size(16.dp)
                            )
                          }
                        }
                      }

                      Spacer(modifier = Modifier.height(8.dp))

                      Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                      ) {
                        listOf(1, 2, 3, 5).forEach { count ->
                          val isSelected = thirdSleepRepeatCount == count
                          Box(
                            modifier = Modifier
                              .weight(1f)
                              .clip(RoundedCornerShape(8.dp))
                              .background(if (isSelected) CrimsonAlarm else Slate800)
                              .clickable { thirdSleepRepeatCount = count }
                              .padding(vertical = 6.dp),
                            contentAlignment = Alignment.Center
                          ) {
                            Text(
                              text = "${count}回",
                              fontSize = 11.sp,
                              fontWeight = FontWeight.Bold,
                              color = if (isSelected) Color.White else Slate200
                            )
                          }
                        }
                      }

                      Spacer(modifier = Modifier.height(10.dp))

                      Text(
                        text = "※二度寝対策の最後（${antiOversleepRepeatCount}回目）を停止したあとロックを維持したまま、${thirdSleepIntervalMinutes}分ごとに同じ設定で三度寝対策アラームを${thirdSleepRepeatCount}回鳴らします。",
                        fontSize = 11.sp,
                        color = Slate400,
                        lineHeight = 15.sp
                      )
                    }
                  }
                }
              }
            }
          }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 5.6. Inactivity monitoring (shared by Anti-Oversleep v2 and standalone Anti-Doze mode)
        if (isAntiDoze) {
          AntiOversleepV2SettingsCard(
            enabled = true,
            inactivityMinutes = antiOversleepV2InactivityMinutes,
            confirmSeconds = antiOversleepV2ConfirmSeconds,
            monitorMinutes = antiOversleepV2MonitorMinutes,
            onEnabledChange = {},
            onInactivityMinutesChange = { mins ->
              antiOversleepV2InactivityMinutes = mins
              if (antiOversleepV2MonitorMinutes < mins) {
                antiOversleepV2MonitorMinutes = AntiOversleepV2StateMachine.clampMonitorMinutes(mins)
              }
            },
            onConfirmSecondsChange = { antiOversleepV2ConfirmSeconds = it },
            onMonitorMinutesChange = { mins ->
              antiOversleepV2MonitorMinutes = mins.coerceAtLeast(antiOversleepV2InactivityMinutes)
            },
            title = "寝落ち検知設定（操作監視・警告）",
            enabledSummary = { inactivity, confirm, monitor ->
              "${inactivity}分無操作で警告・${confirm}秒未確認で鳴動（監視${monitor}分）"
            },
            inactivityLabel = "寝落ちと判断する無操作時間",
            confirmLabel = "「寝落ちしていませんか？」確認猶予",
            monitorLabel = "寝落ち対策を続ける合計時間",
            helperText = "※追加した時点からすぐに操作監視を開始します。スマホの「物理的な動き」と「画面操作」が${antiOversleepV2InactivityMinutes}分間途絶えると、強いバイブ（イヤホン接続時は優しい音）と確認画面で警告し、${antiOversleepV2ConfirmSeconds}秒以内に確認されなければ、ここで設定したアラーム設定（難易度・問題数・QR・音量・バイブ）で鳴動します。",
            accentColor = IndigoDoze,
            showToggle = false,
            useBedtimeIcon = true,
          )
        } else {
          AntiOversleepV2SettingsCard(
            enabled = antiOversleepV2Enabled,
            inactivityMinutes = antiOversleepV2InactivityMinutes,
            confirmSeconds = antiOversleepV2ConfirmSeconds,
            monitorMinutes = antiOversleepV2MonitorMinutes,
            onEnabledChange = { antiOversleepV2Enabled = it },
            onInactivityMinutesChange = { mins ->
              antiOversleepV2InactivityMinutes = mins
              if (antiOversleepV2MonitorMinutes < mins) {
                antiOversleepV2MonitorMinutes = AntiOversleepV2StateMachine.clampMonitorMinutes(mins)
              }
            },
            onConfirmSecondsChange = { antiOversleepV2ConfirmSeconds = it },
            onMonitorMinutesChange = { mins ->
              antiOversleepV2MonitorMinutes = mins.coerceAtLeast(antiOversleepV2InactivityMinutes)
            },
          )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 6. Volume Configuration Card (with Device Volume Respect toggle)
        Card(
          modifier = Modifier.fillMaxWidth(),
          colors = CardDefaults.cardColors(containerColor = Slate950),
          shape = RoundedCornerShape(16.dp),
          border = androidx.compose.foundation.BorderStroke(1.dp, Slate800)
        ) {
          Column(modifier = Modifier.padding(14.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                  imageVector = if (useDeviceVolume) Icons.Default.VolumeDown else Icons.Default.VolumeUp,
                  contentDescription = null,
                  tint = if (useDeviceVolume) SkyInfo else AmberPrimary,
                  modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Column {
                  Text(
                    text = "端末の音量設定を遵守",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Slate100
                  )
                  Text(
                    text = if (useDeviceVolume) "端末の現在音量を使用" else "アプリで音量を固定・ロック",
                    fontSize = 11.sp,
                    color = Slate400
                  )
                }
              }

              Switch(
                checked = useDeviceVolume,
                onCheckedChange = { useDeviceVolume = it },
                modifier = Modifier.testTag("device_volume_switch"),
                colors = SwitchDefaults.colors(
                  checkedThumbColor = SkyInfo,
                  checkedTrackColor = Slate800,
                  uncheckedThumbColor = AmberPrimary,
                  uncheckedTrackColor = Slate800
                )
              )
            }

            // Custom Volume Slider (shown when NOT respecting device volume)
            AnimatedVisibility(visible = !useDeviceVolume) {
              Column(modifier = Modifier.padding(top = 10.dp)) {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  horizontalArrangement = Arrangement.SpaceBetween,
                  verticalAlignment = Alignment.CenterVertically
                ) {
                  Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                      imageVector = Icons.Default.Lock,
                      contentDescription = null,
                      tint = AmberPrimary,
                      modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                      text = "固定アラーム音量",
                      fontSize = 12.sp,
                      color = Slate200
                    )
                  }
                  Text(
                    text = "${volumePercent.toInt()}%",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = AmberPrimary
                  )
                }

                Slider(
                  value = volumePercent,
                  onValueChange = { volumePercent = it },
                  valueRange = 10f..100f,
                  steps = 17,
                  modifier = Modifier
                    .fillMaxWidth()
                    .testTag("volume_slider"),
                  colors = SliderDefaults.colors(
                    thumbColor = AmberPrimary,
                    activeTrackColor = AmberPrimary,
                    inactiveTrackColor = Slate800
                  )
                )

                Text(
                  text = "※鳴動中に音量キーで下げられても、自動で ${volumePercent.toInt()}% に強制復帰して鳴り続けます。端末のアラーム音量設定は鳴動中のみ変更し、解除後に元へ戻します。",
                  fontSize = 11.sp,
                  color = Slate400,
                  lineHeight = 15.sp
                )
              }
            }
          }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 7. Vibration Switch
        Card(
          modifier = Modifier.fillMaxWidth(),
          colors = CardDefaults.cardColors(containerColor = Slate950),
          shape = RoundedCornerShape(16.dp),
          border = androidx.compose.foundation.BorderStroke(1.dp, Slate800)
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(
                imageVector = Icons.Default.Vibration,
                contentDescription = null,
                tint = AmberPrimary,
                modifier = Modifier.size(18.dp)
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = "バイブレーション",
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = Slate100
              )
            }
            Switch(
              checked = vibrate,
              onCheckedChange = { vibrate = it },
              modifier = Modifier.testTag("vibrate_switch"),
              colors = SwitchDefaults.colors(
                checkedThumbColor = AmberPrimary,
                checkedTrackColor = Slate800
              )
            )
          }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Action Buttons: Cancel and Save
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
          OutlinedButton(
            onClick = onDismiss,
            modifier = Modifier
              .weight(1f)
              .height(50.dp)
              .testTag("cancel_alarm_button"),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Slate400)
          ) {
            Text("キャンセル")
          }

          Button(
            onClick = {
              val alarm = AlarmEntity(
                id = initialAlarm?.id ?: 0L,
                hour = hour,
                minute = minute,
                label = label.ifBlank { if (isAntiDoze) "寝落ち対策" else "アラーム" },
                isEnabled = if (isAntiDoze) (initialAlarm == null || initialAlarm.isEnabled) else true,
                daysOfWeek = if (isAntiDoze) 0 else daysOfWeek,
                difficulty = difficulty,
                requiredCorrectCount = requiredCount,
                useDeviceVolume = useDeviceVolume,
                volumePercent = volumePercent.toInt(),
                vibrate = vibrate,
                qrRequired = qrRequired,
                antiOversleepEnabled = if (isAntiDoze) false else antiOversleepEnabled,
                antiOversleepIntervalMinutes = antiOversleepIntervalMinutes,
                antiOversleepRepeatCount = antiOversleepRepeatCount,
                thirdSleepEnabled = !isAntiDoze && antiOversleepEnabled && thirdSleepEnabled,
                thirdSleepIntervalMinutes = thirdSleepIntervalMinutes,
                thirdSleepRepeatCount = thirdSleepRepeatCount,
                antiOversleepV2Enabled = if (isAntiDoze) true else antiOversleepV2Enabled,
                antiOversleepV2InactivityMinutes = antiOversleepV2InactivityMinutes,
                antiOversleepV2ConfirmSeconds = antiOversleepV2ConfirmSeconds,
                antiOversleepV2MonitorMinutes = antiOversleepV2MonitorMinutes.coerceAtLeast(
                  antiOversleepV2InactivityMinutes
                ),
                isAntiDoze = isAntiDoze,
              )
              onSave(alarm)
            },
            modifier = Modifier
              .weight(1f)
              .height(50.dp)
              .testTag("save_alarm_button"),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = headerAccent,
              contentColor = Slate950
            )
          ) {
            Text(
              text = if (isAntiDoze && initialAlarm == null) "追加して開始" else "保存する",
              fontWeight = FontWeight.Bold
            )
          }
        }
      }
    }
  }
}

@Composable
fun QuickDayPresetChip(
  label: String,
  isSelected: Boolean,
  onClick: () -> Unit
) {
  Box(
    modifier = Modifier
      .clip(RoundedCornerShape(8.dp))
      .background(if (isSelected) AmberPrimary else Slate800)
      .clickable { onClick() }
      .padding(horizontal = 10.dp, vertical = 6.dp),
    contentAlignment = Alignment.Center
  ) {
    Text(
      text = label,
      fontSize = 11.sp,
      fontWeight = FontWeight.Bold,
      color = if (isSelected) Slate950 else Slate200
    )
  }
}

@Composable
fun DifficultyButton(
  label: String,
  sample: String,
  isSelected: Boolean,
  modifier: Modifier = Modifier,
  onClick: () -> Unit
) {
  Box(
    modifier = modifier
      .clip(RoundedCornerShape(12.dp))
      .background(if (isSelected) AmberPrimary else Slate800)
      .border(
        1.dp,
        if (isSelected) AmberPrimary else Slate700,
        RoundedCornerShape(12.dp)
      )
      .clickable { onClick() }
      .padding(vertical = 10.dp, horizontal = 6.dp),
    contentAlignment = Alignment.Center
  ) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
      Text(
        text = label,
        fontSize = 13.sp,
        fontWeight = FontWeight.Bold,
        color = if (isSelected) Slate950 else Slate100
      )
      Spacer(modifier = Modifier.height(2.dp))
      Text(
        text = sample,
        fontSize = 9.sp,
        color = if (isSelected) Slate900 else Slate400
      )
    }
  }
}
