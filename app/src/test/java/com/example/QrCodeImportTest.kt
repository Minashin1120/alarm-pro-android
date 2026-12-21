package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.util.QrCodeDecoder
import com.example.util.QrCodeEncoder
import com.example.util.QrUnlockManager
import com.example.util.QrUnlockPayload
import com.example.util.addWhiteBorder
import com.example.util.calculateInSampleSize
import com.example.util.decodeArgbPixels
import com.example.util.flattenArgbOnWhite
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QrCodeImportTest {

  @Test
  fun extractToken_acceptsValidMathWakePayloadAndRejectsOthers() {
    val token = QrUnlockPayload.generateToken(Random(101))
    val payload = QrUnlockPayload.encode(token)

    assertEquals(token, QrUnlockPayload.extractToken(payload))
    assertEquals(token, QrUnlockPayload.extractToken("  $payload\n"))

    assertNull(QrUnlockPayload.extractToken(null))
    assertNull(QrUnlockPayload.extractToken(""))
    assertNull(QrUnlockPayload.extractToken("https://example.com"))
    assertNull(QrUnlockPayload.extractToken("MATHWAKE2:$token"))
    assertNull(QrUnlockPayload.extractToken("MATHWAKE1:SHORT"))
    // Excludes 0/O/1/I and lowercase characters
    assertNull(QrUnlockPayload.extractToken("MATHWAKE1:00000000000000000000000000000000"))
    assertNull(QrUnlockPayload.extractToken("MATHWAKE1:${token.lowercase()}"))
  }

  @Test
  fun formatShortFingerprint_masksMiddleOfToken() {
    val token = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    assertEquals("ABCD••••6789", QrUnlockPayload.formatShortFingerprint(token))
  }

  @Test
  fun calculateInSampleSize_downsamplesLargeImagesByPowersOfTwo() {
    assertEquals(1, calculateInSampleSize(1024, 1024, 2048))
    assertEquals(1, calculateInSampleSize(2048, 1500, 2048))
    assertEquals(2, calculateInSampleSize(4000, 3000, 2048))
    assertEquals(4, calculateInSampleSize(8000, 6000, 2048))
    assertEquals(1, calculateInSampleSize(0, 0, 2048))
  }

  @Test
  fun decodeArgbPixels_decodesStandardTransparentAndInvertedQrCodes() {
    val token = QrUnlockPayload.generateToken(Random(202))
    val payload = QrUnlockPayload.encode(token)
    val size = 320
    val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, size, size)

    // Standard black on white
    val standardPixels = IntArray(size * size) { i ->
      val x = i % size
      val y = i / size
      if (matrix[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }
    assertEquals(payload, decodeArgbPixels(standardPixels, size, size))

    // Transparent background (alpha = 0) with opaque black modules
    val transparentPixels = IntArray(size * size) { i ->
      val x = i % size
      val y = i / size
      if (matrix[x, y]) 0xFF000000.toInt() else 0x00000000
    }
    assertEquals(payload, decodeArgbPixels(transparentPixels, size, size))

    // Inverted (white modules on black background)
    val invertedPixels = IntArray(size * size) { i ->
      val x = i % size
      val y = i / size
      if (matrix[x, y]) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
    }
    assertEquals(payload, decodeArgbPixels(invertedPixels, size, size))

    // Blank image returns null without throwing
    val blank = IntArray(64 * 64) { 0xFFFFFFFF.toInt() }
    assertNull(decodeArgbPixels(blank, 64, 64))
  }

  @Test
  fun flattenArgbOnWhite_compositesTransparentAndSemiTransparentPixels() {
    val input = intArrayOf(
      0x00000000, // Fully transparent -> white
      0xFF123456.toInt(), // Fully opaque -> unchanged
      0x80000000.toInt(), // ~50% black over white -> mid-gray
    )
    val flattened = flattenArgbOnWhite(input)
    assertEquals(0xFFFFFFFF.toInt(), flattened[0])
    assertEquals(0xFF123456.toInt(), flattened[1])
    val r = (flattened[2] ushr 16) and 0xFF
    assertTrue("Expected semi-transparent black over white to blend to gray, got $r", r in 120..135)
  }

  @Test
  fun addWhiteBorder_padsImageWithOpaqueWhitePixels() {
    val input = intArrayOf(
      0xFF000000.toInt(), 0xFF112233.toInt(),
      0xFF445566.toInt(), 0xFF778899.toInt(),
    )
    val padded = addWhiteBorder(input, width = 2, height = 2, borderPx = 1)
    assertEquals(16, padded.size)
    // Top row is all white
    assertEquals(0xFFFFFFFF.toInt(), padded[0])
    assertEquals(0xFFFFFFFF.toInt(), padded[3])
    // Center 2x2 matches input
    assertEquals(0xFF000000.toInt(), padded[1 * 4 + 1])
    assertEquals(0xFF112233.toInt(), padded[1 * 4 + 2])
    assertEquals(0xFF445566.toInt(), padded[2 * 4 + 1])
    assertEquals(0xFF778899.toInt(), padded[2 * 4 + 2])
    // Bottom row is all white
    assertEquals(0xFFFFFFFF.toInt(), padded[12])
    assertEquals(0xFFFFFFFF.toInt(), padded[15])
  }

  @Test
  fun decodeArgbPixels_decodesZeroMarginCroppedQrCode() {
    val token = QrUnlockPayload.generateToken(Random(404))
    val payload = QrUnlockPayload.encode(token)
    val size = 320
    val matrix = QRCodeWriter().encode(
      payload,
      BarcodeFormat.QR_CODE,
      size,
      size,
      mapOf(EncodeHintType.MARGIN to 0),
    )
    val zeroMarginPixels = IntArray(size * size) { i ->
      val x = i % size
      val y = i / size
      if (matrix[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }
    assertEquals(payload, decodeArgbPixels(zeroMarginPixels, size, size))
  }

  @Test
  fun decodeUri_roundTripsShared1024PngFile() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val token = QrUnlockPayload.generateToken(Random(505))
    val payload = QrUnlockPayload.encode(token)
    val bitmap = QrCodeEncoder.generate(payload, 1024)

    // Verify in-memory PNG compression round-trip matches QrCodeExporter.share()
    val pngBytes = ByteArrayOutputStream().use { out ->
      assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
      out.toByteArray()
    }
    val reloaded = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size)
    assertNotNull(reloaded)
    assertEquals(payload, QrCodeDecoder.decodeBitmap(reloaded))

    val tempFile = File.createTempFile("mathwake_qr_test", ".png", context.cacheDir)
    try {
      FileOutputStream(tempFile).use { it.write(pngBytes) }
      assertEquals(payload, QrCodeDecoder.decodeUri(context, Uri.fromFile(tempFile)))
    } finally {
      tempFile.delete()
    }
  }

  @Test
  fun qrUnlockManager_importPayloadRoundTripsThroughEncoderAndBitmapDecoder() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val originalToken = QrUnlockPayload.generateToken(Random(303))
    val originalPayload = QrUnlockPayload.encode(originalToken)
    val printedBitmap = QrCodeEncoder.generate(originalPayload, 512)

    // Simulate reinstall by generating a different fresh token on the device first
    val newTokenAfterReinstall = QrUnlockManager.regenerate(context)
    assertTrue(newTokenAfterReinstall != originalToken)

    // Decode the previously printed QR image and import it
    val decoded = QrCodeDecoder.decodeBitmap(printedBitmap)
    assertEquals(originalPayload, decoded)

    val imported = QrUnlockManager.importPayload(context, decoded)
    assertEquals(originalToken, imported)
    assertEquals(originalToken, QrUnlockManager.getToken(context))
    assertTrue(QrUnlockPayload.isValid(decoded, QrUnlockManager.getToken(context)))

    // Invalid payloads must not overwrite the stored token
    assertNull(QrUnlockManager.importPayload(context, "https://example.com"))
    assertNull(QrUnlockManager.importToken(context, "invalid"))
    assertEquals(originalToken, QrUnlockManager.getToken(context))
    assertNotNull(QrUnlockManager.getToken(context))
  }
}
