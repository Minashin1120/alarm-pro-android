package com.example

import android.app.Application
import androidx.camera.camera2.Camera2Config
import androidx.camera.core.CameraXConfig
import com.example.util.AccessibilityWatchdog
import com.example.util.DirectBootStorage

/**
 * Direct-Boot-safe Application class.
 *
 * Implements [CameraXConfig.Provider] directly so CameraX (in-app QR scanner) does not depend on
 * `MetadataHolderService` lookup via PackageManager, which fails during Direct Boot (BFU) on Pixel
 * and other Android devices because CameraX's internal metadata service is not `directBootAware`.
 */
class MathWakeApplication : Application(), CameraXConfig.Provider {

  override fun onCreate() {
    super.onCreate()
    // No-op during Direct Boot (BFU); immediately migrates pre-Direct-Boot CE data to Device
    // Protected Storage on the first unlocked launch after an app update.
    DirectBootStorage.migrateIfUnlocked(this)
    AccessibilityWatchdog.initialize(this)
  }

  override fun getCameraXConfig(): CameraXConfig = Camera2Config.defaultConfig()
}
