package app.cerbere.camera

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.cerbere.CerbereApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What is playing in the full-screen player: a recorded clip or the live view of a camera. */
sealed interface Playing {
    val title: String
    data class ClipPlay(val clip: Clip, override val title: String) : Playing
    data class LivePlay(val camera: Camera, val stream: LiveStream) : Playing {
        override val title get() = camera.name
    }
}

class CameraViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as CerbereApp
    val bridge get() = app.bridge
    val guest get() = app.guest.on

    var cameras by mutableStateOf<List<Camera>>(emptyList())
        private set
    var clips by mutableStateOf<Map<String, List<Clip>>>(emptyMap())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var playing by mutableStateOf<Playing?>(null)

    /** Cameras whose oldest events have all been loaded (no more pages). */
    private val exhausted = mutableSetOf<String>()
    private val paging = mutableSetOf<String>()

    fun hasMore(cameraId: String) = cameraId !in exhausted

    val configured: Boolean get() = app.bridgeConfig.load().isConfigured

    fun refresh() {
        if (loading) return
        if (!configured) { error = null; cameras = emptyList(); return }
        loading = true
        error = null
        viewModelScope.launch {
            try {
                val list = bridge.cameras()
                cameras = list
                if (guest) { clips = emptyMap(); return@launch } // the bridge refuses them
                val loaded = mutableMapOf<String, List<Clip>>()
                list.forEach { cam ->
                    loaded[cam.id] = runCatching { bridge.clips(cam.id, PAGE) }
                        .onSuccess { if (it.size < PAGE) exhausted += cam.id else exhausted -= cam.id }
                        .getOrDefault(clips[cam.id].orEmpty())
                }
                clips = loaded
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Erreur inconnue"
            } finally {
                loading = false
            }
        }
    }

    /** Next page of a camera's history, when its strip is scrolled to the end. */
    fun loadMore(cameraId: String) {
        val current = clips[cameraId].orEmpty()
        val oldest = current.lastOrNull()?.time ?: return
        if (cameraId in exhausted || !paging.add(cameraId)) return
        viewModelScope.launch {
            try {
                val more = bridge.clips(cameraId, PAGE, before = oldest)
                if (more.size < PAGE) exhausted += cameraId
                val known = current.map { it.id }.toSet()
                clips = clips + (cameraId to current + more.filter { it.id !in known })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                exhausted += cameraId
            } finally {
                paging -= cameraId
            }
        }
    }

    fun play(clip: Clip, camera: Camera) {
        playing = Playing.ClipPlay(clip, camera.name)
    }

    /**
     * From a notification: plays the event's clip. The notification comes with the photo, the clip lands a few
     * seconds later: wait for it a little, then fall back to the live view if it is still not there.
     */
    fun openEvent(cameraId: String, eventId: String) {
        viewModelScope.launch {
            try {
                val camera = cameras.firstOrNull { it.id == cameraId }
                    ?: bridge.cameras().also { cameras = it }.firstOrNull { it.id == cameraId }
                    ?: return@launch
                repeat(5) { attempt ->
                    val clip = bridge.clips(cameraId, PAGE).firstOrNull { it.id == eventId }
                    if (clip?.video != null) { play(clip, camera); return@launch }
                    if (clip == null && attempt > 0) return@repeat
                    delay(3_000)
                }
                live(camera)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Erreur inconnue"
            }
        }
    }

    /** Always the main stream: full quality. */
    fun live(camera: Camera) {
        error = null
        playing = Playing.LivePlay(camera, bridge.live(camera.id, "main"))
    }

    /** The bridge takes a last picture when a live view closes: reload shortly after, so the card shows it. */
    fun closePlayer() {
        val live = playing is Playing.LivePlay
        playing = null
        if (live) viewModelScope.launch {
            delay(3_000)
            refresh()
        }
    }

    companion object {
        const val PAGE = 30
    }
}
