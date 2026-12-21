package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.camera.core.ImageProxy
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import java.nio.ByteBuffer

/**
 * Decodes a QR code from a CameraX [ImageProxy] or from an imported photo ([Bitmap] / [Uri]).
 *
 * For CameraX frames, only the Y (luminance) plane is used. The frame is decoded in the orientation
 * the camera delivered it: ZXing's QR detector locates the three finder patterns in any orientation,
 * so `ImageInfo.rotationDegrees` must NOT be applied here.
 *
 * Do not rotate a [PlanarYUVLuminanceSource]: it does not support rotation and
 * `LuminanceSource.rotateCounterClockwise()` throws `UnsupportedOperationException`. Doing that
 * returned no result at all on portrait phones, where the sensor reports 90 degrees.
 */
object QrCodeDecoder {

  private const val MAX_PHOTO_DECODE_DIMENSION = 2048
  private const val FALLBACK_DOWNSCALE_THRESHOLD = 960
  private const val FALLBACK_DOWNSCALE_TARGET = 800

  fun decode(image: ImageProxy): String? {
    val plane = image.planes.firstOrNull() ?: return null
    val width = image.width
    val height = image.height
    if (width <= 0 || height <= 0) return null

    val luminance = extractLuminance(
      buffer = plane.buffer,
      rowStride = plane.rowStride,
      pixelStride = plane.pixelStride,
      width = width,
      height = height,
    ) ?: return null
    return decodeLuminance(luminance, width, height)
  }

  /**
   * Decodes a QR code from an image [Uri] (for example, returned by Android Photo Picker).
   * Bounds-checks and downsamples large photos to avoid OutOfMemoryError.
   */
  fun decodeUri(context: Context, uri: Uri): String? {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    try {
      resolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, bounds)
      } ?: return null
    } catch (_: Exception) {
      return null
    }

    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    val decodeOptions = BitmapFactory.Options().apply {
      inSampleSize = calculateInSampleSize(
        width = bounds.outWidth,
        height = bounds.outHeight,
        maxDimension = MAX_PHOTO_DECODE_DIMENSION,
      )
      inPreferredConfig = Bitmap.Config.ARGB_8888
    }

    val bitmap = try {
      resolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, decodeOptions)
      }
    } catch (_: Exception) {
      null
    } ?: return null

    return try {
      decodeBitmap(bitmap)
    } finally {
      bitmap.recycle()
    }
  }

  /** Decodes a QR code from a [Bitmap], retrying on a downscaled copy for noisy high-res photos. */
  fun decodeBitmap(bitmap: Bitmap): String? {
    val readable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
      bitmap.config == Bitmap.Config.HARDWARE
    ) {
      bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
    } else {
      bitmap
    }

    try {
      decodeReadableBitmap(readable)?.let { return it }

      // High-res camera photos of printed paper can confuse ZXing's finder pattern detector
      // due to paper grain or slight blur; a single downscaled pass smooths out noise.
      val maxSide = maxOf(readable.width, readable.height)
      if (maxSide > FALLBACK_DOWNSCALE_THRESHOLD) {
        val scale = FALLBACK_DOWNSCALE_TARGET.toFloat() / maxSide.toFloat()
        val scaledWidth = (readable.width * scale).toInt().coerceAtLeast(1)
        val scaledHeight = (readable.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(readable, scaledWidth, scaledHeight, true)
        return try {
          decodeReadableBitmap(scaled)
        } finally {
          if (scaled !== readable) scaled.recycle()
        }
      }
      return null
    } finally {
      if (readable !== bitmap) readable.recycle()
    }
  }

  private fun decodeReadableBitmap(bitmap: Bitmap): String? {
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0) return null
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    return decodeArgbPixels(pixels, width, height)
  }
}

private val QR_HINTS: Map<DecodeHintType, Any> = mapOf(
  DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
  DecodeHintType.CHARACTER_SET to "UTF-8",
  DecodeHintType.TRY_HARDER to true,
)

/**
 * Computes a power-of-two `inSampleSize` so the decoded image fits within [maxDimension]
 * while keeping enough detail for QR decoding. Kept free of Android types for JVM tests.
 */
