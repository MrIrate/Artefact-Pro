package com.chethan616.clearpdf.ui.notes

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.chethan616.clearpdf.R
import com.chethan616.clearpdf.ui.LucideIcons
import com.chethan616.clearpdf.ui.glass.GlassCircle
import com.chethan616.clearpdf.ui.glass.GlassIcon
import com.chethan616.clearpdf.ui.glass.LocalBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import androidx.compose.runtime.CompositionLocalProvider
import java.text.NumberFormat

@Composable
internal fun PhotoPreview(image: ImageBitmap?, onClose: () -> Unit) {
    var zoom by remember(image) { mutableFloatStateOf(1f) }
    var offset by remember(image) { mutableStateOf(Offset.Zero) }
    var area by remember { mutableStateOf(IntSize.Zero) }
    val previewLabel = stringResource(R.string.photo_preview)
    val zoomIn = stringResource(R.string.viewer_zoom_in)
    val zoomOut = stringResource(R.string.viewer_zoom_out)
    val backdrop = rememberLayerBackdrop()

    fun transform(focus: Offset, pan: Offset, factor: Float) {
        val bitmap = image ?: return
        if (area.width == 0 || area.height == 0) return
        val center = Offset(area.width / 2f, area.height / 2f)
        val next = (zoom * factor).coerceIn(1f, 5f)
        val fit = minOf(area.width.toFloat() / bitmap.width, area.height.toFloat() / bitmap.height)
        val maxX = ((bitmap.width * fit * next - area.width) / 2f).coerceAtLeast(0f)
        val maxY = ((bitmap.height * fit * next - area.height) / 2f).coerceAtLeast(0f)
        val moved = focus - center + (center + offset - focus) * (next / zoom) + pan
        offset = Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
        zoom = next
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.fillMaxSize().layerBackdrop(backdrop).safeDrawingPadding().clipToBounds(), contentAlignment = Alignment.Center) {
            if (image == null) {
                CircularProgressIndicator(color = Color.White)
            } else {
                Image(
                    image,
                    contentDescription = previewLabel,
                    modifier = Modifier.fillMaxSize()
                        .onSizeChanged {
                            area = it
                            transform(Offset(it.width / 2f, it.height / 2f), Offset.Zero, 1f)
                        }
                        .pointerInput(image) {
                            detectTransformGestures { centroid, pan, factor, _ -> transform(centroid, pan, factor) }
                        }
                        .semantics {
                            stateDescription = NumberFormat.getPercentInstance().format(zoom.toDouble())
                            customActions = listOf(
                                CustomAccessibilityAction(zoomIn) {
                                    transform(Offset(area.width / 2f, area.height / 2f), Offset.Zero, 1.5f)
                                    true
                                },
                                CustomAccessibilityAction(zoomOut) {
                                    transform(Offset(area.width / 2f, area.height / 2f), Offset.Zero, 1f / 1.5f)
                                    true
                                },
                            )
                        }
                        .graphicsLayer {
                            scaleX = zoom
                            scaleY = zoom
                            translationX = offset.x
                            translationY = offset.y
                        },
                )
            }
        }
        CompositionLocalProvider(LocalBackdrop provides backdrop) {
            GlassCircle(
                onClick = onClose, size = 44.dp, ink = Color.White,
                label = stringResource(R.string.common_back),
                modifier = Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(14.dp),
            ) {
                GlassIcon(LucideIcons.ChevronLeft, null, Modifier)
            }
        }
    }
}
