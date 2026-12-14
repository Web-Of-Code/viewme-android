package com.beyondvision.viewme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** Full-size photos for the viewer, decoded off the main thread at most [DecodeRules.maxSide] px long. */
object PhotoLoader {
    /**
     * Decodes the photo. ImageDecoder turns it upright from its EXIF orientation. Hardware bitmaps live in
     * graphics memory, not the app's heap, so large photos do not crowd it. Null when the file can't be read.
     */
    suspend fun load(context: Context, item: MediaItem, maxSide: Int): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val source = ImageDecoder.createSource(context.contentResolver, GalleryRepository.uriOf(item))
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val (w, h) = DecodeRules.targetSize(info.size.width, info.size.height, maxSide)
                if (w > 0 && h > 0 && (w != info.size.width || h != info.size.height)) decoder.setTargetSize(w, h)
                decoder.allocator = ImageDecoder.ALLOCATOR_HARDWARE
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }
}

/** What a viewer page shows while and after loading. */
private sealed interface PhotoState {
    data object Loading : PhotoState
    data class Ready(val image: ImageBitmap) : PhotoState
    data object Failed : PhotoState
}

/**
 * A photo that fills the screen and can be pinched, panned and double-tapped to zoom.
 * One finger at normal size is left to the pager, so swiping moves between photos.
 * [onZoomed] reports whether the photo is zoomed in, so the viewer can stop swiping while it is.
 */
@Composable
fun ZoomablePhoto(
    item: MediaItem,
    maxSide: Int,
    onTap: () -> Unit,
    onZoomed: (Boolean) -> Unit,
    failed: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val state by produceState<PhotoState>(PhotoState.Loading, item.id, item.version, maxSide) {
        value = PhotoLoader.load(context, item, maxSide)?.let { PhotoState.Ready(it.asImageBitmap()) } ?: PhotoState.Failed
    }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember(item.id) { mutableFloatStateOf(1f) }
    var offsetX by remember(item.id) { mutableFloatStateOf(0f) }
    var offsetY by remember(item.id) { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val zoomed = ZoomMath.isZoomed(scale)
    LaunchedEffect(zoomed) { onZoomed(zoomed) }

    // The photo's fitted size on screen: from the decoded image, else from MediaStore's dimensions.
    val (contentW, contentH) = (state as? PhotoState.Ready)?.image?.let { it.width.toFloat() to it.height.toFloat() }
        ?: (item.width.toFloat() to item.height.toFloat())
    val (fitW, fitH) = ZoomMath.fit(contentW, contentH, box.width.toFloat(), box.height.toFloat())

    fun moveTo(newScale: Float, newX: Float, newY: Float) {
        scale = newScale
        offsetX = ZoomMath.clampOffset(newX, fitW, box.width.toFloat(), newScale)
        offsetY = ZoomMath.clampOffset(newY, fitH, box.height.toFloat(), newScale)
    }

    fun animateTo(target: Float, focus: Offset) {
        val startScale = scale
        val startX = offsetX
        val startY = offsetY
        val endX = if (target <= 1f) 0f else ZoomMath.zoomAround(startX, focus.x, startScale, target)
        val endY = if (target <= 1f) 0f else ZoomMath.zoomAround(startY, focus.y, startScale, target)
        scope.launch {
            val t = Animatable(0f)
            t.animateTo(1f, tween(220)) {
                val f = value
                moveTo(startScale + (target - startScale) * f, startX + (endX - startX) * f, startY + (endY - startY) * f)
            }
        }
    }

    Box(
        modifier
            .fillMaxSize()
            .onSizeChanged { box = it }
            .pointerInput(item.id, fitW, fitH) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { pos ->
                        val focus = Offset(pos.x - size.width / 2f, pos.y - size.height / 2f)
                        animateTo(if (ZoomMath.isZoomed(scale)) 1f else ZoomMath.DOUBLE_TAP_SCALE, focus)
                    },
                )
            }
            .pointerInput(item.id, fitW, fitH) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        // Two fingers always zoom; one finger pans only when zoomed in, else the pager swipes.
                        if (fingers >= 2 || ZoomMath.isZoomed(scale)) {
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            val c = event.calculateCentroid(useCurrent = true)
                            if (c != Offset.Unspecified && (zoom != 1f || pan != Offset.Zero)) {
                                val focusX = c.x - size.width / 2f
                                val focusY = c.y - size.height / 2f
                                val newScale = ZoomMath.clampScale(scale * zoom)
                                moveTo(
                                    newScale,
                                    ZoomMath.zoomAround(offsetX, focusX, scale, newScale) + pan.x,
                                    ZoomMath.zoomAround(offsetY, focusY, scale, newScale) + pan.y,
                                )
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                    if (!ZoomMath.isZoomed(scale)) moveTo(1f, 0f, 0f)
                }
            },
    ) {
        val layer = Modifier.fillMaxSize().graphicsLayer {
            scaleX = scale
            scaleY = scale
            translationX = offsetX
            translationY = offsetY
        }
        when (val s = state) {
            is PhotoState.Ready -> Image(s.image, item.name, contentScale = ContentScale.Fit, modifier = layer)
            // The grid thumbnail stands in while the full photo decodes.
            PhotoState.Loading -> ThumbnailFit(item, layer)
            PhotoState.Failed -> failed()
        }
    }
}

/** The cached grid thumbnail, fitted rather than cropped; nothing if it is not in memory. */
@Composable
fun ThumbnailFit(item: MediaItem, modifier: Modifier = Modifier) {
    val bmp = remember(item.id, item.version) { ThumbnailCache.cached(item)?.asImageBitmap() }
    if (bmp != null) Image(bmp, null, contentScale = ContentScale.Fit, modifier = modifier)
}
