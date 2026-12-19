package app.cerbere.camera

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Tracks
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

/**
 * Full-screen player for a clip (plain MP4 with Range, starts at once) or the live view. Requests go through the
 * bridge client, so the Cloudflare headers and the bridge login are on every segment. The live view uses small
 * buffers: it starts as soon as the first frames arrive, and stays close to real time.
 */
@OptIn(UnstableApi::class)
@Composable
fun BridgePlayerDialog(playing: Playing, api: BridgeApi, onFallback: (Playing.LivePlay) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val live = playing is Playing.LivePlay
    var error by remember(playing) { mutableStateOf<String?>(null) }
    var buffering by remember(playing) { mutableStateOf(true) }
    val title = when (playing) {
        is Playing.ClipPlay -> playing.title
        is Playing.LivePlay -> "${playing.title} · direct" + (if (playing.stream.stream == "sub") " (qualité réduite)" else "")
    }

    val player = remember(playing) {
        val factory = DefaultMediaSourceFactory(OkHttpDataSource.Factory(api.client))
        val load = if (live) {
            DefaultLoadControl.Builder().setBufferDurationsMs(1_000, 4_000, 250, 500).build()
        } else {
            DefaultLoadControl.Builder().setBufferDurationsMs(2_000, 15_000, 300, 1_000).build()
        }
        ExoPlayer.Builder(context).setMediaSourceFactory(factory).setLoadControl(load).build().apply {
            val item = when (playing) {
                is Playing.ClipPlay -> MediaItem.Builder().setUri(api.resolve(playing.clip.video.orEmpty())).setMimeType(MimeTypes.VIDEO_MP4).build()
                is Playing.LivePlay -> MediaItem.Builder().setUri(api.resolve(playing.stream.path)).setMimeType(MimeTypes.VIDEO_MP4).build()
            }
            fun fallback(): Boolean {
                if (playing !is Playing.LivePlay || playing.stream.stream != "main") return false
                onFallback(playing.copy(stream = api.live(playing.camera.id, "sub")))
                return true
            }
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) { buffering = state == Player.STATE_BUFFERING }
                override fun onTracksChanged(tracks: Tracks) {
                    // An H.265 main stream on a phone without the decoder plays no picture, without an error.
                    val hasVideo = tracks.groups.any { it.type == C.TRACK_TYPE_VIDEO }
                    if (hasVideo && !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO)) fallback()
                }

                override fun onPlayerError(e: PlaybackException) {
                    // The main stream may be H.265, which not every phone decodes: retry once on the sub stream.
                    if (e.errorCode in DECODER_ERRORS && fallback()) return
                    val http = generateSequence(e.cause) { it.cause }.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
                    error = if (http != null) api.errorFor(http.responseCode, String(http.responseBody))
                    else "Lecture impossible (${e.errorCodeName})"
                }
            })
            setMediaItem(item)
            playWhenReady = true
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                factory = { ctx -> PlayerView(ctx) },
                update = { view -> view.player = player; view.useController = !live },
                modifier = Modifier.fillMaxSize(),
            )
            if (buffering && error == null) CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
            error?.let { Text(it, color = Color.White, modifier = Modifier.align(Alignment.Center).padding(24.dp)) }
            Text(
                title,
                color = Color.White, modifier = Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 28.dp),
            )
            IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd).padding(top = 16.dp, end = 8.dp)) {
                Icon(Icons.Default.Close, "Fermer", tint = Color.White)
            }
        }
    }
}

private val DECODER_ERRORS = setOf(
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
)
