package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.Slate100
import com.example.ui.theme.Slate200
import com.example.ui.theme.Slate400
import com.example.ui.theme.Slate800
import com.example.ui.theme.Slate950
import com.example.ui.theme.TealV2
import com.example.util.AntiOversleepV2StateMachine

/**
 * Reusable configuration card for inactivity monitoring (shared by Anti-Oversleep v2 and
 * standalone Anti-Doze mode inside [AddEditAlarmDialog]).
 */
@Composable
fun AntiOversleepV2SettingsCard(
  enabled: Boolean,
  inactivityMinutes: Int,
  confirmSeconds: Int,
  monitorMinutes: Int,
  onEnabledChange: (Boolean) -> Unit,
  onInactivityMinutesChange: (Int) -> Unit,
  onConfirmSecondsChange: (Int) -> Unit,
  onMonitorMinutesChange: (Int) -> Unit,
  title: String = "二度寝対策v2（操作監視・起床確認）",
  disabledSubtitle: String = "オフ（物理＋画面操作の監視なし）",
  enabledSummary: (inactivity: Int, confirm: Int, monitor: Int) -> String = { inactivity, confirm, monitor ->
    "${inactivity}分無操作で警告・${confirm}秒未確認で再鳴動（監視${monitor}分）"
  },
  inactivityLabel: String = "寝ていると判断する無操作時間",
  confirmLabel: String = "「起きてますか？」確認ボタンの猶予",
  monitorLabel: String = "起床後に監視を続ける合計時間",
  helperText: String = "※アラーム停止後、スマホの「物理的な動き（持ち上げ・傾き・手持ち操作）」と「ソフトウェア操作（ロック解除中の画面利用）」の両方が${inactivityMinutes}分間検知されないと寝ていると判断します。ブーブーと1回のバイブレーションでロック画面越しに「起きてますか？」と警告し、${confirmSeconds}秒以内に確認ボタンが押されなければ同じ設定でアラームが再鳴動します。",
  accentColor: Color = TealV2,
  showToggle: Boolean = true,
  useBedtimeIcon: Boolean = false,
) {
  val isExpanded = enabled || !showToggle
  Card(
    modifier = Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(containerColor = Slate950),
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(
      1.dp,
      if (isExpanded) accentColor.copy(alpha = 0.7f) else Slate800,
    ),
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.weight(1f),
        ) {
          Icon(
            imageVector = if (useBedtimeIcon) Icons.Default.Bedtime else Icons.Default.Sensors,
            contentDescription = null,
            tint = accentColor,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(8.dp))
          Column {
            Text(
              text = title,
              fontSize = 14.sp,
              fontWeight = FontWeight.Bold,
              color = Slate100,
            )
            Text(
              text = if (isExpanded) {
                enabledSummary(inactivityMinutes, confirmSeconds, monitorMinutes)
              } else {
                disabledSubtitle
              },
              fontSize = 11.sp,
              color = if (isExpanded) accentColor else Slate400,
            )
          }
        }
        if (showToggle) {
          Switch(
            checked = enabled,
            onCheckedChange = onEnabledChange,
            modifier = Modifier.testTag("anti_oversleep_v2_switch"),
            colors = SwitchDefaults.colors(
              checkedThumbColor = accentColor,
              checkedTrackColor = Slate800,
            ),
          )
        }
      }

      AnimatedVisibility(visible = isExpanded) {
        Column(modifier = Modifier.padding(top = 12.dp)) {
          // 1. Inactivity threshold (minutes)
          V2StepperRow(
            title = inactivityLabel,
            valueText = "${inactivityMinutes}分",
            decContentDesc = "無操作時間を減らす",
            incContentDesc = "無操作時間を増やす",
            decTestTag = "v2_inactivity_dec_button",
            incTestTag = "v2_inactivity_inc_button",
            accentColor = accentColor,
            onDecrement = {
              onInactivityMinutesChange(
                AntiOversleepV2StateMachine.clampInactivityMinutes(inactivityMinutes - 1)
              )
            },
            onIncrement = {
              onInactivityMinutesChange(
                AntiOversleepV2StateMachine.clampInactivityMinutes(inactivityMinutes + 1)
              )
            },
          )

          V2PresetChipRow(
            values = listOf(2, 3, 5, 10, 15),
            selectedValue = inactivityMinutes,
            formatLabel = { "${it}分" },
            accentColor = accentColor,
            onSelect = { onInactivityMinutesChange(it) },
          )

          Spacer(modifier = Modifier.height(10.dp))

          // 2. Confirmation grace period (seconds)
          V2StepperRow(
            title = confirmLabel,
            valueText = "${confirmSeconds}秒",
            decContentDesc = "猶予時間を減らす",
            incContentDesc = "猶予時間を増やす",
            decTestTag = "v2_confirm_dec_button",
            incTestTag = "v2_confirm_inc_button",
            accentColor = accentColor,
            onDecrement = {
              onConfirmSecondsChange(
                AntiOversleepV2StateMachine.clampConfirmSeconds(confirmSeconds - 5)
              )
            },
            onIncrement = {
              onConfirmSecondsChange(
                AntiOversleepV2StateMachine.clampConfirmSeconds(confirmSeconds + 5)
              )
            },
          )

          V2PresetChipRow(
            values = listOf(15, 30, 45, 60),
            selectedValue = confirmSeconds,
            formatLabel = { "${it}秒" },
            accentColor = accentColor,
            onSelect = { onConfirmSecondsChange(it) },
          )

          Spacer(modifier = Modifier.height(10.dp))

          // 3. Total monitoring duration (minutes)
          V2StepperRow(
            title = monitorLabel,
            valueText = "${monitorMinutes}分",
            decContentDesc = "監視時間を減らす",
            incContentDesc = "監視時間を増やす",
            decTestTag = "v2_monitor_dec_button",
            incTestTag = "v2_monitor_inc_button",
            accentColor = accentColor,
            onDecrement = {
              onMonitorMinutesChange(
                AntiOversleepV2StateMachine.clampMonitorMinutes(monitorMinutes - 5)
              )
            },
            onIncrement = {
              onMonitorMinutesChange(
                AntiOversleepV2StateMachine.clampMonitorMinutes(monitorMinutes + 5)
              )
            },
          )

          V2PresetChipRow(
            values = listOf(15, 30, 45, 60),
            selectedValue = monitorMinutes,
            formatLabel = { "${it}分" },
            accentColor = accentColor,
            onSelect = { onMonitorMinutesChange(it) },
          )

          Spacer(modifier = Modifier.height(10.dp))

          Text(
            text = helperText,
            fontSize = 11.sp,
            color = Slate400,
            lineHeight = 16.sp,
          )
        }
      }
    }
  }
}

