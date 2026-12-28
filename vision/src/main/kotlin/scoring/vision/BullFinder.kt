package scoring.vision

import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** One bull as found in an image: centre and disc radius in pixels. [index] is 0..9, left to right, top to bottom. */
data class Bull(val index: Int, val cx: Double, val cy: Double, val radius: Double)

/**
 * Finds the ten bulls of the 4/2/4 card. No pixel sizes are assumed: the search range is a fraction of the
 * image width, so it works at different zoom levels and scope distances.
 */
object BullFinder {
    private const val SEARCH_SCALE = 0.5            // Hough runs on a half-size image for speed
    private const val MIN_RADIUS_FRAC = 0.030       // of image width
    private const val MAX_RADIUS_FRAC = 0.085

    fun find(gray: Mat): List<Bull>? {
        val full = GrayImage.from(blurred(gray, 1.5))
        val candidates = houghDiscs(gray).filter { hasDarkDiscOnLightCard(full, it.cx, it.cy, it.radius) }
        // Several circles can share a centre (the rings). Keep the largest, which is the disc itself.
        val discs = mutableListOf<Bull>()
        for (c in candidates.sortedByDescending { it.radius }) {
            if (discs.none { hypot(it.cx - c.cx, it.cy - c.cy) < 0.5 * it.radius }) discs += c
        }
        if (discs.size != 10) return null
        val refined = discs.map { refine(full, it) ?: return null }
        return layout(refined)
    }

    private fun blurred(gray: Mat, sigma: Double): Mat {
        val out = Mat()
        Imgproc.GaussianBlur(gray, out, org.opencv.core.Size(0.0, 0.0), sigma)
        return out
    }

    private fun houghDiscs(gray: Mat): List<Bull> {
        val small = Mat()
        Imgproc.resize(gray, small, org.opencv.core.Size(), SEARCH_SCALE, SEARCH_SCALE, Imgproc.INTER_AREA)
        Imgproc.medianBlur(small, small, 5)
        val w = small.cols().toDouble()
        val circles = Mat()
        val minR = (w * MIN_RADIUS_FRAC).toInt()
        val maxR = (w * MAX_RADIUS_FRAC).toInt()
        Imgproc.HoughCircles(small, circles, Imgproc.HOUGH_GRADIENT, 1.5, minR * 0.3, 120.0, 45.0, minR, maxR)
        val out = ArrayList<Bull>()
        for (i in 0 until circles.cols()) {
            val c = circles.get(0, i)
            out += Bull(-1, c[0] / SEARCH_SCALE, c[1] / SEARCH_SCALE, c[2] / SEARCH_SCALE)
        }
        small.release(); circles.release()
        return out
    }

    /** A real disc is dark inside and light outside. This rejects the printed ring circles and background. */
    private fun hasDarkDiscOnLightCard(img: GrayImage, cx: Double, cy: Double, r: Double): Boolean {
        val inside = ArrayList<Double>(); val outside = ArrayList<Double>()
        for (k in 0 until 36) {
            val a = 2 * PI * k / 36
            val i = img.at(cx + 0.88 * r * cos(a), cy + 0.88 * r * sin(a))
            val o = img.at(cx + 1.15 * r * cos(a), cy + 1.15 * r * sin(a))
            if (!i.isNaN()) inside += i
            if (!o.isNaN()) outside += o
        }
        if (inside.size < 24 || outside.size < 24) return false
        return median(outside) - median(inside) > 45
    }

    /** Fits a circle to the dark-to-light edge of the disc, giving a sub-pixel centre and radius. */
    private fun refine(img: GrayImage, seed: Bull): Bull? {
        val pts = ArrayList<DoubleArray>()
        val n = 120
        for (k in 0 until n) {
            val a = 2 * PI * k / n
            var best = Double.NEGATIVE_INFINITY; var bestR = Double.NaN
            var r = 0.85 * seed.radius
            while (r <= 1.15 * seed.radius) {
                val g = img.at(seed.cx + (r + 1) * cos(a), seed.cy + (r + 1) * sin(a)) -
                    img.at(seed.cx + (r - 1) * cos(a), seed.cy + (r - 1) * sin(a))
                if (!g.isNaN() && g > best) { best = g; bestR = r }
                r += 0.5
            }
            if (best > 20.0 && !bestR.isNaN()) pts += doubleArrayOf(seed.cx + bestR * cos(a), seed.cy + bestR * sin(a))
        }
        if (pts.size < n / 2) return null
        var fit = fitCircle(pts) ?: return null
        repeat(2) {
            val res = pts.map { abs(hypot(it[0] - fit.first, it[1] - fit.second) - fit.third) }
            val limit = maxOf(1.0, 2.5 * median(res))
            val kept = pts.filterIndexed { i, _ -> res[i] <= limit }
            if (kept.size < n / 3) return null
            fit = fitCircle(kept) ?: return null
        }
        return Bull(-1, fit.first, fit.second, fit.third)
    }

    /** Least-squares circle through points (Kasa fit). Returns centre x, centre y, radius. */
    private fun fitCircle(p: List<DoubleArray>): Triple<Double, Double, Double>? {
        var sx = 0.0; var sy = 0.0; var sxx = 0.0; var syy = 0.0; var sxy = 0.0
        var sxz = 0.0; var syz = 0.0; var sz = 0.0
        for ((x, y) in p) {
            val z = x * x + y * y
            sx += x; sy += y; sxx += x * x; syy += y * y; sxy += x * y; sxz += x * z; syz += y * z; sz += z
        }
        val n = p.size.toDouble()
        // Solve [sxx sxy sx; sxy syy sy; sx sy n] * [A B C] = [sxz syz sz]
        val m = arrayOf(
            doubleArrayOf(sxx, sxy, sx, sxz),
            doubleArrayOf(sxy, syy, sy, syz),
            doubleArrayOf(sx, sy, n, sz),
        )
        for (c in 0 until 3) {
            var piv = c
            for (r in c + 1 until 3) if (abs(m[r][c]) > abs(m[piv][c])) piv = r
            if (abs(m[piv][c]) < 1e-9) return null
            val tmp = m[c]; m[c] = m[piv]; m[piv] = tmp
            for (r in 0 until 3) if (r != c) {
                val f = m[r][c] / m[c][c]
                for (k in c..3) m[r][k] -= f * m[c][k]
            }
        }
        val a = m[0][3] / m[0][0]; val b = m[1][3] / m[1][1]; val c = m[2][3] / m[2][2]
        val cx = a / 2; val cy = b / 2
        val rr = c + cx * cx + cy * cy
        if (rr <= 0) return null
        return Triple(cx, cy, sqrt(rr))
    }

    /** Orders the ten discs as the card prints them: rows of 4, 2 and 4, each left to right. */
    internal fun layout(b: List<Bull>): List<Bull>? {
        val byY = b.sortedBy { it.cy }
        val rows = listOf(byY.subList(0, 4), byY.subList(4, 6), byY.subList(6, 10))
        val r = b.map { it.radius }.average()
        // Bulls in one row must sit at about the same height, otherwise this is not the expected card.
        if (rows.any { row -> row.maxOf { it.cy } - row.minOf { it.cy } > 1.2 * r }) return null
        return rows.flatMap { it.sortedBy { c -> c.cx } }.mapIndexed { i, c -> c.copy(index = i) }
    }

    internal fun median(v: List<Double>): Double {
        val s = v.sorted(); val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
    }
}
