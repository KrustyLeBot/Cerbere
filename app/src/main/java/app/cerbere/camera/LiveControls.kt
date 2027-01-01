package app.cerbere.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PinDrop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Light, pan/tilt and default position of the camera being watched live. Read from the bridge once the picture is there
 * (the camera is awake then); a camera still reported asleep is asked again a few times. Each control only appears
 * when the camera has it: the Floodlight gets the light, a motorized camera the arrows and its default position.
 */
class LiveControls(private val api: BridgeApi, private val cameraId: String, private val scope: CoroutineScope) {
    var controls by mutableStateOf<Controls?>(null)
        private set
    var light by mutableStateOf<Boolean?>(null)
        private set
    var message by mutableStateOf<String?>(null)

    /** Motion detection switch, read on the camera itself when the live view opens (never a cached value). */
    var pir by mutableStateOf<Pir?>(null)
        private set
    var pirBusy by mutableStateOf(false)
        private set
    /** False once the camera turned out to have no PIR (404). */
    var pirSupported by mutableStateOf(true)
        private set

    suspend fun loadPir() {
        pirBusy = true
        try {
            pir = api.pir(cameraId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if ((e as? BridgeException)?.code == 404) pirSupported = false else message = "Détection : ${e.message}"
        } finally {
            pirBusy = false
        }
    }

    fun togglePir() {
        val current = pir ?: return
        if (pirBusy) return
        pirBusy = true
        scope.launch {
            try {
                pir = api.setPir(cameraId, !current.enabled)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "Détection : ${e.message}"
            } finally {
                pirBusy = false
            }
        }
    }

    suspend fun load() {
        repeat(5) {
            val c = runCatching { api.controls(cameraId) }.getOrElse { e -> message = e.message; return }
            if (c.online) { controls = c; light = c.light; return }
            delay(2_000)
        }
    }

    private fun send(action: String, body: JSONObject, after: () -> Unit = {}) {
        scope.launch {
            runCatching { api.command(cameraId, action, body) }
                .onSuccess { after() }
                .onFailure { message = it.message }
        }
    }

    fun toggleLight() {
        val next = light != true
        send("light", JSONObject().put("on", next)) { light = next }
    }

    fun move(command: String) = send("ptz", JSONObject().put("command", command).put("speed", 32))

    /** The position the camera has now becomes its default one. The first time, it also starts going back to it by itself. */
    fun homeHere() {
        val first = controls?.guard?.valid != true
        send("guard", JSONObject().put("action", "set").apply { if (first) put("enabled", true) }) {
            controls = controls?.let { c -> c.copy(guard = (c.guard ?: Guard(true, 60, true)).let { it.copy(enabled = it.enabled || first, valid = true) }) }
            message = "Position par défaut enregistrée"
        }
    }

    fun goHome() = send("guard", JSONObject().put("action", "go")) { message = "Retour à la position par défaut" }

    /** Only the two settings: with an "action" the camera would also take its current position as the default one. */
    fun homeReturn(enabled: Boolean, timeout: Int) {
        val seconds = timeout.coerceIn(10, 300)
        send("guard", JSONObject().put("enabled", enabled).put("timeout", seconds)) {
            controls = controls?.let { it.copy(guard = it.guard?.copy(enabled = enabled, timeout = seconds)) }
        }
    }

    /** Auto-tracking, null until read or when the camera does not offer it. */
    var track by mutableStateOf<Boolean?>(null)
        private set
    var trackBusy by mutableStateOf(false)
        private set

    /** Silent when it fails: the row just does not show (a bridge from before this switch answers 404). */
    suspend fun loadTrack() {
        track = try {
            api.track(cameraId).takeIf { it.supported }?.on
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    fun toggleTrack() {
        val next = !(track ?: return)
        if (trackBusy) return
        trackBusy = true
        scope.launch {
            try {
                api.command(cameraId, "track", JSONObject().put("on", next))
                track = next
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "Suivi automatique : ${e.message}"
            } finally {
                trackBusy = false
            }
        }
    }
}

/** [guest]: the motion sensor and auto-tracking are not even read, the bridge refuses them. */
@Composable
fun rememberLiveControls(api: BridgeApi, cameraId: String, ready: Boolean, guest: Boolean): LiveControls {
    val scope = rememberCoroutineScope()
    val state = remember(cameraId) { LiveControls(api, cameraId, scope) }
    LaunchedEffect(state, ready) {
        if (ready && state.controls == null) {
            state.load()
            if (!guest && state.controls?.ptz == true) state.loadTrack()
        }
    }
    LaunchedEffect(state) { if (!guest) state.loadPir() }
    return state
}

/** Arrows: the camera moves while a finger stays on one, and stops when it is lifted. */
@Composable
fun PtzPad(state: LiveControls, modifier: Modifier = Modifier) {
    if (state.controls?.ptz != true) return
    Box(modifier.size(150.dp).background(Color.Black.copy(alpha = 0.35f), CircleShape)) {
        Arrow(Icons.Default.KeyboardArrowUp, "Haut", Modifier.align(Alignment.TopCenter)) { state.move(it ?: "up") }
        Arrow(Icons.Default.KeyboardArrowDown, "Bas", Modifier.align(Alignment.BottomCenter)) { state.move(it ?: "down") }
        Arrow(Icons.Default.KeyboardArrowLeft, "Gauche", Modifier.align(Alignment.CenterStart)) { state.move(it ?: "left") }
        Arrow(Icons.Default.KeyboardArrowRight, "Droite", Modifier.align(Alignment.CenterEnd)) { state.move(it ?: "right") }
    }
}

/** [send] gets null on press (move in this direction) and "stop" on release. */
@Composable
private fun Arrow(icon: ImageVector, label: String, modifier: Modifier, send: (String?) -> Unit) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier.size(50.dp).background(if (pressed) Color.White.copy(alpha = 0.3f) else Color.Transparent, CircleShape)
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    pressed = true
                    send(null)
                    tryAwaitRelease()
                    pressed = false
                    send("stop")
                })
            },
        Alignment.Center,
    ) { Icon(icon, label, tint = Color.White, modifier = Modifier.size(36.dp)) }
}

