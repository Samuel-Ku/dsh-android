package com.dshandroid.app.ui.chat

import androidx.compose.ui.res.stringResource
import com.dshandroid.app.R

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Full-screen screenshot markup editor: draw freehand strokes over an image,
 * then export the marked-up PNG and hand it back as base64.
 *
 * The bitmap is fit-centered inside the canvas (the same letterboxed rect
 * `ContentScale.Fit` would produce, computed manually so strokes can be
 * clipped to it and mapped back onto the source pixels on export). Strokes
 * are kept in canvas coordinates, clipped to that displayed image rect.
 * Drags that start in the letterbox area are ignored.
 *
 * Export runs on [Dispatchers.Default]: a same-size `ARGB_8888` copy of the
 * source is drawn, the strokes are replayed onto it with an Android
 * [Paint] (stroke width scaled from canvas px to bitmap px), compressed as
 * PNG and encoded with [Base64.NO_WRAP]. Failures surface as an error line
 * above the send button instead of a crash.
 *
 * This composable never dismisses itself on success: the caller owns the
 * dialog's visibility (e.g. a `markupBase64` state in the chat screen), so
 * [onDone] receives the raw base64 PNG payload — no `data:` prefix — ready
 * to wrap as an image attachment, e.g.
 * `ContentBlock.Image(mediaType = "image/png", base64 = marked, name = "marked.png")`.
 * [onDismiss] is called for the ✕ Close button and for back/outside dismiss.
 *
 * @param base64 Raw base64 image payload, or a `data:<mime>;base64,` URI.
 * @param onDone Called once with the marked-up PNG as raw base64
 *   ([Base64.NO_WRAP], no `data:` prefix) after a successful export.
 * @param onDismiss Called when the editor should be closed without sending.
 */
