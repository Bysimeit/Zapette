package dev.zapette.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.platform.LocalConfiguration

@Composable
actual fun isCompact(): Boolean = LocalConfiguration.current.screenWidthDp < 600

@Composable
actual fun isShort(): Boolean = LocalConfiguration.current.screenHeightDp < 500

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) = BackHandler(enabled, onBack)

actual fun KeyEvent.isRepeat(): Boolean = nativeKeyEvent.repeatCount > 0
