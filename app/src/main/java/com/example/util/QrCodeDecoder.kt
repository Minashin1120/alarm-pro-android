package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.camera.core.ImageProxy
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import java.io.ByteArrayOutputStream
import java.io.InputStream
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

  private const val TAG = "QrCodeDecoder"
  private const val MAX_PHOTO_DECODE_DIMENSION = 2048
  private const val MAX_SINGLE_READ_BYTES = 10 * 1024 * 1024
  private val FALLBACK_DOWNSCALE_TARGETS = intArrayOf(1024, 800, 512, 360)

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
   *
   * Reads the stream in a single pass when possible to avoid failures on content providers
   * that reject reopening the same URI, falls back to two-pass decoding for very large files,
   * and falls back to [ImageDecoder] on Android 9+ for formats [BitmapFactory] cannot decode.
   */
  fun decodeUri(context: Context, uri: Uri): String? {
    val bitmap = try {
      loadBitmapFromUri(context, uri)
    } catch (e: OutOfMemoryError) {
      Log.w(TAG, "OutOfMemoryError loading image from URI", e)
      null
    } ?: return null
    return try {
      decodeBitmap(bitmap)
    } catch (e: OutOfMemoryError) {
      Log.w(TAG, "OutOfMemoryError decoding bitmap from URI", e)
      null
    } finally {
      bitmap.recycle()
    }
  }

  private fun loadBitmapFromUri(context: Context, uri: Uri): Bitmap? {
    val resolver = context.contentResolver

    // Prefer a single openInputStream() call so single-use content URIs work reliably.
    val singlePassBytes = try {
      resolver.openInputStream(uri)?.use { stream ->
        readBoundedBytes(stream, MAX_SINGLE_READ_BYTES)
      }
    } catch (e: Exception) {
      Log.w(TAG, "Failed to read image stream from URI", e)
      null
    } catch (e: OutOfMemoryError) {
      Log.w(TAG, "OutOfMemoryError reading image stream", e)
      null
    }

    if (singlePassBytes != null && singlePassBytes.isNotEmpty()) {
      val decoded = try {
        decodeBitmapBytes(singlePassBytes)
      } catch (e: Exception) {
        Log.w(TAG, "BitmapFactory failed on single-pass bytes", e)
        null
      } catch (e: OutOfMemoryError) {
        Log.w(TAG, "OutOfMemoryError decoding single-pass bytes", e)
        null
      }
      if (decoded != null) return decoded
    }

    // Two-pass fallback for files exceeding MAX_SINGLE_READ_BYTES or unusual streams.
    val twoPassBitmap = try {
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      resolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, bounds)
      }
      if (bounds.outWidth > 0 && bounds.outHeight > 0) {
        val decodeOptions = BitmapFactory.Options().apply {
          inSampleSize = calculateInSampleSize(
            width = bounds.outWidth,
            height = bounds.outHeight,
            maxDimension = MAX_PHOTO_DECODE_DIMENSION,
          )
          inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        resolver.openInputStream(uri)?.use { stream ->
          BitmapFactory.decodeStream(stream, null, decodeOptions)
        }
      } else {
        null
      }
    } catch (e: Exception) {
      Log.w(TAG, "Two-pass BitmapFactory decode failed", e)
      null
    } catch (e: OutOfMemoryError) {
      Log.w(TAG, "OutOfMemoryError in two-pass decode", e)
      null
    }
    if (twoPassBitmap != null) return twoPassBitmap

    // Final fallback on API 28+ for HEIC/AVIF/animated or special Photo Picker images.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
      return try {
        val source = ImageDecoder.createSource(resolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
          decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
          val sample = calculateInSampleSize(
            width = info.size.width,
            height = info.size.height,
            maxDimension = MAX_PHOTO_DECODE_DIMENSION,
          )
          if (sample > 1) {
            decoder.setTargetSampleSize(sample)
          }
        }
      } catch (e: Exception) {
        Log.w(TAG, "ImageDecoder fallback failed", e)
        null
      } catch (e: OutOfMemoryError) {
        Log.w(TAG, "OutOfMemoryError in ImageDecoder fallback", e)
        null
      }
    }
    return null
  }

  private fun decodeBitmapBytes(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

    val decodeOptions = BitmapFactory.Options().apply {
      inSampleSize = calculateInSampleSize(
        width = bounds.outWidth,
        height = bounds.outHeight,
        maxDimension = MAX_PHOTO_DECODE_DIMENSION,
      )
      inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions)
  }

  private fun readBoundedBytes(stream: InputStream, maxBytes: Int): ByteArray? {
    val buffer = ByteArrayOutputStream()
    val chunk = ByteArray(16 * 1024)
    var total = 0
    while (true) {
      val read = stream.read(chunk)
      if (read < 0) break
      total += read
      if (total > maxBytes) return null
      buffer.write(chunk, 0, read)
    }
    return buffer.toByteArray()
  }

  /** Decodes a QR code from a [Bitmap], retrying on downscaled copies for noisy or dense images. */
  fun decodeBitmap(bitmap: Bitmap): String? {
    val needsCopy = bitmap.config != Bitmap.Config.ARGB_8888 ||
      (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE)
    val readable = if (needsCopy) {
      bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
    } else {
      bitmap
    }

    try {
      try {
        decodeReadableBitmap(readable)?.let { return it }
      } catch (e: OutOfMemoryError) {
        Log.w(TAG, "OutOfMemoryError decoding full-size bitmap; trying downscaled copies", e)
      }

      // Retry at progressively smaller dimensions to smooth paper grain, blur, or unusual
      // module-to-pixel ratios that can confuse ZXing's finder pattern detector.
      val maxSide = maxOf(readable.width, readable.height)
      for (target in FALLBACK_DOWNSCALE_TARGETS) {
        if (maxSide <= target) continue
        val scale = target.toFloat() / maxSide.toFloat()
        val scaledWidth = (readable.width * scale).toInt().coerceAtLeast(1)
        val scaledHeight = (readable.height * scale).toInt().coerceAtLeast(1)
        val decoded = try {
          val scaled = Bitmap.createScaledBitmap(readable, scaledWidth, scaledHeight, true)
          try {
            decodeReadableBitmap(scaled)
          } finally {
            if (scaled !== readable) scaled.recycle()
          }
        } catch (e: OutOfMemoryError) {
          Log.w(TAG, "OutOfMemoryError decoding scaled bitmap ($target px)", e)
          null
        }
        if (decoded != null) return decoded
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
    if (bitmap.hasAlpha()) {
      flattenArgbOnWhiteInPlace(pixels)
    }
    return decodeOpaqueArgbPixels(pixels, width, height)
  }
}

private val QR_HINTS: Map<DecodeHintType, Any> = mapOf(
  DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
  DecodeHintType.CHARACTER_SET to "UTF-8",
  DecodeHintType.TRY_HARDER to true,
)

private val QR_PURE_HINTS: Map<DecodeHintType, Any> = mapOf(
  DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
  DecodeHintType.CHARACTER_SET to "UTF-8",
  DecodeHintType.PURE_BARCODE to true,
)

private const val MAX_BORDER_SOURCE_DIMENSION = 1280
private const val MIN_WHITE_BORDER_PX = 16
private const val MAX_WHITE_BORDER_PX = 96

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
  val output = argbPixels.copyOf()
  flattenArgbOnWhiteInPlace(output)
  return output
}

