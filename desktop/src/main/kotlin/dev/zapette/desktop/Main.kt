package dev.zapette.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.lifecycle.SavedStateHandle
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.disk.DiskCache
import dev.zapette.data.Prefs
import dev.zapette.desktop.player.PlayerScreen
import dev.zapette.ui.BackDispatcher
import dev.zapette.ui.BrowseViewModel
import dev.zapette.ui.KeyRepeat
import dev.zapette.ui.LocalBackDispatcher
import dev.zapette.ui.LocalIsTv
import dev.zapette.ui.LocalPlatform
import dev.zapette.ui.Platform
import dev.zapette.ui.ZColors
import dev.zapette.ui.ZapetteApp
import dev.zapette.ui.ZapetteTheme
import kotlinx.coroutines.delay
import okio.Path.Companion.toOkioPath
import org.jetbrains.compose.resources.decodeToImageBitmap
import java.awt.Dimension
import java.io.File
import java.util.Locale

class ToastState {
    var message by mutableStateOf<String?>(null)
    var id by mutableIntStateOf(0)
        private set

    fun show(text: String) {
        message = text
        id++
    }
}

class DesktopPlatform(
    private val prefs: Prefs,
    private val systemLocale: Locale,
    private val toasts: ToastState,
) : Platform {
    override val isTv = false
    override val isDesktop = true
    override val versionName: String = System.getProperty("zapette.version") ?: "dev"

    private var current by mutableStateOf(prefs.language)

    override val language: String? get() = current

    override fun setLanguage(tag: String?) {
        prefs.language = tag
        Locale.setDefault(tag?.let(Locale::forLanguageTag) ?: systemLocale)
        current = tag
    }

    override fun showMessage(text: String) = toasts.show(text)
}

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    val prefs = Prefs(DesktopStore(File(AppDirs.config, "settings.properties")))
    val systemLocale = Locale.getDefault()
    prefs.language?.let { Locale.setDefault(Locale.forLanguageTag(it)) }
    val icon = Thread.currentThread().contextClassLoader.getResourceAsStream("zapette.png")
        ?.use { BitmapPainter(it.readBytes().decodeToImageBitmap()) }

    application {
        val windowState = rememberWindowState(size = DpSize(1280.dp, 800.dp), position = WindowPosition(Alignment.Center))
        val toasts = remember { ToastState() }
        val platform = remember { DesktopPlatform(prefs, systemLocale, toasts) }
        val vm = remember { BrowseViewModel(prefs, AppDirs.cache, SavedStateHandle()) }
        val backDispatcher = remember { BackDispatcher() }
        var playing by remember { mutableStateOf(false) }
        var isFullscreen by remember { mutableStateOf(false) }

        Window(
            onCloseRequest = ::exitApplication,
            state = windowState,
            title = "Zapette",
            icon = icon,
            onPreviewKeyEvent = { event ->
                KeyRepeat.track(event)
                !playing && event.type == KeyEventType.KeyDown && event.key == Key.Escape && backDispatcher.dispatch()
            },
        ) {
            LaunchedEffect(Unit) { window.minimumSize = Dimension(720, 480) }
            val fullscreen = remember(window) { Fullscreen(window) }
            val toggleFullscreen = {
                fullscreen.toggle()
                isFullscreen = fullscreen.isActive
            }
            setSingletonImageLoaderFactory { context ->
                ImageLoader.Builder(context)
                    .diskCache {
                        DiskCache.Builder()
                            .directory(File(AppDirs.cache, "images").toOkioPath())
                            .maxSizeBytes(256L * 1024 * 1024)
                            .build()
                    }
                    .build()
            }

            key(platform.language) {
                CompositionLocalProvider(
                    LocalPlatform provides platform,
                    LocalIsTv provides false,
                    LocalBackDispatcher provides backDispatcher,
                ) {
                    ZapetteTheme {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .onPointerEvent(PointerEventType.Press) { event ->
                                    if (!playing && event.button == PointerButton.Back) backDispatcher.dispatch()
                                },
                        ) {
                            ZapetteApp(vm, onPlay = { playing = true })
                            if (playing) {
                                PlayerScreen(
                                    vm = vm,
                                    isFullscreen = isFullscreen,
                                    onToggleFullscreen = toggleFullscreen,
                                    onExit = {
                                        if (isFullscreen) toggleFullscreen()
                                        playing = false
                                        KeyRepeat.clear()
                                        vm.onResumed()
                                    },
                                )
                            }
                            ToastHost(toasts, Modifier.align(Alignment.BottomCenter))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToastHost(state: ToastState, modifier: Modifier = Modifier) {
    LaunchedEffect(state.id) {
        if (state.message != null) {
            delay(2_000)
            state.message = null
        }
    }
    var last by remember { mutableStateOf("") }
    state.message?.let { last = it }
    AnimatedVisibility(visible = state.message != null, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
        Text(
            last,
            color = ZColors.Text,
            fontSize = 15.sp,
            modifier = Modifier
                .padding(bottom = 48.dp)
                .widthIn(max = 480.dp)
                .background(Color(0xE6242833), RoundedCornerShape(24.dp))
                .padding(horizontal = 20.dp, vertical = 12.dp),
        )
    }
}
