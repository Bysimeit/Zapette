package dev.zapette.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.input.key.KeyEvent

interface Platform {
    val isTv: Boolean
    val isDesktop: Boolean
    val versionName: String
    val language: String?
    fun setLanguage(tag: String?)
    fun showMessage(text: String)
}

val LocalPlatform = staticCompositionLocalOf<Platform> { error("No platform provided") }

val LocalIsTv = staticCompositionLocalOf { false }

@Composable
expect fun isCompact(): Boolean

@Composable
expect fun isShort(): Boolean

@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

expect fun KeyEvent.isRepeat(): Boolean
