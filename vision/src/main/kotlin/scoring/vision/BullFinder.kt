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
    private const val MIN_RADIUS_FRAC = 0.025       // of the longer side of the picture (works for portrait and landscape)
    private const val MAX_RADIUS_FRAC = 0.080

    private class Candidate(val bull: Bull, val contrast: Double)

    fun find(gray: Mat): List<Bull>? {
        val full = GrayImage.from(blurred(gray, 1.5))
        // Usual sensitivity first; if ten discs do not turn up (small or soft picture, or one is hidden) try keener settings.
        for (sensitivity in listOf(45.0, 36.0, 28.0)) {
            val candidates = houghDiscs(gray, sensitivity).mapNotNull { c ->
                darkDiscContrast(full, c.cx, c.cy, c.radius)?.let { Candidate(c, it) }
            }
            // Snap each guess onto the real disc edge. Different guesses (and the concentric printed rings) then land
            // on the same disc, so duplicates are removed only after this, keeping the one with the best edge.
            val fitted = candidates.mapNotNull { c -> refine(full, c.bull)?.let { Candidate(it, c.contrast) } }
            val discs = mutableListOf<Candidate>()
            for (c in fitted.sortedByDescending { it.contrast }) {
                if (discs.none { hypot(it.bull.cx - c.bull.cx, it.bull.cy - c.bull.cy) < 0.6 * maxOf(it.bull.radius, c.bull.radius) }) discs += c
            }
            val ten = pickTen(discs) ?: continue
            return layout(ten.map { it.bull }) ?: continue
        }
        return null
    }

    /**
     * Exactly ten discs are wanted. Extra circles (buttons or icons drawn over the picture by a camera app, say) are
     * dropped by keeping the biggest group of similar size, then the ten with the strongest dark-on-light edge.
     */
    private fun pickTen(discs: List<Candidate>): List<Candidate>? {
        if (discs.size < 10) return null
        if (discs.size == 10) return discs
        val best = discs.maxByOrNull { a -> discs.count { abs(it.bull.radius - a.bull.radius) <= 0.25 * a.bull.radius } }!!
        val similar = discs.filter { abs(it.bull.radius - best.bull.radius) <= 0.25 * best.bull.radius }
        if (similar.size < 10) return null
        return similar.sortedByDescending { it.contrast }.take(10)
    }

    private fun blurred(gray: Mat, sigma: Double): Mat {
        val out = Mat()
        Imgproc.GaussianBlur(gray, out, org.opencv.core.Size(0.0, 0.0), sigma)
        return out
    }

    private fun houghDiscs(gray: Mat, sensitivity: Double): List<Bull> {
        val maxSide = maxOf(gray.cols(), gray.rows())
        // Big pictures are searched at half size for speed; small ones at full size so the discs keep enough pixels.
        val scale = if (maxSide > 1300) 0.5 else 1.0
        val small = Mat()
        if (scale == 1.0) gray.copyTo(small)
        else Imgproc.resize(gray, small, org.opencv.core.Size(), scale, scale, Imgproc.INTER_AREA)
        Imgproc.medianBlur(small, small, 5)
        val side = maxSide * scale
        val circles = Mat()
        val minR = (side * MIN_RADIUS_FRAC).toInt()
        val maxR = (side * MAX_RADIUS_FRAC).toInt()
        Imgproc.HoughCircles(small, circles, Imgproc.HOUGH_GRADIENT, 1.5, minR * 0.3, 120.0, sensitivity, minR, maxR)
        val out = ArrayList<Bull>()
        for (i in 0 until circles.cols()) {
            val c = circles.get(0, i)
            out += Bull(-1, c[0] / scale, c[1] / scale, c[2] / scale)
        }
        small.release(); circles.release()
        return out
    }

    /** A real disc is dark inside and light outside. This rejects the printed ring circles and background. */
    private fun darkDiscContrast(img: GrayImage, cx: Double, cy: Double, r: Double): Double? {
        val inside = ArrayList<Double>(); val outside = ArrayList<Double>()
        for (k in 0 until 36) {
            val a = 2 * PI * k / 36
            val i = img.at(cx + 0.88 * r * cos(a), cy + 0.88 * r * sin(a))
            val o = img.at(cx + 1.15 * r * cos(a), cy + 1.15 * r * sin(a))
            if (!i.isNaN()) inside += i
            if (!o.isNaN()) outside += o
        }
        if (inside.size < 24 || outside.size < 24) return null
        val contrast = median(outside) - median(inside)
        return if (contrast > 45) contrast else null
    }

    /**
     * Fits a circle to the dark-to-light edge of the disc, giving a sub-pixel centre and radius. The Hough radius can be
     * a little off, so the edge is searched over a wide window and the outermost strong edge is taken (the printed ring
     * lines inside the disc also make edges, but weaker ones and further in). Done twice, the second time from the result.
     */
    private fun refine(img: GrayImage, seed: Bull): Bull? {
        var cur = seed
        // Wide at first (the Hough centre can be a third of a radius out), then tighter as the centre improves.
        for ((lo, hi) in listOf(0.50 to 1.35, 0.75 to 1.25, 0.85 to 1.15)) cur = refineOnce(img, cur, lo, hi) ?: return null
        return cur
    }

    private fun refineOnce(img: GrayImage, seed: Bull, loFrac: Double, hiFrac: Double): Bull? {
        val pts = ArrayList<DoubleArray>()
        val n = 120
        for (k in 0 until n) {
            val a = 2 * PI * k / n
            val lo = loFrac * seed.radius; val hi = hiFrac * seed.radius
            val rs = ArrayList<Double>(); val gs = ArrayList<Double>()
            var r = lo
            while (r <= hi) {
                val g = img.at(seed.cx + (r + 1) * cos(a), seed.cy + (r + 1) * sin(a)) -
                    img.at(seed.cx + (r - 1) * cos(a), seed.cy + (r - 1) * sin(a))
                if (!g.isNaN()) { rs += r; gs += g }
                r += 0.5
            }
            val gmax = gs.maxOrNull() ?: continue
            if (gmax < 20.0) continue
            // outermost radius whose edge is at least 60% as strong as the strongest, at its local peak
            var pick = -1
            for (i in rs.indices.reversed()) {
                if (gs[i] >= 0.6 * gmax && (i == rs.size - 1 || gs[i] >= gs[i + 1]) && (i == 0 || gs[i] >= gs[i - 1])) { pick = i; break }
            }
            if (pick >= 0) pts += doubleArrayOf(seed.cx + rs[pick] * cos(a), seed.cy + rs[pick] * sin(a))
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

    /**
     * Orders the ten discs in groups of 4, 2 and 4. An upright card has them in rows (left to right, top to bottom); a
     * card lying on its side has them in columns, which are numbered the same way as the picture shows them.
     */
    internal fun layout(b: List<Bull>): List<Bull>? {
        val r = b.map { it.radius }.average()
        fun grouped(along: (Bull) -> Double, across: (Bull) -> Double): List<Bull>? {
            val s = b.sortedBy(along)
            val groups = listOf(s.subList(0, 4), s.subList(4, 6), s.subList(6, 10))
            // Bulls in one group must line up, otherwise this is not the expected card in this orientation.
            if (groups.any { g -> g.maxOf(along) - g.minOf(along) > 1.2 * r }) return null
            return groups.flatMap { it.sortedBy(across) }
        }
        val ordered = grouped({ it.cy }, { it.cx }) ?: grouped({ it.cx }, { it.cy }) ?: return null
        return ordered.mapIndexed { i, c -> c.copy(index = i) }
    }

    internal fun median(v: List<Double>): Double {
        val s = v.sorted(); val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
    }
}
