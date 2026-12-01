package dev.zapette.desktop.player

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import java.io.File

@Suppress("FunctionName")
interface LibVlc : Library {
    fun libvlc_new(argc: Int, argv: Array<String>): Pointer?
    fun libvlc_release(instance: Pointer)
    fun libvlc_get_version(): String?
    fun libvlc_errmsg(): String?

    fun libvlc_media_new_location(instance: Pointer, mrl: String): Pointer?
    fun libvlc_media_add_option(media: Pointer, option: String)
    fun libvlc_media_release(media: Pointer)
    fun libvlc_media_tracks_get(media: Pointer, tracks: PointerByReference): Int
    fun libvlc_media_tracks_release(tracks: Pointer, count: Int)

    fun libvlc_media_player_new(instance: Pointer): Pointer?
    fun libvlc_media_player_release(player: Pointer)
    fun libvlc_media_player_set_media(player: Pointer, media: Pointer?)
    fun libvlc_media_player_play(player: Pointer): Int
    fun libvlc_media_player_stop(player: Pointer)
    fun libvlc_media_player_set_pause(player: Pointer, pause: Int)
    fun libvlc_media_player_get_state(player: Pointer): Int
    fun libvlc_media_player_get_length(player: Pointer): Long
    fun libvlc_media_player_get_time(player: Pointer): Long
    fun libvlc_media_player_set_time(player: Pointer, time: Long)
    fun libvlc_media_player_is_seekable(player: Pointer): Int

    fun libvlc_audio_get_volume(player: Pointer): Int
    fun libvlc_audio_set_volume(player: Pointer, volume: Int): Int
    fun libvlc_audio_get_track_description(player: Pointer): Pointer?
    fun libvlc_audio_get_track(player: Pointer): Int
    fun libvlc_audio_set_track(player: Pointer, track: Int): Int
    fun libvlc_video_get_spu_description(player: Pointer): Pointer?
    fun libvlc_video_get_spu(player: Pointer): Int
    fun libvlc_video_set_spu(player: Pointer, track: Int): Int
    fun libvlc_track_description_list_release(list: Pointer)

    fun libvlc_video_set_callbacks(
        player: Pointer,
        lock: LockCallback,
        unlock: UnlockCallback?,
        display: DisplayCallback?,
        opaque: Pointer?,
    )

    fun libvlc_video_set_format_callbacks(player: Pointer, setup: FormatCallback, cleanup: CleanupCallback?)

    fun interface LockCallback : Callback {
        fun lock(opaque: Pointer?, planes: Pointer): Pointer?
    }

    fun interface UnlockCallback : Callback {
        fun unlock(opaque: Pointer?, picture: Pointer?, planes: Pointer?)
    }

    fun interface DisplayCallback : Callback {
        fun display(opaque: Pointer?, picture: Pointer?)
    }

    fun interface FormatCallback : Callback {
        fun format(opaque: Pointer?, chroma: Pointer, width: Pointer, height: Pointer, pitches: Pointer, lines: Pointer): Int
    }

    fun interface CleanupCallback : Callback {
        fun cleanup(opaque: Pointer?)
    }

    companion object {
        const val STATE_OPENING = 1
        const val STATE_BUFFERING = 2
        const val STATE_PLAYING = 3
        const val STATE_PAUSED = 4
        const val STATE_STOPPED = 5
        const val STATE_ENDED = 6
        const val STATE_ERROR = 7

        const val TRACK_AUDIO = 0
        const val TRACK_VIDEO = 1
    }
}

class VlcEngine private constructor(val lib: LibVlc, val instance: Pointer) {

    companion object {
        private val ARGS = buildList {
            add("--ignore-config")
            add("--no-video-title-show")
            add("--no-snapshot-preview")
            add("--no-osd")
            add("--no-lua")
            add("--deinterlace=-1")
            add("--deinterlace-mode=yadif2x")
            val logFile = System.getenv("ZAPETTE_VLC_LOG")
            if (logFile.isNullOrBlank()) {
                add("--quiet")
            } else {
                add("--verbose=2")
                add("--file-logging")
                add("--logfile=$logFile")
            }
        }.toTypedArray()

        private val loaded: Result<VlcEngine> by lazy { runCatching { load() } }

        fun get(): Result<VlcEngine> = loaded

        private fun load(): VlcEngine {
            val dir = findVlcDir() ?: error("libvlc not found")
            NativeLibrary.addSearchPath("libvlc", dir.absolutePath)
            NativeLibrary.addSearchPath("libvlccore", dir.absolutePath)
            NativeLibrary.getInstance(File(dir, "libvlccore.dll").absolutePath)
            val lib = Native.load(
                File(dir, "libvlc.dll").absolutePath,
                LibVlc::class.java,
                mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"),
            )
            val instance = lib.libvlc_new(ARGS.size, ARGS) ?: error("libvlc_new failed: ${lib.libvlc_errmsg()}")
            return VlcEngine(lib, instance)
        }

        private fun findVlcDir(): File? = listOfNotNull(
            System.getProperty("compose.application.resources.dir")?.let { File(it, "vlc") },
            System.getenv("ZAPETTE_VLC_DIR")?.let(::File),
            File(System.getenv("ProgramFiles") ?: "C:\\Program Files", "VideoLAN\\VLC"),
        ).firstOrNull { File(it, "libvlc.dll").isFile }
    }
}
