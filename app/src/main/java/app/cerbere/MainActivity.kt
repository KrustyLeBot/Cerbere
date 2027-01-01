package app.cerbere

import android.content.Intent
import android.os.Bundle
import app.cerbere.service.CameraNotifications
import app.cerbere.service.TriggerNotifications
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.only
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import app.cerbere.ui.CameraScreen
import app.cerbere.ui.CerbereTheme
import app.cerbere.ui.GuestSettingsScreen
import app.cerbere.ui.HomeScreen
import app.cerbere.ui.JournalScreen
import app.cerbere.ui.LoginScreen
import app.cerbere.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handle(intent)
        setContent {
            CerbereTheme {
                val state by vm.alarm.collectAsState()
                BackHandler(enabled = vm.showSettings) { vm.showSettings = false }
                BackHandler(enabled = vm.showJournal && !vm.showSettings) { vm.showJournal = false }
                when {
                    vm.guest.on -> if (vm.showSettings) GuestSettingsScreen(vm) else CameraScreen(vm)
                    !state.loggedIn -> LoginScreen(vm)
                    vm.showSettings -> SettingsScreen(vm, state)
                    vm.showJournal -> JournalScreen(vm)
                    else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                        val content: @Composable () -> Unit = { if (vm.tab == 0) HomeScreen(vm, state) else CameraScreen(vm) }
                        if (maxWidth >= 600.dp && maxWidth > maxHeight) {
                            // Wide window (unfolded Fold held sideways, tablet, phone in landscape): tabs on a side rail.
                            Row(Modifier.fillMaxSize()) {
                                NavigationRail(Modifier.fillMaxHeight()) {
                                    Spacer(Modifier.weight(1f))
                                    NavigationRailItem(vm.tab == 0, { vm.tab = 0 }, { Icon(Icons.Default.Shield, null) }, label = { Text("Alarme") })
                                    NavigationRailItem(vm.tab == 1, { vm.tab = 1 }, { Icon(Icons.Default.Videocam, null) }, label = { Text("Caméras") })
                                    Spacer(Modifier.weight(1f))
                                }
                                Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))) { content() }
                            }
                        } else {
                            Column(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.navigationBars)) { content() }
                                NavigationBar {
                                    NavigationBarItem(vm.tab == 0, { vm.tab = 0 }, { Icon(Icons.Default.Shield, null) }, label = { Text("Alarme") })
                                    NavigationBarItem(vm.tab == 1, { vm.tab = 1 }, { Icon(Icons.Default.Videocam, null) }, label = { Text("Caméras") })
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    /** An alarm notification opens the Alarme tab; a camera one opens the Caméras tab, then the clip of its event. */
    private fun handle(intent: Intent?) {
        if (intent?.getBooleanExtra(TriggerNotifications.EXTRA_ALARM, false) == true) {
            vm.showSettings = false
            vm.showJournal = false
            vm.tab = 0
            intent.removeExtra(TriggerNotifications.EXTRA_ALARM)
        }
        val camera = intent?.getStringExtra(CameraNotifications.EXTRA_CAMERA) ?: return
        vm.showSettings = false
        vm.showJournal = false
        vm.tab = 1
        vm.openRequest = camera to intent.getStringExtra(CameraNotifications.EXTRA_EVENT)
        intent.removeExtra(CameraNotifications.EXTRA_CAMERA) // not again on a rotation
    }

    override fun onStart() {
        super.onStart()
        vm.onOpen()
    }
}
