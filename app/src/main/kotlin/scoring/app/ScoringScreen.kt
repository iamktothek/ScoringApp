package scoring.app

import android.graphics.Bitmap
import android.graphics.Paint
import android.view.TextureView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.nio.ByteBuffer
import kotlin.math.hypot
import scoring.core.TargetSpec
import scoring.vision.Shot

private val Ink = Color(0xFF1C1B1F)
private val Muted = Color(0xFF49454F)
private val Warn = Color(0xFF8A5100)          // close-call orange, dark enough to read on the pale background
private val ErrorRed = Color(0xFFB3261C)
private val CardBorder = Color(0xFFCAC4D0)

/**
 * Landscape layout: the whole scorecard live on the left, and on the right a close-up of the latest shot (or the
 * one you tap), the total, the controls, and one score circle per shot.
 */
@Composable
fun ScoringScreen(vm: ScoringViewModel, openCvOk: Boolean) {
    val state by vm.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.openVideo(uri)
    }

    // Keep clear of the camera cut-out and the gesture bar (the phone draws edge to edge), then add our own margin.
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // The picture is 16:9. Give it up to 58% of the width, but never more than the height allows once the
            // status line and time slider (about 104 dp) are under it.
            val pictureWidth = minOf(maxWidth * 0.58f, (maxHeight - 104.dp) * 16f / 9f)
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LeftColumn(state, vm, openCvOk, Modifier.width(pictureWidth))
                RightColumn(state, vm, onOpenVideo = { picker.launch(arrayOf("video/*")) }, Modifier.weight(1f))
            }
        }
    }
}

// ---------------------------------------------------------------- left: the live scorecard

