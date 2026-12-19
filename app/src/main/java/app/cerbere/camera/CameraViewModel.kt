package app.cerbere.camera

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.cerbere.CerbereApp
import kotlinx.coroutines.CancellationException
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

    var cameras by mutableStateOf<List<Camera>>(emptyList())
        private set
    var clips by mutableStateOf<Map<String, List<Clip>>>(emptyMap())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var playing by mutableStateOf<Playing?>(null)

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
                val loaded = mutableMapOf<String, List<Clip>>()
                list.forEach { cam -> loaded[cam.id] = runCatching { bridge.clips(cam.id) }.getOrDefault(clips[cam.id].orEmpty()) }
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

    fun play(clip: Clip, camera: Camera) {
        playing = Playing.ClipPlay(clip, camera.name)
    }

    fun live(camera: Camera, stream: String = "main") {
        error = null
        playing = Playing.LivePlay(camera, bridge.live(camera.id, stream))
    }
}