internal fun flattenArgbOnWhiteInPlace(argbPixels: IntArray) {
  for (i in argbPixels.indices) {
    val pixel = argbPixels[i]
    val alpha = (pixel ushr 24) and 0xFF
    if (alpha == 0xFF) continue
    if (alpha == 0) {
      argbPixels[i] = 0xFFFFFFFF.toInt()
    } else {
      val r = (pixel ushr 16) and 0xFF
      val g = (pixel ushr 8) and 0xFF
      val b = pixel and 0xFF
      val invAlpha = 255 - alpha
      val outR = (r * alpha + 255 * invAlpha) / 255
      val outG = (g * alpha + 255 * invAlpha) / 255
      val outB = (b * alpha + 255 * invAlpha) / 255
      argbPixels[i] = (0xFF shl 24) or (outR shl 16) or (outG shl 8) or outB
    }
  }
}

/**
 * Adds an opaque white quiet-zone border around [argbPixels] so tightly cropped QR codes
 * or images with narrow margins (e.g. 2-module quiet zones) can still be detected by ZXing.
 */
internal fun addWhiteBorder(
  argbPixels: IntArray,
  width: Int,
  height: Int,
  borderPx: Int,
): IntArray {
  val paddedWidth = width + borderPx * 2
  val paddedHeight = height + borderPx * 2
  val output = IntArray(paddedWidth * paddedHeight) { 0xFFFFFFFF.toInt() }
  for (y in 0 until height) {
    val srcOffset = y * width
    val dstOffset = (y + borderPx) * paddedWidth + borderPx
    System.arraycopy(argbPixels, srcOffset, output, dstOffset, width)
  }
  return output
}

/**
 * Decodes a QR code from ARGB pixel data using HybridBinarizer, GlobalHistogramBinarizer,
 * PURE_BARCODE mode, inverted luminance, and a white quiet-zone padded retry.
 * Kept free of Android types so it is covered by JVM unit tests.
 */
internal fun decodeArgbPixels(argbPixels: IntArray, width: Int, height: Int): String? {
  if (width <= 0 || height <= 0) return null
  if (argbPixels.size < width * height) return null

  val opaquePixels = flattenArgbOnWhite(argbPixels)
  return decodeOpaqueArgbPixels(opaquePixels, width, height)
}

private fun decodeOpaqueArgbPixels(opaquePixels: IntArray, width: Int, height: Int): String? {
  if (width <= 0 || height <= 0) return null
  if (opaquePixels.size < width * height) return null

  tryDecodeSource(RGBLuminanceSource(width, height, opaquePixels))?.let { return it }

  // Retry with an explicit white quiet-zone border for tightly cropped or narrow-margin images.
  val maxSide = maxOf(width, height)
  if (maxSide <= MAX_BORDER_SOURCE_DIMENSION) {
    val border = (maxSide / 10).coerceIn(MIN_WHITE_BORDER_PX, MAX_WHITE_BORDER_PX)
    val padded = addWhiteBorder(opaquePixels, width, height, border)
    val paddedSource = RGBLuminanceSource(width + border * 2, height + border * 2, padded)
    tryDecodeSource(paddedSource)?.let { return it }
  }
  return null
}

private fun tryDecodeSource(source: LuminanceSource): String? {
  val reader = MultiFormatReader()
  val attempts = listOf(
    QR_HINTS to BinaryBitmap(HybridBinarizer(source)),
    QR_HINTS to BinaryBitmap(GlobalHistogramBinarizer(source)),
    QR_PURE_HINTS to BinaryBitmap(HybridBinarizer(source)),
    QR_PURE_HINTS to BinaryBitmap(GlobalHistogramBinarizer(source)),
    QR_HINTS to BinaryBitmap(HybridBinarizer(source.invert())),
    QR_HINTS to BinaryBitmap(GlobalHistogramBinarizer(source.invert())),
  )
  for ((hints, bitmap) in attempts) {
    try {
      reader.setHints(hints)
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