@Composable
fun LightButton(state: LiveControls) {
    if (state.controls?.lightSupported != true) return
    val on = state.light == true
    FilledTonalIconButton(
        onClick = { state.toggleLight() },
        colors = if (on) IconButtonDefaults.filledTonalIconButtonColors(containerColor = Color(0xFFFFD54F), contentColor = Color.Black)
        else IconButtonDefaults.filledTonalIconButtonColors(),
    ) { Icon(if (on) Icons.Default.FlashlightOn else Icons.Default.FlashlightOff, if (on) "Éteindre la lumière" else "Allumer la lumière") }
}

/** Back to the default position, for a camera that moves and has one. */
@Composable
fun HomeButton(state: LiveControls) {
    val c = state.controls ?: return
    if (!c.ptz || c.guard?.valid != true) return
    FilledTonalIconButton(onClick = { state.goHome() }) { Icon(Icons.Default.Home, "Retour à la position par défaut") }
}

/** Sets the default position and the automatic return. Admin only. */
@Composable
fun HomeSettingsButton(state: LiveControls) {
    val c = state.controls ?: return
    if (!c.ptz) return
    var open by remember { mutableStateOf(false) }
    FilledTonalIconButton(onClick = { open = true }) { Icon(Icons.Default.PinDrop, "Position par défaut") }
    if (open) HomeDialog(state, c) { open = false }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeDialog(state: LiveControls, c: Controls, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
        title = { Text("Position par défaut") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Déplace la caméra avec les flèches, puis enregistre l'endroit où elle regarde.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { state.homeHere() }, modifier = Modifier.fillMaxWidth()) { Text("Définir la position actuelle") }
                c.guard?.takeIf { it.valid }?.let { g ->
                    OutlinedButton(onClick = { state.goHome() }, modifier = Modifier.fillMaxWidth()) { Text("Y retourner") }
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Retour automatique", fontWeight = FontWeight.SemiBold)
                            Text(
                                if (g.enabled) "La caméra y revient toute seule après ${g.timeout} s." else "La caméra reste où on l'a laissée.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Switch(g.enabled, { state.homeReturn(it, g.timeout) })
                    }
                    if (g.enabled) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(10, 30, 60, 120, 300).forEach { t ->
                            OutlinedButton(onClick = { state.homeReturn(true, t) }, enabled = g.timeout != t) { Text(if (t < 60) "$t s" else "${t / 60} min") }
                        }
                    }
                }
                state.message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            }
        },
    )
}

/** "Suivi automatique : activé [Désactiver]", only on a camera that lets it be switched. Admin only. */
@Composable
fun TrackRow(state: LiveControls) {
    val on = state.track ?: return
    Row(
        Modifier.padding(top = 6.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape).padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Suivi automatique : " + if (on) "activé" else "désactivé", color = Color.White, style = MaterialTheme.typography.labelMedium)
        TextButton(onClick = { state.toggleTrack() }, enabled = !state.trackBusy) {
            Text(
                if (state.trackBusy) "…" else if (on) "Désactiver" else "Activer",
                color = if (on) Color(0xFFFF8A80) else Color(0xFF7CF5B3),
            )
        }
    }
}

/** "Détection de mouvement : activée [Désactiver]", read on the camera when the live view opens. */
@Composable
fun PirRow(state: LiveControls) {
    if (!state.pirSupported) return
    val pir = state.pir
    Row(
        Modifier.padding(top = 6.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape).padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            when {
                pir == null && state.pirBusy -> "Détection de mouvement : lecture…"
                pir == null -> "Détection de mouvement : inconnue"
                pir.enabled -> "Détection de mouvement : activée"
                else -> "Détection de mouvement : désactivée"
            },
            color = Color.White, style = MaterialTheme.typography.labelMedium,
        )
        if (pir != null) {
            TextButton(onClick = { state.togglePir() }, enabled = !state.pirBusy) {
                Text(
                    if (state.pirBusy) "…" else if (pir.enabled) "Désactiver" else "Activer",
                    color = if (pir.enabled) Color(0xFFFF8A80) else Color(0xFF7CF5B3),
                )
            }
        } else {
            Spacer(Modifier.size(8.dp, 36.dp))
        }
    }
}
