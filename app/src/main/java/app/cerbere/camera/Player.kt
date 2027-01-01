package app.cerbere.camera

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.mutableLongStateOf
import androidx.media3.exoplayer.SeekParameters
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.IconButtonDefaults
import androidx.core.content.ContextCompat
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.TextureView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import app.cerbere.R
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Full-screen player for a clip (plain MP4 with Range, starts at once) or the live view (the bridge's fragmented MP4).
 * Requests go through the bridge client, so the Cloudflare headers and the bridge login are on every request.
 * A live view stops by itself after [LIVE_MAX_MS]: a forgotten one would empty a battery camera. "Reprendre" starts it again.
 * Pinch to zoom (up to 6×) and drag to pan; the camera button saves the current picture to the gallery.
 */
@OptIn(UnstableApi::class)
@Composable
fun BridgePlayerDialog(playing: Playing, api: BridgeApi, guest: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val live = playing is Playing.LivePlay
    var session by remember(playing) { mutableIntStateOf(0) } // one more for each "Reprendre"
    var stopped by remember(playing, session) { mutableStateOf<String?>(null) }
    var error by remember(playing, session) { mutableStateOf<String?>(null) }
    var buffering by remember(playing, session) { mutableStateOf(true) }
    var firstFrame by remember(playing, session) { mutableStateOf<String?>(null) }
    var view by remember { mutableStateOf<PlayerView?>(null) }
    var scale by remember(playing) { mutableFloatStateOf(1f) }
    var offset by remember(playing) { mutableStateOf(Offset.Zero) }
    val title = when (playing) {
        is Playing.ClipPlay -> playing.title
        is Playing.LivePlay -> "${playing.title} · direct"
    }

    val player = remember(playing, session) {
        val openedAt = SystemClock.elapsedRealtime()
        val factory = DefaultMediaSourceFactory(OkHttpDataSource.Factory(api.client))
        val load = if (live) {
            // Start on the first 250 ms of picture; never hold more than a few seconds (that would be delay).
            DefaultLoadControl.Builder().setBufferDurationsMs(500, 3_000, 250, 250).setPrioritizeTimeOverSizeThresholds(true).build()
        } else {
            DefaultLoadControl.Builder().setBufferDurationsMs(2_000, 15_000, 250, 1_000).build()
        }
        ExoPlayer.Builder(context).setMediaSourceFactory(factory).setLoadControl(load).build().apply {
            val item = when (playing) {
                is Playing.ClipPlay -> MediaItem.Builder().setUri(api.resolve(playing.clip.video.orEmpty())).setMimeType(MimeTypes.VIDEO_MP4).build()
                is Playing.LivePlay -> MediaItem.Builder().setUri(api.resolve(playing.stream.path)).setMimeType(MimeTypes.VIDEO_MP4).build()
            }
            // Always the main (full quality) stream, never a silent switch to the low one: if this phone can't decode it, say so.
            val unsupported = "Ce téléphone ne sait pas décoder la vidéo de cette caméra (codec non pris en charge)"
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    buffering = state == Player.STATE_BUFFERING
                    if (live && state == Player.STATE_ENDED && stopped == null) stopped = "Le direct s'est arrêté."
                }
                override fun onRenderedFirstFrame() {
                    if (firstFrame == null) firstFrame = "Première image en %.1f s".format((SystemClock.elapsedRealtime() - openedAt) / 1000.0)
                }
                override fun onTracksChanged(tracks: Tracks) {
                    // A codec the phone lacks (H.265 on some phones) plays no picture, without an error.
                    val hasVideo = tracks.groups.any { it.type == C.TRACK_TYPE_VIDEO }
                    if (hasVideo && !tracks.isTypeSupported(C.TRACK_TYPE_VIDEO)) error = unsupported
                }
                override fun onPlayerError(e: PlaybackException) {
                    if (e.errorCode in DECODER_ERRORS) { error = unsupported; return }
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

    // Live: after a network hiccup the picture lags behind; play slightly faster until the backlog is gone.
    if (live) LaunchedEffect(player) {
        while (true) {
            delay(500)
            val behind = player.totalBufferedDuration
            val speed = if (behind > 1_500) 1.15f else 1f
            if (player.playbackParameters.speed != speed) player.playbackParameters = PlaybackParameters(speed)
        }
    }

    // Talk (live only): the mic button opens the bridge's talk socket while it is on.
    var talking by remember(playing) { mutableStateOf(false) }
    var talkError by remember(playing) { mutableStateOf<String?>(null) }
    val talk = remember(playing) {
        (playing as? Playing.LivePlay)?.let { p -> TalkSession(api, p.camera.id) { on, err -> talking = on; if (err != null) talkError = err } }
    }
    DisposableEffect(talk) { onDispose { talk?.stop() } }
    if (live) LaunchedEffect(player) {
        delay(LIVE_MAX_MS)
        if (error != null) return@LaunchedEffect
        stopped = "Direct coupé après ${LIVE_MAX_MS / 60_000} minutes, pour économiser la batterie."
        talk?.stop()
        player.stop() // closes the stream: the camera can sleep again
    }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) { talkError = null; talk?.start() } else talkError = "Micro refusé : autorise-le dans les réglages d'Android"
    }
    fun toggleTalk() {
        val t = talk ?: return
        if (talking) { t.stop(); return }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            talkError = null
            t.start()
        } else askMic.launch(Manifest.permission.RECORD_AUDIO)
    }

    // Light, arrows, positions: only in the live view, once the picture is there (the camera is awake then).
    val controls = (playing as? Playing.LivePlay)?.let { rememberLiveControls(api, it.camera.id, ready = firstFrame != null, guest = guest) }?.takeIf { stopped == null }

    // Apply zoom and pan to the video surface only, so the clip controls stay put.
    LaunchedEffect(view, scale, offset) {
        view?.videoSurfaceView?.apply { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                factory = { ctx -> (LayoutInflater.from(ctx).inflate(R.layout.bridge_player_view, null) as PlayerView).also { view = it } },
                // Clips use our own seek bar (ClipBar), drawn clear of the gesture bar; the stock controller sat under it.
                update = { v -> v.player = player; v.useController = false },
                modifier = Modifier.fillMaxSize().pointerInput(playing) {
                    // Two fingers zoom, one finger pans once zoomed. A plain tap is left to the player (controls).
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            val fingers = event.changes.count { it.pressed }
                            if (fingers >= 2 || scale > 1f) {
                                val next = (scale * event.calculateZoom()).coerceIn(1f, 6f)
                                val maxX = (next - 1f) * size.width / 2f
                                val maxY = (next - 1f) * size.height / 2f
                                // Zoom around the fingers, not the middle: the point under the pinch stays under it.
                                val center = Offset(size.width / 2f, size.height / 2f)
                                val focus = event.calculateCentroid(useCurrent = false)
                                val anchored = if (focus == Offset.Unspecified) offset
                                else offset + (focus - center - offset) * (1f - next / scale)
                                val moved = anchored + event.calculatePan()
                                scale = next
                                offset = if (next == 1f) Offset.Zero else Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
                                if (fingers >= 2 || event.calculatePan() != Offset.Zero) event.changes.forEach { it.consume() }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                },
            )
            if (buffering && error == null) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color.White)
                    if (live && firstFrame == null) Text("Réveil de la caméra…", color = Color.White, modifier = Modifier.padding(top = 12.dp))
                }
            }
            stopped?.let {
                Column(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).padding(24.dp),
                    Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
                ) {
                    Text(it, color = Color.White, textAlign = TextAlign.Center)
                    Button(onClick = { session++ }) { Text("Reprendre") }
                }
            }
            error?.let { Text(it, color = Color.White, modifier = Modifier.align(Alignment.Center).padding(24.dp)) }
            Column(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(start = 16.dp, top = 12.dp)) {
                Text(title, color = Color.White, style = MaterialTheme.typography.titleMedium)
                firstFrame?.let { Text(it, color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall) }
                if (talking) Text("Micro ouvert : la caméra t'entend", color = Color(0xFFFF8A80), style = MaterialTheme.typography.labelMedium)
                talkError?.let { Text(it, color = Color(0xFFFF8A80), style = MaterialTheme.typography.labelMedium) }
                if (controls != null && !guest) {
                    PirRow(controls)
                    TrackRow(controls)
                }
                controls?.message?.let { Text(it, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium) }
            }
            IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(end = 8.dp)) {
                Icon(Icons.Default.Close, "Fermer", tint = Color.White)
            }
            if (!live) ClipBar(player, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 12.dp, vertical = 12.dp))
            if (controls != null) PtzPad(controls, Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(start = 16.dp, bottom = 16.dp))
            if (stopped == null) Column(
                Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = 16.dp, bottom = if (live) 24.dp else 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.End,
            ) {
                // Two rows: on one, the buttons would run into the arrows on a phone.
                if (controls != null) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HomeButton(controls)
                    if (!guest) HomeSettingsButton(controls)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (scale > 1f) {
                        FilledTonalIconButton(onClick = { scale = 1f; offset = Offset.Zero }) { Icon(Icons.Default.ZoomOutMap, "Taille normale") }
                    }
                    if (controls != null) LightButton(controls)
                    if (talk != null) {
                        FilledTonalIconButton(
                            onClick = { toggleTalk() },
                            colors = if (talking) IconButtonDefaults.filledTonalIconButtonColors(containerColor = Color(0xFFE53935), contentColor = Color.White)
                            else IconButtonDefaults.filledTonalIconButtonColors(),
                        ) { Icon(if (talking) Icons.Default.Mic else Icons.Default.MicOff, if (talking) "Couper le micro" else "Parler") }
                    }
                    FilledTonalIconButton(onClick = { snapshot(context, view, playing.title) }, enabled = firstFrame != null) {
                        Icon(Icons.Default.PhotoCamera, "Prendre une photo")
                    }
                }
            }
        }
    }
}

