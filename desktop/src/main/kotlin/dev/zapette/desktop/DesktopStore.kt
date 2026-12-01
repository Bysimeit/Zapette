package dev.zapette.desktop

import com.sun.jna.Platform
import com.sun.jna.platform.win32.Crypt32Util
import dev.zapette.data.KeyValueStore
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.Properties

object AppDirs {
    val config: File = File(System.getenv("APPDATA") ?: "${System.getProperty("user.home")}/.config", "Zapette")
    val cache: File = File(System.getenv("LOCALAPPDATA") ?: "${System.getProperty("user.home")}/.cache", "Zapette/cache")
}

class DesktopStore(private val file: File) : KeyValueStore {
    private val props = Properties()

    init {
        if (file.isFile) runCatching { file.reader(Charsets.UTF_8).use(props::load) }
    }

    @Synchronized
    override fun getString(key: String): String? {
        val raw = props.getProperty(key) ?: return null
        return if (key in SECRET_KEYS) unprotect(raw) else raw
    }

    @Synchronized
    override fun getLong(key: String, default: Long): Long = props.getProperty(key)?.toLongOrNull() ?: default

    @Synchronized
    override fun getStringSet(key: String): Set<String>? =
        props.getProperty(key)?.split('\n')?.filter { it.isNotEmpty() }?.toSet()

    @Synchronized
    override fun putString(key: String, value: String) {
        props.setProperty(key, if (key in SECRET_KEYS) protect(value) else value)
        save()
    }

    @Synchronized
    override fun putLong(key: String, value: Long) {
        props.setProperty(key, value.toString())
        save()
    }

    @Synchronized
    override fun putStringSet(key: String, value: Set<String>) {
        props.setProperty(key, value.joinToString("\n"))
        save()
    }

    @Synchronized
    override fun remove(vararg keys: String) {
        keys.forEach { props.remove(it) }
        save()
    }

    private fun save() {
        runCatching {
            file.parentFile.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writer(Charsets.UTF_8).use { props.store(it, null) }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
    }

    private fun protect(value: String): String {
        if (!Platform.isWindows()) return value
        return runCatching {
            DPAPI_PREFIX + Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(value.toByteArray(Charsets.UTF_8)))
        }.getOrDefault(value)
    }

    private fun unprotect(stored: String): String? {
        if (!stored.startsWith(DPAPI_PREFIX)) return stored
        return runCatching {
            String(Crypt32Util.cryptUnprotectData(Base64.getDecoder().decode(stored.removePrefix(DPAPI_PREFIX))), Charsets.UTF_8)
        }.getOrNull()
    }

    private companion object {
        val SECRET_KEYS = setOf("password")
        const val DPAPI_PREFIX = "dpapi:"
    }
}
