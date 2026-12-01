package dev.zapette.desktop.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sun.jna.Platform
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase
import dev.zapette.player.PlaybackQueue
import dev.zapette.resources.Res
import dev.zapette.resources.back
import dev.zapette.resources.player_audio
import dev.zapette.resources.player_engine_missing
import dev.zapette.resources.player_next_channel
import dev.zapette.resources.player_off
import dev.zapette.resources.player_prev_channel
import dev.zapette.resources.player_subtitles
import dev.zapette.ui.ActionButton
import dev.zapette.ui.BrowseViewModel
import dev.zapette.ui.ZColors
import dev.zapette.ui.ZIcons
import dev.zapette.ui.formatShort
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import java.awt.Point
import java.awt.Toolkit
import java.awt.image.BufferedImage

private val HiddenCursor by lazy {
    PointerIcon(
        Toolkit.getDefaultToolkit().createCustomCursor(BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB), Point(0, 0), "hidden")
    )
}

@Composable
fun PlayerScreen(
    vm: BrowseViewModel,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onExit: () -> Unit,
) {
    val items = remember { PlaybackQueue.items }
    val engine = remember { VlcEngine.get().getOrNull() }
    val focus = remember { FocusRequester() }
    val exit by rememberUpdatedState(onExit)

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when {
            items.isEmpty() -> LaunchedEffect(Unit) { exit() }
            engine == null -> EngineMissing(focus, onBack = { exit() })
            else -> PlayerContent(vm, engine, isFullscreen, onToggleFullscreen, focus) { exit() }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
private fun PlayerContent(
    vm: BrowseViewModel,
    engine: VlcEngine,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    focus: FocusRequester,
    onExit: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val player = remember { VlcPlayer(engine) }
    val controller = remember { PlayerController(player, PlaybackQueue.items, vm.prefs, vm.api, scope, onExit) }
    val fullscreen by rememberUpdatedState(isFullscreen)
    val toggleFullscreen by rememberUpdatedState(onToggleFullscreen)

    DisposableEffect(Unit) {
        keepAwake(true)
        onDispose {
            controller.dispose()
            keepAwake(false)
        }
    }
    LaunchedEffect(Unit) { controller.run() }

    var activity by remember { mutableIntStateOf(0) }
    var controlsVisible by remember { mutableStateOf(true) }
    LaunchedEffect(activity, controller.paused, controller.loading) {
        controlsVisible = true
        if (!controller.paused && !controller.loading) {
            delay(CONTROLS_MS)
            controlsVisible = false
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .focusRequester(focus)
            .onPreviewKeyEvent { controller.onKey(it, fullscreen) { toggleFullscreen() } }
            .focusable()
            .pointerHoverIcon(if (controlsVisible) PointerIcon.Default else HiddenCursor)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        when (event.type) {
                            PointerEventType.Move, PointerEventType.Press -> activity++
                            PointerEventType.Scroll -> {
                                val dy = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                                if (dy != 0f) controller.changeVolume(if (dy < 0) 5 else -5)
                                event.changes.forEach { it.consume() }
                            }
                        }
                    }
                }
            },
    ) {
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = {
                            focus.requestFocus()
                            if (controller.isLive) controller.toggleBanner() else controller.togglePause()
                        },
                        onDoubleTap = { toggleFullscreen() },
                    )
                },
        ) {
            player.frames.tick.longValue
            player.frames.draw(this, controller.sampleAspect)
        }

        if ((controller.loading || controller.buffering) && controller.status == null) {
            CircularProgressIndicator(color = ZColors.Accent, modifier = Modifier.align(Alignment.Center))
        }

        AnimatedVisibility(
            visible = controlsVisible || controller.bannerVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            TopBar(controller, isFullscreen, onToggleFullscreen, onRefocus = { focus.requestFocus() })
        }

        if (controller.isLive) {
            AnimatedVisibility(
                visible = controller.bannerVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                LiveBanner(controller)
            }
        } else {
            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                VodControls(controller)
            }
        }

        controller.status?.let { text ->
            Text(
                text,
                color = Color.White,
                fontSize = 18.sp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 76.dp, end = 32.dp)
                    .widthIn(max = 520.dp)
                    .background(Color(0xCC000000), RoundedCornerShape(10.dp))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun TopBar(
    controller: PlayerController,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onRefocus: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color(0xCC000000), Color.Transparent)))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ControlButton(ZIcons.Back, stringResource(Res.string.back)) { controller.exit() }
        Spacer(Modifier.width(8.dp))
        Text(
            controller.item.title,
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (controller.audioTracks.size > 1) {
            TrackMenu(
                icon = ZIcons.Audio,
                label = stringResource(Res.string.player_audio),
                options = controller.audioTracks,
                selected = controller.audioTrack,
                offLabel = null,
                onOpen = controller::refreshTracks,
                onSelect = controller::selectAudio,
                onClosed = onRefocus,
            )
        }
        if (controller.subtitleTracks.isNotEmpty()) {
            TrackMenu(
                icon = ZIcons.Subtitles,
                label = stringResource(Res.string.player_subtitles),
                options = controller.subtitleTracks,
                selected = controller.subtitleTrack,
                offLabel = stringResource(Res.string.player_off),
                onOpen = controller::refreshTracks,
                onSelect = controller::selectSubtitle,
                onClosed = onRefocus,
            )
        }
        ControlButton(if (isFullscreen) ZIcons.FullscreenExit else ZIcons.Fullscreen, null) {
            onToggleFullscreen()
            onRefocus()
        }
    }
}

