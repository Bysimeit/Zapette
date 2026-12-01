package dev.zapette.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.zapette.data.Entry
import dev.zapette.data.Kind

private sealed interface Screen {
    data object Login : Screen
    data object Browse : Screen
    data class Detail(val entry: Entry) : Screen
}

private val ScreenStackSaver = listSaver<List<Screen>, ArrayList<Any?>>(
    save = { stack -> stack.map { it.save() } },
    restore = { saved -> saved.map { it.toScreen() } },
)

private fun Screen.save(): ArrayList<Any?> = when (this) {
    Screen.Login -> arrayListOf("login")
    Screen.Browse -> arrayListOf("browse")
    is Screen.Detail -> arrayListOf(
        "detail",
        entry.kind.name,
        entry.id,
        entry.name,
        entry.image,
        entry.categoryId,
        entry.num,
        entry.ext,
        entry.rating,
        entry.plot,
        entry.url,
        entry.userAgent,
    )
}

private fun List<Any?>.toScreen(): Screen = when (this[0]) {
    "login" -> Screen.Login
    "detail" -> Screen.Detail(
        Entry(
            kind = Kind.valueOf(this[1] as String),
            id = this[2] as Int,
            name = this[3] as String,
            image = this[4] as String?,
            categoryId = this[5] as String?,
            num = this[6] as Int,
            ext = this[7] as String?,
            rating = this[8] as String?,
            plot = this[9] as String?,
            url = this[10] as String?,
            userAgent = this[11] as String?,
        ),
    )
    else -> Screen.Browse
}

@Composable
fun ZapetteApp(vm: BrowseViewModel, onPlay: () -> Unit) {
    var stack by rememberSaveable(stateSaver = ScreenStackSaver) {
        mutableStateOf(listOf(if (vm.api != null) Screen.Browse else Screen.Login))
    }
    val saveableState = rememberSaveableStateHolder()

    PlatformBackHandler(enabled = stack.size > 1) { stack = stack.dropLast(1) }

    Box(
        Modifier
            .fillMaxSize()
            .background(ZColors.Bg)
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)),
    ) {
        when (val screen = stack.last()) {
            Screen.Login -> LoginScreen(vm, onLoggedIn = { stack = listOf(Screen.Browse) })
            Screen.Browse -> saveableState.SaveableStateProvider("browse") {
                BrowseScreen(
                    vm = vm,
                    onOpen = { stack = stack + Screen.Detail(it) },
                    onPlay = onPlay,
                    onLoggedOut = { stack = listOf(Screen.Login) },
                )
            }
            is Screen.Detail -> {
                val back = { stack = stack.dropLast(1) }
                if (screen.entry.kind == Kind.SERIES) SeriesScreen(vm, screen.entry, onPlay = onPlay, onBack = back)
                else MovieScreen(vm, screen.entry, onPlay = onPlay, onBack = back)
            }
        }
    }
}
