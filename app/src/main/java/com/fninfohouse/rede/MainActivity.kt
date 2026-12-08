package com.fninfohouse.rede

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.fninfohouse.rede.ui.*
import com.fninfohouse.rede.walk.WalkScreen

class MainActivity : ComponentActivity() {

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.NEARBY_WIFI_DEVICES
        if (Build.VERSION.SDK_INT >= 29) perms += Manifest.permission.ACTIVITY_RECOGNITION
        permLauncher.launch(perms.toTypedArray())
        setContent { App() }
    }
}

private val scheme = darkColorScheme(
    primary = Color(0xFF26C6A6),
    secondary = Color(0xFFFFD54F),
    background = Color(0xFF0B1220),
    surface = Color(0xFF0B1220),
    surfaceVariant = Color(0xFF16213A),
    surfaceContainer = Color(0xFF131C30),
    surfaceContainerHigh = Color(0xFF1A2540),
    surfaceContainerHighest = Color(0xFF1F2B48),
    surfaceContainerLow = Color(0xFF111A2C)
)

@Composable
fun App() {
    MaterialTheme(colorScheme = scheme) {
        Surface(color = MaterialTheme.colorScheme.background) {
            val nav = rememberNavController()
            val back: () -> Unit = { nav.popBackStack() }
            NavHost(nav, startDestination = "home") {
                composable("home") { HomeScreen { nav.navigate(it) } }
                composable("scan") { ScannerScreen(back, onPorts = { ip -> nav.navigate("ports?ip=$ip") }, onBrowse = { url -> nav.navigate("browser?url=" + android.net.Uri.encode(url)) }) }
                composable("ping") { PingScreen(back) }
                composable("wifi") { WifiScreen(back) }
                composable("speed") { SpeedScreen(back) }
                composable("ports?ip={ip}", arguments = listOf(navArgument("ip") { type = NavType.StringType; nullable = true; defaultValue = null })) { e -> PortsScreen(back, e.arguments?.getString("ip")) }
                composable("browser?url={url}", arguments = listOf(navArgument("url") { type = NavType.StringType; nullable = true; defaultValue = null })) { e -> BrowserScreen(back, e.arguments?.getString("url")) }
                composable("diag") { DiagScreen(back, onChat = { nav.navigate("chat") }) }
                composable("chat") { ChatScreen(back) }
                composable("tools") { ToolsScreen(back) }
                composable("settings") { SettingsScreen(back) }
                composable("walk") { WalkScreen(back) }
            }
        }
    }
}
