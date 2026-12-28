package scoring.core

import kotlin.math.abs
import kotlin.math.hypot

/** How a hole is turned into a score. */
enum class LineRule {
    /** Score by the outer edge of the hole: a hole touching a ring line scores the lower value. */
    EDGE_TOUCH_LOWER,

    /** Score by the hole centre only. Kept for comparison and debugging. */
    CENTRE_ONLY,
}

data class ShotScore(
    val value: Int,
    /** Centre of the hole, in mm from the bull centre. */
    val centreDistanceMm: Double,
    /** What decided the score under the chosen rule, in mm from the bull centre. */
    val decidingRadiusMm: Double,
    /** Distance from [decidingRadiusMm] to the nearest ring line, in mm. Positive = inside it. */
    val marginMm: Double,
    /** True when the margin is small enough that calibration error could flip the score. */
    val closeCall: Boolean,
)

class Scorer(
    private val spec: TargetSpec = TargetSpec(),
    private val rule: LineRule = LineRule.EDGE_TOUCH_LOWER,
    /** Margins smaller than this are flagged for the shooter to check. */
    private val closeCallMm: Double = 1.0,
) {
    fun score(centreDistanceMm: Double): ShotScore {
        val deciding = when (rule) {
            LineRule.EDGE_TOUCH_LOWER -> centreDistanceMm + spec.holeRadiusMm
            LineRule.CENTRE_ONLY -> centreDistanceMm
        }
        val radii = spec.ringRadiiMm
        // Touching a line counts as being past it, so the comparison is strict.
        val index = radii.indexOfFirst { deciding < it }
        val value = if (index >= 0) spec.ringValues[index] else 0
        val margin = radii.minOf { abs(it - deciding) }.let { m ->
            // sign: positive when inside the nearest line
            val nearest = radii.minBy { abs(it - deciding) }
            if (deciding < nearest) m else -m
        }
        return ShotScore(value, centreDistanceMm, deciding, margin, abs(margin) < closeCallMm)
    }
}

/**
 * One calibrated bull: where it is and how big it appears, in image pixels.
 * Because scale comes from the measured disc, scoring is identical at any zoom or distance.
 */
data class BullCalibration(
    val centreX: Double,
    val centreY: Double,
    val discRadiusPx: Double,
    val spec: TargetSpec = TargetSpec(),
) {
    val pxPerMm: Double get() = discRadiusPx / spec.discRadiusMm

    fun distanceMm(holeX: Double, holeY: Double): Double =
        hypot(holeX - centreX, holeY - centreY) / pxPerMm

    fun score(holeX: Double, holeY: Double, scorer: Scorer = Scorer(spec)): ShotScore =
        scorer.score(distanceMm(holeX, holeY))
}