@Composable
fun MarkupEditorDialog(base64: String, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    val closeMarkupDesc = stringResource(R.string.i18n_close_markup_editor)
    val undoLastStrokeDesc = stringResource(R.string.i18n_undo_last_stroke)
    val clearAllStrokesDesc = stringResource(R.string.i18n_clear_all_strokes)
    val sendMarkedImageDesc = stringResource(R.string.i18n_send_marked_image)
    val screenshotAnnotateDesc = stringResource(R.string.i18n_screenshot_to_annotate_draw_over_the_image_to_mark_it_up)
    val imageNotReadyText = stringResource(R.string.i18n_image_not_ready)
    val exportErrorFmt = stringResource(R.string.i18n_could_not_export_marked_image)
    val unknownErrorText = stringResource(R.string.i18n_unknown_error)
    // Decode once per base64 key; recompositions reuse the cached bitmap.
    val bitmap = remember(base64) { decodeMarkupBitmap(base64) }
    val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }

    val scope = rememberCoroutineScope()
    val strokeWidthPx = with(LocalDensity.current) { 3.dp.toPx() }

    var strokes by remember(base64) { mutableStateOf<List<List<Offset>>>(emptyList()) }
    var currentStroke by remember(base64) { mutableStateOf<List<Offset>?>(null) }
    var containerSize by remember(base64) { mutableStateOf(IntSize.Zero) }
    var exporting by remember(base64) { mutableStateOf(false) }
    var errorText by remember(base64) { mutableStateOf<String?>(null) }

    // pointerInput lambdas outlive recomposition, so read the latest size /
    // bitmap through updated state rather than the values at first composition.
    val currentBitmap by rememberUpdatedState(bitmap)
    val currentContainerSize by rememberUpdatedState(containerSize)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            if (bitmap == null || imageBitmap == null) {
                Text(text = stringResource(R.string.i18n_image_unavailable),
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center),
                )
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(8.dp)
                        .semantics { contentDescription = closeMarkupDesc },
                ) {
                    Text(text = stringResource(R.string.i18n_close), color = Color.White)
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Top toolbar: Undo / Clear on the left, Close top-right.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = { if (strokes.isNotEmpty()) strokes = strokes.dropLast(1) },
                            enabled = strokes.isNotEmpty() && !exporting,
                            modifier = Modifier.semantics { contentDescription = undoLastStrokeDesc },
                        ) {
                            Text(text = stringResource(R.string.i18n_undo),
                                color = if (strokes.isNotEmpty()) Color.White else Color.Gray,
                            )
                        }
                        TextButton(
                            onClick = {
                                strokes = emptyList()
                                currentStroke = null
                            },
                            enabled = strokes.isNotEmpty() && !exporting,
                            modifier = Modifier.semantics { contentDescription = clearAllStrokesDesc },
                        ) {
                            Text(text = stringResource(R.string.models_clear_btn),
                                color = if (strokes.isNotEmpty()) Color.White else Color.Gray,
                            )
                        }
                        Box(modifier = Modifier.weight(1f))
                        TextButton(
                            onClick = onDismiss,
                            enabled = !exporting,
                            modifier = Modifier.semantics { contentDescription = closeMarkupDesc },
                        ) {
                            Text(text = stringResource(R.string.i18n_close), color = Color.White)
                        }
                    }

                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .onSizeChanged { containerSize = it }
                            .pointerInput(base64) {
                                // In-progress stroke, held across the detector callbacks.
                                var stroke: List<Offset>? = null
                                detectDragGestures(
                                    onDragStart = { start ->
                                        val source = currentBitmap
                                        val rect = source?.let {
                                            fitRect(currentContainerSize, it.width, it.height)
                                        }
                                        stroke = if (source != null && rect != null && start.isInside(rect)) {
                                            listOf(start.clippedTo(rect))
                                        } else {
                                            null
                                        }
                                        currentStroke = stroke
                                    },
                                    onDrag = { change, _ ->
                                        val active = stroke ?: return@detectDragGestures
                                        val source = currentBitmap ?: return@detectDragGestures
                                        val rect = fitRect(currentContainerSize, source.width, source.height)
                                            ?: return@detectDragGestures
                                        change.consume()
                                        val point = change.position.clippedTo(rect)
                                        if (point != active.lastOrNull()) {
                                            stroke = active + point
                                            currentStroke = stroke
                                        }
                                    },
                                    onDragEnd = {
                                        val finishedList: List<Offset> = stroke ?: emptyList()
                                        if (finishedList.isNotEmpty()) {
                                            val newStrokes = strokes.toMutableList()
                                            newStrokes.add(finishedList)
                                            strokes = newStrokes
                                        }
                                        stroke = null
                                        currentStroke = null
                                    },
                                    onDragCancel = {
                                        stroke = null
                                        currentStroke = null
                                    },
                                )
                            }
                            .semantics {
                                contentDescription = screenshotAnnotateDesc
                            },
                    ) {
                        val rect = fitRect(
                            IntSize(size.width.roundToInt(), size.height.roundToInt()),
                            bitmap.width,
                            bitmap.height,
                        )
                        if (rect != null) {
                            drawImage(
                                image = imageBitmap,
                                dstOffset = IntOffset(rect.left.roundToInt(), rect.top.roundToInt()),
                                dstSize = IntSize(
                                    rect.width.roundToInt().coerceAtLeast(1),
                                    rect.height.roundToInt().coerceAtLeast(1),
                                ),
                            )
                            (strokes + listOfNotNull(currentStroke)).forEach { points ->
                                drawMarkupStroke(points, strokeWidthPx)
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        errorText?.let { error ->
                            Text(
                                text = error,
                                color = Color(0xFFFF8A80),
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 8.dp),
                            )
                        }
                        Button(
                            onClick = {
                                if (exporting) return@Button
                                val source = bitmap
                                val rect = fitRect(containerSize, source.width, source.height)
                                if (rect == null) {
                                    errorText = imageNotReadyText
                                    return@Button
                                }
                                val snapshot = strokes + listOfNotNull(currentStroke)
                                exporting = true
                                errorText = null
                                scope.launch {
                                    try {
                                        val result = withContext(Dispatchers.Default) {
                                            renderMarkedPngBase64(source, snapshot, rect, strokeWidthPx)
                                        }
                                        // Terminal: the caller dismisses the dialog
                                        // from onDone, so `exporting` stays set (and
                                        // the button disabled) until then.
                                        onDone(result)
                                    } catch (e: CancellationException) {
                                        exporting = false
                                        throw e
                                    } catch (e: Exception) {
                                        exporting = false
                                        errorText = exportErrorFmt.format(e.message ?: unknownErrorText)
                                    }
                                }
                            },
                            enabled = !exporting,
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { contentDescription = sendMarkedImageDesc },
                        ) {
                            Text(text = if (exporting) stringResource(R.string.i18n_exporting) else stringResource(R.string.i18n_send_marked_image))
                        }
                    }
                }
            }
        }
    }
}

