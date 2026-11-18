package win.tinyweb.tinyweb

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import win.tinyweb.wire.MediaProbe
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Result of reading a picked video's container and track codecs. */
data class PickedVideo(
    val probe: MediaProbe,
    val runtimeSeconds: Long,
    val displayName: String,
)

/**
 * Device-side Watch add helpers: probe a picked video, grab a poster
 * frame, and convert to MP4 H.264+AAC with Media3 Transformer when the
 * file is not already in that form. The library's allowed formats are
 * the conversion TARGET here; a file is refused only when conversion
 * is impossible, said in plain words by the caller.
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

    /**
     * Convert [uri] to MP4 H.264+AAC at [output] via Media3 Transformer,
     * reporting progress 0..100. Throws when conversion is impossible.
     */
    suspend fun convertToMp4(context: Context, uri: Uri, output: File, onProgress: (Int) -> Unit) {
        withContext(Dispatchers.IO) {
            suspendCancellableCoroutine { cont ->
                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, result: ExportResult) {
                            if (cont.isActive) cont.resume(Unit)
                        }
                        override fun onError(composition: Composition, result: ExportResult, exception: ExportException) {
                            if (cont.isActive) cont.resumeWithException(exception)
                        }
                    })
                    .build()
                cont.invokeOnCancellation { try { transformer.cancel() } catch (e: Exception) { } }
                transformer.start(MediaItem.fromUri(uri), output.absolutePath)
                // Poll conversion progress honestly while the export runs.
                val holder = ProgressHolder()
                while (cont.isActive) {
                    val state = transformer.getProgress(holder)
                    if (state == Transformer.PROGRESS_STATE_NOT_STARTED || state == Transformer.PROGRESS_STATE_UNAVAILABLE) {
                        // No estimate yet; keep waiting for the listener.
                    } else {
                        onProgress(holder.progress.coerceIn(0, 100))
                    }
                    Thread.sleep(250)
                }
            }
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
