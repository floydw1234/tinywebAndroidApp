package win.tinyweb.tinyweb

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import win.tinyweb.wire.NodePhotoPost

/**
 * Pure rotation state for the photo-wall slideshow, mirroring
 * iOS PhotoWallSlideshow: which post is showing, whether
 * auto-advance is paused, and a timer epoch that bumps on every
 * manual move so the view can restart its sleep and give the
 * new photo a full interval. Posts stay in feed order (newest
 * first); this type only moves an index, it never re-sorts.
 */
class PhotoWallSlideshow {
    var currentIndex: Int = 0
        private set
    var isPaused: Boolean = false
        private set

    /** Bumped on manual advance/go-back only, so a manual move resets the auto-advance timer. */
    var timerEpoch: Int = 0
        private set

    fun currentPost(posts: List<NodePhotoPost>): NodePhotoPost? {
        if (posts.isEmpty()) return null
        return posts[currentIndex.coerceIn(0, posts.size - 1)]
    }

    /** Auto-advance one step, wrapping to the start at the end. A paused wall never moves on a tick. */
    fun tick(count: Int) {
        if (isPaused || count <= 0) return
        currentIndex = nextIndex(currentIndex, count)
    }

    /** Manual advance: move one step (wrapping) and reset the auto-advance timer, paused or not. */
    fun advance(count: Int) {
        if (count <= 0) { currentIndex = 0; return }
        currentIndex = nextIndex(currentIndex, count)
        timerEpoch += 1
    }

    /** Manual go-back: move one step back (wrapping from the first photo to the last) and reset the timer. */
    fun goBack(count: Int) {
        if (count <= 0) { currentIndex = 0; return }
        val normalized = ((currentIndex % count) + count) % count
        currentIndex = (normalized - 1 + count) % count
        timerEpoch += 1
    }

    fun togglePause() { isPaused = !isPaused }

    fun setPaused(paused: Boolean) { isPaused = paused }

    /** Keep the index valid when the post count changes (a refresh shrinking the wall must not strand it). */
    fun clamp(count: Int) {
        if (count <= 0) currentIndex = 0
        else if (currentIndex >= count || currentIndex < 0) currentIndex = 0
    }

    private fun nextIndex(index: Int, count: Int): Int {
        val normalized = ((index % count) + count) % count
        return (normalized + 1) % count
    }

    companion object {
        /** Seconds each photo stays on the wall. */
        const val ADVANCE_INTERVAL_SECONDS: Long = 6L
    }
}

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
