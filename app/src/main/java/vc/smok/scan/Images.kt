package vc.smok.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

object Images {
    /** ~290 dpi on an A4 page: sharp enough for text, small enough to email (~300-500 KB per page). */
    private const val MAX_EDGE = 2400
    private const val QUALITY = 85

    /** Copies a scanner result into the document folder, downscaled to [MAX_EDGE]. */
    fun import(ctx: Context, uri: Uri, dest: File) {
        write(decode(ImageDecoder.createSource(ctx.contentResolver, uri)), dest)
    }

    /** Re-renders a page from its untouched original so repeated edits never stack up JPEG loss. */
    fun render(original: File, rotation: Int, brightness: Float, contrast: Float, dest: File) {
        var bmp = decode(ImageDecoder.createSource(original))
        if (rotation % 360 != 0) {
            val m = Matrix().apply { postRotate(rotation.toFloat()) }
            bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true).also { bmp.recycle() }
        }
        if (brightness != 0f || contrast != 1f) {
            val out = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(ColorMatrix(colorMatrix(brightness, contrast)))
            }
            Canvas(out).drawBitmap(bmp, 0f, 0f, paint)
            bmp.recycle()
            bmp = out
        }
        write(bmp, dest)
    }

    /** Contrast scales around mid-gray; brightness is added on top (in 0-255 units). */
    fun colorMatrix(brightness: Float, contrast: Float): FloatArray {
        val t = 128f * (1f - contrast) + brightness
        return floatArrayOf(
            contrast, 0f, 0f, 0f, t,
            0f, contrast, 0f, 0f, t,
            0f, 0f, contrast, 0f, t,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    private fun decode(source: ImageDecoder.Source): Bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val scale = MAX_EDGE.toFloat() / max(info.size.width, info.size.height)
        if (scale < 1f) decoder.setTargetSize((info.size.width * scale).roundToInt(), (info.size.height * scale).roundToInt())
    }

    /** Writes and fsyncs, and fails loudly: compress() reports write errors only through its return value. */
    private fun write(bmp: Bitmap, dest: File) {
        dest.parentFile?.mkdirs()
        dest.outputStream().use {
            if (!bmp.compress(Bitmap.CompressFormat.JPEG, QUALITY, it)) throw IOException("Couldn't write ${dest.name}")
            it.fd.sync()
        }
        bmp.recycle()
    }
}
