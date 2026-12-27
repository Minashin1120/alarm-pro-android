package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentAdapter.LayoutResultCallback
import android.print.PrintDocumentAdapter.WriteResultCallback
import android.print.PrintDocumentInfo
import android.print.pdf.PrintedPdfDocument
import java.io.FileOutputStream

/**
 * Renders the wake-up QR code on a single PDF page for [android.print.PrintManager].
 *
 * Printing matters for this feature: the QR sheet has to be physically placed away from
 * the bed, so "share the image to a printer" is not enough on its own.
 */
class QrPrintDocumentAdapter(
  context: Context,
  private val bitmap: Bitmap,
  private val title: String,
) : PrintDocumentAdapter() {

  private val appContext = context.applicationContext
  private var lastAttributes: PrintAttributes? = null

  override fun onLayout(
    oldAttributes: PrintAttributes?,
    newAttributes: PrintAttributes,
    cancellationSignal: CancellationSignal,
    callback: LayoutResultCallback,
    extras: Bundle?,
  ) {
    if (cancellationSignal.isCanceled) {
      callback.onLayoutCancelled()
      return
    }
    lastAttributes = newAttributes
    val info = PrintDocumentInfo.Builder("mathwake_qr.pdf")
      .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
      .setPageCount(1)
      .build()
    callback.onLayoutFinished(info, true)
  }

  override fun onWrite(
    pages: Array<out PageRange>?,
    destination: ParcelFileDescriptor,
    cancellationSignal: CancellationSignal,
    callback: WriteResultCallback,
  ) {
    if (cancellationSignal.isCanceled) {
      callback.onWriteCancelled()
      return
    }
    val attributes = lastAttributes ?: PrintAttributes.Builder()
      .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
      .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
      .build()
    val document = PrintedPdfDocument(appContext, attributes)
    try {
      val page = document.startPage(0)
      drawPage(page.canvas, page.info.contentRect)
      document.finishPage(page)

      if (cancellationSignal.isCanceled) {
        callback.onWriteCancelled()
        return
      }

      FileOutputStream(destination.fileDescriptor).use { output ->
        document.writeTo(output)
      }
      if (cancellationSignal.isCanceled) {
        callback.onWriteCancelled()
      } else {
        callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
      }
    } catch (e: Exception) {
      if (cancellationSignal.isCanceled) {
        callback.onWriteCancelled()
      } else {
        callback.onWriteFailed(e.message)
      }
    } finally {
      document.close()
    }
  }

  private fun drawPage(canvas: Canvas, contentRect: Rect) {
    canvas.drawColor(Color.WHITE)

    val pageWidth = contentRect.width().toFloat()
    val pageHeight = contentRect.height().toFloat()
    val minSide = minOf(pageWidth, pageHeight)
    val maxTextWidth = pageWidth * 0.92f
    val qrSize = minSide * 0.58f
    val left = (pageWidth - qrSize) / 2f
    val top = ((pageHeight - qrSize) / 2f - qrSize * 0.12f).coerceAtLeast(minSide * 0.05f)

    val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    canvas.drawBitmap(bitmap, null, RectF(left, top, left + qrSize, top + qrSize), bitmapPaint)

    val captionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.BLACK
      textAlign = Paint.Align.CENTER
      textSize = minSide * 0.045f
      isFakeBoldText = true
    }
    fitTextSize(captionPaint, title, maxTextWidth)
    val captionBaseline = top + qrSize + captionPaint.textSize * 1.6f
    canvas.drawText(title, pageWidth / 2f, captionBaseline, captionPaint)

    val line1 = "How to use / ベッドから離れた場所（洗面所など）に貼ってください"
    val line2 = "アラーム解除時にこのQRコードをスキャンします。他人に見せないでください。"
    val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      color = Color.DKGRAY
      textAlign = Paint.Align.CENTER
      textSize = minSide * 0.028f
    }
    fitTextSize(notePaint, line1, maxTextWidth)
    fitTextSize(notePaint, line2, maxTextWidth)

    val lineGap = notePaint.textSize * 1.65f
    val line1Baseline = captionBaseline + notePaint.textSize * 2.0f
    val line2Baseline = (line1Baseline + lineGap).coerceAtMost(pageHeight - notePaint.textSize * 0.6f)
    canvas.drawText(line1, pageWidth / 2f, line1Baseline, notePaint)
    canvas.drawText(line2, pageWidth / 2f, line2Baseline, notePaint)
  }

  private fun fitTextSize(paint: Paint, text: String, maxWidth: Float) {
    if (maxWidth <= 0f || text.isEmpty()) return
    val measured = paint.measureText(text)
    if (measured > maxWidth) {
      paint.textSize = (paint.textSize * (maxWidth / measured)).coerceAtLeast(8f)
    }
  }
}
