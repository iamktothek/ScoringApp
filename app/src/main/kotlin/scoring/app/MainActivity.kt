package scoring.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import scoring.core.BullCalibration
import scoring.core.TargetSpec

/**
 * Placeholder screen. It proves the app builds and links the shared scoring core.
 * Next stages: video-file source, calibration, shot detection, live RTSP.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                val spec = TargetSpec()
                val bull = BullCalibration(0.0, 0.0, discRadiusPx = 99.0, spec = spec)
                val demo = bull.score(38.8, 0.0)
                Column(Modifier.padding(24.dp)) {
                    Text("Scoring App", style = MaterialTheme.typography.headlineMedium)
                    Text("Ring radii (mm): ${spec.ringRadiiMm.joinToString { "%.1f".format(it) }}")
                    Text("Demo: a hole 38.8 px from centre scores ${demo.value}")
                }
            }
        }
    }
}
