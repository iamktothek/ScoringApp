package scoring.vision

import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import kotlin.math.floor

/** Converts any camera/bitmap/file frame (gray, BGR or RGBA) to a single-channel 8-bit image. */
fun toGray(frame: Mat): Mat {
    val out = Mat()
    when (frame.channels()) {
        1 -> frame.copyTo(out)
        3 -> Imgproc.cvtColor(frame, out, Imgproc.COLOR_BGR2GRAY)
        4 -> Imgproc.cvtColor(frame, out, Imgproc.COLOR_RGBA2GRAY)
        else -> error("Unsupported channel count ${frame.channels()}")
    }
    require(out.type() == CvType.CV_8UC1) { "expected 8-bit frame" }
    return out
}

/** Gray pixels copied into a plain array so they can be sampled quickly with bilinear interpolation. */
class GrayImage(val width: Int, val height: Int, private val px: ByteArray) {
    fun at(x: Double, y: Double): Double {
        if (x < 0 || y < 0 || x >= width - 1 || y >= height - 1) return Double.NaN
        val x0 = floor(x).toInt(); val y0 = floor(y).toInt()
        val fx = x - x0; val fy = y - y0
        val i = y0 * width + x0
        val a = px[i].toInt() and 0xFF
        val b = px[i + 1].toInt() and 0xFF
        val c = px[i + width].toInt() and 0xFF
        val d = px[i + width + 1].toInt() and 0xFF
        return (a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy
    }

    companion object {
        fun from(gray: Mat): GrayImage {
            val bytes = ByteArray(gray.rows() * gray.cols())
            gray.get(0, 0, bytes)
            return GrayImage(gray.cols(), gray.rows(), bytes)
        }
    }
}