/** Draws one freehand stroke: a dot for a single point, else a round-capped path. */
private fun DrawScope.drawMarkupStroke(points: List<Offset>, strokeWidthPx: Float) {
    when {
        points.isEmpty() -> Unit
        points.size == 1 -> drawCircle(
            color = Color.Red,
            radius = strokeWidthPx / 2f,
            center = points.first(),
        )

        else -> {
            val path = Path().apply {
                moveTo(points.first().x, points.first().y)
                points.drop(1).forEach { lineTo(it.x, it.y) }
            }
            drawPath(
                path = path,
                color = Color.Red,
                style = Stroke(
                    width = strokeWidthPx,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
    }
}

/**
 * The `ContentScale.Fit` rect of a [bitmapWidth]×[bitmapHeight] bitmap inside
 * [container]: the largest rect with the bitmap's aspect ratio that fits,
 * centered in the container. Null while the container has no size yet.
 */
private fun fitRect(container: IntSize, bitmapWidth: Int, bitmapHeight: Int): Rect? {
    if (container.width <= 0 || container.height <= 0 || bitmapWidth <= 0 || bitmapHeight <= 0) {
        return null
    }
    val scale = minOf(
        container.width.toFloat() / bitmapWidth,
        container.height.toFloat() / bitmapHeight,
    )
    val width = bitmapWidth * scale
    val height = bitmapHeight * scale
    val left = (container.width - width) / 2f
    val top = (container.height - height) / 2f
    return Rect(left, top, left + width, top + height)
}

private fun Offset.isInside(rect: Rect): Boolean =
    x >= rect.left && x <= rect.right && y >= rect.top && y <= rect.bottom

private fun Offset.clippedTo(rect: Rect): Offset =
    Offset(x.coerceIn(rect.left, rect.right), y.coerceIn(rect.top, rect.bottom))

/**
 * Renders [source] plus [strokes] (canvas coordinates within [displayedRect])
 * into a new bitmap at source resolution, and returns it as PNG bytes encoded
 * with [Base64.NO_WRAP]. The stroke width is rescaled from canvas px to
 * bitmap px by the displayed-rect → source scale. Runs on whatever thread
 * the caller picks; throws [IOException] if PNG compression fails.
 */
private fun renderMarkedPngBase64(
    source: Bitmap,
    strokes: List<List<Offset>>,
    displayedRect: Rect,
    strokeWidthPx: Float,
): String {
    val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    try {
        val canvas = android.graphics.Canvas(output)
        canvas.drawBitmap(source, 0f, 0f, null)

        val scaleX = source.width / displayedRect.width
        val scaleY = source.height / displayedRect.height
        val paint = Paint().apply {
            color = android.graphics.Color.RED
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            // Fit scaling is uniform, so scaleX == scaleY up to rounding.
            strokeWidth = strokeWidthPx * scaleX
            isAntiAlias = true
        }

        strokes.forEach { points ->
            if (points.isEmpty()) return@forEach
            fun mapToBitmap(point: Offset): Pair<Float, Float> = Pair(
                (point.x - displayedRect.left) * scaleX,
                (point.y - displayedRect.top) * scaleY,
            )
            if (points.size == 1) {
                val (x, y) = mapToBitmap(points.first())
                canvas.drawCircle(x, y, paint.strokeWidth / 2f, paint)
            } else {
                val path = android.graphics.Path()
                points.forEachIndexed { index, point ->
                    val (x, y) = mapToBitmap(point)
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                canvas.drawPath(path, paint)
            }
        }

        val stream = ByteArrayOutputStream()
        if (!output.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
            throw IOException("PNG compression failed")
        }
        return Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
    } finally {
        output.recycle()
    }
}

/**
 * Decodes a base64 string (optionally a `data:` URI) into a [Bitmap], or
 * returns null on any failure (bad base64, empty payload, undecodable bytes).
 */
private fun decodeMarkupBitmap(base64: String): Bitmap? = runCatching {
    val payload = if (base64.startsWith("data:")) {
        base64.substringAfter(',')
    } else {
        base64
    }.trim()
    val bytes = Base64.decode(payload, Base64.DEFAULT)
    if (bytes.isEmpty()) null else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}.getOrNull()
