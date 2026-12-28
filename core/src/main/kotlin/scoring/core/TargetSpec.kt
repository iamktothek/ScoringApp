package scoring.core

/**
 * Physical description of one bull on the card, in real-world units and ratios only.
 * Nothing here depends on camera zoom or distance: pixels are converted at calibration time.
 *
 * Defaults describe the NSRA/NRA 25yd 10-bull card, as confirmed against a hand-scored target.
 */
data class TargetSpec(
    /** Width of the black disc, edge to edge. */
    val discDiameterMm: Double = 52.0,
    /** Ring boundaries as a fraction of the disc radius, innermost first. The last one is the disc edge. */
    val ringRadiusFractions: List<Double> = listOf(0.25, 0.39, 0.52, 0.67, 0.80, 1.00),
    /** Value of the zone inside each boundary, innermost first. Outside the last boundary scores 0. */
    val ringValues: List<Int> = listOf(10, 9, 8, 7, 6, 5),
    /** Bullet hole diameter (.22 calibre). */
    val holeDiameterMm: Double = 5.6,
) {
    init {
        require(ringRadiusFractions.size == ringValues.size) { "one value per ring" }
        require(ringRadiusFractions.zipWithNext().all { (a, b) -> a < b }) { "ring fractions must increase" }
    }

    val discRadiusMm: Double get() = discDiameterMm / 2.0
    val holeRadiusMm: Double get() = holeDiameterMm / 2.0

    /** Ring boundary radii in millimetres, innermost first. */
    val ringRadiiMm: List<Double> get() = ringRadiusFractions.map { it * discRadiusMm }
}
