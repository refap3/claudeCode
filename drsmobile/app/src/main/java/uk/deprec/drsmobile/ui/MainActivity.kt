package uk.deprec.drsmobile.ui

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import uk.deprec.drsmobile.DrsApp

@UnstableApi
class MainActivity : ComponentActivity() {
    private lateinit var player: PlayerConnection

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as DrsApp
        player = PlayerConnection(app)
        if (Build.VERSION.SDK_INT >= 33) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFF48FB1), secondary = Color(0xFFCE93D8))) {
                App(app, player)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        (application as DrsApp).scanLatest()
    }

    override fun onDestroy() {
        player.release()
        super.onDestroy()
    }
}

@UnstableApi
@Composable
fun App(app: DrsApp, player: PlayerConnection) {
    val creds by app.settings.credentials.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(if (creds.complete) 0 else 3) }
    var fullPlayer by remember { mutableStateOf(false) }
    val ui by player.ui.collectAsStateWithLifecycle()

    if (fullPlayer) {
        FullPlayer(app, player, ui, onClose = { fullPlayer = false })
        return
    }
    Scaffold(
        bottomBar = {
            Column {
                if (ui.queue.isNotEmpty()) MiniPlayer(ui, player, onOpen = { fullPlayer = true })
                NavigationBar {
                    listOf(
                        "Browse" to Icons.Filled.Folder,
                        "Search" to Icons.Filled.Search,
                        "Downloads" to Icons.Filled.DownloadForOffline,
                        "Settings" to Icons.Filled.Settings,
                    ).forEachIndexed { i, (label, icon) ->
                        NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(icon, label) }, label = { Text(label) })
                    }
                }
            }
        }
    ) { pad ->
        val m = Modifier.padding(pad).fillMaxSize()
        when (tab) {
            0 -> BrowseScreen(app, player, ui, m)
            1 -> SearchScreen(app, player, ui, m)
            2 -> DownloadsScreen(app, player, ui, m)
            else -> SettingsScreen(app, m)
        }
    }
}
