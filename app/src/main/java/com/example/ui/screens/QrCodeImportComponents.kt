package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ui.components.QrScannerView
import com.example.ui.theme.AmberPrimary
import com.example.ui.theme.CrimsonAlarm
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.SkyInfo
import com.example.ui.theme.Slate100
import com.example.ui.theme.Slate200
import com.example.ui.theme.Slate400
import com.example.ui.theme.Slate700
import com.example.ui.theme.Slate800
import com.example.ui.theme.Slate900
import com.example.ui.theme.Slate950
import com.example.util.QrUnlockPayload

/**
 * Card on [QrCodeSetupScreen] allowing users to restore an already-printed or saved MathWake
 * QR code after reinstalling the app, either via the live camera or from a photo.
 */
@Composable
internal fun QrCodeImportCard(
  isImportingPhoto: Boolean,
  importError: String?,
  onImportFromCamera: () -> Unit,
  onImportFromPhoto: () -> Unit,
) {
  Card(
    modifier = Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(containerColor = Slate900),
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(1.dp, SkyInfo.copy(alpha = 0.4f))
  ) {
    Column(modifier = Modifier.padding(14.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
          modifier = Modifier
            .size(34.dp)
            .background(SkyInfo.copy(alpha = 0.16f), CircleShape),
          contentAlignment = Alignment.Center
        ) {
          Icon(
            imageVector = Icons.Default.QrCodeScanner,
            contentDescription = null,
            tint = SkyInfo,
            modifier = Modifier.size(18.dp)
          )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "既存のQRコードをインポート",
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = Slate100
          )
          Text(
            text = "再インストール後など、印刷済み・保存済みのMathWake QRコードをそのまま再利用できます。",
            fontSize = 11.sp,
            color = Slate400,
            lineHeight = 15.sp
          )
        }
      }

      Spacer(modifier = Modifier.height(12.dp))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
      ) {
        OutlinedButton(
          onClick = onImportFromCamera,
          enabled = !isImportingPhoto,
          modifier = Modifier
            .weight(1f)
            .height(48.dp)
            .testTag("qr_import_camera_button"),
          shape = RoundedCornerShape(12.dp),
          border = BorderStroke(1.dp, SkyInfo.copy(alpha = 0.65f)),
          colors = ButtonDefaults.outlinedButtonColors(contentColor = Slate100)
        ) {
          Icon(
            imageVector = Icons.Default.CameraAlt,
            contentDescription = null,
            tint = SkyInfo,
            modifier = Modifier.size(18.dp)
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text("カメラで読む", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }

        OutlinedButton(
          onClick = onImportFromPhoto,
          enabled = !isImportingPhoto,
          modifier = Modifier
            .weight(1f)
            .height(48.dp)
            .testTag("qr_import_photo_button"),
          shape = RoundedCornerShape(12.dp),
          border = BorderStroke(1.dp, Slate700),
          colors = ButtonDefaults.outlinedButtonColors(contentColor = Slate100)
        ) {
          Icon(
            imageVector = Icons.Default.PhotoLibrary,
            contentDescription = null,
            tint = AmberPrimary,
            modifier = Modifier.size(18.dp)
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text("写真から読む", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
      }

      AnimatedVisibility(visible = isImportingPhoto) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.Center
        ) {
          CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp,
            color = SkyInfo
          )
          Spacer(modifier = Modifier.width(8.dp))
          Text(
            text = "画像からQRコードを読み取っています...",
            fontSize = 12.sp,
            color = Slate200
          )
        }
      }

      AnimatedVisibility(visible = importError != null) {
        importError?.let { message ->
          Surface(
            modifier = Modifier
              .fillMaxWidth()
              .padding(top = 10.dp)
              .testTag("qr_import_error_banner"),
            color = CrimsonAlarm.copy(alpha = 0.14f),
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, CrimsonAlarm.copy(alpha = 0.45f))
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              Icon(
                imageVector = Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = CrimsonAlarm,
                modifier = Modifier.size(16.dp)
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(
                text = message,
                fontSize = 11.sp,
                color = Slate100,
                lineHeight = 15.sp
              )
            }
          }
        }
      }
    }
  }
}

