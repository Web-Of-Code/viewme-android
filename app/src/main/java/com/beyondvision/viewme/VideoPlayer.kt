package com.beyondvision.viewme

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem as PlayerItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import androidx.media3.ui.compose.modifiers.resizeWithContentScale
import androidx.media3.ui.compose.state.rememberPresentationState
import kotlinx.coroutines.delay

/** The viewer's one video player. Takes audio focus (other apps' music pauses) and pauses when headphones unplug. */
fun newVideoPlayer(context: Context): ExoPlayer = ExoPlayer.Builder(context).build().apply {
    setAudioAttributes(
        AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
        /* handleAudioFocus = */ true,
    )
    setHandleAudioBecomingNoisy(true)
    repeatMode = Player.REPEAT_MODE_OFF
}

/** The player's state for Compose: playing, ended, position and length, refreshed while it plays. */
@Stable
class VideoState(val player: Player) {
    var isPlaying by mutableStateOf(player.isPlaying)
        private set
    var ended by mutableStateOf(player.playbackState == Player.STATE_ENDED)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set

    fun update() {
        isPlaying = player.isPlaying
        ended = player.playbackState == Player.STATE_ENDED
        positionMs = player.currentPosition.coerceAtLeast(0)
        durationMs = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
    }

    fun playPause() {
        when {
            ended -> {
                player.seekTo(0)
                player.play()
            }
            player.isPlaying -> player.pause()
            else -> player.play()
        }
        update()
    }

    fun jump(deltaMs: Long) {
        player.seekTo(VideoRules.jump(player.currentPosition, deltaMs, durationMs))
        update()
    }

    fun seekTo(ms: Long) {
        player.seekTo(ms)
        update()
    }
}

@Composable
fun rememberVideoState(player: Player): VideoState {
    val state = remember(player) { VideoState(player) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = state.update()
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(player, state.isPlaying) {
        while (true) {
            state.update()
            if (!state.isPlaying) break
            delay(200)
        }
    }
    return state
}

/** Keeps the screen on while a video plays. */
@Composable
fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}

/** The playing video, fitted to the screen. Its still stays on top until the first frame is drawn. */
@OptIn(UnstableApi::class)
@Composable
fun VideoSurface(player: Player, item: MediaItem, onTap: () -> Unit) {
    val presentation = rememberPresentationState(player)
    Box(
        Modifier.fillMaxSize().clickable(
            interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onTap,
        ),
        contentAlignment = Alignment.Center,
    ) {
        PlayerSurface(
            player = player,
            surfaceType = SURFACE_TYPE_TEXTURE_VIEW, // follows the pager's swipe, where a SurfaceView would lag
            modifier = Modifier.resizeWithContentScale(ContentScale.Fit, presentation.videoSizeDp),
        )
        if (presentation.coverSurface) ThumbnailFit(item, Modifier.fillMaxSize())
    }
}

/** Loads [item] into the player and starts it, from [startMs]. */
fun playVideo(player: ExoPlayer, item: MediaItem, startMs: Long) {
    player.setMediaItem(PlayerItem.fromUri(GalleryRepository.uriOf(item)), startMs)
    player.prepare()
    player.play()
}

/**
 * The bottom bar under a playing video: seek bar with times, then rotate, back 10 s, play/pause,
 * forward 10 s and save frame. [onUse] is called on every touch, so the bars stay up while in use.
 */
@Composable
fun VideoControls(
    state: VideoState,
    landscape: Boolean,
    saving: Boolean,
    onRotate: () -> Unit,
    onSaveFrame: () -> Unit,
    onUse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val duration = state.durationMs
    val shownMs = dragging?.let { VideoRules.positionAt(it, duration) } ?: state.positionMs
    Column(
        modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f))))
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(TimeFormat.duration(shownMs), color = Color.White, style = MaterialTheme.typography.labelLarge)
            Slider(
                value = dragging ?: VideoRules.fraction(state.positionMs, duration),
                onValueChange = { dragging = it; onUse() },
                onValueChangeFinished = {
                    dragging?.let { state.seekTo(VideoRules.positionAt(it, duration)) }
                    dragging = null
                },
                enabled = duration > 0,
                colors = SliderDefaults.colors(
                    thumbColor = Color.White, activeTrackColor = Color.White,
                    inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                ),
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
            )
            Text(TimeFormat.duration(duration), color = Color.White, style = MaterialTheme.typography.labelLarge)
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WhiteButton(
                ViewIcons.ScreenRotation,
                stringResource(if (landscape) R.string.rotate_free else R.string.rotate_landscape),
                alpha = if (landscape) 1f else 0.8f,
            ) { onRotate(); onUse() }
            JumpButton(stringResource(R.string.back_10), forward = false) { state.jump(-VideoRules.JUMP_MS); onUse() }
            IconButton(
                onClick = { state.playPause(); onUse() },
                modifier = Modifier.size(64.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.15f)),
            ) {
                Icon(
                    if (state.isPlaying) ViewIcons.Pause else ViewIcons.Play,
                    stringResource(if (state.isPlaying) R.string.pause else R.string.play),
                    tint = Color.White, modifier = Modifier.size(40.dp),
                )
            }
            JumpButton(stringResource(R.string.forward_10), forward = true) { state.jump(VideoRules.JUMP_MS); onUse() }
            WhiteButton(
                ViewIcons.Camera, stringResource(R.string.save_frame), alpha = if (saving) 0.4f else 1f,
            ) { if (!saving) onSaveFrame(); onUse() }
        }
    }
}

@Composable
private fun WhiteButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, alpha: Float = 1f, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(56.dp)) {
        Icon(icon, label, tint = Color.White.copy(alpha = alpha), modifier = Modifier.size(28.dp))
    }
}

/** A circular arrow with "10" inside: back, or (mirrored) forward. */
@Composable
private fun JumpButton(label: String, forward: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(56.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                ViewIcons.Replay, label, tint = Color.White,
                modifier = Modifier.size(36.dp).graphicsLayer { scaleX = if (forward) -1f else 1f },
            )
            Text(
                "10", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 3.dp).widthIn(min = 12.dp),
            )
        }
    }
}
