package win.tinyweb.tinyweb

import android.graphics.Bitmap
import android.graphics.BitmapFactory

/** The longest side a picture from someone else is decoded at. */
const val IMAGE_MAX_SIDE = 4096

/** How much smaller (a power of two) a [width] x [height] picture must be decoded to fit [IMAGE_MAX_SIDE]. */
fun imageSampleSize(width: Int, height: Int): Int {
    var sample = 1
    while (maxOf(width, height) / sample > IMAGE_MAX_SIDE) sample *= 2
    return sample
}

/**
 * A picture that came from someone else. A small file can claim an enormous
 * size, and decoding it whole would crash the app each time it is shown.
 * Null when it is not a picture.
 */
fun decodeReceivedImage(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val options = BitmapFactory.Options().apply { inSampleSize = imageSampleSize(bounds.outWidth, bounds.outHeight) }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}