/** How long a live view runs unattended. The bridge cuts a guest's a little later (GUEST_LIVE_MS in its api.js). */
private const val LIVE_MAX_MS = 5 * 60_000L

/**
 * Play/pause, position and a bar to drag anywhere in the clip. While dragging, the picture follows the finger
 * on the nearest keyframe (fast); on release it lands on the exact spot.
 */
@OptIn(UnstableApi::class)
@Composable
private fun ClipBar(player: ExoPlayer, modifier: Modifier) {
    var position by remember(player) { mutableLongStateOf(0L) }
    var duration by remember(player) { mutableLongStateOf(0L) }
    var playing by remember(player) { mutableStateOf(true) }
    var ended by remember(player) { mutableStateOf(false) }
    var dragging by remember(player) { mutableStateOf<Float?>(null) }
    var lastSeek by remember(player) { mutableLongStateOf(0L) }
    LaunchedEffect(player) {
        while (true) {
            if (dragging == null) position = player.currentPosition
            duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
            playing = player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING)
            ended = player.playbackState == Player.STATE_ENDED
            delay(100)
        }
    }
    Row(
        modifier.widthIn(max = 720.dp).fillMaxWidth().background(Color.Black.copy(alpha = 0.55f), MaterialTheme.shapes.extraLarge).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = {
            when {
                ended -> { player.seekTo(0); player.play() }
                player.playWhenReady -> player.pause()
                else -> player.play()
            }
        }) {
            Icon(
                when { ended -> Icons.Default.Replay; playing -> Icons.Default.Pause; else -> Icons.Default.PlayArrow },
                when { ended -> "Revoir"; playing -> "Pause"; else -> "Lecture" },
                tint = Color.White,
            )
        }
        val shown = dragging?.let { (it * duration).toLong() } ?: position
        Text(clock(shown), color = Color.White, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(44.dp))
        Slider(
            value = if (duration > 0) (dragging ?: (position.toFloat() / duration)).coerceIn(0f, 1f) else 0f,
            enabled = duration > 0,
            onValueChange = { f ->
                dragging = f
                // Keyframe seeks while the finger moves, at most every 80 ms so the decoder keeps up.
                val now = SystemClock.elapsedRealtime()
                if (now - lastSeek > 80) {
                    lastSeek = now
                    player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
                    player.seekTo((f * duration).toLong())
                }
            },
            onValueChangeFinished = {
                dragging?.let { f ->
                    player.setSeekParameters(SeekParameters.EXACT)
                    player.seekTo((f * duration).toLong())
                    position = (f * duration).toLong()
                }
                dragging = null
            },
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = 0.3f)),
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
        Text(if (duration > 0) clock(duration) else "--:--", color = Color.White, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(end = 8.dp))
    }
}

private fun clock(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** Copies the picture being shown (full frame, not the zoomed part) into Pictures/Cerbere. */
private fun snapshot(context: Context, view: PlayerView?, title: String) {
    val texture = view?.videoSurfaceView as? TextureView
    val bitmap = texture?.bitmap
    if (bitmap == null) {
        Toast.makeText(context, "Pas d'image à enregistrer", Toast.LENGTH_SHORT).show()
        return
    }
    val name = "Cerbere ${title.replace(Regex("[^\\p{L}\\p{N} _-]"), "")} ${SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.FRANCE).format(Date())}.jpg"
    val ok = runCatching {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Cerbere")
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("insert")
        context.contentResolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) } ?: error("open")
    }.isSuccess
    bitmap.recycle()
    Toast.makeText(context, if (ok) "Photo enregistrée dans Images/Cerbere" else "Impossible d'enregistrer la photo", Toast.LENGTH_SHORT).show()
}

private val DECODER_ERRORS = setOf(
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
)