@Composable
private fun LeftColumn(state: UiState, vm: ScoringViewModel, openCvOk: Boolean, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
            CardOverlay(state, Modifier.fillMaxSize())
        }

        Box(Modifier.fillMaxWidth().height(40.dp)) {
            when {
                !openCvOk -> Text("OpenCV failed to load. Detection will not work.", color = ErrorRed, style = MaterialTheme.typography.bodyMedium)
                state.cantSeeTarget -> Text("Can't see the target clearly. Check the whole card is in view.",
                    color = ErrorRed, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                else -> Text(state.status, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
            }
        }

        if (state.source == SourceKind.VIDEO && state.videoDurationMs > 0) {
            var pos by remember(state.videoPositionMs) { mutableFloatStateOf(state.videoPositionMs.toFloat()) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Slider(
                    value = pos,
                    onValueChange = { pos = it },
                    onValueChangeFinished = { vm.seek(pos.toLong()) },
                    valueRange = 0f..state.videoDurationMs.toFloat(),
                    enabled = !state.running,
                    modifier = Modifier.weight(1f),
                )
                Text("%d:%02d / %d:%02d".format(
                    (pos / 60000).toInt(), (pos / 1000).toInt() % 60,
                    state.videoDurationMs / 60000, state.videoDurationMs / 1000 % 60),
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/**
 * Edge of every disc and its 10 ring, a small bull number, and each shot. Positions are calibration coordinates, mapped
 * into the current picture so they stay on the bulls even if the scope has drifted since calibrating.
 */
@Composable
private fun CardOverlay(state: UiState, modifier: Modifier) {
    val spec = remember { TargetSpec() }
    val paint = remember { Paint().apply { isAntiAlias = true; isFakeBoldText = true } }
    val boxPaint = remember { Paint().apply { isAntiAlias = true; isFakeBoldText = true; textAlign = Paint.Align.CENTER } }
    val frameW = state.frame?.width ?: LiveCamera.FRAME_WIDTH
    val selected = state.shown?.number
    Canvas(modifier) {
        val scale = size.width / frameW
        val map = pointMapper(state.toFrame)
        paint.textSize = 14.dp.toPx()
        for (b in state.bulls) {
            val (cx, cy) = map(b.cx, b.cy)
            val (ex, _) = map(b.cx + b.radius, b.cy)
            val r = hypot(ex - cx, 0.0) * scale                       // local scale: radius in screen pixels
            val c = Offset((cx * scale).toFloat(), (cy * scale).toFloat())
            val ring = Color(0x9900FF00)
            drawCircle(ring, radius = r.toFloat(), center = c, style = Stroke(1.dp.toPx()))                         // disc edge
            drawCircle(ring, radius = (spec.ringRadiusFractions.first() * r).toFloat(), center = c, style = Stroke(1.dp.toPx())) // 10 ring
            outlinedText(paint, "${b.index + 1}", c.x - r.toFloat() * 0.9f, c.y - r.toFloat() * 0.6f, Color.White)

            // A small box under the bull with its score. A bull with no shot yet shows nothing.
            val inBull = state.shots.filter { it.bull.index == b.index }
            if (inBull.isNotEmpty()) {
                val label = inBull.joinToString("+") { it.score.value.toString() }
                val close = inBull.any { it.score.closeCall }
                boxPaint.textSize = 12.dp.toPx()
                boxPaint.color = (if (close) Warn else Ink).toArgb()
                val w = maxOf(28.dp.toPx(), boxPaint.measureText(label) + 12.dp.toPx())
                val h = 18.dp.toPx()
                val topLeft = Offset(c.x - w / 2, c.y + r.toFloat() + 3.dp.toPx())
                drawRoundRect(Color.White.copy(alpha = 0.92f), topLeft, Size(w, h), CornerRadius(4.dp.toPx()))
                if (close) drawRoundRect(Warn, topLeft, Size(w, h), CornerRadius(4.dp.toPx()), style = Stroke(1.5.dp.toPx()))
                drawIntoCanvas { it.nativeCanvas.drawText(label, c.x, topLeft.y + h / 2 + boxPaint.textSize * 0.35f, boxPaint) }
            }
        }
        for (s in state.shots) {
            val (sx, sy) = map(s.x, s.y)
            val (ex, _) = map(s.x + spec.holeRadiusMm * s.bull.radius / spec.discRadiusMm, s.y)
            val holeR = hypot(ex - sx, 0.0) * scale
            val c = Offset((sx * scale).toFloat(), (sy * scale).toFloat())
            if (s.number == selected) drawCircle(Color.White, radius = (holeR * 2.3).toFloat(), center = c, style = Stroke(2.dp.toPx()))
            drawCircle(if (s.score.closeCall) Color(0xFFFFA000) else Color.Red, radius = holeR.toFloat(), center = c, style = Stroke(2.dp.toPx()))
            outlinedText(paint, s.number.toString(), c.x + holeR.toFloat() + 2f, c.y - holeR.toFloat(), Color(0xFFFFEB3B))
        }
    }
}

/** Calibration coordinates -> current picture, with the 3x3 transform the tracker reports (null = same place). */
private fun pointMapper(m: DoubleArray?): (Double, Double) -> Pair<Double, Double> =
    if (m == null || m.size != 9) { x, y -> x to y }
    else { x, y ->
        val w = m[6] * x + m[7] * y + m[8]
        ((m[0] * x + m[1] * y + m[2]) / w) to ((m[3] * x + m[4] * y + m[5]) / w)
    }

/** Text with a dark outline so it reads on both the pale card and the black bulls. */
private fun DrawScope.outlinedText(paint: Paint, text: String, x: Float, y: Float, fill: Color) {
    drawIntoCanvas { canvas ->
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 3.dp.toPx(); paint.color = android.graphics.Color.BLACK
        canvas.nativeCanvas.drawText(text, x, y, paint)
        paint.style = Paint.Style.FILL; paint.color = fill.toArgb()
        canvas.nativeCanvas.drawText(text, x, y, paint)
    }
}

// ---------------------------------------------------------------- right: close-up, total, controls, scores

@Composable
private fun RightColumn(state: UiState, vm: ScoringViewModel, onOpenVideo: () -> Unit, modifier: Modifier) {
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ZoomCard(state.shown)
        Text("Total: ${state.total}   (${state.shots.size} shots)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onOpenVideo, enabled = !state.running) { Text("Open video") }
            OutlinedButton(onClick = { vm.connectCamera() }, enabled = !state.running) { Text("Camera") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.calibrate() }, enabled = state.source != SourceKind.NONE && !state.running) { Text("Calibrate") }
            if (state.running) Button(onClick = { vm.stop() }) { Text("Stop") }
            else Button(onClick = { vm.start() }, enabled = state.calibrated) { Text("Start") }
            OutlinedButton(onClick = { vm.reset() }, enabled = !state.running) { Text("Reset") }
        }
        ScoreCircles(state, onSelect = vm::selectShot)
    }
}

@Composable
private fun ZoomCard(shot: Shot?) {
    Row(
        Modifier.fillMaxWidth().height(184.dp).border(1.dp, CardBorder, RoundedCornerShape(12.dp)).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(160.dp).clip(RoundedCornerShape(8.dp)).background(if (shot == null) Color(0xFFF3EDF7) else Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            if (shot != null && shot.closeUp != null) CloseUpPicture(shot)
            else Text("Last shot appears here", color = Muted, textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp))
        }
        Column(Modifier.weight(1f)) {
            if (shot == null) {
                Text("No shots yet", color = Muted, style = MaterialTheme.typography.bodyMedium)
            } else {
                val score = shot.score
                Text("Shot ${shot.number}  ·  Bull ${shot.bull.index + 1}", color = Muted, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                Text("${score.value}", fontSize = 48.sp, lineHeight = 52.sp, fontWeight = FontWeight.Medium, color = Ink)
                if (score.closeCall) {
                    Box(Modifier.padding(top = 4.dp).border(1.dp, Warn, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp)) {
                        Text("Close call", color = Warn, fontSize = 12.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Text("%.1f mm from centre. %s".format(score.centreDistanceMm, closeCallNote(score.value, score.marginMm, score.closeCall)).trim(),
                    color = Muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/** Plain-words version of how close the shot was to the next ring line. */
private fun closeCallNote(value: Int, marginMm: Double, closeCall: Boolean): String {
    if (!closeCall) return ""
    if (value == 0) return "Outside the black disc: a miss."
    return if (marginMm >= 0) {
        val lower = value - 1
        val label = when {
            value <= 5 -> "a miss"
            lower == 8 -> "an 8"
            else -> "a $lower"
        }
        "%.1f mm from dropping to %s.".format(marginMm, label)
    } else {
        "%.1f mm over the line, so it scores %d, not %d.".format(-marginMm, value, value + 1)
    }
}

/** The close-up with the rings, a line from the centre to the hole, the hole at its true size, and the deciding ring line dashed. */
@Composable
private fun CloseUpPicture(shot: Shot) {
    val spec = remember { TargetSpec() }
    val c = shot.closeUp ?: return
    val bitmap = remember(shot.number, c) {
        Bitmap.createBitmap(c.width, c.height, Bitmap.Config.ARGB_8888).also { it.copyPixelsFromBuffer(ByteBuffer.wrap(c.rgba)) }
    }
    Image(bitmap.asImageBitmap(), contentDescription = "Close-up of bull ${shot.bull.index + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
    Canvas(Modifier.fillMaxSize()) {
        val k = size.width / c.width
        val r = shot.bull.radius
        val centre = Offset(((shot.bull.cx - c.originX) * k).toFloat(), ((shot.bull.cy - c.originY) * k).toFloat())
        val hole = Offset(((shot.x - c.originX) * k).toFloat(), ((shot.y - c.originY) * k).toFloat())
        for (f in spec.ringRadiusFractions) {
            drawCircle(Color(0x9900FF00), radius = (f * r * k).toFloat(), center = centre, style = Stroke(1.dp.toPx()))
        }
        val decidingLineMm = shot.score.decidingRadiusMm + shot.score.marginMm
        drawCircle(
            Color(0xFFFFA000), radius = (decidingLineMm / spec.discRadiusMm * r * k).toFloat(), center = centre,
            style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))),
        )
        drawLine(Color.White, centre, hole, strokeWidth = 1.5.dp.toPx())
        drawCircle(
            if (shot.score.closeCall) Color(0xFFFFA000) else Color.Red,
            radius = (spec.holeRadiusMm / spec.discRadiusMm * r * k).toFloat(), center = hole, style = Stroke(2.dp.toPx()),
        )
    }
}

/** One circle per shot showing its score. Tap one to look at it in the close-up box. Each is a 32 x 44 dp touch target. */
@Composable
private fun ScoreCircles(state: UiState, onSelect: (Int) -> Unit) {
    val shownNumber = state.shown?.number
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        for (s in state.shots) {
            val selected = s.number == shownNumber
            val color = if (s.score.closeCall) Warn else Ink
            Box(
                Modifier.size(width = 32.dp, height = 44.dp)
                    .clickable(role = Role.Button) { onSelect(s.number) }
                    .semantics { contentDescription = "Shot ${s.number}, scored ${s.score.value}" },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(28.dp).clip(CircleShape)
                        .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
                        .border(if (s.score.closeCall || selected) 2.dp else 1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else if (s.score.closeCall) Warn else Color(0xFF79747E), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("${s.score.value}", fontSize = 13.sp, fontWeight = FontWeight.Medium,
                        color = if (selected) Color.White else color)
                }
            }
        }
    }
}
