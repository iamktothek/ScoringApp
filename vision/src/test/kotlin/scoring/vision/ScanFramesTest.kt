package scoring.vision

import nu.pattern.OpenCV
import org.opencv.imgcodecs.Imgcodecs
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * Developer tool, skipped unless SCAN_DIR is set: runs the whole pipeline over a folder of frames
 * (f_00001.jpg, ... taken at 2 per second) and prints each shot as it is confirmed.
 *   SCAN_DIR=/path/to/frames SCAN_BASELINE=20 ./gradlew :vision:test --tests '*ScanFramesTest*' -i
 */
class ScanFramesTest {
    @BeforeTest fun loadOpenCv() { OpenCV.loadLocally() }

    @Test
    fun scan() {
        val dir = System.getenv("SCAN_DIR")
        assumeTrue(dir != null, "SCAN_DIR not set")
        val baselineSec = (System.getenv("SCAN_BASELINE") ?: "20").toDouble()
        val files = File(dir!!).listFiles { f -> f.name.endsWith(".jpg") || f.name.endsWith(".png") }!!.sortedBy { it.name }
        fun time(i: Int) = i * 500L
        val baseIdx = (baselineSec * 2).toInt().coerceIn(0, files.size - 1)
        val baseFrame = Imgcodecs.imread(files[baseIdx].path)
        println("SCAN frames=${files.size} baseline=frame ${baseIdx} size=${baseFrame.cols()}x${baseFrame.rows()}")
        val bulls = BullFinder.find(toGray(baseFrame))
        println("SCAN bulls found on baseline: ${bulls?.size}")
        val cal = ShotTracker.calibrate(baseFrame)
        if (cal !is CalibrationResult.Success) { println("SCAN calibration failed: $cal"); return }
        val tracker = cal.tracker
        println("SCAN disc radius px: " + tracker.bulls.joinToString { "%.1f".format(it.radius) })
        var skipped = 0
        val reasons = sortedMapOf<String, Int>()
        val log = StringBuilder()
        for (i in baseIdx until files.size) {
            val frame = Imgcodecs.imread(files[i].path)
            when (val r = tracker.process(frame, time(i))) {
                is FrameResult.Skipped -> { skipped++; reasons.merge(r.reason.replace(Regex("\\(.*\\)"), "").trim(), 1, Int::plus); log.append("${i * 0.5}s:${r.reason} ") }
                is FrameResult.Processed -> for (s in r.newShots) {
                    val t = s.firstSeenMs / 1000.0
                    println("SCAN shot ${s.number} first seen %d:%04.1f bull ${s.bull.index + 1} score ${s.score.value} dist %.1f mm close=${s.score.closeCall}".format((t / 60).toInt(), t % 60, s.score.centreDistanceMm))
                }
            }
            frame.release()
        }
        println("SCAN skip reasons: $reasons")
        if (System.getenv("SCAN_VERBOSE") != null) println("SCAN skips: $log")
        println("SCAN total ${tracker.shots.sumOf { it.score.value }} from ${tracker.shots.size} shots; skipped frames $skipped of ${files.size - baseIdx}")
    }
}
