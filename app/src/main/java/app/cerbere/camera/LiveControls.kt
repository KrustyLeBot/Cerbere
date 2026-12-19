package app.cerbere.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.OutlinedTextField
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
 * Light, pan/tilt and saved positions of the camera being watched live. Read from the bridge once the picture is there
 * (the camera is awake then); a camera still reported asleep is asked again a few times. Each control only appears
 * when the camera has it: the Floodlight gets the light, a motorized camera the arrows and positions.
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

    fun goPreset(p: Preset) = send("preset", JSONObject().put("id", p.id)) { message = "Vers « ${p.name} »" }

    /** Saves the current position: same slot if the name already exists, otherwise the first free one (0-63). */
    fun savePreset(name: String) {
        val c = controls ?: return
        val clean = name.trim().take(31)
        if (clean.isEmpty()) return
        val existing = c.presets.firstOrNull { it.name.equals(clean, ignoreCase = true) }
        val id = existing?.id ?: (0..63).firstOrNull { slot -> c.presets.none { it.id == slot } } ?: run { message = "Plus de place pour une position"; return }
        send("preset", JSONObject().put("id", id).put("name", clean).put("save", true)) {
            controls = c.copy(presets = (c.presets.filter { it.id != id } + Preset(id, clean)).sortedBy { it.id })
            message = "Position « $clean » enregistrée"
        }
    }

    fun patrol(p: Patrol, run: Boolean) = send("patrol", JSONObject().put("id", p.id).put("run", run)) {
        message = if (run) "Routine « ${p.name} » lancée" else "Routine arrêtée"
    }

    fun guardHere() = send("guard", JSONObject().put("action", "set").put("enabled", true)) {
        controls = controls?.let { it.copy(guard = (it.guard ?: Guard(true, 60)).copy(enabled = true)) }
        message = "Position par défaut enregistrée"
    }

    fun guardGo() = send("guard", JSONObject().put("action", "go")) { message = "Retour à la position par défaut" }

    fun guardSettings(enabled: Boolean, timeout: Int) =
        send("guard", JSONObject().put("action", "set").put("enabled", enabled).put("timeout", timeout.coerceIn(10, 300))) {
            controls = controls?.let { it.copy(guard = Guard(enabled, timeout)) }
        }
}

@Composable
fun rememberLiveControls(api: BridgeApi, cameraId: String, ready: Boolean): LiveControls {
    val scope = rememberCoroutineScope()
    val state = remember(cameraId) { LiveControls(api, cameraId, scope) }
    LaunchedEffect(state, ready) { if (ready && state.controls == null) state.load() }
    LaunchedEffect(state) { state.loadPir() }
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

/** Saved positions, default position and routines, for a camera that moves. */
@Composable
fun PositionsButton(state: LiveControls) {
    val c = state.controls ?: return
    if (!c.ptz) return
    var open by remember { mutableStateOf(false) }
    FilledTonalIconButton(onClick = { open = true }) { Icon(Icons.Default.PinDrop, "Positions") }
    if (open) PositionsDialog(state, c) { open = false }
}

@Composable
private fun PositionsDialog(state: LiveControls, c: Controls, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Fermer") } },
        title = { Text("Positions") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (c.presets.isEmpty()) Text("Aucune position enregistrée.", style = MaterialTheme.typography.bodySmall)
                c.presets.forEach { p ->
                    OutlinedButton(onClick = { state.goPreset(p) }, modifier = Modifier.fillMaxWidth()) { Text("Aller à « ${p.name} »") }
                }
                HorizontalDivider()
                Text("Enregistrer la position actuelle", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Gauche", "Centre", "Droite").forEach { quick ->
                        OutlinedButton(onClick = { state.savePreset(quick) }) { Text(quick) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(name, { name = it.take(31) }, label = { Text("Autre nom") }, singleLine = true, modifier = Modifier.weight(1f))
                    TextButton(onClick = { state.savePreset(name); name = "" }, enabled = name.isNotBlank()) { Text("OK") }
                }
                c.guard?.let { g ->
                    HorizontalDivider()
                    Text("Position par défaut", fontWeight = FontWeight.SemiBold)
                    Text(
                        "La caméra y revient toute seule après ${g.timeout} s sans mouvement.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Retour automatique", Modifier.weight(1f))
                        Switch(g.enabled, { state.guardSettings(it, g.timeout) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(30, 60, 120, 300).forEach { t ->
                            val selected = g.timeout == t
                            OutlinedButton(onClick = { state.guardSettings(g.enabled, t) }, enabled = !selected) { Text(if (t < 60) "$t s" else "${t / 60} min") }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { state.guardHere() }) { Text("Définir ici") }
                        OutlinedButton(onClick = { state.guardGo() }) { Text("Y retourner") }
                    }
                }
                HorizontalDivider()
                Text("Routines", fontWeight = FontWeight.SemiBold)
                if (c.patrols.isEmpty()) {
                    Text(
                        "Aucune routine sur la caméra. Une routine (ronde entre positions) se crée dans l'app Reolink ; ici on peut la lancer et l'arrêter.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                c.patrols.forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p.name.ifBlank { "Routine ${p.id}" }, Modifier.weight(1f))
                        TextButton(onClick = { state.patrol(p, true) }) { Text("Lancer") }
                        TextButton(onClick = { state.patrol(p, false) }) { Text("Arrêter") }
                    }
                }
                state.message?.let { Spacer(Modifier.padding(2.dp)); Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            }
        },
    )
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
