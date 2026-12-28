package scoring.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScorerTest {
    /**
     * The ten shots from the first test video (shoot1.mp4), as measured by the prototype:
     * hole-centre distance from the bull centre in pixels, with the disc radius measured at 99 px.
     * Expected values are the shooter's hand-scored card.
     */
    private val shots = listOf(
        // distance px, expected score
        35.2 to 8, 7.8 to 10, 8.3 to 10, 38.8 to 8, 38.1 to 8,
        20.5 to 9, 57.3 to 6, 35.7 to 8, 22.4 to 9, 24.8 to 9,
    )

    @Test
    fun matchesHandScoredCard() {
        val bull = BullCalibration(0.0, 0.0, discRadiusPx = 99.0)
        val got = shots.map { (px, _) -> bull.score(px, 0.0).value }
        assertEquals(shots.map { it.second }, got)
        assertEquals(85, got.sum())
    }

    @Test
    fun scoreIsIndependentOfZoom() {
        for (zoom in listOf(0.4, 0.5, 1.0, 1.7, 3.0)) {
            val bull = BullCalibration(500.0, 400.0, discRadiusPx = 99.0 * zoom)
            val got = shots.map { (px, _) -> bull.score(500.0 + px * zoom, 400.0).value }
            assertEquals(shots.map { it.second }, got, "zoom $zoom")
        }
    }

    @Test
    fun touchingALineScoresLower() {
        val s = Scorer()
        val ring10 = TargetSpec().ringRadiiMm[0]            // 6.5 mm
        val hole = TargetSpec().holeRadiusMm                 // 2.8 mm
        assertEquals(10, s.score(ring10 - hole - 0.05).value) // edge just inside the line
        assertEquals(9, s.score(ring10 - hole).value)         // edge exactly on the line
        assertEquals(9, s.score(ring10 - hole + 0.05).value)  // edge just over the line
    }

    @Test
    fun centreOnlyRuleIgnoresHoleSize() {
        val s = Scorer(rule = LineRule.CENTRE_ONLY)
        assertEquals(10, s.score(6.0).value)
        assertEquals(9, s.score(7.0).value)
    }

    @Test
    fun outsideTheDiscScoresZero() {
        assertEquals(0, Scorer().score(30.0).value)
        assertEquals(5, Scorer().score(21.0).value)  // edge at 23.8 mm: inside the 26 mm disc edge
    }

    @Test
    fun closeCallsAreFlagged() {
        val s = Scorer()
        val r = TargetSpec().ringRadiiMm[2] - TargetSpec().holeRadiusMm // edge exactly on the 8/7 line
        assertTrue(s.score(r - 0.3).closeCall)
        assertTrue(s.score(r + 0.3).closeCall)
        assertFalse(s.score(r - 1.5).closeCall) // edge 1.5 mm from the nearest line
    }

    @Test
    fun specRejectsBadInput() {
        kotlin.runCatching { TargetSpec(ringRadiusFractions = listOf(0.5, 0.4), ringValues = listOf(10, 9)) }
            .also { assertTrue(it.isFailure) }
    }
}
