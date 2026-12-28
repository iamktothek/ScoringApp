package scoring.app

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opencv.android.Utils
import org.opencv.core.Mat
import scoring.vision.Bull
import scoring.vision.CalibrationResult
import scoring.vision.FrameResult
import scoring.vision.Shot
import scoring.vision.ShotTracker

enum class SourceKind { NONE, VIDEO, LIVE }

data class UiState(
    val source: SourceKind = SourceKind.NONE,
    val status: String = "Open a recorded video, or connect to the camera.",
    val frame: Bitmap? = null,
    val videoPositionMs: Long = 0,
    val videoDurationMs: Long = 0,
    val calibrated: Boolean = false,
    val running: Boolean = false,
    val bulls: List<Bull> = emptyList(),
    val shots: List<Shot> = emptyList(),
    /** Pictures in a row that could not be used (target hidden, out of focus, view moved). Reset by any good picture. */
    val skippedInRow: Int = 0,
    /** Shot number the shooter tapped to review; null means follow the latest shot. */
    val selectedShot: Int? = null,
    /** 3x3 transform from calibration coordinates to the current picture (row-major); null = identity. */
    val toFrame: DoubleArray? = null,
) {
    /** The shot shown in the close-up box. */
    val shown: Shot? get() = shots.firstOrNull { it.number == selectedShot } ?: shots.lastOrNull()

    val total: Int get() = shots.sumOf { it.score.value }

    /** Several unusable pictures in a row while watching: tell the shooter, in plain words. */
    val cantSeeTarget: Boolean get() = running && skippedInRow >= ScoringViewModel.WARN_AFTER_SKIPS
}

class ScoringViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    val camera = LiveCamera(app).also { cam ->
        cam.onStatus = { msg -> _state.update { it.copy(status = msg) } }
    }

    private var video: VideoFile? = null
    private var tracker: ShotTracker? = null
    private var loop: Job? = null

    // ---- sources ----

    fun openVideo(uri: Uri) {
        stop()
        viewModelScope.launch(Dispatchers.Default) {
            runCatching {
                video?.close()
                val v = VideoFile(getApplication(), uri)
                video = v
                val first = v.frameAt(0)
                _state.update {
                    UiState(source = SourceKind.VIDEO, frame = first, videoDurationMs = v.durationMs,
                        status = "Video loaded. Drag to a moment with a clean target, then press Calibrate.")
                }
            }.onFailure { e -> _state.update { it.copy(status = "Could not open the video: ${e.message}") } }
        }
        tracker = null
    }

    fun connectCamera() {
        stop()
        tracker = null
        _state.value = UiState(source = SourceKind.LIVE, status = "Connecting...")
        camera.connect()
    }

    fun seek(ms: Long) {
        if (_state.value.running) return
        _state.update { it.copy(videoPositionMs = ms) }
        viewModelScope.launch(Dispatchers.Default) {
            video?.frameAt(ms)?.let { bmp -> _state.update { s -> s.copy(frame = bmp) } }
        }
    }

    // ---- calibration and tracking ----

    fun calibrate() {
        viewModelScope.launch {
            val bmp = grabCurrent() ?: return@launch _state.update { it.copy(status = "No picture yet.") }
            val result = withContext(Dispatchers.Default) { withMat(bmp) { ShotTracker.calibrate(it) } }
            when (result) {
                is CalibrationResult.Failure -> _state.update { it.copy(status = result.reason, frame = bmp) }
                is CalibrationResult.Success -> {
                    tracker = result.tracker
                    _state.update {
                        it.copy(calibrated = true, bulls = result.tracker.bulls, shots = emptyList(), frame = bmp, skippedInRow = 0, selectedShot = null, toFrame = null,
                            status = "Calibrated: all 10 bulls found. Press Start, then shoot.")
                    }
                }
            }
        }
    }

    fun start() {
        val t = tracker ?: return
        if (loop?.isActive == true) return
        _state.update { it.copy(running = true, status = "Watching for shots...") }
        loop = viewModelScope.launch {
            val s = _state.value
            var videoTime = s.videoPositionMs
            while (isActive) {
                val bmp = if (s.source == SourceKind.VIDEO) {
                    if (videoTime > s.videoDurationMs) break
                    withContext(Dispatchers.Default) { video?.frameAt(videoTime) }
                } else grabCurrent()
                val now = if (s.source == SourceKind.VIDEO) videoTime else System.currentTimeMillis()
                if (bmp != null) {
                    val result = withContext(Dispatchers.Default) { withMat(bmp) { t.process(it, now) } }
                    _state.update { cur ->
                        when (result) {
                            is FrameResult.Processed -> cur.copy(frame = bmp, shots = t.shots.toList(), skippedInRow = 0,
                                toFrame = result.baselineToFrame,
                                selectedShot = if (result.newShots.isNotEmpty()) null else cur.selectedShot,
                                videoPositionMs = if (s.source == SourceKind.VIDEO) videoTime else 0L)
                            is FrameResult.Skipped -> cur.copy(frame = bmp, skippedInRow = cur.skippedInRow + 1,
                                videoPositionMs = if (s.source == SourceKind.VIDEO) videoTime else 0L)
                        }
                    }
                }
                if (s.source == SourceKind.VIDEO) videoTime += FRAME_STEP_MS else delay(FRAME_STEP_MS)
            }
            _state.update { it.copy(running = false, status = "Finished. ${it.shots.size} shots, total ${it.total}.") }
        }
    }

    /** Tap a score circle to look at that shot; tapping the latest one goes back to following new shots. */
    fun selectShot(number: Int) {
        _state.update { it.copy(selectedShot = if (number == it.shots.lastOrNull()?.number) null else number) }
    }

    fun stop() {
        loop?.cancel(); loop = null
        _state.update { it.copy(running = false) }
    }

    /** Forget the shots and baseline, ready for a fresh target. */
    fun reset() {
        stop()
        tracker = null
        _state.update { it.copy(calibrated = false, bulls = emptyList(), shots = emptyList(), skippedInRow = 0, selectedShot = null, toFrame = null,
            status = "Reset. Put up a clean target and press Calibrate.") }
    }

    private suspend fun grabCurrent(): Bitmap? = when (_state.value.source) {
        SourceKind.LIVE -> camera.grab()                       // main thread
        SourceKind.VIDEO -> withContext(Dispatchers.Default) { video?.frameAt(_state.value.videoPositionMs) }
        SourceKind.NONE -> null
    }

    private fun <T> withMat(bmp: Bitmap, block: (Mat) -> T): T {
        val mat = Mat()
        try {
            Utils.bitmapToMat(bmp, mat)
            return block(mat)
        } finally {
            mat.release()
        }
    }

    override fun onCleared() {
        loop?.cancel()
        camera.disconnect()
        video?.close()
    }

    companion object {
        /** Two looks per second is plenty: holes do not move. */
        const val FRAME_STEP_MS = 500L

        /** Pictures in a row (3 seconds at two a second) before the shooter is warned. */
        const val WARN_AFTER_SKIPS = 6
    }
}
