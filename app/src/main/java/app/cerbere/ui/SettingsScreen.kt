package app.cerbere.ui

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.layout.fillMaxWidth
import app.cerbere.car.ActionConfig
import app.cerbere.car.ActionId
import app.cerbere.car.WebhookClient
import app.cerbere.car.WebhookStore
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.cerbere.MainViewModel
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import app.cerbere.camera.BridgeConfig
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import app.cerbere.service.Notifications
import app.cerbere.service.Reminder
import app.cerbere.service.TriggerNotifications
import app.cerbere.somfy.AlarmState
import app.cerbere.suite.AboutSettings
import app.cerbere.suite.ConfirmDialog
import app.cerbere.suite.SectionTitle
import app.cerbere.suite.SettingsCard
import app.cerbere.suite.SettingsHint
import app.cerbere.suite.SuiteTopBar
import app.cerbere.suite.UpdateSettings

@Composable
fun SettingsScreen(vm: MainViewModel, state: AlarmState) {
    val context = LocalContext.current
    var confirmLogout by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    // the bridge settings may have changed: connect to its event stream now
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { app.cerbere.service.GuardService.kickBridge() } }
    var reminder by remember { mutableStateOf(Reminder.enabled(context)) }
    var snoozedUntil by remember(tick) { mutableStateOf(Reminder.snoozedUntil(context)) }
    val overlayOk = remember(tick) { Reminder.canShowFullScreen(context) }
    val offHidden = remember(tick) { Notifications.offHidden(context) }
    val batteryOk = remember(tick) {
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    }

    Scaffold(topBar = { SuiteTopBar("Paramètres", onBack = { vm.showSettings = false }) }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).wrapContentWidth().widthIn(max = 640.dp).padding(horizontal = 16.dp)) {
            SectionTitle("Compte Somfy")
            SettingsCard {
                Text(vm.email.ifBlank { "Connecté" }, fontWeight = FontWeight.SemiBold)
                SettingsHint("Installation : ${state.siteName.ifBlank { "—" }}")
                SettingsHint(if (state.live) "Connexion temps réel active" else "Connexion temps réel en cours d'ouverture")
                OutlinedButton(onClick = { confirmLogout = true }) { Text("Se déconnecter") }
            }

            SectionTitle("Rappel du mode nuit")
            SettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Au déverrouillage du téléphone", fontWeight = FontWeight.SemiBold)
                        SettingsHint("En mode nuit, propose de désactiver l'alarme chaque fois que le téléphone est déverrouillé.")
                    }
                    Switch(reminder, { reminder = it; Reminder.setEnabled(context, it) })
                }
                if (reminder) {
                    SettingsHint(
                        if (overlayOk) "Affichage plein écran autorisé ✓"
                        else "Sans « affichage par-dessus les autres applis », le rappel arrive en notification.",
                    )
                    if (!overlayOk) OutlinedButton(onClick = { context.startActivity(Reminder.overlaySettings(context)) }) { Text("Autoriser le plein écran") }
                    if (snoozedUntil > 0) {
                        val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(snoozedUntil))
                        SettingsHint("En pause jusqu'à $time.")
                        OutlinedButton(onClick = { Reminder.clearSnooze(context); snoozedUntil = 0 }) { Text("Reprendre maintenant") }
                    } else {
                        SettingsHint("Le rappel propose une pause de 30 min, 1 h ou 2 h, le temps d'utiliser le téléphone. Elle s'arrête dès que le mode nuit est désactivé.")
                    }
                }
                SettingsHint("Tant que le mode nuit est activé, une notification reste affichée avec un bouton « Désactiver ».")
            }

            SectionTitle("Notification")
            SettingsCard {
                Text("Alarme activée ou mode nuit", fontWeight = FontWeight.SemiBold)
                SettingsHint("Une notification reste affichée, avec un bouton « Désactiver ». Balayée, elle revient.")
                Text("Alarme désactivée", fontWeight = FontWeight.SemiBold)
                SettingsHint(
                    if (offHidden) "Aucune notification ✓"
                    else "Android impose une notification discrète pour que Cerbère veille (sans icône dans la barre d'état). Tu peux la masquer : Cerbère continue de veiller.",
                )
                if (!offHidden) OutlinedButton(onClick = { context.startActivity(Notifications.offChannelSettings(context)) }) { Text("Masquer quand l'alarme est désactivée") }
            }

            SectionTitle("Alarme déclenchée")
            SettingsCard {
                Text("Intrusion, fumée ou SOS", fontWeight = FontWeight.SemiBold)
                SettingsHint("Une notification indique le type d'alerte, le capteur et l'heure. Elle sonne au volume des alarmes, même en silencieux.")
                SettingsHint(
                    "Le compte Somfy utilisé ici doit recevoir les alertes : d'après les messages de Somfy, un profil « Invité » reçoit " +
                        "les changements d'état mais pas les déclenchements. Utilise un compte propriétaire.",
                )
                OutlinedButton(onClick = { TriggerNotifications.test(context) }) { Text("Tester la notification") }
            }

            SectionTitle("Arrière-plan")
            SettingsCard {
                Text("Connexion permanente à l'alarme", fontWeight = FontWeight.SemiBold)
                SettingsHint(
                    "Cerbère garde la connexion temps réel de Somfy (celle de son app) et relit l'état toutes les 15 minutes au plus, " +
                        "pour ne jamais trop solliciter Somfy.",
                )
                if (batteryOk) SettingsHint("Exclu de l'optimisation de batterie ✓")
                else OutlinedButton(onClick = {
                    context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
                }) { Text("Exclure de l'optimisation") }
            }

            SectionTitle("Android Auto")
            SettingsCard {
                SettingsHint(
                    "Dans la voiture, Cerbère affiche deux tuiles, DÉPART et ARRIVÉE. Chacune appelle le webhook ci-dessous " +
                        "(ton Flow Homey), sans passer par l'API Somfy. Le HTTPS est obligatoire.",
                )
                val store = remember { WebhookStore(context) }
                ActionId.CAR.forEach { id -> WebhookEditor(store, id) }
            }

            SectionTitle("Webhooks du mode nuit")
            SettingsCard {
                SettingsHint(
                    "Appelés quand tu actives ou quittes le mode nuit depuis Cerbère : l'app, le widget, l'écran au déverrouillage " +
                        "ou le bouton de la notification. Un changement fait ailleurs (clavier, badge, app Somfy) n'appelle rien. " +
                        "Laisse vide pour ne rien envoyer. Le HTTPS est obligatoire.",
                )
                val store = remember { WebhookStore(context) }
                ActionId.NIGHT.forEach { id -> WebhookEditor(store, id) }
            }

            SectionTitle("Caméras : profils d'alarme")
            CameraProfiles(vm)

            SectionTitle("Caméras (bridge)")
            SettingsCard { BridgeSettings(vm) }

            SectionTitle("Mode invité")
            GuestModeCard(vm)

            UpdateSettings(vm.updates)
            AboutSettings(
                "Cerbère",
                "Contrôle de l'alarme Somfy Protect par l'API de l'app officielle (non documentée par Somfy : elle peut changer sans prévenir).",
            )
            Spacer(Modifier.height(32.dp))
        }
    }
    if (confirmLogout) {
        ConfirmDialog(
            "Se déconnecter ?", "Le widget et le rappel du mode nuit s'arrêtent jusqu'à la prochaine connexion.", "Se déconnecter",
            onConfirm = { vm.logout() }, onDismiss = { confirmLogout = false }, destructive = true,
        )
    }
}

