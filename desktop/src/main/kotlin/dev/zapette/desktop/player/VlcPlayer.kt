package dev.zapette.desktop.player

import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.skiaCanvas
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.withLock
import kotlin.concurrent.write

data class TrackOption(val id: Int, val name: String)

data class MediaTrack(
    val type: Int,
    val codec: String,
    val width: Int = 0,
    val height: Int = 0,
    val sarNum: Int = 1,
    val sarDen: Int = 1,
    val fps: Float = 0f,
    val channels: Int = 0,
)

class VideoFrames {
    private val lock = ReentrantLock()
    private var buffers: List<Bitmap> = emptyList()
    private var addresses: LongArray = LongArray(0)
    private var front = 0
    private var hasFrame = false
    private var width = 0
    private var height = 0

    val tick = mutableLongStateOf(0L)
    val count = AtomicLong()

    val format = LibVlc.FormatCallback { _, chroma, widthPtr, heightPtr, pitches, lines ->
        var w = widthPtr.getInt(0)
        var h = heightPtr.getInt(0)
        if (w <= 0 || h <= 0) return@FormatCallback 0
        if (w > MAX_WIDTH) {
            h = (h.toLong() * MAX_WIDTH / w).toInt()
            w = MAX_WIDTH
        }
        w = w and 1.inv()
        h = h and 1.inv()
        chroma.write(0, "RV32".toByteArray(Charsets.US_ASCII), 0, 4)
        widthPtr.setInt(0, w)
        heightPtr.setInt(0, h)
        pitches.setInt(0, w * 4)
        lines.setInt(0, h)
        lock.withLock {
            buffers.forEach { it.close() }
            val info = ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
            buffers = List(2) { Bitmap().apply { allocPixels(info) } }
            addresses = LongArray(2) { buffers[it].peekPixels()!!.addr }
            front = 0
            hasFrame = false
            width = w
            height = h
        }
        1
    }

    val cleanup = LibVlc.CleanupCallback { }

    val lockFrame = LibVlc.LockCallback { _, planes ->
        val address = lock.withLock { addresses.getOrNull(1 - front) ?: 0L }
        planes.setPointer(0, Pointer(address))
        null
    }

    val unlockFrame = LibVlc.UnlockCallback { _, _, _ -> }

    val display = LibVlc.DisplayCallback { _, _ ->
        lock.withLock {
            front = 1 - front
            hasFrame = true
        }
        count.incrementAndGet()
        tick.longValue++
    }

    val videoSize: Pair<Int, Int>
        get() = lock.withLock { width to height }

    fun clear() {
        lock.withLock { hasFrame = false }
        tick.longValue++
    }

    fun draw(scope: DrawScope, sampleAspect: Float) = lock.withLock {
        if (!hasFrame) return@withLock
        val bitmap = buffers.getOrNull(front) ?: return@withLock
        val w = width.toFloat()
        val h = height.toFloat()
        val aspect = w * sampleAspect / h
        val (canvasW, canvasH) = scope.size
        var drawW = canvasW
        var drawH = canvasW / aspect
        if (drawH > canvasH) {
            drawH = canvasH
            drawW = canvasH * aspect
        }
        Image.makeFromBitmap(bitmap).use { image ->
            scope.drawContext.canvas.skiaCanvas.drawImageRect(
                image,
                Rect.makeWH(w, h),
                Rect.makeXYWH((canvasW - drawW) / 2, (canvasH - drawH) / 2, drawW, drawH),
                SamplingMode.LINEAR,
                null,
                true,
            )
        }
    }

    fun release() = lock.withLock {
        buffers.forEach { it.close() }
        buffers = emptyList()
        addresses = LongArray(0)
        hasFrame = false
    }

    private companion object {
        const val MAX_WIDTH = 1920
    }
}

