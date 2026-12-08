package com.fninfohouse.rede.coverage

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.location.LocationManager
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.fninfohouse.rede.ui.Screen
import kotlinx.coroutines.delay
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import kotlin.math.floor
import kotlin.math.pow

enum class CovMode(val label: String) { TECH("Tecnologia"), SIGNAL("Sinal"), SPEED("Velocidade") }

private val TECH_COLORS = mapOf(
    "Nenhum" to 0xFFC2185B.toInt(), "2G" to 0xFFB8A24A.toInt(), "3G" to 0xFFB8A24A.toInt(),
    "LTE" to 0xFF2E9C9C.toInt(), "5G" to 0xFF2F80ED.toInt()
)

fun levelColor(level: Double): Int {
    val f = (level / 4.0).coerceIn(0.0, 1.0)
    val r: Int; val g: Int
    if (f < 0.5) { r = 229; g = (60 + f * 2 * 150).toInt() } else { r = (229 - (f - 0.5) * 2 * 180).toInt(); g = 200 }
    return android.graphics.Color.rgb(r, g, 60)
}

fun speedColor(mbps: Double): Int = levelColor(when { mbps >= 100 -> 4.0; mbps >= 40 -> 3.0; mbps >= 15 -> 2.0; mbps >= 5 -> 1.0; else -> 0.0 })

