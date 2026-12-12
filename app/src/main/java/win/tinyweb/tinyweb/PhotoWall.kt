package win.tinyweb.tinyweb

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream

/**
 * Prepares a picked photo for the wall, mirroring iOS
 * PhotoWallImagePrep caps: decode (BitmapFactory applies
 * orientation handling available on Android and the decoded
 * bitmap is re-encoded), downscale so the longest side is at
 * most [MAX_LONGEST_SIDE] pixels (never upscales), and encode
 * as JPEG at [JPEG_QUALITY]. Failures throw — never silent.
 */
object PhotoWallImagePrep {
    const val MAX_LONGEST_SIDE: Int = 2048

    /** JPEG compression quality (0-100 on Android; iOS 0.85). */
    const val JPEG_QUALITY: Int = 85

    class PrepException(message: String) : Exception(message)

    /** Target pixel size for a [width]x[height] image under the longest-side cap. Pure, JVM-testable. */
    fun targetSize(width: Int, height: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 1 to 1
        val longest = maxOf(width, height)
        if (longest <= MAX_LONGEST_SIDE) return width to height
        val factor = MAX_LONGEST_SIDE.toDouble() / longest.toDouble()
        return maxOf(1, Math.round(width * factor).toInt()) to maxOf(1, Math.round(height * factor).toInt())
    }

    /** Decode, downscale and JPEG-encode. Throws [PrepException] with a plain-words reason on failure. */
    fun prepareJPEG(data: ByteArray): ByteArray {
        val decoded = BitmapFactory.decodeByteArray(data, 0, data.size)
            ?: throw PrepException("It couldn't be read as a photo.")
        val (targetWidth, targetHeight) = targetSize(decoded.width, decoded.height)
        val prepared = if (targetWidth == decoded.width && targetHeight == decoded.height) {
            decoded
        } else {
            Bitmap.createScaledBitmap(decoded, targetWidth, targetHeight, true)
        }
        val out = ByteArrayOutputStream()
        val ok = prepared.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        if (prepared !== decoded) prepared.recycle()
        decoded.recycle()
        if (!ok || out.size() == 0) throw PrepException("It couldn't be prepared to send.")
        return out.toByteArray()
    }
}
