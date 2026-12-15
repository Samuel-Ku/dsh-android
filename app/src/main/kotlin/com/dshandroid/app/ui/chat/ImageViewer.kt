package com.dshandroid.app.ui.chat

import androidx.compose.ui.res.stringResource
import com.dshandroid.app.R

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Fullscreen, native image viewer for a chat attachment.
 *
 * The caller passes the raw base64 payload only — it never decodes anything;
 * decoding happens here, once per distinct [base64] value via `remember(base64)`.
 *
 * Interactions: pinch to zoom (1x–5x), drag to pan while zoomed in, and
 * double-tap to reset to 1x centred. Back press / the ✕ button dismiss via
 * [onDismiss].
 *
 * @param base64 Raw base64-encoded image (a `data:<mime>;base64,` prefix, if
 *   present, is stripped before decoding).
 * @param onDismiss Called when the viewer should be closed.
 */
@Composable
fun ImageViewerDialog(
    base64: String,
    onDismiss: () -> Unit,
    onMarkup: (() -> Unit)? = null,
    onSave: (() -> Unit)? = null,
) {
    val closeImageViewerDesc = stringResource(R.string.i18n_close_image_viewer)
    // Decode once per base64 key: recompositions (e.g. while pinching) reuse
    // the cached bitmap instead of re-decoding on every frame.
    val bitmap = remember(base64) { decodeBase64Bitmap(base64) }

    // Zoom/pan state, also keyed by base64 so a new image starts untransformed.
    var scale by remember(base64) { mutableFloatStateOf(1f) }
    var offset by remember(base64) { mutableStateOf(Offset.Zero) }

    val transformState = rememberTransformableState { zoomChange, panChange, _ ->
        val newScale = (scale * zoomChange).coerceIn(1f, 5f)
        scale = newScale
        // At minimum zoom there is nothing to pan: snap back to centre so the
        // image can never be left stranded off-screen at 1x.
        offset = if (newScale == 1f) Offset.Zero else offset + panChange
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            if (bitmap == null) {
                Text(text = stringResource(R.string.i18n_image_unavailable),
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = stringResource(R.string.i18n_full_screen_image_pinch_to_zoom_or_drag_to_pan_double_ta),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        // Gesture order matters, so this chain is deliberate:
                        // the double-tap detector sits UPSTREAM of
                        // `transformable`. Pointer input is offered to outer
                        // modifiers first, so a single-finger double-tap is
                        // recognised (and resets the transform) before
                        // `transformable` gets a chance to claim the touches
                        // as a pan. Two-finger pinch/rotate is unaffected:
                        // `detectTapGestures` ignores extra pointers and does
                        // not consume move events, leaving them for
                        // `transformable` downstream. Swapping this order can
                        // swallow the double-tap once zoomed in.
                        .pointerInput(base64) {
                            detectTapGestures(
                                onDoubleTap = {
                                    scale = 1f
                                    offset = Offset.Zero
                                },
                            )
                        }
                        .transformable(transformState)
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offset.x,
                            translationY = offset.y,
                        ),
                )
            }

            if (onMarkup != null && bitmap != null) {
                TextButton(
                    onClick = onMarkup,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .padding(8.dp),
                ) {
                    Text(text = stringResource(R.string.i18n_markup), color = Color.White)
                }
            }
            if (onSave != null && bitmap != null) {
                TextButton(
                    onClick = onSave,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp),
                ) {
                    Text(text = stringResource(R.string.models_save_btn), color = Color.White)
                }
            }
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(8.dp)
                    .semantics { contentDescription = closeImageViewerDesc },
            ) {
                Text(text = "✕", color = Color.White)
            }
        }
    }
}

/**
 * Decodes a base64 string (optionally a `data:` URI) into a [Bitmap], or
 * returns null on any failure (bad base64, empty payload, undecodable bytes).
 */
private fun decodeBase64Bitmap(base64: String): Bitmap? = runCatching {
    val payload = if (base64.startsWith("data:")) {
        base64.substringAfter(',')
    } else {
        base64
    }.trim()
    val bytes = Base64.decode(payload, Base64.DEFAULT)
    if (bytes.isEmpty()) null else BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
}.getOrNull()