internal fun calculateInSampleSize(width: Int, height: Int, maxDimension: Int): Int {
  if (width <= 0 || height <= 0 || maxDimension <= 0) return 1
  var sampleSize = 1
  while ((width / sampleSize) > maxDimension || (height / sampleSize) > maxDimension) {
    sampleSize *= 2
  }
  return sampleSize
}

/**
 * Composites transparent or semi-transparent ARGB pixels onto an opaque white background
 * so transparent QR quiet zones do not become black during ZXing luminance conversion.
 */
internal fun flattenArgbOnWhite(argbPixels: IntArray): IntArray {
  val output = IntArray(argbPixels.size)
  for (i in argbPixels.indices) {
    val pixel = argbPixels[i]
    val alpha = (pixel ushr 24) and 0xFF
    if (alpha == 0xFF) {
      output[i] = pixel
    } else if (alpha == 0) {
      output[i] = 0xFFFFFFFF.toInt()
    } else {
      val r = (pixel ushr 16) and 0xFF
      val g = (pixel ushr 8) and 0xFF
      val b = pixel and 0xFF
      val invAlpha = 255 - alpha
      val outR = (r * alpha + 255 * invAlpha) / 255
      val outG = (g * alpha + 255 * invAlpha) / 255
      val outB = (b * alpha + 255 * invAlpha) / 255
      output[i] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
    }
  }
  return output
}

/**
 * Decodes a QR code from ARGB pixel data using HybridBinarizer first, then
 * GlobalHistogramBinarizer, and finally an inverted luminance pass.
 * Kept free of Android types so it is covered by JVM unit tests.
 */
internal fun decodeArgbPixels(argbPixels: IntArray, width: Int, height: Int): String? {
  if (width <= 0 || height <= 0) return null
  if (argbPixels.size < width * height) return null

  val opaquePixels = flattenArgbOnWhite(argbPixels)
  val source = RGBLuminanceSource(width, height, opaquePixels)
  val reader = MultiFormatReader()
  reader.setHints(QR_HINTS)

  val candidates = listOf(
    BinaryBitmap(HybridBinarizer(source)),
    BinaryBitmap(GlobalHistogramBinarizer(source)),
    BinaryBitmap(HybridBinarizer(source.invert())),
  )
  for (bitmap in candidates) {
    try {
      return reader.decodeWithState(bitmap).text
    } catch (_: Exception) {
      reader.reset()
    }
  }
  return null
}

/**
 * Decodes a tightly packed `width x height` luminance buffer.
 * Kept free of Android types so it is covered by JVM unit tests.
 */
internal fun decodeLuminance(luminance: ByteArray, width: Int, height: Int): String? {
  if (width <= 0 || height <= 0) return null
  if (luminance.size < width * height) return null
  return try {
    val source = PlanarYUVLuminanceSource(luminance, width, height, 0, 0, width, height, false)
    val reader = MultiFormatReader()
    reader.setHints(QR_HINTS)
    reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
  } catch (_: Exception) {
    // NotFoundException dominates (no QR in this frame); keep scanning.
    null
  }
}

/**
 * Copies a camera Y plane into a tightly packed, `width x height` array.
 * Handles padding (`rowStride > width`) used by many camera HALs.
 *
 * Kept free of Android types so it is covered by JVM unit tests.
 */
internal fun extractLuminance(
  buffer: ByteBuffer,
  rowStride: Int,
  pixelStride: Int,
  width: Int,
  height: Int,
): ByteArray? {
  if (width <= 0 || height <= 0) return null
  if (rowStride <= 0 || pixelStride <= 0) return null

  val target = ByteArray(width * height)
  val start = buffer.position()
  val end = buffer.limit()
  if (start >= end) return null

  if (pixelStride == 1 && rowStride == width) {
    if (end - start < target.size) return null
    buffer.position(start)
    buffer.get(target, 0, target.size)
    return target
  }

  val row = ByteArray(rowStride)
  var output = 0
  for (y in 0 until height) {
    val rowStart = start + y * rowStride
    if (rowStart >= end) break
    buffer.position(rowStart)
    val readable = minOf(rowStride, end - rowStart)
    buffer.get(row, 0, readable)

    var x = 0
    while (x < width && x * pixelStride < readable) {
      target[output++] = row[x * pixelStride]
      x++
    }
    // Pad a short/odd row with black so the luminance buffer stays rectangular.
    while (x < width) {
      target[output++] = 0.toByte()
      x++
    }
  }
  return target
}
