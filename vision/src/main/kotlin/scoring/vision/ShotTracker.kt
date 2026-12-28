package scoring.vision

import org.opencv.calib3d.Calib3d
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import scoring.core.BullCalibration
import scoring.core.ShotScore
import scoring.core.TargetSpec
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A square colour picture of one bull, cut from the frame in which its shot was confirmed and aligned to the
 * calibration view. [rgba] is width*height*4 bytes. ([originX], [originY]) is where it sits in calibration
 * coordinates, so a point (x, y) of the calibration image is at (x - originX, y - originY) in the picture.
 */
class CloseUp(val width: Int, val height: Int, val rgba: ByteArray, val originX: Int, val originY: Int)

/** A confirmed shot, in the coordinates of the calibration (baseline) image. */
data class Shot(
    val number: Int,
    val bull: Bull,
    val x: Double,
    val y: Double,
    val firstSeenMs: Long,
    val score: ShotScore,
    val closeUp: CloseUp? = null,
)

sealed interface FrameResult {
    /** The frame was not used: [reason] says why (bulls not found, alignment poor...). */
    data class Skipped(val reason: String) : FrameResult
    /**
     * [baselineToFrame] is the 3x3 transform (row-major) from calibration coordinates to this frame's pixels, so
     * rings and shots can be drawn in the right place even if the scope has drifted since calibration.
     */
    data class Processed(val newShots: List<Shot>, val baselineToFrame: DoubleArray) : FrameResult
}

sealed interface CalibrationResult {
    data class Success(val tracker: ShotTracker) : CalibrationResult
    data class Failure(val reason: String) : CalibrationResult
}

/**
 * Watches the target and reports each new bullet hole once.
 *
 * Calibrate on a clean target (no holes). Every later frame is aligned to that baseline using the ten bull
 * centres, brightness is matched bull by bull, and a new dark spot that stays put for a few seconds is a shot.
 *
 * Every size and tolerance below is a fraction of the measured disc radius, so zoom and distance do not matter.
 */
