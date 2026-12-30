package app.cerbere.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.cerbere.MainViewModel
import app.cerbere.camera.CameraGuard
import app.cerbere.camera.GuardLevel
import app.cerbere.camera.GuardStore
import app.cerbere.camera.ProfileSwitch
import app.cerbere.camera.Setting
import app.cerbere.service.BridgeWatch
import app.cerbere.suite.SettingsCard
import app.cerbere.suite.SettingsHint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

/**
 * One card per camera with its alarm profile as a matrix: a row per switch (PIR, privacy mode if the camera
 * has one, notifications, health check), a column per alarm level. Each
 * tap is saved on the bridge at once: the same profile as on the bridge's web page, and the bridge switches
 * the camera itself when the alarm changes.
 */
@Composable
fun CameraProfiles(vm: MainViewModel) {
    val context = LocalContext.current
    val store = remember { GuardStore(context) }
    val state by BridgeWatch.state.collectAsState()
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        if (!vm.bridgeConfig.load().isConfigured) return@LaunchedEffect
        try {
            val fresh = vm.bridge.guard()
            store.remember(fresh)
            BridgeWatch.guardState.value = fresh
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message
        }
    }

    val current = state
    when {
        !vm.bridgeConfig.load().isConfigured -> SettingsCard { SettingsHint("Configure d'abord le bridge ci-dessous.") }
        current == null -> SettingsCard { SettingsHint(error ?: "Chargement…") }
        current.cameras.isEmpty() -> SettingsCard { SettingsHint("Aucune caméra sur le bridge.") }
        else -> {
            SettingsHint(
                "Pour chaque état de l'alarme, ce que fait la caméra. Le bridge règle la caméra à chaque changement d'état" +
                    (current.level?.let { " (alarme actuellement : ${it.label.lowercase()})." } ?: "."),
            )
            error?.let { SettingsHint(it, color = MaterialTheme.colorScheme.error) }
            current.cameras.toSortedMap().forEach { (id, cam) ->
                SettingsCard {
                    CameraProfileCard(id, cam, current.level, onChange = { profile ->
                        scope.launch {
                            try {
                                val next = vm.bridge.setProfile(id, profile)
                                store.remember(next)
                                BridgeWatch.guardState.value = next
                                error = null
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = "Non enregistré : ${e.message}"
                            }
                        }
                    }, onTest = { kind -> vm.bridge.testNotification(id, kind) })
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CameraProfileCard(
    id: String, cam: CameraGuard, level: GuardLevel?,
    onChange: (Map<ProfileSwitch, Setting>) -> Unit,
    onTest: suspend (String) -> Unit,
) {
    // shown at once, saved behind: the bridge's answer replaces it
    var profile by remember(cam) { mutableStateOf(cam.switches.associateWith { cam.setting(it) }) }
    fun update(s: ProfileSwitch, v: Setting) {
        profile = profile + (s to v)
        onChange(profile)
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(id, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (level != null && !cam.setting(ProfileSwitch.HEALTH).isOn(level)) {
            Text("Non contrôlée", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else cam.health?.let { h ->
            Text(
                healthText(h.reachable, h.checkedAt ?: h.lastContact, h.lastContact),
                style = MaterialTheme.typography.bodySmall,
                color = if (h.reachable == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.weight(LABEL_WEIGHT))
            GuardLevel.entries.forEach { ColumnHead(it.label, Modifier.weight(1f)) }
        }
        profile.forEach { (s, setting) ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(s.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(LABEL_WEIGHT))
                GuardLevel.entries.forEach { level ->
                    Cell(on = setting.isOn(level), modifier = Modifier.weight(1f)) {
                        update(s, setting.perLevel().toggled(level))
                    }
                }
            }
        }
    }

    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var sending by remember { mutableStateOf(false) }
    val tests = listOfNotNull(
        "motion" to "Détection",
        if (cam.hasBattery) "battery" to "Batterie faible" else null,
        "unreachable" to "Perte de connexion",
    )
    SettingsHint("Tester une notification :")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        tests.forEach { (kind, label) ->
            OutlinedButton(
                onClick = {
                    sending = true
                    result = null
                    scope.launch {
                        result = try {
                            onTest(kind)
                            true to "Envoyée : elle arrive dans quelques secondes"
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            false to (e.message ?: e.javaClass.simpleName)
                        } finally {
                            sending = false
                        }
                    }
                },
                enabled = !sending,
            ) { Text(label) }
        }
    }
    result?.let { (ok, text) -> SettingsHint(text, color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) }
}

@Composable
private fun ColumnHead(text: String, modifier: Modifier) {
    Text(
        text.uppercase(), modifier = modifier, textAlign = TextAlign.Center, fontSize = 10.sp, letterSpacing = 0.3.sp, maxLines = 1,
        overflow = TextOverflow.Visible,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun Cell(on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = if (on) colors.primary else colors.surfaceVariant,
        modifier = modifier.height(36.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                if (on) "Oui" else "Non",
                style = MaterialTheme.typography.labelMedium,
                color = if (on) colors.onPrimary else colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }
    }
}

private const val LABEL_WEIGHT = 1.5f

private fun ago(t: Instant): String {
    val s = Duration.between(t, Instant.now()).seconds.coerceAtLeast(0)
    return when {
        s < 60 -> "à l'instant"
        s < 3600 -> "il y a ${s / 60} min"
        s < 86400 -> "il y a ${s / 3600} h"
        else -> "il y a ${s / 86400} j"
    }
}

private fun healthText(reachable: Boolean?, checked: Instant?, lastContact: Instant?): String = when (reachable) {
    false -> "Injoignable" + (lastContact?.let { " · vue ${ago(it)}" } ?: "")
    true -> "Joignable" + (checked?.let { " · ${ago(it)}" } ?: "")
    null -> "Pas encore vérifiée"
}
