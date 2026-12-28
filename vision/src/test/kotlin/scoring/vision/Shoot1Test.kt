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
        for (s in shots) {
            val c = s.closeUp
            assertTrue(c != null, "shot ${s.number} has a close-up")
            assertEquals(c.width * c.height * 4, c.rgba.size)
            assertTrue(c.width in 200..260, "close-up about 2.3 disc radii wide, was ${c.width}")
            // the bull centre and the hole must both fall inside the picture
            val bx = s.bull.cx - c.originX; val by = s.bull.cy - c.originY
            val hx = s.x - c.originX; val hy = s.y - c.originY
            assertTrue(bx in 0.0..c.width.toDouble() && by in 0.0..c.height.toDouble(), "bull centre in picture")
            assertTrue(hx in 0.0..c.width.toDouble() && hy in 0.0..c.height.toDouble(), "hole in picture")
        }
    }

    @Test
    fun reportsWhereCalibrationPointsLandInTheCurrentFrame() {
        val tracker = (ShotTracker.calibrate(load("baseline.jpg")) as CalibrationResult.Success).tracker
        val r = tracker.process(load("after_01.jpg"), 0) as FrameResult.Processed
        val m = r.baselineToFrame
        assertEquals(9, m.size)
        // map bull 0's centre: it should land on bull 0 as found directly in that frame
        val direct = BullFinder.find(toGray(load("after_01.jpg")))!![0]
        val b = tracker.bulls[0]
        val w = m[6] * b.cx + m[7] * b.cy + m[8]
        val x = (m[0] * b.cx + m[1] * b.cy + m[2]) / w; val y = (m[3] * b.cx + m[4] * b.cy + m[5]) / w
        assertTrue(kotlin.math.hypot(x - direct.cx, y - direct.cy) < 4.0, "maps to ($x,$y), found at (${direct.cx},${direct.cy})")
    }

    @Test
    fun noShotsOnACleanTarget() {
        val frame = load("baseline.jpg")
        val tracker = (ShotTracker.calibrate(frame, TargetSpec()) as CalibrationResult.Success).tracker
        repeat(10) { tracker.process(frame, it * 500L) }
        assertEquals(0, tracker.shots.size)
    }
}
