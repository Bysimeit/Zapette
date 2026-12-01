package dev.zapette.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo

@OptIn(ExperimentalComposeUiApi::class)
@Composable
actual fun isCompact(): Boolean = with(LocalDensity.current) {
    LocalWindowInfo.current.containerSize.width.toDp().value < 600
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
actual fun isShort(): Boolean = with(LocalDensity.current) {
    LocalWindowInfo.current.containerSize.height.toDp().value < 500
}

class BackDispatcher {
    private val handlers = mutableListOf<() -> Boolean>()

    fun add(handler: () -> Boolean) {
        handlers += handler
    }

    fun remove(handler: () -> Boolean) {
        handlers -= handler
    }

    fun dispatch(): Boolean = handlers.asReversed().any { it() }
}

val LocalBackDispatcher = staticCompositionLocalOf { BackDispatcher() }

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    val dispatcher = LocalBackDispatcher.current
    val isEnabled by rememberUpdatedState(enabled)
    val callback by rememberUpdatedState(onBack)
    DisposableEffect(dispatcher) {
        val handler = { if (isEnabled) callback().let { true } else false }
        dispatcher.add(handler)
        onDispose { dispatcher.remove(handler) }
    }
}

object KeyRepeat {
    private val pressed = HashSet<Long>()
    private var lastDownWasRepeat = false

    fun track(event: KeyEvent) {
        val code = event.key.keyCode
        when (event.type) {
            KeyEventType.KeyDown -> lastDownWasRepeat = !pressed.add(code)
            KeyEventType.KeyUp -> pressed.remove(code)
        }
    }

    fun clear() = pressed.clear()

    internal fun isRepeat(event: KeyEvent) = event.type == KeyEventType.KeyDown && lastDownWasRepeat
}

actual fun KeyEvent.isRepeat(): Boolean = KeyRepeat.isRepeat(this)
