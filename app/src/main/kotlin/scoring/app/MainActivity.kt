package scoring.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import org.opencv.android.OpenCVLoader

class MainActivity : ComponentActivity() {
    private val viewModel: ScoringViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val openCvOk = OpenCVLoader.initLocal()
        setContent {
            MaterialTheme {
                ScoringScreen(viewModel, openCvOk)
            }
        }
    }
}
