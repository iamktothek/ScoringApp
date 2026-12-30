package scoring.vision

import nu.pattern.OpenCV
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.opencv.imgcodecs.Imgcodecs
import kotlin.test.BeforeTest
import kotlin.test.Test

/** Developer tool: BULLS_FILES=a.jpg,b.jpg prints where the bulls are found in each. */
class DebugBullsTest {
    @BeforeTest fun loadOpenCv() { OpenCV.loadLocally() }
    @Test fun show() {
        val files = System.getenv("BULLS_FILES")
        assumeTrue(files != null)
        for (f in files!!.split(",")) {
            val b = BullFinder.find(toGray(Imgcodecs.imread(f)))
            println("BULLS ${f.substringAfterLast('/')}: " + (b?.joinToString(" ") { "%d(%d,%d,r%d)".format(it.index + 1, it.cx.toInt(), it.cy.toInt(), it.radius.toInt()) } ?: "none"))
        }
    }
}
