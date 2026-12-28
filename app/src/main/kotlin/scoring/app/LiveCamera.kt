package scoring.app

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource

/**
 * The SVBONY SC002 makes its own Wi-Fi network with no internet. Android prefers mobile data when a Wi-Fi network has
 * no internet, so we ask for that Wi-Fi network explicitly and bind the whole app to it, then play the RTSP stream.
 */
@OptIn(UnstableApi::class)
class LiveCamera(context: Context) {
    private val appContext = context.applicationContext
    private val connectivity = appContext.getSystemService(ConnectivityManager::class.java)
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var player: ExoPlayer? = null
    private var textureView: TextureView? = null

    /** Called when the stream has started or failed. */
    var onStatus: (String) -> Unit = {}

    fun connect(url: String = DEFAULT_URL) {
        disconnect()
        onStatus("Looking for the camera's Wi-Fi...")
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                connectivity.bindProcessToNetwork(network)
                android.os.Handler(appContext.mainLooper).post { play(url) }
            }

            override fun onUnavailable() {
                onStatus("No Wi-Fi network found. Join the camera's Wi-Fi in Android settings first.")
            }

            override fun onLost(network: Network) {
                onStatus("Lost the camera's Wi-Fi.")
            }
        }
        callback = cb
        connectivity.requestNetwork(request, cb, 15_000)
    }

    private fun play(url: String) {
        val p = ExoPlayer.Builder(appContext).build()
        val source = RtspMediaSource.Factory()
            .setForceUseRtpTcp(true)      // the camera sends video over the same TCP connection
            .createMediaSource(MediaItem.fromUri(url))
        p.setMediaSource(source)
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) onStatus("Camera connected")
            }

            override fun onPlayerError(error: PlaybackException) {
                onStatus("Camera error: ${error.errorCodeName}")
            }
        })
        textureView?.let { p.setVideoTextureView(it) }
        p.prepare()
        p.playWhenReady = true
        player = p
        onStatus("Connecting to the camera...")
    }

    fun attach(view: TextureView) {
        textureView = view
        player?.setVideoTextureView(view)
    }

    fun detach(view: TextureView) {
        if (textureView === view) {
            player?.clearVideoTextureView(view)
            textureView = null
        }
    }

    /** A full-size copy of the current video frame. Must be called on the main thread. */
    fun grab(): Bitmap? {
        val view = textureView ?: return null
        if (!view.isAvailable || player?.playbackState != Player.STATE_READY) return null
        return view.getBitmap(FRAME_WIDTH, FRAME_HEIGHT)
    }

    fun disconnect() {
        player?.release(); player = null
        callback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        callback = null
        connectivity.bindProcessToNetwork(null)
    }

    companion object {
        const val DEFAULT_URL = "rtsp://192.168.0.1:554/liveRTSP/av4"
        const val FRAME_WIDTH = 1920
        const val FRAME_HEIGHT = 1080
    }
}
