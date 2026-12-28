package scoring.vision

import nu.pattern.OpenCV
import org.opencv.core.Mat
import org.opencv.imgcodecs.Imgcodecs
import scoring.core.TargetSpec
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression test on real frames from the first test video. The target card was hand-scored
 * 8 10 10 8 8 9 6 8 9 9 (= 85). Frame N is taken a few seconds after shot N, so each contains shots 1..N.
 */
class Shoot1Test {
    private val expected = listOf(8, 10, 10, 8, 8, 9, 6, 8, 9, 9)
    // Which bull (0-based, left to right, top to bottom) each shot landed in.
    private val expectedBull = listOf(0, 1, 2, 3, 5, 4, 6, 7, 8, 9)

    @BeforeTest fun loadOpenCv() { OpenCV.loadLocally() }

    private fun load(name: String): Mat {
        val path = javaClass.getResource("/shoot1/$name")!!.path
        val m = Imgcodecs.imread(path)
        assertTrue(!m.empty(), "missing $name")
        return m
    }

    @Test
    fun findsTenBullsAtAboutTheExpectedSize() {
        val bulls = BullFinder.find(toGray(load("baseline.jpg")))
        assertTrue(bulls != null, "10 bulls expected")
        assertEquals(10, bulls.size)
        for (b in bulls) assertTrue(b.radius in 94.0..104.0, "disc radius ${b.radius}")
    }

    @Test
    fun scoresTheWholeSessionLikeTheHandScoredCard() {
        val cal = ShotTracker.calibrate(load("baseline.jpg"))
        assertTrue(cal is CalibrationResult.Success, "calibration failed: $cal")
        val tracker = (cal as CalibrationResult.Success).tracker
        var t = 0L
        for (n in 1..10) {
            val frame = load("after_%02d.jpg".format(n))
            val found = ArrayList<Shot>()
            repeat(8) { // the same view for 4 s at 2 fps, like a held target
                when (val r = tracker.process(frame, t)) {
                    is FrameResult.Processed -> found += r.newShots
                    is FrameResult.Skipped -> error("frame $n skipped: ${r.reason}")
                }
                t += 500
            }
            assertEquals(1, found.size, "shot $n: expected exactly one new shot, got ${found.size}: " + found.joinToString { "bull ${it.bull.index} at (%.0f,%.0f)".format(it.x, it.y) })
        }
        val shots = tracker.shots
        println(shots.joinToString("\n") { "shot ${it.number} bull ${it.bull.index} dist=%.1f mm score=${it.score.value} close=${it.score.closeCall}".format(it.score.centreDistanceMm) })
        assertEquals(expectedBull, shots.map { it.bull.index })
        assertEquals(expected, shots.map { it.score.value })
        assertEquals(85, shots.sumOf { it.score.value })
    }

    @Test
    fun noShotsOnACleanTarget() {
        val frame = load("baseline.jpg")
        val tracker = (ShotTracker.calibrate(frame, TargetSpec()) as CalibrationResult.Success).tracker
        repeat(10) { tracker.process(frame, it * 500L) }
        assertEquals(0, tracker.shots.size)
    }
}
