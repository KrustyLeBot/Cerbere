package app.cerbere.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.cerbere.MainViewModel
import app.cerbere.camera.BridgeException
import app.cerbere.camera.JournalEntry
import app.cerbere.suite.SectionTitle
import app.cerbere.suite.SuiteBanner
import app.cerbere.suite.SuiteTopBar
import app.cerbere.suite.Tone
import kotlinx.coroutines.CancellationException
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What happened on the cameras, newest first, grouped by day. Admin only: the bridge refuses it to a guest. */
@Composable
fun JournalScreen(vm: MainViewModel) {
    var entries by remember { mutableStateOf<List<JournalEntry>>(emptyList()) }
    var more by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }

    suspend fun load(before: Long?) {
        loading = true
        error = null
        try {
            val page = vm.bridge.journal(PAGE, before)
            entries = if (before == null) page else entries + page
            more = page.size == PAGE
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            more = false
            error = if ((e as? BridgeException)?.code == 404) "Le bridge est trop ancien pour le journal : mets à jour son conteneur." else e.message
        } finally {
            loading = false
        }
    }
    LaunchedEffect(refresh) { load(null) }

    Scaffold(
        topBar = {
            SuiteTopBar("Journal des caméras", onBack = { vm.showJournal = false }) {
                IconButton(onClick = { refresh++ }, enabled = !loading) { Icon(Icons.Default.Refresh, "Actualiser") }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize(), Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = 640.dp).fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
                error?.let { item { SuiteBanner(it, tone = Tone.Error, icon = Icons.Default.ErrorOutline, inset = false) } }
                if (entries.isEmpty() && !loading && error == null) item {
                    Text("Rien pour l'instant.", Modifier.padding(vertical = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                entries.groupBy { it.time.atZone(ZoneId.systemDefault()).toLocalDate() }.forEach { (day, list) ->
                    item(key = day.toString()) { SectionTitle(dayLabel(day)) }
                    items(list, key = { it.id }) { Line(it) }
                }
                if (more) item(key = "more") {
                    LaunchedEffect(entries.size) { if (!loading) load(entries.last().id) }
                }
                if (loading) item(key = "loading") { Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { CircularProgressIndicator() } }
            }
        }
    }
}

@Composable
private fun Line(e: JournalEntry) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(
            TIME.format(e.time.atZone(ZoneId.systemDefault())), Modifier.width(56.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f)) {
            Text(e.text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            val by = e.user?.let { if (e.guest) "$it (invité)" else it }
            Text(
                listOfNotNull(e.camera, by).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private const val PAGE = 100
private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.FRANCE)
private val DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRANCE)

private fun dayLabel(day: LocalDate): String = when (day) {
    LocalDate.now() -> "Aujourd'hui"
    LocalDate.now().minusDays(1) -> "Hier"
    else -> DAY.format(day).replaceFirstChar { it.uppercase() }
}
