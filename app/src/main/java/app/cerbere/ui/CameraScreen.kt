package app.cerbere.ui

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import java.text.DateFormat
import java.util.Date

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
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
            vm.error?.let { SuiteBanner(it, tone = Tone.Error, icon = Icons.Default.ErrorOutline) }
            when {
                !vm.configured -> Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Les caméras ne sont pas configurées.", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Renseigne dans les paramètres les deux en-têtes Cloudflare et l'identifiant du bridge.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = { main.showSettings = true }) { Text("Ouvrir les paramètres") }
                }
                vm.loading && vm.cameras.isEmpty() -> Box(Modifier.fillMaxWidth().padding(48.dp), Alignment.Center) { CircularProgressIndicator() }
                vm.cameras.isEmpty() && vm.error == null -> Text("Aucune caméra sur le bridge.", Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> vm.cameras.forEach { cam -> CameraCard(cam, vm) }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    vm.playing?.let { BridgePlayerDialog(it, vm.bridge, onFallback = { next -> vm.playing = next }, onDismiss = { vm.playing = null }) }
}

@Composable
private fun CameraCard(cam: Camera, vm: CameraViewModel) {
    val clips = vm.clips[cam.id].orEmpty()
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(bottom = 12.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)) {
                val snap = cam.snapshot
                if (snap != null) RemoteImage(vm.bridge, snap, Modifier.fillMaxSize())
                else Icon(Icons.Default.Videocam, null, Modifier.align(Alignment.Center).size(40.dp), tint = Color.White.copy(alpha = 0.4f))
            }
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(cam.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        listOfNotNull(
                            when { cam.asleep == true -> "En veille"; cam.online == true -> "En ligne"; cam.online == false -> "Hors ligne"; else -> null },
                            cam.battery?.let { "batterie $it %" + if (cam.charging == true) " (charge)" else "" },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(onClick = { vm.live(cam) }) {
                    Icon(Icons.Default.PlayArrow, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Voir en direct")
                }
            }
            if (clips.isEmpty()) {
                Text("Aucun clip.", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text("Historique", Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(clips, key = { it.id }) { clip -> ClipTile(clip, vm.bridge) { vm.play(clip, cam) } }
                }
            }
        }
    }
}

@Composable
private fun ClipTile(clip: Clip, api: BridgeApi, onClick: () -> Unit) {
    val ready = clip.video != null
    Column(Modifier.width(140.dp).clip(MaterialTheme.shapes.medium).clickable(enabled = ready, onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black), Alignment.Center) {
            clip.photo?.let { RemoteImage(api, it, Modifier.fillMaxSize()) }
            if (ready) Icon(Icons.Default.PlayArrow, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(32.dp))
        }
        Text(
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date.from(clip.time)),
            style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp),
        )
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

/** An image behind the bridge's auth, so Coil-style URL loading is not enough: fetched through the bridge client. */
@Composable
private fun RemoteImage(api: BridgeApi, path: String, modifier: Modifier) {
    val bitmap by produceState<ImageBitmap?>(null, path) { value = api.image(path)?.asImageBitmap() }
    bitmap?.let { Image(it, null, modifier, contentScale = ContentScale.Crop) }
}
