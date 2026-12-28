package app.cerbere.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.cerbere.MainViewModel
import app.cerbere.car.ActionId
import app.cerbere.car.WebhookClient
import app.cerbere.car.WebhookStore
import app.cerbere.service.Reminder
import app.cerbere.service.TriggerNotifications
import app.cerbere.somfy.AlarmState
import app.cerbere.somfy.Level
import app.cerbere.suite.SuiteBanner
import app.cerbere.suite.SuiteTopBar
import app.cerbere.suite.Tone
import app.cerbere.suite.UpdateBanner
import kotlinx.coroutines.delay

fun Level?.icon(): ImageVector = when (this) {
    Level.DISARMED -> Icons.Default.LockOpen
    Level.PARTIAL -> Icons.Default.Bedtime
    Level.ARMED, null -> Icons.Default.Shield
}

@Composable
fun HomeScreen(vm: MainViewModel, state: AlarmState) {
    Scaffold(
        topBar = {
            SuiteTopBar("Cerbère") {
                IconButton(onClick = { vm.refresh(force = true) }) { Icon(Icons.Default.Refresh, "Actualiser") }
                IconButton(onClick = { vm.showSettings = true }) { Icon(Icons.Default.Settings, "Paramètres") }
            }
        },
    ) { padding ->
        BoxWithConstraints(Modifier.padding(padding).fillMaxSize()) {
            // The folded Fold's cover screen is short: everything must fit without scrolling there.
            // Below this height the buttons and gaps shrink, and the hero takes whatever is left
            // (240 dp at most, as before). The scroll stays only as a fallback for the banners.
            val m = homeMetrics(compact = maxHeight < 680.dp)
            val heroHeight = (maxHeight - m.belowHero).coerceIn(140.dp, 240.dp)
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).wrapContentWidth().widthIn(max = 640.dp)) {
                UpdateBanner(vm.updates)
                state.error?.let { SuiteBanner(it, tone = Tone.Error, icon = Icons.Default.ErrorOutline) }
                TriggerBanners(vm, state)
                PermissionBanners()
                Hero(state, heroHeight, Modifier.padding(horizontal = 16.dp, vertical = m.heroPad))
                Text(
                    "Changer l'état",
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 20.dp, top = m.labelTop, bottom = m.labelBottom),
                )
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Level.entries.forEach { level ->
                        StateButton(level, state, m, Modifier.weight(1f)) { vm.set(level) }
                    }
                }
                CarActions(m)
                Spacer(Modifier.height(m.bottom))
            }
        }
    }
}

/** Sizes of the alarm page, normal or squeezed for a short screen. */
private class HomeMetrics(
    val heroPad: Dp, val labelTop: Dp, val labelBottom: Dp, val stateButton: Dp,
    val carLabelTop: Dp, val carButton: Dp, val bottom: Dp,
) {
    /** Everything under the hero, its own padding and the status line included, labels taken as 20 dp. */
    val belowHero: Dp get() = heroPad * 2 + labelTop + 20.dp + labelBottom + stateButton +
        carLabelTop + 20.dp + labelBottom + carButton + 28.dp + bottom
}

private fun homeMetrics(compact: Boolean) = if (compact) {
    HomeMetrics(heroPad = 6.dp, labelTop = 8.dp, labelBottom = 6.dp, stateButton = 88.dp, carLabelTop = 12.dp, carButton = 64.dp, bottom = 8.dp)
} else {
    HomeMetrics(heroPad = 8.dp, labelTop = 16.dp, labelBottom = 8.dp, stateButton = 112.dp, carLabelTop = 24.dp, carButton = 96.dp, bottom = 24.dp)
}

/** The two car webhooks (DÉPART / ARRIVÉE), also reachable from the phone, e.g. leaving by scooter. */
@Composable
private fun CarActions(m: HomeMetrics) {
    val context = LocalContext.current
    val store = remember { WebhookStore(context) }
    var status by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    Text(
        "Départ et arrivée",
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 20.dp, top = m.carLabelTop, bottom = m.labelBottom),
    )
    // Short buttons put the icon beside the text: stacked, it would not fit 64 dp.
    val short = m.carButton < 80.dp
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ActionId.entries.forEach { id ->
            val accent = if (id == ActionId.DEPART) Color(0xFFF57C00) else Color(0xFF2E9E5B)
            HoldToConfirm(
                enabled = !sending,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                fill = accent.copy(alpha = 0.35f),
                modifier = Modifier.weight(1f).height(m.carButton),
                onConfirm = {
                    sending = true
                    status = "${id.label} — envoi…"
                    WebhookClient.fire(store.load(id)) { result ->
                        store.setLastResult(id, result.message)
                        status = "${id.label} : ${result.message}"
                        sending = false
                    }
                },
            ) { progress ->
                val icon = if (id == ActionId.DEPART) Icons.Default.DirectionsCar else Icons.Default.Home
                if (short) {
                    Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, null, Modifier.size(26.dp), tint = accent)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(id.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            Text(holdHint(progress), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else {
                    Column(Modifier.fillMaxSize().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Icon(icon, null, Modifier.size(28.dp), tint = accent)
                        Spacer(Modifier.height(6.dp))
                        Text(id.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        Text(holdHint(progress), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    status?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, modifier = Modifier.padding(start = 20.dp, top = 6.dp, end = 20.dp))
    }
}

@Composable
private fun Hero(state: AlarmState, height: Dp, modifier: Modifier = Modifier) {
    // Squeezed hero (short screen): smaller disc and title so the three lines still fit.
    val small = height < 200.dp
    val shown = state.pending ?: state.level
    val (top, bottom) = levelColors(shown)
    val start by animateColorAsState(top, tween(500), label = "top")
    val end by animateColorAsState(bottom, tween(500), label = "bottom")
    Box(
        modifier.fillMaxWidth().height(height).clip(MaterialTheme.shapes.extraLarge)
            .background(Brush.linearGradient(listOf(start, end))),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(if (small) 60.dp else 96.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)), Alignment.Center) {
                if (state.pending != null) {
                    CircularProgressIndicator(Modifier.size(if (small) 40.dp else 56.dp), color = Color.White, strokeWidth = 3.dp)
                }
                Icon(shown.icon(), null, Modifier.size(if (small) 32.dp else 48.dp), tint = Color.White)
            }
            Spacer(Modifier.height(if (small) 8.dp else 16.dp))
            Text(
                when {
                    state.pending != null -> "${state.pending.label}…"
                    shown != null -> "Alarme ${shown.label.lowercase()}"
                    else -> "État inconnu"
                },
                style = if (small) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Color.White,
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (state.live) Color(0xFF7CF5B3) else Color.White.copy(alpha = 0.5f)))
                Spacer(Modifier.width(6.dp))
                Text(subtitle(state), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.85f))
            }
        }
    }
}

