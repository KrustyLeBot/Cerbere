package app.cerbere.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import app.cerbere.suite.UpdateBanner
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * One card per camera: its picture (tap = live), then a strip of its latest clips that scrolls sideways and
 * loads older ones at the end. Layout follows the window width, not the device: one column on a phone or a
 * folded Fold, two or three on an unfolded Fold or a tablet. With several cameras the picture is a wider,
 * lower crop, so 4-5 cameras stay readable without endless scrolling; a single camera never stretches past 720 dp.
 */
@Composable
fun CameraScreen(main: MainViewModel, vm: CameraViewModel = viewModel()) {
    LaunchedEffect(Unit) { vm.refresh() }
    LaunchedEffect(main.openRequest) {
        val (camera, event) = main.openRequest ?: return@LaunchedEffect
        main.openRequest = null
        if (event != null) vm.openEvent(camera, event)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { vm.refresh() }

    Scaffold(
        topBar = {
            SuiteTopBar("Caméras") {
                if (!vm.guest) IconButton(onClick = { main.showJournal = true }) { Icon(Icons.Default.History, "Journal") }
                IconButton(onClick = { vm.refresh() }) { Icon(Icons.Default.Refresh, "Actualiser") }
                IconButton(onClick = { main.showSettings = true }) { Icon(Icons.Default.Settings, "Paramètres") }
            }
        },
    ) { padding ->
        BoxWithConstraints(Modifier.padding(padding).fillMaxSize()) {
            val count = vm.cameras.size
            val columns = (maxWidth / CARD_MIN_WIDTH).toInt().coerceIn(1, 3).coerceAtMost(count.coerceAtLeast(1))
            val single = count <= 1
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val full: (androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan) = { GridItemSpan(maxLineSpan) }
                if (main.updates.showBanner) item(span = full) { UpdateBanner(main.updates, inset = false) }
                vm.error?.let { e -> item(span = full) { SuiteBanner(e, tone = Tone.Error, icon = Icons.Default.ErrorOutline) } }
                when {
                    !vm.configured -> item(span = full) {
                        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("Les caméras ne sont pas configurées.", fontWeight = FontWeight.SemiBold)
                            Text(
                                "Renseigne dans les paramètres l'adresse du bridge, les deux en-têtes Cloudflare et l'identifiant du bridge.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(onClick = { main.showSettings = true }) { Text("Ouvrir les paramètres") }
                        }
                    }
                    vm.loading && count == 0 -> item(span = full) { Box(Modifier.fillMaxWidth().padding(48.dp), Alignment.Center) { CircularProgressIndicator() } }
                    count == 0 && vm.error == null -> item(span = full) {
                        Text("Aucune caméra sur le bridge.", Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    else -> items(vm.cameras, key = { it.id }) { cam ->
                        val card = if (single) Modifier.fillMaxWidth().wrapContentWidth().widthIn(max = 720.dp) else Modifier.fillMaxWidth()
                        CameraCard(cam, vm, ratio = if (single) 16f / 9f else 2.2f, modifier = card)
                    }
                }
            }
        }
    }
    vm.playing?.let { BridgePlayerDialog(it, vm.bridge, guest = vm.guest, onDismiss = { vm.closePlayer() }) }
}

private val CARD_MIN_WIDTH = 360.dp

@Composable
private fun CameraCard(cam: Camera, vm: CameraViewModel, ratio: Float, modifier: Modifier) {
    val clips = vm.clips[cam.id].orEmpty()
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.extraLarge, modifier = modifier) {
        Column(Modifier.padding(bottom = if (vm.guest) 0.dp else 10.dp)) {
            Preview(cam, vm.bridge, Modifier.fillMaxWidth().aspectRatio(ratio)) { vm.live(cam) }
            if (vm.guest) {
                // the live view only
            } else if (clips.isEmpty()) {
                Text(
                    "Aucun clip.", Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 10.dp),
                ) {
                    items(clips, key = { it.id }) { clip -> ClipTile(clip, vm.bridge) { vm.play(clip, cam) } }
                    if (vm.hasMore(cam.id)) item(key = "more") {
                        LaunchedEffect(clips.size) { vm.loadMore(cam.id) }
                        Box(Modifier.width(56.dp).aspectRatio(0.6f), Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Preview(cam: Camera, api: BridgeApi, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.clip(MaterialTheme.shapes.extraLarge).background(Color.Black).clickable(onClick = onClick)) {
        val snap = cam.snapshot
        if (snap != null) RemoteImage(api, snap, Modifier.fillMaxSize())
        else Icon(Icons.Default.Videocam, null, Modifier.align(Alignment.Center).size(36.dp), tint = Color.White.copy(alpha = 0.4f))
        cam.pir?.let { PirPill(it, Modifier.align(Alignment.TopStart).padding(10.dp)) }
        Row(
            Modifier.align(Alignment.Center).clip(MaterialTheme.shapes.extraLarge).background(Color.Black.copy(alpha = 0.5f))
                .padding(start = 10.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.PlayArrow, null, tint = Color.White)
            Spacer(Modifier.width(4.dp))
            Text("Direct", color = Color.White, style = MaterialTheme.typography.labelLarge)
        }
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val dot = when { cam.asleep == true -> Color(0xFFFFC107); cam.online == false -> Color(0xFFE53935); cam.online == true -> Color(0xFF7CF5B3); else -> Color.Gray }
            Box(Modifier.size(8.dp).clip(MaterialTheme.shapes.extraLarge).background(dot))
            Spacer(Modifier.width(8.dp))
            Text(
                cam.name, color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (cam.asleep == true) Text("En veille  ", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall)
            cam.battery?.let { BatteryPill(it, cam.charging == true) }
        }
    }
}

/** Motion detection as last read on the camera, read-only here (it is switched in the live view). */
@Composable
private fun PirPill(pir: app.cerbere.camera.Pir, modifier: Modifier) {
    Row(
        modifier.clip(MaterialTheme.shapes.extraLarge).background(if (pir.enabled) Color(0xFF2E9E5B) else Color(0xFF616161))
            .padding(horizontal = 10.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (pir.enabled) "Détection ON" else "Détection OFF",
            color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold,
        )
        pir.readAt?.let {
            Text("  · ${ago(it)}", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** "lu à l'instant", "lu il y a 12 min", "lu il y a 2 h", "lu il y a 3 j". */
private fun ago(at: java.time.Instant): String {
    val minutes = java.time.Duration.between(at, java.time.Instant.now()).toMinutes().coerceAtLeast(0)
    return when {
        minutes < 1 -> "lu à l'instant"
        minutes < 60 -> "lu il y a $minutes min"
        minutes < 48 * 60 -> "lu il y a ${minutes / 60} h"
        else -> "lu il y a ${minutes / (24 * 60)} j"
    }
}

/** Battery as a colored pill, white figure on top: green from 50 %, orange from 20 %, red below. */
@Composable
private fun BatteryPill(percent: Int, charging: Boolean) {
    val color = when {
        percent >= 50 -> Color(0xFF2E9E5B)
        percent >= 20 -> Color(0xFFF57C00)
        else -> Color(0xFFD32F2F)
    }
    Row(
        Modifier.clip(MaterialTheme.shapes.extraLarge).background(color).padding(start = if (charging) 6.dp else 10.dp, end = 10.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (charging) Icon(Icons.Default.BatteryChargingFull, "En charge", Modifier.size(16.dp), tint = Color.White)
        Text("$percent %", color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ClipTile(clip: Clip, api: BridgeApi, onClick: () -> Unit) {
    val ready = clip.video != null
    Column(Modifier.width(128.dp).clip(MaterialTheme.shapes.medium).clickable(enabled = ready, onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(MaterialTheme.shapes.medium).background(Color.Black), Alignment.Center) {
            clip.photo?.let { RemoteImage(api, it, Modifier.fillMaxSize()) }
            if (ready) Icon(Icons.Default.PlayArrow, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(28.dp))
        }
        Text(when_(clip), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp, start = 2.dp))
        Text(
            when {
                !ready -> "Clip en cours d'arrivée"
                clip.videoSize > 0 -> "%.1f Mo".format(clip.videoSize / 1_000_000.0)
                else -> "Vidéo"
            },
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 2.dp),
        )
    }
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.FRANCE)
private val DAY = DateTimeFormatter.ofPattern("d MMM", Locale.FRANCE)

/** "14:32", "Hier 14:32" or "12 déc. 14:32". */
private fun when_(clip: Clip): String {
    val at = clip.time.atZone(ZoneId.systemDefault())
    val today = LocalDate.now()
    val day = at.toLocalDate()
    return when (day) {
        today -> TIME.format(at)
        today.minusDays(1) -> "Hier " + TIME.format(at)
        else -> DAY.format(at) + " " + TIME.format(at)
    }
}

/** An image behind the bridge's auth, so Coil-style URL loading is not enough: fetched through the bridge client. */
@Composable
private fun RemoteImage(api: BridgeApi, path: String, modifier: Modifier) {
    val bitmap by produceState<ImageBitmap?>(null, path) { value = api.image(path)?.asImageBitmap() }
    bitmap?.let { Image(it, null, modifier, contentScale = ContentScale.Crop) }
}