/**
 * Full-screen in-app camera scanner dialog for importing a previously printed MathWake QR code.
 */
@Composable
internal fun QrCodeCameraImportDialog(
  errorMessage: String?,
  onQrDetected: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(
      usePlatformDefaultWidth = false,
      dismissOnBackPress = true,
      dismissOnClickOutside = false,
    )
  ) {
    Box(
      modifier = Modifier
        .fillMaxSize()
        .background(Color.Black)
    ) {
      QrScannerView(
        modifier = Modifier
          .fillMaxSize()
          .windowInsetsPadding(WindowInsets.safeDrawing),
        onQrDetected = onQrDetected,
      )

      // Top overlay bar with title, guidance, and close button
      Column(
        modifier = Modifier
          .align(Alignment.TopCenter)
          .fillMaxWidth()
          .background(Slate950.copy(alpha = 0.82f))
          .windowInsetsPadding(
            WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
          )
          .padding(horizontal = 12.dp, vertical = 8.dp)
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          Column(modifier = Modifier.weight(1f).padding(start = 8.dp)) {
            Text(
              text = "既存のQRコードをスキャン",
              fontSize = 16.sp,
              fontWeight = FontWeight.Bold,
              color = Slate100
            )
            Text(
              text = "印刷済みのMathWake起床QRコードを枠内に映してください",
              fontSize = 12.sp,
              color = Slate400
            )
          }
          IconButton(
            onClick = onDismiss,
            modifier = Modifier.testTag("qr_import_camera_close")
          ) {
            Icon(
              imageVector = Icons.Default.Close,
              contentDescription = "閉じる",
              tint = Slate100,
              modifier = Modifier.size(24.dp)
            )
          }
        }

        AnimatedVisibility(visible = errorMessage != null) {
          errorMessage?.let { message ->
            Surface(
              modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp, start = 4.dp, end = 4.dp, bottom = 4.dp),
              color = CrimsonAlarm.copy(alpha = 0.9f),
              shape = RoundedCornerShape(10.dp)
            ) {
              Text(
                text = message,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
              )
            }
          }
        }
      }
    }
  }
}

/**
 * Confirmation dialog shown after a valid MathWake QR code is detected via camera or photo,
 * before overwriting the currently stored unlock token.
 */
@Composable
internal fun QrCodeImportConfirmDialog(
  candidateToken: String,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = Icons.Default.CheckCircle,
          contentDescription = null,
          tint = EmeraldSuccess,
          modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = "既存のQRコードを読み取りました",
          color = Slate100,
          fontWeight = FontWeight.Bold,
          fontSize = 17.sp
        )
      }
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text = "このQRコードを現在の解除用QRコードとして設定します。現在画面に表示されているQRコードは上書きされます。",
          color = Slate400,
          fontSize = 13.sp,
          lineHeight = 19.sp
        )
        Surface(
          color = Slate950,
          shape = RoundedCornerShape(10.dp),
          border = BorderStroke(1.dp, Slate800)
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Text(
              text = "QRコードID",
              fontSize = 11.sp,
              color = Slate400
            )
            Text(
              text = QrUnlockPayload.formatShortFingerprint(candidateToken),
              fontSize = 13.sp,
              fontWeight = FontWeight.Bold,
              fontFamily = FontFamily.Monospace,
              color = SkyInfo
            )
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = onConfirm,
        modifier = Modifier.testTag("qr_import_confirm_button"),
        colors = ButtonDefaults.buttonColors(containerColor = AmberPrimary)
      ) {
        Text("このQRコードを使う", fontWeight = FontWeight.Bold, color = Slate950)
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        modifier = Modifier.testTag("qr_import_cancel_button")
      ) {
        Text("キャンセル", color = Slate400)
      }
    },
    containerColor = Slate900
  )
}
