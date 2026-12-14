package com.beyondvision.viewme

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Preview photos are decoded at most this long: plenty for a screen, quick to turn and flip. */
private const val PREVIEW_SIDE = 2048

/**
 * The editor: turn, flip, crop freely or to a 16:9, 9:16 or 1:1 frame, undo, and save as a new copy.
 * The original is never changed. [onSaved] gets the copy's name, or null when saving failed.
 */
@Composable
fun Editor(item: MediaItem, onClose: () -> Unit, onSaved: (String?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val history = remember(item.id) { EditHistory() }
    // Mirrors history.current, so Compose redraws on every change.
    var edit by remember(item.id) { mutableStateOf(history.current) }
    fun sync() { edit = history.current }
    var saving by remember { mutableStateOf(false) }
    var askDiscard by remember { mutableStateOf(false) }
    val close = { if (history.changed) askDiscard = true else onClose() }
    BackHandler { if (!saving) close() }

    val source by produceState<Bitmap?>(null, item.id, item.version) {
        value = withContext(Dispatchers.IO) {
            try {
                EditRender.decode(context, item) { w, h -> DecodeRules.targetSize(w, h, PREVIEW_SIDE) }
            } catch (_: Exception) {
                null
            }
        }
    }
    // The photo turned and mirrored (not cropped): what the crop box is drawn on.
    val shown: Bitmap? = remember(source, edit.turns, edit.mirrored) {
        source?.let { EditRender.render(it, edit.copy(crop = null)) }
    }
    // Preview bitmaps are left to the garbage collector: one may still be on screen for a frame after a change.
    val shownImage: ImageBitmap? = remember(shown) { shown?.asImageBitmap() }

    fun apply(next: EditState) {
        history.push(next)
        sync()
    }

    fun pickShape(shape: CropShape?) {
        val img = shown ?: return
        apply(
            when (shape) {
                null -> edit.copy(crop = null, aspect = null)
                CropShape.Free -> edit.copy(crop = edit.crop ?: CropRect.FULL, aspect = null)
                else -> edit.copy(crop = EditRules.centredFrame(shape.aspect!!, img.width, img.height), aspect = shape.aspect)
            },
        )
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().height(64.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = close, enabled = !saving) { Icon(ViewIcons.Close, stringResource(R.string.close), tint = Color.White) }
            Text(
                stringResource(R.string.edit), color = Color.White, style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            IconButton(onClick = { history.undo(); sync() }, enabled = history.canUndo && !saving) {
                Icon(ViewIcons.Undo, stringResource(R.string.undo), tint = Color.White.copy(alpha = if (history.canUndo) 1f else 0.35f))
            }
            TextButton(
                onClick = {
                    saving = true
                    scope.launch {
                        val name = EditSaver.save(context, item, edit)
                        saving = false
                        onSaved(name)
                    }
                },
                enabled = !edit.isOriginal && !saving,
            ) { Text(stringResource(R.string.save_copy)) }
        }

        Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
            val img = shownImage
            when {
                img != null -> CropArea(img, edit, history) { sync() }
                source == null -> CircularProgressIndicator(color = Color.White)
            }
            if (saving) CircularProgressIndicator(color = Color.White)
        }

        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                ToolButton(ViewIcons.RotateLeft, stringResource(R.string.rotate_left), !saving) { apply(EditRules.rotateLeft(edit)) }
                ToolButton(ViewIcons.RotateLeft, stringResource(R.string.rotate_right), !saving, mirror = true) {
                    apply(EditRules.rotateRight(edit))
                }
                ToolButton(ViewIcons.Flip, stringResource(R.string.flip_horizontal), !saving) { apply(EditRules.flipHorizontal(edit)) }
                ToolButton(ViewIcons.Flip, stringResource(R.string.flip_vertical), !saving, quarter = true) {
                    apply(EditRules.flipVertical(edit))
                }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                val chips = listOf(
                    null to R.string.crop_none, CropShape.Free to R.string.crop_free,
                    CropShape.Wide to R.string.crop_wide, CropShape.Tall to R.string.crop_tall,
                    CropShape.Square to R.string.crop_square,
                )
                val selected: CropShape? = when {
                    edit.crop == null -> null
                    edit.aspect == null -> CropShape.Free
                    // A frame turned a quarter is the other frame (16:9 becomes 9:16).
                    else -> CropShape.entries.firstOrNull { it.aspect != null && abs(it.aspect - edit.aspect!!) < 0.01f }
                }
                chips.forEach { (shape, label) ->
                    FilterChip(
                        selected = selected == shape && (shape != null || edit.crop == null),
                        onClick = { pickShape(shape) },
                        enabled = !saving,
                        label = { Text(stringResource(label)) },
                        colors = FilterChipDefaults.filterChipColors(
                            labelColor = Color.White, selectedLabelColor = Color.Black, selectedContainerColor = Color.White,
                        ),
                    )
                }
            }
        }
    }

    if (askDiscard) {
        AlertDialog(
            onDismissRequest = { askDiscard = false },
            title = { Text(stringResource(R.string.discard_title)) },
            confirmButton = { TextButton(onClick = { askDiscard = false; onClose() }) { Text(stringResource(R.string.discard)) } },
            dismissButton = { TextButton(onClick = { askDiscard = false }) { Text(stringResource(R.string.keep_editing)) } },
        )
    }
}

