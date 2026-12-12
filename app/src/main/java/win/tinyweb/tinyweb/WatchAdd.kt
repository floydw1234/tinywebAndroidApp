package win.tinyweb.tinyweb

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import win.tinyweb.wire.MediaProbe
import java.io.ByteArrayOutputStream
import java.io.File

/** Result of reading a picked video's container and track codecs. */
data class PickedVideo(
    val probe: MediaProbe,
    val runtimeSeconds: Long,
    val displayName: String,
)

/**
 * Device-side Watch shelf-add helpers: probe a picked video, grab a
 * poster frame, and copy its bytes so they can be hashed, announced,
 * and uploaded. Only MP4 H.264+AAC goes up as-is; anything else is
 * refused in plain words by the caller (no on-device conversion).
 */
object WatchAdd {

    fun probe(context: Context, uri: Uri): PickedVideo {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val container = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            var videoMime: String? = null
            var audioMime: String? = null
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, uri, null)
                for (i in 0 until extractor.trackCount) {
                    val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                    when {
                        mime.startsWith("video/") && videoMime == null -> videoMime = mime
                        mime.startsWith("audio/") && audioMime == null -> audioMime = mime
                    }
                }
            } finally {
                extractor.release()
            }
            val name = context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            } ?: "Video"
            return PickedVideo(MediaProbe(container, videoMime, audioMime, videoMime != null), durationMs / 1000, name)
        } finally {
            retriever.release()
        }
    }

    /** A poster frame from the video itself (~1 s in, or the first frame). */
    fun grabPosterJpeg(context: Context, uri: Uri): ByteArray? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val frame: Bitmap? = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            frame?.let { bmp ->
                val out = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
                bmp.recycle()
                out.toByteArray()
            }
        } catch (e: Exception) {
            null
        } finally {
            retriever.release()
        }
    }

    /** Copy a picked video to a local file so its bytes can be hashed and uploaded. */
    suspend fun copyToFile(context: Context, uri: Uri, output: File, onProgress: (Long, Long) -> Unit) {
        withContext(Dispatchers.IO) {
            val total = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            context.contentResolver.openInputStream(uri)?.use { input ->
                output.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var sent = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        sent += n
                        onProgress(sent, if (total > 0) total else sent)
                    }
                }
            } ?: throw IllegalStateException("That video could not be opened. Pick it again.")
        }
    }
}
