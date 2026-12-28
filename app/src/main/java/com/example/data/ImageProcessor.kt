package com.example.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object ImageProcessor {

    fun decodeSampledBitmap(path: String, maxDimensionPx: Int = 2400): Bitmap? {
        val file = File(path)
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (max(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize) > maxDimensionPx) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(path, opts)
    }

    fun decodeFromBytes(bytes: ByteArray, maxDimensionPx: Int = 3200): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (max(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize) > maxDimensionPx) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    fun transformPage(
        source: Bitmap,
        rotationDegrees: Float = 0f,
        brightnessOffset: Float = 0f, // -100..+100
        contrastScale: Float = 1f,    // 0.5..2.0
        filterMode: PageFilterMode = PageFilterMode.ORIGINAL,
    ): Bitmap {
        val rotated = if (rotationDegrees % 360f != 0f) {
            val matrix = Matrix().apply { postRotate(rotationDegrees) }
            Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        } else {
            source
        }

        val effectiveContrast = when (filterMode) {
            PageFilterMode.AUTO_ENHANCE -> contrastScale * 1.28f
            PageFilterMode.GRAYSCALE -> contrastScale * 1.08f
            else -> contrastScale
        }.coerceIn(0.4f, 2.5f)

        val effectiveBrightness = when (filterMode) {
            PageFilterMode.AUTO_ENHANCE -> brightnessOffset + 16f
            else -> brightnessOffset
        }.coerceIn(-120f, 120f)

        val output = Bitmap.createBitmap(rotated.width, rotated.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        val matrix = ColorMatrix()
        if (filterMode == PageFilterMode.GRAYSCALE || filterMode == PageFilterMode.BW_TEXT) {
            matrix.setSaturation(0f)
        } else if (filterMode == PageFilterMode.AUTO_ENHANCE) {
            matrix.setSaturation(1.06f)
        }

        val translate = (-0.5f * effectiveContrast + 0.5f) * 255f + effectiveBrightness
        val bcMatrix = ColorMatrix(
            floatArrayOf(
                effectiveContrast, 0f, 0f, 0f, translate,
                0f, effectiveContrast, 0f, 0f, translate,
                0f, 0f, effectiveContrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f,
            )
        )
        matrix.postConcat(bcMatrix)
        paint.colorFilter = ColorMatrixColorFilter(matrix)
        canvas.drawBitmap(rotated, 0f, 0f, paint)

        if (rotated !== source) rotated.recycle()

        return if (filterMode == PageFilterMode.BW_TEXT) {
            applyCrispThreshold(output)
        } else {
            output
        }
    }

    private fun applyCrispThreshold(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        // Compute global luminance sample for adaptive threshold baseline
        var lumSum = 0L
        val step = max(1, (w * h) / 4096)
        var count = 0
        var i = 0
        while (i < pixels.size) {
            val c = pixels[i]
            val l = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
            lumSum += l
            count++
            i += step
        }
        val avgLum = if (count > 0) (lumSum / count).toInt() else 160
        val threshold = (avgLum * 0.86f).roundToInt().coerceIn(85, 200)

        for (idx in pixels.indices) {
            val c = pixels[idx]
            val l = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
            pixels[idx] = if (l >= threshold) Color.WHITE else Color.rgb(18, 22, 28)
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        source.recycle()
        return out
    }

    fun writeBitmap(bitmap: Bitmap, destFile: File, format: String = "JPEG", quality: Int = 90) {
        FileOutputStream(destFile).use { fos ->
            val compressFormat = if (format.equals("PNG", ignoreCase = true)) {
                Bitmap.CompressFormat.PNG
            } else {
                Bitmap.CompressFormat.JPEG
            }
            bitmap.compress(compressFormat, quality.coerceIn(50, 100), fos)
            fos.flush()
        }
    }

    fun buildPdfFromPages(pagePaths: List<String>, outputFile: File) {
        val pdf = PdfDocument()
        try {
            // Standard A4 point dimensions at 72 DPI: 595 x 842
            val pageW = 595
            val pageH = 842
            pagePaths.forEachIndexed { index, path ->
                val bmp = decodeSampledBitmap(path, maxDimensionPx = 2200) ?: return@forEachIndexed
                val isLandscape = bmp.width > bmp.height * 1.15f
                val targetW = if (isLandscape) pageH else pageW
                val targetH = if (isLandscape) pageW else pageH
                val pageInfo = PdfDocument.PageInfo.Builder(targetW, targetH, index + 1).create()
                val page = pdf.startPage(pageInfo)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)

                val margin = 16f
                val availW = targetW - margin * 2
                val availH = targetH - margin * 2
                val scale = min(availW / bmp.width.toFloat(), availH / bmp.height.toFloat())
                val drawW = bmp.width * scale
                val drawH = bmp.height * scale
                val left = (targetW - drawW) / 2f
                val top = (targetH - drawH) / 2f
                val destRect = android.graphics.RectF(left, top, left + drawW, top + drawH)
                canvas.drawBitmap(bmp, null, destRect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                pdf.finishPage(page)
                bmp.recycle()
            }
            FileOutputStream(outputFile).use { fos ->
                pdf.writeTo(fos)
                fos.flush()
            }
        } finally {
            pdf.close()
        }
    }
}