@Composable
private fun subtitle(state: AlarmState): String {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    val site = state.siteName.ifBlank { "Maison" }
    if (state.pending != null) return "$site · envoi à Somfy"
    if (state.updatedAt == 0L) return site
    val minutes = (now - state.updatedAt) / 60_000
    val ago = when {
        state.live -> "en direct"
        minutes < 1 -> "à l'instant"
        minutes < 60 -> "il y a $minutes min"
        else -> "il y a ${minutes / 60} h"
    }
    return "$site · $ago"
}

@Composable
private fun StateButton(level: Level, state: AlarmState, m: HomeMetrics, modifier: Modifier, onClick: () -> Unit) {
    val selected = (state.pending ?: state.level) == level
    val (accent, _) = levelColors(level)
    val container by animateColorAsState(if (selected) accent else MaterialTheme.colorScheme.surfaceContainerHigh, label = "button")
    val content = if (selected) Color.White else MaterialTheme.colorScheme.onSurface
    HoldToConfirm(
        enabled = state.pending == null && !selected,
        color = container, contentColor = content,
        fill = accent.copy(alpha = 0.45f),
        modifier = modifier.height(m.stateButton),
        onConfirm = onClick,
    ) { progress ->
        val short = m.stateButton < 100.dp
        Column(Modifier.fillMaxSize().padding(if (short) 8.dp else 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(level.icon(), null, Modifier.size(if (short) 26.dp else 30.dp), tint = if (selected) Color.White else accent)
            Spacer(Modifier.height(if (short) 4.dp else 8.dp))
            Text(
                when (level) {
                    Level.DISARMED -> "Désactiver"
                    Level.PARTIAL -> "Mode nuit"
                    Level.ARMED -> "Activer"
                },
                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
            )
            if (!selected) {
                Text(holdHint(progress), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** What set the alarm off, kept after it stopped so nobody misses it, until "OK". */
@Composable
private fun TriggerBanners(vm: MainViewModel, state: AlarmState) {
    state.triggers.forEachIndexed { i, t ->
        val at = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(t.startedAt))
        val text = listOfNotNull(t.source.ifBlank { null }, at, t.endedAt?.let { "terminé à ${TriggerNotifications.time(it)}" })
            .joinToString(" · ")
        SuiteBanner(text, tone = if (t.active) Tone.Error else Tone.Accent, title = t.kind.label, icon = Icons.Default.ErrorOutline) {
            if (i == 0) TextButton(onClick = { vm.dismissTriggers() }) { Text("OK") }
        }
    }
}

/** What the reminder and the notification need, asked for once, in context. */
@Composable
private fun PermissionBanners() {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    // Re-read each time the screen comes back: the permissions are granted in Android's settings.
    val notificationsOk = remember(tick) {
        Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
    val overlayOk = remember(tick) { Reminder.canShowFullScreen(context) }
    val batteryOk = remember(tick) {
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    }
    if (!notificationsOk) {
        SuiteBanner("Pour afficher le mode nuit en permanence et le rappel du matin.", tone = Tone.Accent, title = "Notifications", icon = Icons.Default.Notifications) {
            TextButton(onClick = { askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("Autoriser") }
        }
    }
    if (!overlayOk && Reminder.enabled(context)) {
        SuiteBanner("Autorise « affichage par-dessus » pour le rappel plein écran au déverrouillage.", tone = Tone.Accent, title = "Rappel du matin", icon = Icons.Default.Smartphone) {
            TextButton(onClick = { context.startActivity(Reminder.overlaySettings(context)) }) { Text("Autoriser") }
        }
    }
    if (!batteryOk) {
        SuiteBanner("Exclus Cerbère de l'optimisation de batterie pour rester connecté à l'alarme.", title = "Arrière-plan") {
            TextButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
            }) { Text("Exclure") }
        }
    }
}
