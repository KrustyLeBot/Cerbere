package app.cerbere

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Box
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
import app.cerbere.ui.HomeScreen
import app.cerbere.ui.LoginScreen
import app.cerbere.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CerbereTheme {
                val state by vm.alarm.collectAsState()
                BackHandler(enabled = vm.showSettings) { vm.showSettings = false }
                when {
                    !state.loggedIn -> LoginScreen(vm)
                    vm.showSettings -> SettingsScreen(vm, state)
                    else -> Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.navigationBars)) {
                            if (vm.tab == 0) HomeScreen(vm, state) else CameraScreen(vm)
                        }
                        NavigationBar {
                            NavigationBarItem(vm.tab == 0, { vm.tab = 0 }, { Icon(Icons.Default.Shield, null) }, label = { Text("Alarme") })
                            NavigationBarItem(vm.tab == 1, { vm.tab = 1 }, { Icon(Icons.Default.Videocam, null) }, label = { Text("Caméras") })
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vm.onOpen()
    }
}