class VlcPlayer(private val engine: VlcEngine) {
    private val lib = engine.lib
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "vlc-control").apply { isDaemon = true } }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val gate = ReentrantReadWriteLock()
    private val player: Pointer = lib.libvlc_media_player_new(engine.instance) ?: error("libvlc_media_player_new failed")
    private var media: Pointer? = null
    @Volatile private var released = false

    val frames = VideoFrames()

    init {
        lib.libvlc_video_set_format_callbacks(player, frames.format, frames.cleanup)
        lib.libvlc_video_set_callbacks(player, frames.lockFrame, frames.unlockFrame, frames.display, null)
    }

    val state: Int get() = query(0) { lib.libvlc_media_player_get_state(player) }
    val time: Long get() = query(0L) { lib.libvlc_media_player_get_time(player) }
    val length: Long get() = query(0L) { lib.libvlc_media_player_get_length(player) }
    val isSeekable: Boolean get() = query(false) { lib.libvlc_media_player_is_seekable(player) != 0 }

    @Volatile
    var activeRequest = 0
        private set
    private val requests = AtomicInteger()

    fun open(url: String, options: List<String>): Int {
        val request = requests.incrementAndGet()
        post {
            lib.libvlc_media_player_stop(player)
            frames.clear()
            media?.let(lib::libvlc_media_release)
            media = null
            val newMedia = lib.libvlc_media_new_location(engine.instance, url)
            if (newMedia != null) {
                options.forEach { lib.libvlc_media_add_option(newMedia, it) }
                lib.libvlc_media_player_set_media(player, newMedia)
                media = newMedia
                lib.libvlc_media_player_play(player)
            }
            activeRequest = request
        }
        return request
    }

    fun setPaused(paused: Boolean) = post { lib.libvlc_media_player_set_pause(player, if (paused) 1 else 0) }

    fun seekTo(ms: Long) = post { lib.libvlc_media_player_set_time(player, ms) }

    fun setVolume(volume: Int) = post { lib.libvlc_audio_set_volume(player, volume) }

    fun setAudioTrack(id: Int) = post { lib.libvlc_audio_set_track(player, id) }

    fun setSubtitleTrack(id: Int) = post { lib.libvlc_video_set_spu(player, id) }

    suspend fun audioTracks(): Pair<List<TrackOption>, Int> = control(emptyList<TrackOption>() to -1) {
        descriptions(lib.libvlc_audio_get_track_description(player)) to lib.libvlc_audio_get_track(player)
    }

    suspend fun subtitleTracks(): Pair<List<TrackOption>, Int> = control(emptyList<TrackOption>() to -1) {
        descriptions(lib.libvlc_video_get_spu_description(player)) to lib.libvlc_video_get_spu(player)
    }

    suspend fun mediaTracks(): List<MediaTrack> = control(emptyList()) {
        val current = media ?: return@control emptyList()
        val ref = PointerByReference()
        val count = lib.libvlc_media_tracks_get(current, ref)
        val array = ref.value
        if (count <= 0 || array == null) return@control emptyList()
        try {
            (0 until count).mapNotNull { i -> readTrack(array.getPointer(i.toLong() * Native.POINTER_SIZE)) }
        } finally {
            lib.libvlc_media_tracks_release(array, count)
        }
    }

    fun release() {
        if (released || executor.isShutdown) return
        executor.execute {
            lib.libvlc_media_player_stop(player)
            gate.write {
                released = true
                lib.libvlc_media_player_set_media(player, null)
                media?.let(lib::libvlc_media_release)
                media = null
                lib.libvlc_media_player_release(player)
            }
            frames.release()
        }
        executor.shutdown()
    }

    private fun readTrack(track: Pointer?): MediaTrack? {
        if (track == null) return null
        val codec = fourcc(track.getInt(0))
        val details = track.getPointer(24) ?: return null
        return when (track.getInt(12)) {
            LibVlc.TRACK_VIDEO -> {
                val fpsDen = details.getInt(20)
                MediaTrack(
                    type = LibVlc.TRACK_VIDEO,
                    codec = codec,
                    height = details.getInt(0),
                    width = details.getInt(4),
                    sarNum = details.getInt(8).takeIf { it > 0 } ?: 1,
                    sarDen = details.getInt(12).takeIf { it > 0 } ?: 1,
                    fps = if (fpsDen > 0) details.getInt(16).toFloat() / fpsDen else 0f,
                )
            }
            LibVlc.TRACK_AUDIO -> MediaTrack(type = LibVlc.TRACK_AUDIO, codec = codec, channels = details.getInt(0))
            else -> null
        }
    }

    private fun descriptions(head: Pointer?): List<TrackOption> {
        if (head == null) return emptyList()
        val result = mutableListOf<TrackOption>()
        var node: Pointer? = head
        while (node != null) {
            val name = node.getPointer(8)?.getString(0, "UTF-8").orEmpty()
            result += TrackOption(node.getInt(0), name)
            node = node.getPointer(16)
        }
        lib.libvlc_track_description_list_release(head)
        return result
    }

    private fun fourcc(code: Int): String {
        val raw = String(ByteArray(4) { (code shr (8 * it) and 0xFF).toByte() }, Charsets.US_ASCII).trim()
        return CODEC_NAMES[raw.lowercase()] ?: raw.uppercase()
    }

    private fun post(block: () -> Unit) {
        if (released || executor.isShutdown) return
        runCatching { executor.execute { if (!released) block() } }
    }

    private suspend fun <T> control(default: T, block: () -> T): T {
        if (released || executor.isShutdown) return default
        return runCatching { withContext(dispatcher) { if (released) default else block() } }.getOrDefault(default)
    }

    private fun <T> query(default: T, block: () -> T): T = gate.read { if (released) default else block() }

    private companion object {
        val CODEC_NAMES = mapOf(
            "h264" to "H.264",
            "avc1" to "H.264",
            "hevc" to "HEVC",
            "h265" to "HEVC",
            "mpgv" to "MPEG-2",
            "mp2v" to "MPEG-2",
            "av01" to "AV1",
            "vp09" to "VP9",
            "mp4a" to "AAC",
            "a52" to "AC-3",
            "eac3" to "E-AC-3",
            "dts" to "DTS",
            "mpga" to "MPEG audio",
            "opus" to "Opus",
            "mlp" to "TrueHD",
            "trhd" to "TrueHD",
        )
    }
}