@Composable
private fun LiveBanner(controller: PlayerController) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
            .padding(start = 48.dp, end = 48.dp, top = 56.dp, bottom = 32.dp),
    ) {
        Text(controller.item.title, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        if (controller.epgText.isNotEmpty()) {
            Text(
                controller.epgText,
                color = Color(0xFFDDDDDD),
                fontSize = 17.sp,
                lineHeight = 25.sp,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        if (controller.techText.isNotEmpty()) {
            Text(controller.techText, color = ZColors.Accent, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
        }
        if (controller.items.size > 1) {
            Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ZapChip(stringResource(Res.string.player_prev_channel)) { controller.zap(-1) }
                ZapChip(stringResource(Res.string.player_next_channel)) { controller.zap(+1) }
            }
        }
    }
}

@Composable
private fun ZapChip(text: String, onClick: () -> Unit) {
    Text(
        text,
        color = Color.White,
        fontSize = 15.sp,
        modifier = Modifier
            .background(Color(0xCC000000), RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

@Composable
private fun VodControls(controller: PlayerController) {
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val duration = controller.duration
    val progress = if (duration > 0) (controller.position.toFloat() / duration).coerceIn(0f, 1f) else 0f

    Column(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
            .padding(start = 24.dp, end = 24.dp, top = 40.dp, bottom = 16.dp),
    ) {
        if (duration > 0) {
            Slider(
                value = if (dragging) dragValue else progress,
                onValueChange = {
                    dragging = true
                    dragValue = it
                },
                onValueChangeFinished = {
                    controller.seekTo((dragValue * duration).toLong())
                    dragging = false
                },
                colors = SliderDefaults.colors(
                    thumbColor = ZColors.Accent,
                    activeTrackColor = ZColors.Accent,
                    inactiveTrackColor = Color(0x55FFFFFF),
                ),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (controller.items.size > 1) {
                ControlButton(ZIcons.SkipPrevious, null, enabled = controller.index > 0) { controller.previous() }
            }
            ControlButton(if (controller.paused) ZIcons.Play else ZIcons.Pause, null) { controller.togglePause() }
            if (controller.items.size > 1) {
                ControlButton(ZIcons.SkipNext, null, enabled = controller.index < controller.items.lastIndex) { controller.next() }
            }
            Spacer(Modifier.width(12.dp))
            val shown = if (dragging) (dragValue * duration).toLong() else controller.position
            Text(
                if (duration > 0) "${formatShort(shown)} / ${formatShort(duration)}" else formatShort(shown),
                color = Color.White,
                fontSize = 14.sp,
            )
        }
    }
}

@Composable
private fun ControlButton(icon: ImageVector, description: String?, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            icon,
            contentDescription = description,
            tint = if (enabled) Color.White else Color(0x66FFFFFF),
            modifier = Modifier.size(26.dp),
        )
    }
}

@Composable
private fun TrackMenu(
    icon: ImageVector,
    label: String,
    options: List<TrackOption>,
    selected: Int,
    offLabel: String?,
    onOpen: () -> Unit,
    onSelect: (Int) -> Unit,
    onClosed: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        ControlButton(icon, label) {
            onOpen()
            open = true
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = {
                open = false
                onClosed()
            },
        ) {
            val entries = buildList {
                if (offLabel != null) add(TrackOption(-1, offLabel))
                addAll(options)
            }
            entries.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            option.name,
                            color = if (option.id == selected) ZColors.Accent else ZColors.Text,
                            fontWeight = if (option.id == selected) FontWeight.Bold else FontWeight.Normal,
                        )
                    },
                    onClick = {
                        onSelect(option.id)
                        open = false
                        onClosed()
                    },
                )
            }
        }
    }
}

@Composable
private fun EngineMissing(focus: FocusRequester, onBack: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .focusRequester(focus)
            .onPreviewKeyEvent { event ->
                val isBack = event.key == Key.Escape || event.key == Key.Backspace
                if (isBack && event.type == KeyEventType.KeyDown) onBack()
                isBack
            }
            .focusable()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(stringResource(Res.string.player_engine_missing), color = ZColors.Error, fontSize = 16.sp)
        Spacer(Modifier.height(16.dp))
        ActionButton(stringResource(Res.string.back), onBack)
    }
}

private fun keepAwake(on: Boolean) {
    if (!Platform.isWindows()) return
    val flags = if (on) {
        WinBase.ES_CONTINUOUS or WinBase.ES_SYSTEM_REQUIRED or WinBase.ES_DISPLAY_REQUIRED
    } else {
        WinBase.ES_CONTINUOUS
    }
    runCatching { Kernel32.INSTANCE.SetThreadExecutionState(flags) }
}

private const val CONTROLS_MS = 3_000L
