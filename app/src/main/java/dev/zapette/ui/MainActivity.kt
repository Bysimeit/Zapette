package dev.zapette.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.zapette.BuildConfig
import dev.zapette.data.Prefs
import dev.zapette.player.PlayerActivity

class MainActivity : ComponentActivity() {

    private val vm: BrowseViewModel by viewModels {
        viewModelFactory {
            initializer { BrowseViewModel(Prefs(applicationContext), applicationContext.cacheDir, createSavedStateHandle()) }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val isTv = isTv()
        val platform = AndroidPlatform(this, isTv)
        updateSystemBars()
        setContent {
            CompositionLocalProvider(LocalIsTv provides isTv, LocalPlatform provides platform) {
                ZapetteTheme {
                    ZapetteApp(vm, onPlay = { startActivity(Intent(this, PlayerActivity::class.java)) })
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updateSystemBars()
        vm.onResumed()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateSystemBars()
    }

    private fun updateSystemBars() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (landscape && !isTv()) hide(WindowInsetsCompat.Type.systemBars())
            else show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

private class AndroidPlatform(private val activity: Activity, override val isTv: Boolean) : Platform {
    override val isDesktop = false
    override val versionName: String = BuildConfig.VERSION_NAME
    override val language: String? = AppLanguage.current(activity)
    override fun setLanguage(tag: String?) = AppLanguage.set(activity, tag)
    override fun showMessage(text: String) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
}
