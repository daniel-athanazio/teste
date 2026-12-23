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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.material3.Typography
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.fninfohouse.rede.ui.*
import com.fninfohouse.rede.walk.WalkScreen
import com.fninfohouse.rede.net.Session

class MainActivity : ComponentActivity() {

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT >= 33) { perms += Manifest.permission.NEARBY_WIFI_DEVICES; perms += Manifest.permission.POST_NOTIFICATIONS }
        intent?.getStringExtra("open")?.let { Session.openRoute = it }
        if (Build.VERSION.SDK_INT >= 29) perms += Manifest.permission.ACTIVITY_RECOGNITION
        permLauncher.launch(perms.toTypedArray())
        com.fninfohouse.rede.net.Sites.init(this)
        setContent { App() }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("open")?.let { Session.openRoute = it }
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
    // limita a fonte do sistema e usa tipografia compacta para caber em telas de 720p
    val d = LocalDensity.current
    val base = Typography()
    val typo = Typography(
        headlineMedium = base.headlineMedium.copy(fontSize = 24.sp),
        titleLarge = base.titleLarge.copy(fontSize = 19.sp),
        titleMedium = base.titleMedium.copy(fontSize = 15.sp),
        bodyLarge = base.bodyLarge.copy(fontSize = 14.sp),
        bodyMedium = base.bodyMedium.copy(fontSize = 13.sp),
        bodySmall = base.bodySmall.copy(fontSize = 11.5.sp),
        labelLarge = base.labelLarge.copy(fontSize = 13.sp)
    )
    // se o "tamanho da tela" do sistema estiver ampliado, reduz para caber ao menos 380dp de largura
    val wDp = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    val k = if (wDp in 1..379) wDp / 380f else 1f
    CompositionLocalProvider(LocalDensity provides Density(d.density * k, minOf(d.fontScale, 1.05f))) {
    MaterialTheme(colorScheme = scheme, typography = typo) {
        Surface(color = MaterialTheme.colorScheme.background) {
            val nav = rememberNavController()
            val back: () -> Unit = { nav.popBackStack() }
            val actx = androidx.compose.ui.platform.LocalContext.current
            // ao conectar numa rede: escolhe/cria o local pelo Wi-Fi + GPS e inicia os testes gerais
            LaunchedEffect(Unit) {
                kotlinx.coroutines.delay(1200)
                while (true) {
                    try {
                        val created = com.fninfohouse.rede.net.SiteAuto.check(actx)
                        if (created) android.widget.Toast.makeText(actx, "Novo local: ${Session.let { com.fninfohouse.rede.net.Sites.active?.name }}", android.widget.Toast.LENGTH_LONG).show()
                        com.fninfohouse.rede.net.AutoSuite.maybeStart(actx)
                    } catch (_: Exception) { }
                    kotlinx.coroutines.delay(10_000)
                }
            }
            val open = Session.openRoute
            LaunchedEffect(open) { if (open != null) { Session.openRoute = null; nav.navigate(open) } }
            NavHost(nav, startDestination = "home") {
                composable("home") { HomeScreen { nav.navigate(it) } }
                composable("sites") { SitesScreen(back) }
                composable("scan") { ScannerScreen(back, onPorts = { ip -> nav.navigate("ports?ip=$ip") }, onBrowse = { url -> Session.pendingUrl = url; nav.navigate("browser") }) }
                composable("ping") { PingScreen(back) }
                composable("wifi") { WifiScreen(back) }
                composable("speed") { SpeedScreen(back) }
                composable("ports?ip={ip}", arguments = listOf(navArgument("ip") { type = NavType.StringType; nullable = true; defaultValue = null })) { e -> PortsScreen(back, e.arguments?.getString("ip")) }
                composable("browser") { BrowserScreen(back, Session.pendingUrl.also { Session.pendingUrl = null }) }
                composable("diag") { DiagScreen(back, onChat = { nav.navigate("chat") }) }
                composable("chat") { ChatScreen(back) }
                composable("tools") { ToolsScreen(back) }
                composable("settings") { SettingsScreen(back) }
                composable("walk") { WalkScreen(back, onReport = { nav.navigate("report") }) }
                composable("report") { ReportScreen(back) }
                composable("band") { BandTestScreen(back, onBrowse = { u -> Session.pendingUrl = u; nav.navigate("browser") }) }
                composable("monitor") { MonitorScreen(back) }
                composable("cams") { CamsScreen(back, onBrowse = { url -> Session.pendingUrl = url; nav.navigate("browser") }) }
            }
        }
    }
    }
}