/** The switch itself, in the settings and on the login screen (a guest has no Somfy account to get past it). */
@Composable
fun GuestModeCard(vm: MainViewModel) {
    var confirm by remember { mutableStateOf(false) }
    val loggedIn = vm.alarm.collectAsState().value.loggedIn
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Mode invité", fontWeight = FontWeight.SemiBold)
                SettingsHint("Seulement le direct des caméras : pas d'alarme, pas de clips, aucune notification.")
            }
            Switch(vm.guest.on, { if (it && loggedIn) confirm = true else vm.setGuest(it) })
        }
    }
    if (confirm) {
        ConfirmDialog(
            "Passer en mode invité ?",
            "Cerbère se déconnecte de Somfy. L'alarme, le widget, les tuiles Android Auto et toutes les notifications disparaissent de ce téléphone.",
            "Activer", onConfirm = { vm.setGuest(true) }, onDismiss = { confirm = false }, destructive = true,
        )
    }
}

/** The settings of guest mode: the switch, the bridge, the updates. */
@Composable
fun GuestSettingsScreen(vm: MainViewModel) {
    Scaffold(topBar = { SuiteTopBar("Paramètres", onBack = { vm.showSettings = false }) }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).wrapContentWidth().widthIn(max = 640.dp).padding(horizontal = 16.dp)) {
            SectionTitle("Mode invité")
            GuestModeCard(vm)
            SectionTitle("Caméras (bridge)")
            SettingsCard { BridgeSettings(vm) }
            UpdateSettings(vm.updates)
            AboutSettings("Cerbère", "Le direct des caméras de la maison.")
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun WebhookEditor(store: WebhookStore, id: ActionId) {
    var config by remember { mutableStateOf(store.load(id)) }
    var result by remember { mutableStateOf(store.lastResult(id)?.let { "Dernier envoi : $it" }) }
    fun change(next: ActionConfig) { config = next; store.save(next) }
    Text(id.label, fontWeight = FontWeight.SemiBold)
    OutlinedTextField(
        config.url, { change(config.copy(url = it)) }, label = { Text("URL du webhook") },
        singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("POST (JSON) au lieu de GET", Modifier.weight(1f))
        Switch(config.post, { change(config.copy(post = it)) })
    }
    if (config.post) {
        OutlinedTextField(
            config.body, { change(config.copy(body = it)) }, label = { Text("Corps JSON (vide = {})") },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    OutlinedButton(onClick = { result = "envoi…"; WebhookClient.fire(config) { result = it.message } }, enabled = config.isConfigured) {
        Text("Tester ${id.label}")
    }
    result?.let { SettingsHint(it) }
}

@Composable
private fun BridgeSettings(vm: MainViewModel) {
    var config by remember { mutableStateOf(vm.bridgeConfig.load()) }
    var shown by remember { mutableStateOf(false) }
    fun change(next: BridgeConfig) { config = next; vm.bridgeConfig.save(next) }
    SettingsHint(
        "Le bridge est joint par le tunnel Cloudflare, protégé par un service token : les deux en-têtes sont envoyés à chaque requête, " +
            "puis l'identifiant du bridge. Les identifiants des caméras restent sur le bridge.",
    )
    val field = Modifier.fillMaxWidth()
    OutlinedTextField(config.baseUrl, { change(config.copy(baseUrl = it)) }, label = { Text("Adresse du bridge (https)") }, singleLine = true, modifier = field)
    OutlinedTextField(config.cfClientId, { change(config.copy(cfClientId = it)) }, label = { Text("CF-Access-Client-Id") }, singleLine = true, modifier = field)
    OutlinedTextField(
        config.cfClientSecret, { change(config.copy(cfClientSecret = it)) }, label = { Text("CF-Access-Client-Secret") }, singleLine = true, modifier = field,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
    )
    OutlinedTextField(config.user, { change(config.copy(user = it)) }, label = { Text("Utilisateur du bridge") }, singleLine = true, modifier = field)
    OutlinedTextField(
        config.password, { change(config.copy(password = it)) }, label = { Text("Mot de passe du bridge") }, singleLine = true, modifier = field,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Afficher les secrets", Modifier.weight(1f))
        Switch(shown, { shown = it })
    }
    if (config.baseUrl.isNotBlank() && config.root != config.baseUrl.trim()) {
        SettingsHint(if (config.root.isEmpty()) "Adresse invalide" else "Adresse utilisée : ${config.root}")
    }
    val scope = rememberCoroutineScope()
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    OutlinedButton(
        onClick = {
            testing = true
            result = null
            scope.launch {
                result = try {
                    (true to vm.bridge.test(vm.guest.on)).also { app.cerbere.service.GuardService.kickBridge() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false to (e.message ?: e.javaClass.simpleName)
                } finally {
                    testing = false
                }
            }
        },
        enabled = !testing,
    ) { Text(if (testing) "Test en cours…" else "Tester la connexion") }
    result?.let { (ok, text) ->
        SettingsHint(text, color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
    }
}