/** Desenha quadrados coloridos (como o mapa do Speedtest) agregando as medições. */
class GridOverlay(var data: List<Meas>, var mode: CovMode) : Overlay() {
    private val fill = Paint().apply { style = Paint.Style.FILL }
    private val line = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = 0x55000000 }

    override fun draw(c: Canvas, map: MapView, shadow: Boolean) {
        if (shadow || data.isEmpty()) return
        val zoom = map.zoomLevelDouble
        // tamanho da célula: ~25 m no zoom 18, dobrando a cada nível de zoom a menos
        val cell = 0.00025 * 2.0.pow((18 - zoom).coerceIn(0.0, 12.0))
        val proj = map.projection
        val bb = map.boundingBox
        val groups = data.filter { it.lat in (bb.latSouth - cell)..(bb.latNorth + cell) && it.lon in (bb.lonWest - cell)..(bb.lonEast + cell) }
            .groupBy { Pair(floor(it.lat / cell).toLong(), floor(it.lon / cell).toLong()) }
        val p1 = android.graphics.Point(); val p2 = android.graphics.Point()
        for ((k, list) in groups) {
            val color = when (mode) {
                CovMode.TECH -> {
                    // pior tecnologia recorrente no quadrado (mostra onde cai para 3G/sem sinal)
                    val order = listOf("Nenhum", "2G", "3G", "LTE", "5G")
                    val tech = list.groupingBy { it.tech }.eachCount().maxByOrNull { it.value }?.key ?: "Nenhum"
                    val worst = list.minByOrNull { order.indexOf(it.tech).let { i -> if (i < 0) 9 else i } }?.tech
                    TECH_COLORS[if (worst == "Nenhum") "Nenhum" else tech] ?: 0xFF888888.toInt()
                }
                CovMode.SIGNAL -> levelColor(list.map { it.level }.average())
                CovMode.SPEED -> speedColor(list.map { it.down }.average())
            }
            proj.toPixels(GeoPoint((k.first + 1) * cell, k.second * cell), p1)
            proj.toPixels(GeoPoint(k.first * cell, (k.second + 1) * cell), p2)
            fill.color = (color and 0x00FFFFFF) or 0xB0000000.toInt()
            val r = android.graphics.RectF(p1.x.toFloat(), p1.y.toFloat(), p2.x.toFloat(), p2.y.toFloat())
            c.drawRect(r, fill)
            if (r.width() > 6) c.drawRect(r, line)
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
fun CoverageScreen(onBack: () -> Unit, onOpenUrl: (String) -> Unit) {
    val ctx = LocalContext.current
    remember {
        Configuration.getInstance().userAgentValue = ctx.packageName
        Configuration.getInstance().osmdroidBasePath = ctx.filesDir
        Configuration.getInstance().osmdroidTileCache = java.io.File(ctx.cacheDir, "tiles")
    }
    var mode by remember { mutableStateOf(CovMode.TECH) }
    var kind by remember { mutableStateOf("cell") }
    var op by remember { mutableStateOf<String?>(null) }
    var cell by remember { mutableStateOf(CellReader.now(ctx)) }
    var map by remember { mutableStateOf<MapView?>(null) }
    val overlay = remember { GridOverlay(emptyList(), CovMode.TECH) }
    val ver = CoverageStore.version
    val all = remember(ver) { CoverageStore.all(ctx) }
    val ops = all.filter { it.kind == "cell" }.map { it.op }.distinct()
    val shown = all.filter { m ->
        when (kind) { "speed" -> m.kind == "speed"; "wifi" -> m.kind == "wifi"; else -> m.kind == "cell" && (op == null || m.op == op) }
    }

    LaunchedEffect(Unit) { while (true) { cell = CellReader.now(ctx); delay(3000) } }
    LaunchedEffect(shown, mode) {
        overlay.data = shown; overlay.mode = if (kind == "speed") CovMode.SPEED else mode
        map?.invalidate()
    }

    Screen("Mapa de cobertura", onBack) {
        // sinal atual
        cell?.let { c ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${c.op} • ${c.tech}", fontWeight = FontWeight.Bold)
                    Text(c.detail, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                }
                Text("${c.dbm} dBm", color = Color(levelColor(c.level.toDouble())), fontWeight = FontWeight.Bold)
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(kind == "cell", { kind = "cell" }, { Text("Celular") })
            FilterChip(kind == "wifi", { kind = "wifi" }, { Text("Wi-Fi") })
            FilterChip(kind == "speed", { kind = "speed" }, { Text("Velocidade") })
            if (kind == "cell") {
                FilterChip(mode == CovMode.TECH, { mode = CovMode.TECH }, { Text("Tecnologia") })
                FilterChip(mode == CovMode.SIGNAL, { mode = CovMode.SIGNAL }, { Text("Sinal") })
            }
        }
        if (kind == "cell" && ops.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(op == null, { op = null }, { Text("Todas") })
            ops.forEach { o -> FilterChip(op == o, { op = o }, { Text(o) }) }
        }

        Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(10.dp))) {
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { c ->
                MapView(c).apply {
                    setTileSource(TileSourceFactory.MAPNIK)
                    setMultiTouchControls(true)
                    zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
                    overlays.add(overlay)
                    val start = lastLocation(c)?.let { GeoPoint(it.latitude, it.longitude) }
                        ?: all.lastOrNull()?.let { GeoPoint(it.lat, it.lon) } ?: GeoPoint(-22.96, -44.04)
                    controller.setZoom(16.0); controller.setCenter(start)
                    map = this
                }
            }, onRelease = { it.onDetach() })
            SmallFloatingActionButton(onClick = {
                lastLocation(ctx)?.let { map?.controller?.animateTo(GeoPoint(it.latitude, it.longitude)) }
            }, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) { Icon(Icons.Default.MyLocation, "Minha posição") }
            // legenda
            Row(Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xCC0B1220)).padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val items = when {
                    kind == "speed" -> listOf("<5" to speedColor(1.0), "15+" to speedColor(20.0), "40+" to speedColor(50.0), "100+ Mbps" to speedColor(150.0))
                    kind == "cell" && mode == CovMode.TECH -> listOf("Nenhum" to TECH_COLORS["Nenhum"]!!, "2G/3G" to TECH_COLORS["3G"]!!, "LTE" to TECH_COLORS["LTE"]!!, "5G" to TECH_COLORS["5G"]!!)
                    else -> listOf("Fraco" to levelColor(0.0), "Médio" to levelColor(2.0), "Forte" to levelColor(4.0))
                }
                items.forEach { (t, col) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).background(Color(col))); Text(" $t", fontSize = 10.sp, color = Color.White)
                    }
                }
            }
        }

        Text("${shown.size} medições neste filtro • ${all.size} no total", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!CoverageState.collecting) Button(onClick = { CoverageService.start(ctx) }, Modifier.weight(1f)) { Text("Coletar andando", fontSize = 13.sp) }
            else Button(onClick = { CoverageService.stop(ctx) }, Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828))) {
                Text("Parar (${CoverageState.points})", fontSize = 13.sp)
            }
            OutlinedButton(onClick = {
                val l = lastLocation(ctx)
                if (l != null) { recordHere(ctx, l); android.widget.Toast.makeText(ctx, "Ponto gravado", android.widget.Toast.LENGTH_SHORT).show() }
                else android.widget.Toast.makeText(ctx, "Ative a localização (GPS)", android.widget.Toast.LENGTH_SHORT).show()
            }, Modifier.weight(1f)) { Text("Gravar aqui", fontSize = 13.sp) }
        }
        var more by remember { mutableStateOf(false) }
        TextButton(onClick = { more = !more }) { Text(if (more) "Ocultar mapas oficiais" else "Mapas oficiais (Anatel) e opções") }
        if (more) Column {
            listOf(
                "Cobertura por operadora – Anatel" to "https://informacoes.anatel.gov.br/paineis/infraestrutura/cobertura-movel",
                "Nível de sinal estimado – Anatel" to "http://sistemas.anatel.gov.br/se/public/cmap.php",
                "Antenas (ERBs) perto de você – Anatel" to "https://informacoes.anatel.gov.br/paineis/outorga-e-licenciamento/estacoes-do-smp"
            ).forEach { (t, u) -> TextButton(onClick = { onOpenUrl(u) }) { Text("↗ $t", fontSize = 13.sp) } }
            TextButton(onClick = { CoverageStore.clear(ctx) }) { Text("Apagar todas as medições do mapa", color = Color(0xFFEF5350), fontSize = 13.sp) }
        }
    }
}