@Composable
private fun V2StepperRow(
  title: String,
  valueText: String,
  decContentDesc: String,
  incContentDesc: String,
  decTestTag: String,
  incTestTag: String,
  accentColor: Color = TealV2,
  onDecrement: () -> Unit,
  onIncrement: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = title,
      fontSize = 12.sp,
      color = Slate200,
      modifier = Modifier.weight(1f),
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
      IconButton(
        onClick = onDecrement,
        modifier = Modifier.testTag(decTestTag),
      ) {
        Box(
          modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(Slate800),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Default.Remove,
            contentDescription = decContentDesc,
            tint = Slate200,
            modifier = Modifier.size(16.dp),
          )
        }
      }
      Text(
        text = valueText,
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        color = accentColor,
        modifier = Modifier.padding(horizontal = 4.dp),
      )
      IconButton(
        onClick = onIncrement,
        modifier = Modifier.testTag(incTestTag),
      ) {
        Box(
          modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(Slate800),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Default.Add,
            contentDescription = incContentDesc,
            tint = Slate200,
            modifier = Modifier.size(16.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun V2PresetChipRow(
  values: List<Int>,
  selectedValue: Int,
  formatLabel: (Int) -> String,
  accentColor: Color = TealV2,
  onSelect: (Int) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    values.forEach { value ->
      val isSelected = selectedValue == value
      Box(
        modifier = Modifier
          .weight(1f)
          .minimumInteractiveComponentSize()
          .clip(RoundedCornerShape(8.dp))
          .background(if (isSelected) accentColor else Slate800)
          .clickable { onSelect(value) }
          .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = formatLabel(value),
          fontSize = 11.sp,
          fontWeight = FontWeight.Bold,
          color = if (isSelected) Slate950 else Slate200,
        )
      }
    }
  }
}
