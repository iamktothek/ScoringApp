package scoring.app

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri

/** Reads frames from a recorded video, so the whole scoring pipeline can be tested without the camera. */
class VideoFile(context: Context, uri: Uri) {
    private val retriever = MediaMetadataRetriever().apply { setDataSource(context, uri) }
    val durationMs: Long =
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L

    fun frameAt(timeMs: Long): Bitmap? {
        val bmp = retriever.getFrameAtTime(timeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST) ?: return null
        // Very large videos are scaled down; detection does not need more than about 1920 px across.
        if (bmp.width <= 1920) return bmp
        val h = (bmp.height * 1920f / bmp.width).toInt()
        return Bitmap.createScaledBitmap(bmp, 1920, h, true).also { bmp.recycle() }
    }

    fun close() = retriever.release()
}