class ShotTracker private constructor(
    private val spec: TargetSpec,
    val bulls: List<Bull>,
    private val size: Size,
    private val baseline: Mat,          // blurred baseline, CV_32F
    private val rois: List<Rect>,
    private val masks: List<Mat>,       // whole-disc mask per bull, same size as its roi, CV_8U
    private val faceMasks: List<Mat>,   // disc minus ring lines, digits and centre dot (baseline-bright structures)
    private val params: Params,
) {
    data class Params(
        val persistMs: Long = 2000,          // a spot must stay this long to count as a shot
        val minSamples: Int = 4,
        val diffThreshold: Double = 28.0,    // grey levels darker than baseline
        val maxAlignErrorFrac: Double = 0.08, // of disc radius
        val holeDarkness: Double = 0.6,       // hole centre must be below this fraction of the face brightness
    )

    private class Candidate(var x: Double, var y: Double, val bull: Int, val firstMs: Long) {
        var lastMs = firstMs; var count = 1
    }

    private val windows: List<Mat> = rois.map { r -> Mat().also { Imgproc.createHanningWindow(it, Size(r.width.toDouble(), r.height.toDouble()), CvType.CV_32F) } }
    private val candidates = mutableListOf<Candidate>()
    private val _shots = mutableListOf<Shot>()
    val shots: List<Shot> get() = _shots
    private val meanRadius = bulls.map { it.radius }.average()

    fun process(frame: Mat, timeMs: Long): FrameResult {
        val gray = toGray(frame)
        try {
            val cur = BullFinder.find(gray) ?: return FrameResult.Skipped("bulls not found")
            val src = MatOfPoint2f(*cur.map { Point(it.cx, it.cy) }.toTypedArray())
            val dst = MatOfPoint2f(*bulls.map { Point(it.cx, it.cy) }.toTypedArray())
            val h = Calib3d.findHomography(src, dst, 0)
            if (h.empty()) return FrameResult.Skipped("alignment failed")
            val err = alignmentError(h, cur)
            if (err > params.maxAlignErrorFrac * meanRadius) return FrameResult.Skipped("poor alignment (%.1f px)".format(err))

            val warped = Mat()
            Imgproc.warpPerspective(gray, warped, h, size, Imgproc.INTER_LINEAR, Core.BORDER_REPLICATE)
            val sigma = 0.02 * meanRadius
            Imgproc.GaussianBlur(warped, warped, Size(0.0, 0.0), sigma)
            val g = Mat(); warped.convertTo(g, CvType.CV_32F)

            val seen = ArrayList<DoubleArray>() // x, y, bull
            for ((i, bull) in bulls.withIndex()) detectInBull(g, i, bull, seen)
            warped.release(); g.release()
            var fresh = update(seen, timeMs)
            if (fresh.isNotEmpty()) fresh = attachCloseUps(frame, h, fresh)
            val back = Mat(); Core.invert(h, back)
            val matrix = DoubleArray(9).also { back.get(0, 0, it) }
            back.release(); h.release()
            return FrameResult.Processed(fresh, matrix)
        } finally {
            gray.release()
        }
    }

    /** Cuts a colour close-up of each new shot's bull from the aligned frame and stores it on the shot. */
    private fun attachCloseUps(frame: Mat, h: Mat, fresh: List<Shot>): List<Shot> {
        val rgba = Mat()
        when (frame.channels()) {
            4 -> frame.copyTo(rgba)
            3 -> Imgproc.cvtColor(frame, rgba, Imgproc.COLOR_BGR2RGBA)
            else -> Imgproc.cvtColor(frame, rgba, Imgproc.COLOR_GRAY2RGBA)
        }
        val aligned = Mat()
        Imgproc.warpPerspective(rgba, aligned, h, size, Imgproc.INTER_LINEAR, Core.BORDER_REPLICATE)
        rgba.release()
        val out = fresh.map { shot ->
            val side = min(max((2.3 * shot.bull.radius).toInt(), 16), min(aligned.cols(), aligned.rows()))
            val x0 = (shot.bull.cx - side / 2.0).toInt().coerceIn(0, aligned.cols() - side)
            val y0 = (shot.bull.cy - side / 2.0).toInt().coerceIn(0, aligned.rows() - side)
            val crop = aligned.submat(Rect(x0, y0, side, side)).clone()
            val bytes = ByteArray(side * side * 4)
            crop.get(0, 0, bytes)
            crop.release()
            val withPicture = shot.copy(closeUp = CloseUp(side, side, bytes, x0, y0))
            _shots[shot.number - 1] = withPicture
            withPicture
        }
        aligned.release()
        return out
    }

    private fun alignmentError(h: Mat, cur: List<Bull>): Double {
        val src = MatOfPoint2f(*cur.map { Point(it.cx, it.cy) }.toTypedArray())
        val out = MatOfPoint2f()
        Core.perspectiveTransform(src, out, h)
        val p = out.toArray()
        return p.indices.maxOf { hypot(p[it].x - bulls[it].cx, p[it].y - bulls[it].cy) }
    }

    private fun detectInBull(g: Mat, i: Int, bull: Bull, seen: MutableList<DoubleArray>) {
        val roi = rois[i]
        val base = baseline.submat(roi).clone()
        val mask = masks[i]
        val face = faceMasks[i]
        val cur = alignToBaseline(g.submat(roi).clone(), base, i)
        // Match brightness to the baseline for this bull (auto-exposure drifts).
        val k = Core.mean(base, face).`val`[0] / max(Core.mean(cur, face).`val`[0], 1.0)
        val scaled = Mat(); Core.multiply(cur, Scalar(k), scaled)
        val faceLevel = Core.mean(base, face).`val`[0]                    // typical brightness of the plain dark face
        val diff = Mat(); Core.subtract(base, scaled, diff)             // positive where darker than baseline
        val bin = Mat(); Imgproc.threshold(diff, bin, params.diffThreshold, 255.0, Imgproc.THRESH_BINARY)
        val all = Mat(); bin.convertTo(all, CvType.CV_8U)
        Core.bitwise_and(all, mask, all)
        // Opening removes thin slivers (a ring line shifted by a pixel); a real hole is a fat round blob.
        val k5 = max(3, ((0.05 * bull.radius).toInt()) or 1)
        Imgproc.morphologyEx(all, all, Imgproc.MORPH_OPEN, Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(k5.toDouble(), k5.toDouble())))
        val labels = Mat(); val stats = Mat(); val cents = Mat()
        val n = Imgproc.connectedComponentsWithStats(all, labels, stats, cents)
        val r = bull.radius
        val minArea = 0.010 * r * r; val maxArea = 0.07 * r * r; val maxExtent = 0.45 * r
        for (c in 1 until n) {
            val bx = stats.get(c, Imgproc.CC_STAT_LEFT)[0].toInt(); val by = stats.get(c, Imgproc.CC_STAT_TOP)[0].toInt()
            val w = stats.get(c, Imgproc.CC_STAT_WIDTH)[0]; val hh = stats.get(c, Imgproc.CC_STAT_HEIGHT)[0]
            val area = stats.get(c, Imgproc.CC_STAT_AREA)[0]
            if (area < minArea || area > maxArea || max(w, hh) > maxExtent || min(w, hh) / max(w, hh) < 0.4) continue
            val cx = cents.get(c, 0)[0]; val cy = cents.get(c, 1)[0]
            // A hole is nearly black (the backing shows through). Shifted ring lines and digits only change the
            // picture a little, so they stay as dark as plain face. Require the centre to be much darker than face.
            if (scaled.get(cy.toInt(), cx.toInt())[0] > params.holeDarkness * faceLevel) continue
            seen += doubleArrayOf(cx + roi.x, cy + roi.y, i.toDouble())
        }
        listOf(cur, base, scaled, diff, bin, all, labels, stats, cents).forEach { it.release() }
    }

    /**
     * The global alignment can leave one bull a pixel or two out. Measure that small leftover shift for this bull
     * (phase correlation, sub-pixel) and undo it, so ring lines and printed numbers do not look like new marks.
     */
    private fun alignToBaseline(cur: Mat, base: Mat, i: Int): Mat {
        val win = windows[i]
        val shift = Imgproc.phaseCorrelate(base, cur, win)
        val limit = 0.06 * meanRadius
        if (kotlin.math.abs(shift.x) > limit || kotlin.math.abs(shift.y) > limit) return cur
        val m = Mat(2, 3, CvType.CV_64F)
        m.put(0, 0, 1.0, 0.0, -shift.x, 0.0, 1.0, -shift.y)
        val out = Mat()
        Imgproc.warpAffine(cur, out, m, cur.size(), Imgproc.INTER_LINEAR, Core.BORDER_REPLICATE)
        cur.release(); m.release()
        return out
    }

    private fun update(seen: List<DoubleArray>, t: Long): List<Shot> {
        val tol = 0.12 * meanRadius
        val matched = HashSet<Candidate>()
        for (s in seen) {
            if (_shots.any { hypot(it.x - s[0], it.y - s[1]) < tol }) continue    // an already counted hole
            val c = candidates.firstOrNull { hypot(it.x - s[0], it.y - s[1]) < tol }
            if (c != null) { c.lastMs = t; c.count++; c.x = s[0]; c.y = s[1]; matched += c }
            else { val n = Candidate(s[0], s[1], s[2].toInt(), t); candidates += n; matched += n }
        }
        candidates.removeAll { it !in matched && t - it.lastMs > 1500 }         // came and went: noise, shadow, hand
        val out = ArrayList<Shot>()
        for (c in candidates.toList()) {
            if (c.count >= params.minSamples && c.lastMs - c.firstMs >= params.persistMs) {
                val bull = bulls[c.bull]
                val score = BullCalibration(bull.cx, bull.cy, bull.radius, spec).score(c.x, c.y)
                val shot = Shot(_shots.size + 1, bull, c.x, c.y, c.firstMs, score)
                _shots += shot; out += shot; candidates.remove(c)
            }
        }
        return out
    }

    fun reset() { candidates.clear(); _shots.clear() }

    companion object {
        fun calibrate(frame: Mat, spec: TargetSpec = TargetSpec(), params: Params = Params()): CalibrationResult {
            val gray = toGray(frame)
            try {
                val bulls = BullFinder.find(gray)
                    ?: return CalibrationResult.Failure("Could not find all 10 bulls. Check the whole card is in view and in focus.")
                val meanR = bulls.map { it.radius }.average()
                val blurred = Mat()
                Imgproc.GaussianBlur(gray, blurred, Size(0.0, 0.0), 0.02 * meanR)
                val base = Mat(); blurred.convertTo(base, CvType.CV_32F); blurred.release()
                val rois = ArrayList<Rect>(); val masks = ArrayList<Mat>(); val faces = ArrayList<Mat>()
                for (b in bulls) {
                    val pad = (b.radius * 1.15).toInt()
                    val x0 = max(0, (b.cx - pad).toInt()); val y0 = max(0, (b.cy - pad).toInt())
                    val x1 = min(gray.cols(), (b.cx + pad).toInt()); val y1 = min(gray.rows(), (b.cy + pad).toInt())
                    val rect = Rect(x0, y0, x1 - x0, y1 - y0)
                    val m = Mat.zeros(rect.height, rect.width, CvType.CV_8U)
                    // Face only, trimmed a little so the soft disc edge is not mistaken for a hole.
                    Imgproc.circle(m, Point(b.cx - x0, b.cy - y0), (b.radius * 0.97).toInt(), Scalar(255.0), -1)
                    // Plain dark face: disc minus anything bright in the baseline (rings, digits, centre dot), grown a little.
                    val roiBase = base.submat(rect)
                    val bright = Mat(); Imgproc.threshold(roiBase, bright, 95.0, 255.0, Imgproc.THRESH_BINARY)
                    val bright8 = Mat(); bright.convertTo(bright8, CvType.CV_8U)
                    val grow = max(3, ((0.04 * b.radius).toInt() * 2) or 1)
                    Imgproc.dilate(bright8, bright8, Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(grow.toDouble(), grow.toDouble())))
                    Core.bitwise_not(bright8, bright8)
                    val face = Mat(); Core.bitwise_and(m, bright8, face)
                    bright.release(); bright8.release()
                    rois += rect; masks += m; faces += face
                }
                return CalibrationResult.Success(ShotTracker(spec, bulls, Size(gray.cols().toDouble(), gray.rows().toDouble()), base, rois, masks, faces, params))
            } finally {
                gray.release()
            }
        }
    }
}
