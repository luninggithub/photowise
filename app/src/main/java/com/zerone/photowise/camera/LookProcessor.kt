package com.zerone.photowise.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import com.zerone.photowise.guidance.SceneAdvice
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * 把场景配方烘焙进 JPEG。配方接近原图时直接返回原字节，避免再压一次。
 * 重编码会丢掉 EXIF，这里把方向等信息从原图抄回去。
 */
object LookProcessor {

    fun apply(jpeg: ByteArray, advice: SceneAdvice, cacheDir: File): ByteArray {
        if (advice.lookIsNeutral()) return jpeg
        val processed = render(jpeg, advice) ?: return jpeg
        return runCatching { restoreExif(jpeg, processed, cacheDir) }.getOrDefault(processed)
    }

    private fun render(jpeg: ByteArray, advice: SceneAdvice): ByteArray? {
        val src = runCatching {
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        }.getOrNull() ?: return null
        val out = runCatching {
            Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        }.getOrElse {
            src.recycle()
            return null
        }
        return try {
            val canvas = Canvas(out)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            paint.colorFilter = ColorMatrixColorFilter(matrix(advice))
            canvas.drawBitmap(src, 0f, 0f, paint)
            val bos = ByteArrayOutputStream(jpeg.size)
            val ok = out.compress(Bitmap.CompressFormat.JPEG, 95, bos)
            if (ok) bos.toByteArray() else null
        } catch (_: Throwable) {
            null
        } finally {
            src.recycle()
            out.recycle()
        }
    }

    private fun matrix(advice: SceneAdvice): ColorMatrix {
        val color = ColorMatrix()
        color.setSaturation(advice.saturation)
        val c = advice.contrast
        val shift = (1f - c) * 128f + advice.brightness
        val contrast = ColorMatrix(
            floatArrayOf(
                c, 0f, 0f, 0f, shift,
                0f, c, 0f, 0f, shift,
                0f, 0f, c, 0f, shift,
                0f, 0f, 0f, 1f, 0f
            )
        )
        color.postConcat(contrast)
        return color
    }

    private fun restoreExif(source: ByteArray, processed: ByteArray, cacheDir: File): ByteArray {
        val srcFile = File.createTempFile("look-src", ".jpg", cacheDir)
        val dstFile = File.createTempFile("look-dst", ".jpg", cacheDir)
        return try {
            srcFile.writeBytes(source)
            dstFile.writeBytes(processed)
            val from = ExifInterface(srcFile)
            val to = ExifInterface(dstFile)
            for (tag in EXIF_TAGS) {
                val value = from.getAttribute(tag) ?: continue
                to.setAttribute(tag, value)
            }
            to.saveAttributes()
            dstFile.readBytes()
        } finally {
            srcFile.delete()
            dstFile.delete()
        }
    }

    private val EXIF_TAGS = arrayOf(
        ExifInterface.TAG_ORIENTATION,
        ExifInterface.TAG_DATETIME,
        ExifInterface.TAG_DATETIME_ORIGINAL,
        ExifInterface.TAG_MAKE,
        ExifInterface.TAG_MODEL,
        ExifInterface.TAG_FOCAL_LENGTH,
        ExifInterface.TAG_F_NUMBER,
        ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
        ExifInterface.TAG_WHITE_BALANCE,
        ExifInterface.TAG_GPS_LATITUDE,
        ExifInterface.TAG_GPS_LATITUDE_REF,
        ExifInterface.TAG_GPS_LONGITUDE,
        ExifInterface.TAG_GPS_LONGITUDE_REF
    )
}
