package app.cerbere.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material3.FilterChip
import androidx.compose.ui.graphics.Brush
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import app.cerbere.MainViewModel
import app.cerbere.camera.BridgeApi
import app.cerbere.camera.BridgePlayerDialog
import app.cerbere.camera.Camera
import app.cerbere.camera.CameraViewModel
import app.cerbere.camera.Clip
import app.cerbere.suite.SuiteBanner
import app.cerbere.suite.SuiteTopBar
import app.cerbere.suite.Tone

@Composable
fun CameraScreen(main: MainViewModel, vm: CameraViewModel = viewModel()) {
    LaunchedEffect(Unit) { vm.refresh() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { vm.refresh() }

    Scaffold(
        topBar = {
            SuiteTopBar("Caméras") {
                IconButton(onClick = { vm.refresh() }) { Icon(Icons.Default.Refresh, "Actualiser") }
                IconButton(onClick = { main.showSettings = true }) { Icon(Icons.Default.Settings, "Paramètres") }
            }
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            vm.error?.let { e -> item { SuiteBanner(e, tone = Tone.Error, icon = Icons.Default.ErrorOutline) } }
            when {
                !vm.configured -> item {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Les caméras ne sont pas configurées.", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Renseigne dans les paramètres l'adresse du bridge, les deux en-têtes Cloudflare et l'identifiant du bridge.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = { main.showSettings = true }) { Text("Ouvrir les paramètres") }
                    }
                }
                vm.loading && vm.cameras.isEmpty() -> item { Box(Modifier.fillMaxWidth().padding(48.dp), Alignment.Center) { CircularProgressIndicator() } }
                vm.cameras.isEmpty() && vm.error == null -> item {
                    Text("Aucune caméra sur le bridge.", Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> {
                    cameraGrid(vm)
                    history(vm)
                }
            }
        }
    }
    vm.playing?.let { BridgePlayerDialog(it, vm.bridge, onDismiss = { vm.playing = null }) }
}

/** The cameras as tiles, two per row (one alone takes the full width): 4-5 cameras fit on one screen. Tap = live. */
private fun LazyListScope.cameraGrid(vm: CameraViewModel) {
    val rows = if (vm.cameras.size == 1) listOf(vm.cameras) else vm.cameras.chunked(2)
    items(rows.size) { i ->
        Row(Modifier.padding(horizontal = 16.dp, vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            rows[i].forEach { cam -> CameraTile(cam, vm.bridge, Modifier.weight(1f)) { vm.live(cam) } }
            if (rows[i].size == 1 && vm.cameras.size > 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun CameraTile(cam: Camera, api: BridgeApi, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.aspectRatio(16f / 9f).clip(MaterialTheme.shapes.large).background(Color.Black).clickable(onClick = onClick)) {
        val snap = cam.snapshot
        if (snap != null) RemoteImage(api, snap, Modifier.fillMaxSize())
        else Icon(Icons.Default.Videocam, null, Modifier.align(Alignment.Center).size(32.dp), tint = Color.White.copy(alpha = 0.4f))
        Box(
            Modifier.align(Alignment.Center).size(44.dp).clip(MaterialTheme.shapes.extraLarge).background(Color.Black.copy(alpha = 0.45f)),
            Alignment.Center,
        ) { Icon(Icons.Default.PlayArrow, "Voir en direct", tint = Color.White) }
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val dot = when { cam.asleep == true -> Color(0xFFFFC107); cam.online == false -> Color(0xFFE53935); cam.online == true -> Color(0xFF7CF5B3); else -> Color.Gray }
            Box(Modifier.size(7.dp).clip(MaterialTheme.shapes.extraLarge).background(dot))
            Spacer(Modifier.width(6.dp))
            Text(cam.name, color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.weight(1f))
            cam.battery?.let {
                if (cam.charging == true) Icon(Icons.Default.BatteryChargingFull, null, Modifier.size(14.dp), tint = Color.White)
                Text("$it %", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** One timeline for every camera, newest first, grouped by day, with a chip per camera to filter. */
private fun LazyListScope.history(vm: CameraViewModel) {
    item {
        Text(
            "Historique", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 4.dp),
        )
    }
    if (vm.cameras.size > 1) item {
        Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(vm.filter == null, { vm.filter = null; vm.shown = CameraViewModel.PAGE }, { Text("Toutes") })
            vm.cameras.forEach { cam ->
                FilterChip(vm.filter == cam.id, { vm.filter = cam.id; vm.shown = CameraViewModel.PAGE }, { Text(cam.name) })
            }
        }
    }
    val all = vm.history
    if (all.isEmpty()) {
        item { Text("Aucune détection.", Modifier.padding(20.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        return
    }
    val zone = ZoneId.systemDefault()
    all.take(vm.shown).groupBy { it.second.time.atZone(zone).toLocalDate() }.forEach { (day, rows) ->
        item(key = "day-$day") {
            Text(
                dayLabel(day), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 6.dp),
            )
        }
        items(rows.size, key = { "${rows[it].first.id}/${rows[it].second.id}" }) { i ->
            val (cam, clip) = rows[i]
            ClipRow(cam, clip, vm.bridge, showCamera = vm.filter == null && vm.cameras.size > 1) { vm.play(clip, cam) }
        }
    }
    if (all.size > vm.shown) item {
        OutlinedButton(onClick = { vm.shown += CameraViewModel.PAGE }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth()) {
            Text("Afficher plus")
        }
    }
}

@Composable
private fun ClipRow(cam: Camera, clip: Clip, api: BridgeApi, showCamera: Boolean, onClick: () -> Unit) {
    val ready = clip.video != null
    Row(
        Modifier.fillMaxWidth().clickable(enabled = ready, onClick = onClick).padding(horizontal = 16.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(112.dp).aspectRatio(16f / 9f).clip(MaterialTheme.shapes.medium).background(Color.Black), Alignment.Center) {
            clip.photo?.let { RemoteImage(api, it, Modifier.fillMaxSize()) }
            if (ready) Icon(Icons.Default.PlayArrow, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(TIME.format(clip.time.atZone(ZoneId.systemDefault())), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (showCamera) Text(cam.name, style = MaterialTheme.typography.bodySmall)
            Text(
                when {
                    !ready -> "Clip en cours d'arrivée"
                    clip.videoSize > 0 -> "%.1f Mo".format(clip.videoSize / 1_000_000.0)
                    else -> "Vidéo"
                },
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.FRANCE)
private val DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRANCE)

private fun dayLabel(day: LocalDate): String {
    val today = LocalDate.now()
    return when (day) {
        today -> "Aujourd'hui"
        today.minusDays(1) -> "Hier"
        else -> DAY.format(day).replaceFirstChar { it.uppercase() }
    }
}

/** An image behind the bridge's auth, so Coil-style URL loading is not enough: fetched through the bridge client. */
@Composable
private fun RemoteImage(api: BridgeApi, path: String, modifier: Modifier) {
    val bitmap by produceState<ImageBitmap?>(null, path) { value = api.image(path)?.asImageBitmap() }
    bitmap?.let { Image(it, null, modifier, contentScale = ContentScale.Crop) }
}