@Composable
private fun ToolButton(icon: ImageVector, label: String, enabled: Boolean, mirror: Boolean = false, quarter: Boolean = false, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(56.dp)) {
        Icon(
            icon, label, tint = Color.White,
            modifier = Modifier.size(28.dp).graphicsLayer {
                if (mirror) scaleX = -1f
                if (quarter) rotationZ = 90f
            },
        )
    }
}

/**
 * The turned photo, fitted to the space, with the crop box over it: outside dimmed, thirds lines, corner handles.
 * Drag a corner to resize (a frame keeps its shape), drag inside to move. One drag is one undo step.
 */
@Composable
private fun CropArea(img: ImageBitmap, edit: EditState, history: EditHistory, onChange: () -> Unit) {
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val boxW = constraints.maxWidth.toFloat()
        val boxH = constraints.maxHeight.toFloat()
        val (fw, fh) = ZoomMath.fit(img.width.toFloat(), img.height.toFloat(), boxW, boxH)
        val left = (boxW - fw) / 2f
        val top = (boxH - fh) / 2f
        Image(
            img, null, contentScale = ContentScale.FillBounds,
            modifier = Modifier.offset { IntOffset(left.roundToInt(), top.roundToInt()) }
                .size(with(density) { fw.toDp() }, with(density) { fh.toDp() })
                .align(Alignment.TopStart),
        )
        val crop = edit.crop ?: return@BoxWithConstraints
        val handle = with(density) { 28.dp.toPx() }
        val stroke = with(density) { 2.dp.toPx() }
        // What the current drag holds: a corner (0..3), the whole box (4), or nothing (-1).
        var grab by remember { mutableStateOf(-1) }
        var start by remember { mutableStateOf(Offset.Zero) }
        var startCrop by remember { mutableStateOf(crop) }
        var pointer by remember { mutableStateOf(Offset.Zero) }
        Canvas(
            Modifier.fillMaxSize().pointerInput(fw, fh, edit.aspect, img) {
                detectDragGestures(
                    onDragStart = { pos ->
                        val c = history.current.crop ?: return@detectDragGestures
                        val corners = listOf(
                            Offset(left + c.left * fw, top + c.top * fh), Offset(left + c.right * fw, top + c.top * fh),
                            Offset(left + c.right * fw, top + c.bottom * fh), Offset(left + c.left * fw, top + c.bottom * fh),
                        )
                        val near = corners.withIndex().minByOrNull { (_, p) -> hypot(p.x - pos.x, p.y - pos.y) }
                        grab = when {
                            near != null && hypot(near.value.x - pos.x, near.value.y - pos.y) <= handle * 1.5f -> near.index
                            pos.x in corners[0].x..corners[2].x && pos.y in corners[0].y..corners[2].y -> 4
                            else -> -1
                        }
                        if (grab >= 0) {
                            start = pos
                            pointer = pos
                            startCrop = c
                            history.beginDrag()
                        }
                    },
                    onDrag = { change, amount ->
                        if (grab < 0) return@detectDragGestures
                        change.consume()
                        pointer += amount
                        val s = history.current
                        val next = if (grab == 4) {
                            EditRules.move(startCrop, (pointer.x - start.x) / fw, (pointer.y - start.y) / fh)
                        } else {
                            EditRules.dragCorner(
                                startCrop, grab, (pointer.x - left) / fw, (pointer.y - top) / fh,
                                s.aspect, img.width, img.height,
                            )
                        }
                        history.dragTo(s.copy(crop = next))
                        onChange()
                    },
                    onDragEnd = { if (grab >= 0) { history.endDrag(); onChange() }; grab = -1 },
                    onDragCancel = { if (grab >= 0) { history.endDrag(); onChange() }; grab = -1 },
                )
            },
        ) {
            val l = left + crop.left * fw
            val t = top + crop.top * fh
            val r = left + crop.right * fw
            val b = top + crop.bottom * fh
            val dim = Color.Black.copy(alpha = 0.6f)
            // Dim the photo outside the crop.
            drawRect(dim, Offset(left, top), Size(fw, t - top))
            drawRect(dim, Offset(left, b), Size(fw, top + fh - b))
            drawRect(dim, Offset(left, t), Size(l - left, b - t))
            drawRect(dim, Offset(r, t), Size(left + fw - r, b - t))
            // Thirds lines, the box, and the corner handles.
            val thin = Color.White.copy(alpha = 0.5f)
            for (i in 1..2) {
                val x = l + (r - l) * i / 3f
                val y = t + (b - t) * i / 3f
                drawLine(thin, Offset(x, t), Offset(x, b), strokeWidth = 1f)
                drawLine(thin, Offset(l, y), Offset(r, y), strokeWidth = 1f)
            }
            drawRect(Color.White, Offset(l, t), Size(r - l, b - t), style = Stroke(stroke))
            val arm = handle * 0.7f
            val thick = stroke * 2.5f
            for ((cx, cy, dx, dy) in listOf(
                listOf(l, t, 1f, 1f), listOf(r, t, -1f, 1f), listOf(r, b, -1f, -1f), listOf(l, b, 1f, -1f),
            )) {
                drawLine(Color.White, Offset(cx, cy), Offset(cx + arm * dx, cy), strokeWidth = thick)
                drawLine(Color.White, Offset(cx, cy), Offset(cx, cy + arm * dy), strokeWidth = thick)
            }
        }
    }
}
