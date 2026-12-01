package dev.zapette.desktop.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import dev.zapette.data.Catalog
import dev.zapette.data.EpgItem
import dev.zapette.data.Http
import dev.zapette.data.Prefs
import dev.zapette.player.PlayItem
import dev.zapette.player.PlaybackQueue
import dev.zapette.resources.Res
import dev.zapette.resources.player_audio_channels
import dev.zapette.resources.player_epg_loading
import dev.zapette.resources.player_epg_none
import dev.zapette.resources.player_err_network
import dev.zapette.resources.player_failed
import dev.zapette.resources.player_fps
import dev.zapette.resources.player_info_unavailable
import dev.zapette.resources.player_next
import dev.zapette.resources.player_now
import dev.zapette.resources.player_playback_problem
import dev.zapette.resources.player_reconnecting
import dev.zapette.resources.player_resume
import dev.zapette.resources.player_stream_interrupted
import dev.zapette.resources.player_volume
import dev.zapette.ui.formatShort
import dev.zapette.ui.isRepeat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import java.text.DateFormat
import java.util.Date
import java.util.Locale

class PlayerController(
    private val player: VlcPlayer,
    val items: List<PlayItem>,
    private val prefs: Prefs,
    private val api: Catalog?,
    private val scope: CoroutineScope,
    private val onExit: () -> Unit,
) {
    val isLive = items.first().isLive

    var index by mutableIntStateOf(PlaybackQueue.startIndex.coerceIn(items.indices))
        private set
    val item: PlayItem get() = items[index]

    var status by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var buffering by mutableStateOf(false)
        private set
    var paused by mutableStateOf(false)
        private set
    var position by mutableLongStateOf(0L)
        private set
    var duration by mutableLongStateOf(0L)
        private set
    var bannerVisible by mutableStateOf(false)
        private set
    var epgText by mutableStateOf("")
        private set
    var techText by mutableStateOf("")
        private set
    var sampleAspect by mutableFloatStateOf(1f)
        private set
    var audioTracks by mutableStateOf<List<TrackOption>>(emptyList())
        private set
    var audioTrack by mutableIntStateOf(-1)
        private set
    var subtitleTracks by mutableStateOf<List<TrackOption>>(emptyList())
        private set
    var subtitleTrack by mutableIntStateOf(-1)
        private set

    private var volume = savedVolume
    private var request = 0
    private var polledRequest = -1
    private var handledRequest = -1
    private var retries = 0
    private var lastTime = -1L
    private var lastFrames = 0L
    private var stalledMs = 0L
    private var repeatCount = 0
    private var exited = false

    private var statusJob: Job? = null
    private var bannerJob: Job? = null
    private var zapJob: Job? = null
    private var reconnectJob: Job? = null
    private var epgJob: Job? = null
    private var techJob: Job? = null
    private val epgCache = HashMap<Int, Pair<Long, String>>()

    suspend fun run() {
        player.setVolume(volume)
        if (isLive) {
            startLive()
            showBanner()
        } else {
            startVod(index)
        }
        var elapsed = 0L
        while (true) {
            delay(TICK_MS)
            elapsed += TICK_MS
            poll()
            if (!isLive && elapsed % SAVE_EVERY_MS == 0L) saveProgress()
            if (elapsed % TECH_EVERY_MS == 0L && !loading) refreshTech()
        }
    }

    fun dispose() {
        saveProgress()
        listOf(statusJob, bannerJob, zapJob, reconnectJob, epgJob, techJob).forEach { it?.cancel() }
        player.release()
    }

    fun exit() {
        if (exited) return
        exited = true
        saveProgress()
        onExit()
    }

    fun onKey(event: KeyEvent, isFullscreen: Boolean, toggleFullscreen: () -> Unit): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        repeatCount = if (event.isRepeat()) repeatCount + 1 else 0
        when (event.key) {
            Key.F, Key.F11 -> toggleFullscreen()
            Key.Escape -> if (isFullscreen) toggleFullscreen() else exit()
            Key.Backspace -> exit()
            Key.M -> toggleMute()
            else -> return if (isLive) liveKey(event.key) else vodKey(event.key)
        }
        return true
    }

    private fun liveKey(key: Key): Boolean {
        when (key) {
            Key.DirectionUp, Key.PageUp, Key.ChannelUp -> zap(+1)
            Key.DirectionDown, Key.PageDown, Key.ChannelDown -> zap(-1)
            Key.Enter, Key.NumPadEnter, Key.Spacebar -> toggleBanner()
            Key.DirectionLeft, Key.DirectionRight, Key.I, Key.Info -> showBanner()
            else -> return false
        }
        return true
    }

    private fun vodKey(key: Key): Boolean {
        val step = when {
            repeatCount > 20 -> 60_000L
            repeatCount > 5 -> 30_000L
            else -> 10_000L
        }
        when (key) {
            Key.Spacebar, Key.K, Key.Enter, Key.NumPadEnter, Key.MediaPlayPause -> togglePause()
            Key.DirectionLeft, Key.J, Key.MediaRewind -> seekBy(-step)
            Key.DirectionRight, Key.L, Key.MediaFastForward -> seekBy(step)
            Key.DirectionUp -> changeVolume(+VOLUME_STEP)
            Key.DirectionDown -> changeVolume(-VOLUME_STEP)
            Key.N, Key.MediaNext -> next()
            Key.P, Key.MediaPrevious -> previous()
            Key.I, Key.Info -> scope.launch {
                val text = techText.ifEmpty { getString(Res.string.player_info_unavailable) }
                showStatus(4000) { text }
            }
            else -> return false
        }
        return true
    }

    fun zap(delta: Int) {
        if (items.size < 2) {
            showBanner()
            return
        }
        index = (index + delta).mod(items.size)
        PlaybackQueue.startIndex = index
        showBanner()
        zapJob?.cancel()
        zapJob = scope.launch {
            delay(ZAP_DELAY_MS)
            startLive()
        }
    }

    fun toggleBanner() = if (bannerVisible) hideBanner() else showBanner()

    fun showBanner() {
        bannerVisible = true
        bannerJob?.cancel()
        bannerJob = scope.launch {
            delay(BANNER_MS)
            bannerVisible = false
        }
        loadEpg(item)
        refreshTech()
    }

    private fun hideBanner() {
        bannerJob?.cancel()
        bannerVisible = false
    }

    fun togglePause() {
        val pause = !paused
        player.setPaused(pause)
        paused = pause
        showStatus(1000) { if (pause) "⏸" else "▶" }
    }

    fun seekTo(ms: Long) {
        player.seekTo(ms)
        position = ms
        stalledMs = 0L
    }

    fun seekBy(deltaMs: Long) {
        var target = (position + deltaMs).coerceAtLeast(0)
        if (duration > 0) target = target.coerceAtMost(duration - 1_000)
        seekTo(target)
        val total = if (duration > 0) " / ${formatShort(duration)}" else ""
        showStatus(1500) { "${if (deltaMs < 0) "⏪" else "⏩"}  ${formatShort(target)}$total" }
    }

    fun next() {
        if (isLive || index >= items.lastIndex) return
        saveProgress()
        startVod(index + 1)
    }

    fun previous() {
        if (isLive || index <= 0) return
        saveProgress()
        startVod(index - 1)
    }

    fun changeVolume(delta: Int) {
        setVolume((volume + delta).coerceIn(0, MAX_VOLUME))
    }

    private fun toggleMute() {
        if (volume > 0) {
            mutedVolume = volume
            setVolume(0)
        } else {
            setVolume(mutedVolume.takeIf { it > 0 } ?: 100)
        }
    }

    private fun setVolume(value: Int) {
        volume = value
        savedVolume = value
        player.setVolume(value)
        showStatus(1200) { getString(Res.string.player_volume, "$value %") }
    }

    fun refreshTracks() {
        scope.launch {
            val (audio, selectedAudio) = player.audioTracks()
            audioTracks = audio.filter { it.id >= 0 }
            audioTrack = selectedAudio
            val (subtitles, selectedSubtitle) = player.subtitleTracks()
            subtitleTracks = subtitles.filter { it.id >= 0 }
            subtitleTrack = selectedSubtitle
        }
    }

    fun selectAudio(id: Int) {
        player.setAudioTrack(id)
        audioTrack = id
    }

    fun selectSubtitle(id: Int) {
        player.setSubtitleTrack(id)
        subtitleTrack = id
    }

    private fun startLive() {
        reconnectJob?.cancel()
        retries = 0
        hideStatus()
        open(item, 0L)
    }

    private fun startVod(i: Int) {
        index = i
        PlaybackQueue.startIndex = i
        reconnectJob?.cancel()
        retries = 0
        val target = items[i]
        val resumeMs = target.resumeKey?.let(prefs::position) ?: 0L
        val startPos = if (resumeMs > RESUME_MIN_MS) resumeMs else 0L
        open(target, startPos)
        paused = false
        if (startPos > 0) {
            showStatus(3500) { target.title + "\n" + getString(Res.string.player_resume, formatShort(startPos)) }
        } else {
            showStatus(3000) { target.title }
        }
    }

    private fun open(target: PlayItem, startMs: Long) {
        loading = true
        buffering = false
        position = startMs
        duration = 0L
        audioTracks = emptyList()
        subtitleTracks = emptyList()
        val url = if (target.isLive) target.url else StreamProxy.url(target.url)
        request = player.open(url, options(target, startMs))
    }

    private fun options(target: PlayItem, startMs: Long): List<String> = buildList {
        val host = target.url.toHttpUrlOrNull()?.host
        add(":http-user-agent=${host?.let { Http.hostUserAgents[it] } ?: Http.userAgent}")
        add(if (target.isLive) ":network-caching=1500" else ":network-caching=3000")
        if (target.isLive) add(":http-reconnect")
        if (startMs > 0) add(":start-time=" + String.format(Locale.ROOT, "%.1f", startMs / 1000.0))
    }

    private fun poll() {
        if (player.activeRequest != request) return
        if (polledRequest != request) {
            polledRequest = request
            lastFrames = player.frames.count.get()
            lastTime = -1L
            stalledMs = 0L
        }
        val state = player.state
        val time = player.time
        val length = player.length
        if (state == LibVlc.STATE_PLAYING || state == LibVlc.STATE_PAUSED) {
            if (time > 0) position = time
            if (length > 0) duration = length
        }
        when (state) {
            LibVlc.STATE_PLAYING -> {
                paused = false
                val frames = player.frames.count.get()
                if (frames != lastFrames || (time > 0 && time != lastTime)) {
                    stalledMs = 0L
                    if (loading) onReady()
                } else {
                    stalledMs += TICK_MS
                }
                lastFrames = frames
                lastTime = time
            }
            LibVlc.STATE_PAUSED -> {
                paused = true
                stalledMs = 0L
            }
            LibVlc.STATE_ENDED -> if (handledRequest != request) {
                handledRequest = request
                onEnded()
            }
            LibVlc.STATE_ERROR, LibVlc.STATE_STOPPED -> if (handledRequest != request) {
                handledRequest = request
                onError()
            }
            else -> stalledMs += TICK_MS
        }
        val waiting = state != LibVlc.STATE_PAUSED && state != LibVlc.STATE_ENDED &&
            state != LibVlc.STATE_ERROR && state != LibVlc.STATE_STOPPED
        buffering = !loading && waiting && stalledMs >= BUFFERING_MS
        val limit = if (isLive) STALL_MS else if (loading) VOD_OPEN_STALL_MS else VOD_STALL_MS
        if (waiting && stalledMs >= limit && handledRequest != request) {
            handledRequest = request
            if (isLive) reconnect(Res.string.player_stream_interrupted) else onError(Res.string.player_stream_interrupted)
        }
    }

    private fun onReady() {
        loading = false
        if (retries > 0) hideStatus()
        retries = 0
        refreshTech()
        refreshTracks()
    }

    private fun onEnded() {
        if (isLive) {
            reconnect(Res.string.player_stream_interrupted)
            return
        }
        val endedEarly = duration > 0 && position < duration - END_TOLERANCE_MS
        if (endedEarly && retries < MAX_RETRIES) {
            reconnect(Res.string.player_stream_interrupted)
            return
        }
        item.resumeKey?.let(prefs::clearPosition)
        if (index < items.lastIndex) startVod(index + 1) else exit()
    }

    private fun onError(reason: StringResource = Res.string.player_playback_problem) {
        buffering = false
        if (retries < MAX_RETRIES) {
            reconnect(reason)
        } else {
            loading = false
            showStatus(persistent = true) {
                getString(Res.string.player_failed, getString(Res.string.player_err_network))
            }
        }
    }

    private fun reconnect(reason: StringResource) {
        retries++
        val attempt = retries
        showStatus(persistent = true) {
            getString(Res.string.player_reconnecting, getString(reason), attempt, MAX_RETRIES)
        }
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(1_500L * attempt)
            open(item, if (isLive) 0L else position)
        }
    }

    private fun refreshTech() {
        techJob?.cancel()
        techJob = scope.launch {
            val tracks = player.mediaTracks()
            tracks.firstOrNull { it.type == LibVlc.TRACK_VIDEO }?.let { sampleAspect = it.sarNum.toFloat() / it.sarDen }
            techText = describe(tracks)
        }
    }

    private suspend fun describe(tracks: List<MediaTrack>): String {
        val parts = mutableListOf<String>()
        tracks.firstOrNull { it.type == LibVlc.TRACK_VIDEO }?.let { v ->
            if (v.width > 0 && v.height > 0) parts += "${v.width}×${v.height}"
            parts += v.codec
            if (v.fps > 0) parts += getString(Res.string.player_fps, String.format(Locale.getDefault(), "%.0f", v.fps))
        }
        tracks.firstOrNull { it.type == LibVlc.TRACK_AUDIO }?.let { a ->
            parts += a.codec
            if (a.channels > 0) parts += getString(Res.string.player_audio_channels, a.channels)
        }
        return parts.joinToString(" · ")
    }

    private fun loadEpg(target: PlayItem) {
        val cached = epgCache[target.streamId]
        if (cached != null && System.currentTimeMillis() - cached.first < EPG_CACHE_MS) {
            epgText = cached.second
            return
        }
        epgJob?.cancel()
        val api = api ?: return
        epgJob = scope.launch {
            epgText = getString(Res.string.player_epg_loading)
            val list = try {
                api.shortEpg(target.streamId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            val text = formatEpg(list)
            epgCache[target.streamId] = System.currentTimeMillis() to text
            if (item.streamId == target.streamId) epgText = text
        }
    }

    private suspend fun formatEpg(list: List<EpgItem>): String {
        if (list.isEmpty()) return getString(Res.string.player_epg_none)
        val fmt = DateFormat.getTimeInstance(DateFormat.SHORT, Locale.getDefault())
        return list.take(2).mapIndexed { i, e ->
            val label = getString(if (i == 0) Res.string.player_now else Res.string.player_next)
            val hours = if (e.start > 0 && e.end > 0) {
                "${fmt.format(Date(e.start * 1000))}–${fmt.format(Date(e.end * 1000))}  "
            } else ""
            "$label · $hours${e.title}"
        }.joinToString("\n")
    }

    private fun saveProgress() {
        if (isLive) return
        val key = item.resumeKey ?: return
        when {
            duration <= 0 -> if (position > RESUME_MIN_MS) prefs.savePosition(key, position)
            position > RESUME_MIN_MS && position < duration - END_MARGIN_MS -> prefs.savePosition(key, position)
            position >= duration - END_MARGIN_MS -> prefs.clearPosition(key)
        }
    }

    private fun showStatus(durationMs: Long = 2500, persistent: Boolean = false, text: suspend () -> String) {
        statusJob?.cancel()
        statusJob = scope.launch {
            status = text()
            if (!persistent) {
                delay(durationMs)
                status = null
            }
        }
    }

    private fun hideStatus() {
        statusJob?.cancel()
        status = null
    }

    private companion object {
        const val TICK_MS = 250L
        const val SAVE_EVERY_MS = 10_000L
        const val TECH_EVERY_MS = 3_000L
        const val MAX_RETRIES = 5
        const val ZAP_DELAY_MS = 450L
        const val BANNER_MS = 6_000L
        const val EPG_CACHE_MS = 120_000L
        const val RESUME_MIN_MS = 30_000L
        const val END_MARGIN_MS = 120_000L
        const val STALL_MS = 15_000L
        const val VOD_STALL_MS = 25_000L
        const val VOD_OPEN_STALL_MS = 40_000L
        const val BUFFERING_MS = 750L
        const val END_TOLERANCE_MS = 60_000L
        const val VOLUME_STEP = 5
        const val MAX_VOLUME = 150

        var savedVolume = 100
        var mutedVolume = 100
    }
}
