package scoring.app

import android.graphics.Paint
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.Canvas
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import scoring.core.TargetSpec

@Composable
fun ScoringScreen(vm: ScoringViewModel, openCvOk: Boolean) {
    val state by vm.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.openVideo(uri)
    }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Scoring App", style = MaterialTheme.typography.titleLarge)
        if (!openCvOk) Text("OpenCV failed to load. Detection will not work.", color = Color.Red)

        // ---- picture with rings and shots drawn on it ----
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)) {
            when (state.source) {
                SourceKind.LIVE -> AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx -> TextureView(ctx).also { vm.camera.attach(it) } },
                    onRelease = { vm.camera.detach(it) },
                )
                SourceKind.VIDEO -> state.frame?.let {
                    Image(it.asImageBitmap(), contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                }
                SourceKind.NONE -> Text("No picture yet", color = Color.White, modifier = Modifier.align(Alignment.Center))
            }
            Overlay(state, Modifier.fillMaxSize())
        }

        if (state.cantSeeTarget) {
            Text("Can't see the target clearly. Check the whole card is in view.",
                color = Color(0xFFB3261C), style = MaterialTheme.typography.bodyMedium)
        } else {
            Text(state.status, style = MaterialTheme.typography.bodyMedium)
        }

        if (state.source == SourceKind.VIDEO && state.videoDurationMs > 0) {
            var pos by remember(state.videoPositionMs) { mutableFloatStateOf(state.videoPositionMs.toFloat()) }
            Slider(
                value = pos,
                onValueChange = { pos = it },
                onValueChangeFinished = { vm.seek(pos.toLong()) },
                valueRange = 0f..state.videoDurationMs.toFloat(),
                enabled = !state.running,
            )
            Text("%d:%02d / %d:%02d".format(
                (pos / 60000).toInt(), (pos / 1000).toInt() % 60,
                state.videoDurationMs / 60000, state.videoDurationMs / 1000 % 60))
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { picker.launch(arrayOf("video/*")) }, enabled = !state.running) { Text("Open video") }
            OutlinedButton(onClick = { vm.connectCamera() }, enabled = !state.running) { Text("Camera") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.calibrate() }, enabled = state.source != SourceKind.NONE && !state.running) { Text("Calibrate") }
            if (state.running) Button(onClick = { vm.stop() }) { Text("Stop") }
            else Button(onClick = { vm.start() }, enabled = state.calibrated) { Text("Start") }
            OutlinedButton(onClick = { vm.reset() }, enabled = !state.running) { Text("Reset") }
        }

        Text("Total: ${state.total}   (${state.shots.size} shots)", style = MaterialTheme.typography.titleMedium)
        LazyColumn(Modifier.fillMaxWidth()) {
            items(state.shots) { shot ->
                val flag = if (shot.score.closeCall) "   close call, check it" else ""
                Text("Shot ${shot.number}  bull ${shot.bull.index + 1}:  ${shot.score.value}$flag",
                    color = if (shot.score.closeCall) Color(0xFF8A5100) else Color.Unspecified)
            }
        }
    }
}

/** Ring lines of every calibrated bull, and a numbered marker for each shot. */
@Composable
private fun Overlay(state: UiState, modifier: Modifier) {
    val spec = remember { TargetSpec() }
    val paint = remember { Paint().apply { color = android.graphics.Color.YELLOW; isAntiAlias = true; isFakeBoldText = true } }
    val frameW = state.frame?.width ?: LiveCamera.FRAME_WIDTH
    Canvas(modifier) {
        val scale = size.width / frameW
        paint.textSize = 14.dp.toPx()
        for (b in state.bulls) {
            val c = Offset((b.cx * scale).toFloat(), (b.cy * scale).toFloat())
            for (f in spec.ringRadiusFractions) {
                drawCircle(Color(0x9900FF00), radius = (f * b.radius * scale).toFloat(), center = c, style = Stroke(1.dp.toPx()))
            }
        }
        for (s in state.shots) {
            val c = Offset((s.x * scale).toFloat(), (s.y * scale).toFloat())
            val holeR = spec.holeRadiusMm * (s.bull.radius / spec.discRadiusMm) * scale
            drawCircle(if (s.score.closeCall) Color(0xFFFFA000) else Color.Red, radius = holeR.toFloat(), center = c, style = Stroke(2.dp.toPx()))
            drawIntoCanvas { it.nativeCanvas.drawText(s.number.toString(), c.x + holeR.toFloat() + 2f, c.y - holeR.toFloat(), paint) }
        }
    }
}
