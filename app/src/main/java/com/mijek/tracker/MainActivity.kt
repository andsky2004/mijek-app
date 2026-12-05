package com.mijek.tracker

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.*

data class Transaksi(
    val id: String,
    val tipe: String,
    val judul: String,
    val nominal: Long,
    val jarakKm: Double,
    val waktu: String
)

data class PlaceSuggestion(
    val name: String,
    val detail: String,
    val lat: Double,
    val lon: Double
)

data class RouteResult(
    val distanceKm: Double,
    val durationMin: Int,
    val points: List<GeoPoint>,
    val isFallback: Boolean
)

class ThousandSeparatorTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text.filter { it.isDigit() }
        if (raw.isEmpty()) return TransformedText(AnnotatedString(""), OffsetMapping.Identity)
        val formatted = formatRupiahNumber(raw.toLongOrNull() ?: 0L)
        val offsetMapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int = formatted.length
            override fun transformedToOriginal(offset: Int): Int = raw.length
        }
        return TransformedText(AnnotatedString(formatted), offsetMapping)
    }
}

fun formatRupiahNumber(value: Long): String = NumberFormat.getNumberInstance(Locale("in", "ID")).format(value)
fun formatRp(value: Long): String = "Rp${formatRupiahNumber(value)}"

val EsriSatelliteTileSource: OnlineTileSourceBase = object : XYTileSource(
    "EsriWorldImagery", 0, 19, 256, ".jpg",
    arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/")
) {
    override fun getTileURLString(pMapTileIndex: Long): String {
        val z = MapTileIndex.getZoom(pMapTileIndex)
        val x = MapTileIndex.getX(pMapTileIndex)
        val y = MapTileIndex.getY(pMapTileIndex)
        return "$baseUrl$z/$y/$x"
    }
}

val EsriLabelsTileSource: OnlineTileSourceBase = object : XYTileSource(
    "EsriWorldBoundariesAndPlaces", 0, 19, 256, ".png",
    arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Boundaries_and_Places/MapServer/tile/")
) {
    override fun getTileURLString(pMapTileIndex: Long): String {
        val z = MapTileIndex.getZoom(pMapTileIndex)
        val x = MapTileIndex.getX(pMapTileIndex)
        val y = MapTileIndex.getY(pMapTileIndex)
        return "$baseUrl$z/$y/$x"
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Configuration.getInstance().load(applicationContext, getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
        Configuration.getInstance().userAgentValue = "MijekTrackerApp/2.0"
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Color(0xFF00880D),
                    secondary = Color(0xFF005C08),
                    background = Color(0xFFF4F6F5),
                    surface = Color.White
                )
            ) {
                MijekApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MijekApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("mijek_prefs", Context.MODE_PRIVATE) }

    var selectedTab by remember { mutableIntStateOf(0) }
    var ratePerKm by remember { mutableStateOf(prefs.getString("rate_per_km", "3500") ?: "3500") }
    var dailyTarget by remember { mutableStateOf(prefs.getString("daily_target", "200000") ?: "200000") }
    var odoSejakOli by remember { mutableDoubleStateOf(prefs.getFloat("odo_oli", 0f).toDouble()) }
    var batasGantiOli by remember { mutableStateOf(prefs.getString("batas_oli", "2000") ?: "2000") }
    var transaksiList by remember { mutableStateOf(loadTransaksi(prefs)) }

    fun saveAll(newList: List<Transaksi>, newOdo: Double = odoSejakOli) {
        transaksiList = newList
        odoSejakOli = newOdo
        val arr = JSONArray()
        newList.forEach {
            val obj = JSONObject()
            obj.put("id", it.id)
            obj.put("tipe", it.tipe)
            obj.put("judul", it.judul)
            obj.put("nominal", it.nominal)
            obj.put("jarakKm", it.jarakKm)
            obj.put("waktu", it.waktu)
            arr.put(obj)
        }
        prefs.edit()
            .putString("transaksi_json", arr.toString())
            .putFloat("odo_oli", newOdo.toFloat())
            .apply()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("MIJEK", fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, color = Color.White)
                        Text("Midin Ojek • Satelit Rute & Tarif Akurat", fontSize = 11.sp, color = Color(0xFFD8F3DC))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF00880D))
            )
        },
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Map, contentDescription = null) },
                    label = { Text("Peta & Tarif") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.AccountBalanceWallet, contentDescription = null) },
                    label = { Text("Keuangan") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Build, contentDescription = null) },
                    label = { Text("Setelan") }
                )
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize().background(Color(0xFFF4F6F5))) {
            when (selectedTab) {
                0 -> TabCekTarif(
                    ratePerKmStr = ratePerKm,
                    onRateChange = {
                        ratePerKm = it
                        prefs.edit().putString("rate_per_km", it).apply()
                    },
                    onSimpanOrder = { rute, harga, jarak ->
                        val now = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date())
                        val baru = Transaksi(UUID.randomUUID().toString(), "MASUK", rute, harga, jarak, now)
                        saveAll(listOf(baru) + transaksiList, odoSejakOli + jarak)
                        Toast.makeText(context, "Order ${formatRp(harga)} dicatat!", Toast.LENGTH_SHORT).show()
                        selectedTab = 1
                    }
                )
                1 -> TabKeuangan(
                    transaksiList = transaksiList,
                    dailyTarget = dailyTarget.toLongOrNull() ?: 200000L,
                    onTambahPengeluaran = { kategori, nominal ->
                        val now = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date())
                        val baru = Transaksi(UUID.randomUUID().toString(), "KELUAR", kategori, nominal, 0.0, now)
                        saveAll(listOf(baru) + transaksiList)
                    },
                    onTambahPemasukanManual = { ket, nominal, jarak ->
                        val now = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(Date())
                        val baru = Transaksi(UUID.randomUUID().toString(), "MASUK", ket, nominal, jarak, now)
                        saveAll(listOf(baru) + transaksiList, odoSejakOli + jarak)
                    },
                    onHapus = { id ->
                        saveAll(transaksiList.filterNot { it.id == id })
                    }
                )
                2 -> TabSetelan(
                    ratePerKm = ratePerKm,
                    onRateChange = {
                        ratePerKm = it
                        prefs.edit().putString("rate_per_km", it).apply()
                    },
                    dailyTarget = dailyTarget,
                    onTargetChange = {
                        dailyTarget = it
                        prefs.edit().putString("daily_target", it).apply()
                    },
                    odoSejakOli = odoSejakOli,
                    batasGantiOli = batasGantiOli,
                    onBatasOliChange = {
                        batasGantiOli = it
                        prefs.edit().putString("batas_oli", it).apply()
                    },
                    onResetOli = {
                        saveAll(transaksiList, 0.0)
                        Toast.makeText(context, "Odometer oli di-reset ke 0 km", Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
    }
}

@Composable
fun TabCekTarif(
    ratePerKmStr: String,
    onRateChange: (String) -> Unit,
    onSimpanOrder: (String, Long, Double) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fusedLocationClient = remember { LocationServices.getFusedLocationProviderClient(context) }

    var jemputText by remember { mutableStateOf("") }
    var jemputLat by remember { mutableStateOf<Double?>(null) }
    var jemputLon by remember { mutableStateOf<Double?>(null) }

    var tujuanText by remember { mutableStateOf("") }
    var tujuanLat by remember { mutableStateOf<Double?>(null) }
    var tujuanLon by remember { mutableStateOf<Double?>(null) }

    var activeSearchField by remember { mutableStateOf("TUJUAN") } // "JEMPUT" atau "TUJUAN"
    var suggestions by remember { mutableStateOf<List<PlaceSuggestion>>(emptyList()) }
    var searchJob by remember { mutableStateOf<Job?>(null) }

    var isSatellite by remember { mutableStateOf(true) }
    var tapMode by remember { mutableStateOf("TUJUAN") }
    var jarakManual by remember { mutableStateOf("") }
    var hasilJarakKm by remember { mutableStateOf<Double?>(null) }
    var estimasiMenit by remember { mutableStateOf<Int?>(null) }
    var isEstimasiKasaran by remember { mutableStateOf(false) }
    var hargaNego by remember { mutableStateOf("") }
    var isPP by remember { mutableStateOf(false) }
    var loadingMsg by remember { mutableStateOf<String?>(null) }

    var mapViewRef by remember { mutableStateOf<MapView?>(null) }
    val tarifPerKm = ratePerKmStr.filter { it.isDigit() }.toLongOrNull() ?: 3500L

    fun applyMapStyle(map: MapView, sat: Boolean) {
        map.overlays.removeAll { it is TilesOverlay }
        if (sat) {
            map.setTileSource(EsriSatelliteTileSource)
            val labelProvider = org.osmdroid.tileprovider.MapTileProviderBasic(context, EsriLabelsTileSource)
            val labelOverlay = TilesOverlay(labelProvider, context).apply {
                loadingBackgroundColor = AndroidColor.TRANSPARENT
            }
            map.overlays.add(0, labelOverlay)
        } else {
            map.setTileSource(TileSourceFactory.MAPNIK)
        }
        map.invalidate()
    }

    fun renderMapOverlays(
        map: MapView,
        sLat: Double?,
        sLon: Double?,
        eLat: Double?,
        eLon: Double?,
        pts: List<GeoPoint>
    ) {
        map.overlays.removeAll { it is Marker || it is Polyline }

        if (pts.size >= 2) {
            val line = Polyline().apply {
                setPoints(pts)
                outlinePaint.color = AndroidColor.parseColor("#00E676")
                outlinePaint.strokeWidth = 11f
            }
            map.overlays.add(line)
        }

        if (sLat != null && sLon != null) {
            val mStart = Marker(map).apply {
                position = GeoPoint(sLat, sLon)
                title = "Titik Jemput"
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            }
            map.overlays.add(mStart)
        }

        if (eLat != null && eLon != null) {
            val mEnd = Marker(map).apply {
                position = GeoPoint(eLat, eLon)
                title = "Tujuan"
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            }
            map.overlays.add(mEnd)
        }

        if (pts.size >= 2) {
            val box = BoundingBox.fromGeoPoints(pts)
            map.post {
                try {
                    map.zoomToBoundingBox(box, true, 80)
                } catch (_: Exception) {}
            }
        } else if (eLat != null && eLon != null) {
            map.controller.animateTo(GeoPoint(eLat, eLon))
            map.controller.setZoom(15.0)
        } else if (sLat != null && sLon != null) {
            map.controller.animateTo(GeoPoint(sLat, sLon))
            map.controller.setZoom(15.0)
        }
        map.invalidate()
    }

    fun prosesHitungRute(lat1: Double, lon1: Double, lat2: Double, lon2: Double) {
        scope.launch {
            loadingMsg = "Menarik rute jalan..."
            val res = hitungRuteLengkap(lat1, lon1, lat2, lon2)
            loadingMsg = null
            hasilJarakKm = res.distanceKm
            estimasiMenit = res.durationMin
            isEstimasiKasaran = res.isFallback
            jarakManual = String.format(Locale.US, "%.1f", res.distanceKm)
            val calc = (((res.distanceKm * (if (isPP) 2.0 else 1.0)) * tarifPerKm) / 1000.0).roundToLong() * 1000L
            hargaNego = calc.toString()

            mapViewRef?.let { renderMapOverlays(it, lat1, lon1, lat2, lon2, res.points) }
        }
    }

    fun triggerAutocomplete(query: String, field: String) {
        activeSearchField = field
        searchJob?.cancel()
        if (query.trim().length < 3 || query.startsWith("Posisi GPS") || query.startsWith("Pin ")) {
            suggestions = emptyList()
            return
        }
        searchJob = scope.launch {
            delay(350)
            val biasLat = jemputLat ?: -2.5853
            val biasLon = jemputLon ?: 115.3831
            suggestions = cariTempatAutocomplete(query, biasLat, biasLon)
        }
    }

    @SuppressLint("MissingPermission")
    fun ambilGpsSekarang(silent: Boolean = false) {
        if (!silent) loadingMsg = "Mencari titik GPS..."
        fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
            .addOnSuccessListener { loc ->
                loadingMsg = null
                if (loc != null) {
                    jemputLat = loc.latitude
                    jemputLon = loc.longitude
                    jemputText = "Posisi GPS (${String.format(Locale.US, "%.4f", loc.latitude)}, ${String.format(Locale.US, "%.4f", loc.longitude)})"
                    suggestions = emptyList()
                    if (tujuanLat != null && tujuanLon != null) {
                        prosesHitungRute(loc.latitude, loc.longitude, tujuanLat!!, tujuanLon!!)
                    } else {
                        mapViewRef?.let { renderMapOverlays(it, loc.latitude, loc.longitude, tujuanLat, tujuanLon, emptyList()) }
                    }
                } else if (!silent) {
                    Toast.makeText(context, "GPS belum dapat sinyal, pastikan Lokasi aktif", Toast.LENGTH_SHORT).show()
                }
            }
            .addOnFailureListener {
                loadingMsg = null
                if (!silent) Toast.makeText(context, "Gagal ambil GPS", Toast.LENGTH_SHORT).show()
            }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        if (perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        ) {
            ambilGpsSekarang()
        } else {
            Toast.makeText(context, "Izin lokasi ditolak", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (granted) ambilGpsSekarang(silent = true)
    }

    val jarakEfektif = (hasilJarakKm ?: 0.0) * (if (isPP) 2.0 else 1.0)
    val estimasiHarga = ((jarakEfektif * tarifPerKm) / 1000.0).roundToLong() * 1000L

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // KARTU PETA SATELIT + SEARCH BAR ALA GOOGLE MAPS
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White),
            shape = RoundedCornerShape(16.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Kolom Pencarian Tujuan Langsung di Atas Peta
                OutlinedTextField(
                    value = tujuanText,
                    onValueChange = {
                        tujuanText = it
                        tujuanLat = null
                        tujuanLon = null
                        triggerAutocomplete(it, "TUJUAN")
                    },
                    placeholder = { Text("Cari tujuan (misal: Madani Hotel, Tugu, Kapuas)...", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = Color(0xFF00880D)) },
                    trailingIcon = {
                        if (tujuanText.isNotEmpty()) {
                            IconButton(onClick = {
                                tujuanText = ""
                                tujuanLat = null
                                tujuanLon = null
                                suggestions = emptyList()
                                hasilJarakKm = null
                                mapViewRef?.let { renderMapOverlays(it, jemputLat, jemputLon, null, null, emptyList()) }
                            }) {
                                Icon(Icons.Default.Close, contentDescription = "Hapus")
                            }
                        }
                    },
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                // Daftar Saran Lokasi Autocomplete (Prioritas Terdekat)
                if (suggestions.isNotEmpty()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFF8F9FA)),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Column {
                            suggestions.forEach { item ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            suggestions = emptyList()
                                            if (activeSearchField == "JEMPUT") {
                                                jemputText = item.name
                                                jemputLat = item.lat
                                                jemputLon = item.lon
                                            } else {
                                                tujuanText = item.name
                                                tujuanLat = item.lat
                                                tujuanLon = item.lon
                                            }
                                            if (jemputLat != null && jemputLon != null && tujuanLat != null && tujuanLon != null) {
                                                prosesHitungRute(jemputLat!!, jemputLon!!, tujuanLat!!, tujuanLon!!)
                                            } else {
                                                mapViewRef?.let { renderMapOverlays(it, jemputLat, jemputLon, tujuanLat, tujuanLon, emptyList()) }
                                            }
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.Place, contentDescription = null, tint = Color(0xFFD90429), modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.name, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (item.detail.isNotBlank()) {
                                            Text(item.detail, fontSize = 11.sp, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                                Divider(color = Color(0xFFE5E7EB))
                            }
                        }
                    }
                }

                // Kontrol Mode Tap & Layer Satelit
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = tapMode == "JEMPUT",
                            onClick = { tapMode = "JEMPUT" },
                            label = { Text("Tap: Jemput", fontSize = 11.sp) }
                        )
                        FilterChip(
                            selected = tapMode == "TUJUAN",
                            onClick = { tapMode = "TUJUAN" },
                            label = { Text("Tap: Tujuan", fontSize = 11.sp) }
                        )
                    }
                    FilterChip(
                        selected = isSatellite,
                        onClick = {
                            isSatellite = !isSatellite
                            mapViewRef?.let { applyMapStyle(it, isSatellite) }
                        },
                        leadingIcon = { Icon(Icons.Default.Layers, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(if (isSatellite) "Satelit" else "Peta", fontSize = 11.sp) }
                    )
                }

                // Kotak Peta Satelit Interaktif (Anti-Bentrok Scroll)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(270.dp)
                        .clip(RoundedCornerShape(12.dp))
                ) {
                    AndroidView(
                        factory = { ctx ->
                            MapView(ctx).apply {
                                setMultiTouchControls(true)
                                controller.setZoom(14.5)
                                controller.setCenter(GeoPoint(-2.5853, 115.3831))
                                applyMapStyle(this, isSatellite)

                                setOnTouchListener { v, event ->
                                    when (event.action) {
                                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> v.parent?.requestDisallowInterceptTouchEvent(true)
                                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.parent?.requestDisallowInterceptTouchEvent(false)
                                    }
                                    false
                                }

                                val eventsOverlay = MapEventsOverlay(object : MapEventsReceiver {
                                    override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean {
                                        if (p != null) {
                                            suggestions = emptyList()
                                            if (tapMode == "JEMPUT") {
                                                jemputLat = p.latitude
                                                jemputLon = p.longitude
                                                jemputText = "Pin Jemput (${String.format(Locale.US, "%.4f", p.latitude)}, ${String.format(Locale.US, "%.4f", p.longitude)})"
                                            } else {
                                                tujuanLat = p.latitude
                                                tujuanLon = p.longitude
                                                tujuanText = "Pin Tujuan (${String.format(Locale.US, "%.4f", p.latitude)}, ${String.format(Locale.US, "%.4f", p.longitude)})"
                                            }
                                            if (jemputLat != null && jemputLon != null && tujuanLat != null && tujuanLon != null) {
                                                prosesHitungRute(jemputLat!!, jemputLon!!, tujuanLat!!, tujuanLon!!)
                                            } else {
                                                renderMapOverlays(this@apply, jemputLat, jemputLon, tujuanLat, tujuanLon, emptyList())
                                            }
                                        }
                                        return true
                                    }

                                    override fun longPressHelper(p: GeoPoint?): Boolean = false
                                })
                                overlays.add(eventsOverlay)
                                mapViewRef = this
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    // Tombol Cepat GPS Saya di Pojok Kanan Bawah Peta
                    SmallFloatingActionButton(
                        onClick = {
                            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                            if (granted) ambilGpsSekarang()
                            else permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        },
                        containerColor = Color.White,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp)
                    ) {
                        Icon(Icons.Default.MyLocation, contentDescription = "Lokasi Saya", tint = Color(0xFF00880D))
                    }
                }

                if (loadingMsg != null) {
                    Text(loadingMsg!!, color = Color(0xFF00880D), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        // HASIL RUTE & ESTIMASI TARIF
        if (hasilJarakKm != null && hasilJarakKm!! > 0.0) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFFE8F5E9)),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Hasil Rute & Estimasi Tarif", fontWeight = FontWeight.Bold, color = Color(0xFF1B4332))
                    Text(
                        "Jarak: ${String.format(Locale.US, "%.1f", jarakEfektif)} km ${if (isPP) "(PP)" else "(Sekali Jalan)"}${if ((estimasiMenit ?: 0) > 0) " • ±${(estimasiMenit ?: 0) * (if (isPP) 2 else 1)} menit" else ""}",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    if (isEstimasiKasaran) {
                        Text("*Server rute sedang sibuk, memakai estimasi jalan raya.", fontSize = 11.sp, color = Color(0xFFB45309))
                    }
                    Text(
                        formatRp(estimasiHarga),
                        fontSize = 28.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color(0xFF00880D)
                    )
                    Text(
                        "Estimasi bensin PP: ±${formatRp(((hasilJarakKm!! * 2 * 250).roundToLong()))}",
                        fontSize = 12.sp,
                        color = Color.DarkGray
                    )

                    OutlinedTextField(
                        value = hargaNego,
                        onValueChange = { hargaNego = it.filter { c -> c.isDigit() } },
                        label = { Text("Harga Deal / Nego (Rp)") },
                        visualTransformation = ThousandSeparatorTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    Button(
                        onClick = {
                            val finalHarga = hargaNego.filter { it.isDigit() }.toLongOrNull() ?: estimasiHarga
                            val labelRute = if (tujuanText.isNotBlank()) "Ke $tujuanText" else "Order ${String.format(Locale.US, "%.1f", jarakEfektif)} km"
                            onSimpanOrder(labelRute, finalHarga, jarakEfektif)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Simpan ke Pemasukan")
                    }
                }
            }
        }

        // PENGATURAN TITIK JEMPUT, KM MANUAL & TARIF PER KM
        Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Titik Jemput, Jarak Manual & Tarif", fontWeight = FontWeight.Bold, color = Color(0xFF00880D))

                OutlinedTextField(
                    value = jemputText,
                    onValueChange = {
                        jemputText = it
                        jemputLat = null
                        jemputLon = null
                        triggerAutocomplete(it, "JEMPUT")
                    },
                    label = { Text("Titik Jemput (Otomatis GPS / Ketik)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                Button(
                    onClick = {
                        if (jemputText.isBlank() || tujuanText.isBlank()) {
                            Toast.makeText(context, "Isi titik jemput & tujuan dulu", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        scope.launch {
                            loadingMsg = "Mencari koordinat terdekat..."
                            val biasLat = jemputLat ?: -2.5853
                            val biasLon = jemputLon ?: 115.3831
                            val startCoord = if (jemputLat != null && jemputLon != null) {
                                Pair(jemputLat!!, jemputLon!!)
                            } else {
                                cariTempatAutocomplete(jemputText, biasLat, biasLon).firstOrNull()?.let { Pair(it.lat, it.lon) }
                            }
                            val endCoord = if (tujuanLat != null && tujuanLon != null) {
                                Pair(tujuanLat!!, tujuanLon!!)
                            } else {
                                cariTempatAutocomplete(tujuanText, startCoord?.first ?: biasLat, startCoord?.second ?: biasLon).firstOrNull()?.let { Pair(it.lat, it.lon) }
                            }
                            if (startCoord == null || endCoord == null) {
                                loadingMsg = null
                                Toast.makeText(context, "Lokasi tidak ketemu, pilih dari saran pencarian", Toast.LENGTH_LONG).show()
                                return@launch
                            }
                            jemputLat = startCoord.first
                            jemputLon = startCoord.second
                            tujuanLat = endCoord.first
                            tujuanLon = endCoord.second
                            prosesHitungRute(startCoord.first, startCoord.second, endCoord.first, endCoord.second)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Navigation, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Tampilkan Rute & Hitung Harga")
                }

                Divider()

                Text("Atau input jarak manual (KM):", fontSize = 12.sp, color = Color.Gray)
                OutlinedTextField(
                    value = jarakManual,
                    onValueChange = {
                        jarakManual = it
                        val d = it.replace(",", ".").toDoubleOrNull()
                        hasilJarakKm = d
                        estimasiMenit = null
                        isEstimasiKasaran = false
                        if (d != null && d > 0) {
                            val calc = (((d * (if (isPP) 2.0 else 1.0)) * tarifPerKm) / 1000.0).roundToLong() * 1000L
                            hargaNego = calc.toString()
                        }
                    },
                    label = { Text("Jarak Manual (KM)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                OutlinedTextField(
                    value = ratePerKmStr,
                    onValueChange = {
                        onRateChange(it.filter { c -> c.isDigit() })
                        val newRate = it.filter { c -> c.isDigit() }.toLongOrNull() ?: 3500L
                        val d = hasilJarakKm ?: 0.0
                        if (d > 0) {
                            val calc = (((d * (if (isPP) 2.0 else 1.0)) * newRate) / 1000.0).roundToLong() * 1000L
                            hargaNego = calc.toString()
                        }
                    },
                    label = { Text("Tarif per KM (Rp)") },
                    visualTransformation = ThousandSeparatorTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("2500" to "Kota 2.5rb", "3500" to "Lintas 3.5rb", "4000" to "Carter 4rb").forEach { (valStr, label) ->
                        FilterChip(
                            selected = ratePerKmStr == valStr,
                            onClick = {
                                onRateChange(valStr)
                                val newRate = valStr.toLong()
                                val d = hasilJarakKm ?: 0.0
                                if (d > 0) {
                                    val calc = (((d * (if (isPP) 2.0 else 1.0)) * newRate) / 1000.0).roundToLong() * 1000L
                                    hargaNego = calc.toString()
                                }
                            },
                            label = { Text(label, fontSize = 12.sp) }
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = isPP, onCheckedChange = {
                        isPP = it
                        val d = hasilJarakKm ?: 0.0
                        val calc = (((d * (if (it) 2.0 else 1.0)) * tarifPerKm) / 1000.0).roundToLong() * 1000L
                        hargaNego = calc.toString()
                    })
                    Text("Hitung Pulang-Pergi (PP 2x Jarak)")
                }
            }
        }
    }
}

@Composable
fun TabKeuangan(
    transaksiList: List<Transaksi>,
    dailyTarget: Long,
    onTambahPengeluaran: (String, Long) -> Unit,
    onTambahPemasukanManual: (String, Long, Double) -> Unit,
    onHapus: (String) -> Unit
) {
    val totalMasuk = transaksiList.filter { it.tipe == "MASUK" }.sumOf { it.nominal }
    val totalKeluar = transaksiList.filter { it.tipe == "KELUAR" }.sumOf { it.nominal }
    val bersih = totalMasuk - totalKeluar
    val progress = if (dailyTarget > 0) (bersih.toFloat() / dailyTarget.toFloat()).coerceIn(0f, 1f) else 0f

    var showDialogKeluar by remember { mutableStateOf(false) }
    var showDialogMasuk by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF00880D)), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Pendapatan Bersih (Utuh Tanpa Pajak)", color = Color(0xFFD8F3DC), fontSize = 13.sp)
                    Text(formatRp(bersih), color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().height(8.dp),
                        color = Color(0xFFFFD166),
                        trackColor = Color(0xFF005C08)
                    )
                    Text(
                        "Target Harian: ${formatRp(dailyTarget)} (${(progress * 100).toInt()}%)",
                        color = Color.White,
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Kotor: ${formatRp(totalMasuk)}", color = Color(0xFFD8F3DC), fontSize = 13.sp)
                        Text("Potongan: -${formatRp(totalKeluar)}", color = Color(0xFFFFCCD5), fontSize = 13.sp)
                    }
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { showDialogMasuk = true }, modifier = Modifier.weight(1f)) {
                    Text("+ Order Manual")
                }
                OutlinedButton(onClick = { showDialogKeluar = true }, modifier = Modifier.weight(1f)) {
                    Text("- Bensin / Makan")
                }
            }
        }

        item { Text("Riwayat Transaksi", fontWeight = FontWeight.Bold, fontSize = 16.sp) }

        if (transaksiList.isEmpty()) {
            item { Text("Belum ada catatan order atau pengeluaran.", color = Color.Gray, fontSize = 14.sp) }
        } else {
            items(transaksiList, key = { it.id }) { item ->
                Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.judul, fontWeight = FontWeight.Bold)
                            Text(
                                "${item.waktu}${if (item.jarakKm > 0) " • ${String.format(Locale.US, "%.1f", item.jarakKm)} km" else ""}",
                                fontSize = 12.sp,
                                color = Color.Gray
                            )
                        }
                        Text(
                            (if (item.tipe == "MASUK") "+" else "-") + formatRp(item.nominal),
                            fontWeight = FontWeight.Bold,
                            color = if (item.tipe == "MASUK") Color(0xFF00880D) else Color(0xFFD90429)
                        )
                        IconButton(onClick = { onHapus(item.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Hapus", tint = Color.Gray)
                        }
                    }
                }
            }
        }
    }

    if (showDialogKeluar) {
        var kategori by remember { mutableStateOf("Bensin") }
        var ketLain by remember { mutableStateOf("") }
        var nominalStr by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showDialogKeluar = false },
            title = { Text("Catat Potongan Operasional") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Bensin", "Makan/Minum", "Parkir", "Oli/Servis", "Lain-lain").forEach { kat ->
                            FilterChip(
                                selected = kategori == kat,
                                onClick = { kategori = kat },
                                label = { Text(kat, fontSize = 11.sp) }
                            )
                        }
                    }
                    if (kategori == "Lain-lain") {
                        OutlinedTextField(value = ketLain, onValueChange = { ketLain = it }, label = { Text("Keterangan") }, singleLine = true)
                    }
                    OutlinedTextField(
                        value = nominalStr,
                        onValueChange = { nominalStr = it.filter { c -> c.isDigit() } },
                        label = { Text("Nominal (Rp)") },
                        visualTransformation = ThousandSeparatorTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val nom = nominalStr.toLongOrNull() ?: 0L
                    if (nom > 0) {
                        val label = if (kategori == "Lain-lain" && ketLain.isNotBlank()) ketLain else kategori
                        onTambahPengeluaran(label, nom)
                        showDialogKeluar = false
                    }
                }) { Text("Simpan") }
            },
            dismissButton = { TextButton(onClick = { showDialogKeluar = false }) { Text("Batal") } }
        )
    }

    if (showDialogMasuk) {
        var ket by remember { mutableStateOf("") }
        var nominalStr by remember { mutableStateOf("") }
        var jarakStr by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showDialogMasuk = false },
            title = { Text("Tambah Pemasukan Manual") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = ket, onValueChange = { ket = it }, label = { Text("Tujuan / Keterangan") }, singleLine = true)
                    OutlinedTextField(
                        value = nominalStr,
                        onValueChange = { nominalStr = it.filter { c -> c.isDigit() } },
                        label = { Text("Nominal (Rp)") },
                        visualTransformation = ThousandSeparatorTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = jarakStr,
                        onValueChange = { jarakStr = it },
                        label = { Text("Jarak KM (opsional)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val nom = nominalStr.toLongOrNull() ?: 0L
                    val jrk = jarakStr.replace(",", ".").toDoubleOrNull() ?: 0.0
                    if (nom > 0) {
                        onTambahPemasukanManual(ket.ifBlank { "Order Mijek" }, nom, jrk)
                        showDialogMasuk = false
                    }
                }) { Text("Simpan") }
            },
            dismissButton = { TextButton(onClick = { showDialogMasuk = false }) { Text("Batal") } }
        )
    }
}

@Composable
fun TabSetelan(
    ratePerKm: String,
    onRateChange: (String) -> Unit,
    dailyTarget: String,
    onTargetChange: (String) -> Unit,
    odoSejakOli: Double,
    batasGantiOli: String,
    onBatasOliChange: (String) -> Unit,
    onResetOli: () -> Unit
) {
    val batas = batasGantiOli.toDoubleOrNull() ?: 2000.0
    val sisaOli = (batas - odoSejakOli).coerceAtLeast(0.0)

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Pengaturan Tarif & Target", fontWeight = FontWeight.Bold, color = Color(0xFF00880D))
                OutlinedTextField(
                    value = ratePerKm,
                    onValueChange = { onRateChange(it.filter { c -> c.isDigit() }) },
                    label = { Text("Default Tarif per KM (Rp)") },
                    visualTransformation = ThousandSeparatorTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = dailyTarget,
                    onValueChange = { onTargetChange(it.filter { c -> c.isDigit() }) },
                    label = { Text("Target Pendapatan Bersih Harian (Rp)") },
                    visualTransformation = ThousandSeparatorTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Pengingat Ganti Oli Mesin", fontWeight = FontWeight.Bold, color = Color(0xFF00880D))
                Text("Jarak tempuh sejak ganti oli: ${String.format(Locale.US, "%.1f", odoSejakOli)} km")
                Text(
                    "Sisa jarak sebelum ganti oli: ${String.format(Locale.US, "%.1f", sisaOli)} km",
                    fontWeight = FontWeight.Bold,
                    color = if (sisaOli < 200) Color(0xFFD90429) else Color(0xFF1B4332)
                )
                OutlinedTextField(
                    value = batasGantiOli,
                    onValueChange = { onBatasOliChange(it.filter { c -> c.isDigit() }) },
                    label = { Text("Interval Ganti Oli (KM)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedButton(onClick = onResetOli, modifier = Modifier.fillMaxWidth()) {
                    Text("Reset Odometer (Sudah Ganti Oli)")
                }
            }
        }
    }
}

fun loadTransaksi(prefs: android.content.SharedPreferences): List<Transaksi> {
    val raw = prefs.getString("transaksi_json", "[]") ?: "[]"
    val list = mutableListOf<Transaksi>()
    try {
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            list.add(
                Transaksi(
                    id = obj.getString("id"),
                    tipe = obj.getString("tipe"),
                    judul = obj.getString("judul"),
                    nominal = obj.getLong("nominal"),
                    jarakKm = obj.optDouble("jarakKm", 0.0),
                    waktu = obj.getString("waktu")
                )
            )
        }
    } catch (_: Exception) {}
    return list
}

suspend fun cariTempatAutocomplete(query: String, biasLat: Double, biasLon: Double): List<PlaceSuggestion> = withContext(Dispatchers.IO) {
    val results = mutableListOf<PlaceSuggestion>()
    try {
        val encoded = URLEncoder.encode(query, "UTF-8")
        // Photon API diprioritaskan di sekitar posisi GPS saat ini (Kalimantan)
        val url = URL("https://photon.komoot.io/api/?q=$encoded&lat=$biasLat&lon=$biasLon&limit=5")
        val conn = url.openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", "MijekTrackerApp/2.0")
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        if (conn.responseCode == 200) {
            val text = conn.inputStream.bufferedReader().readText()
            val features = JSONObject(text).getJSONArray("features")
            for (i in 0 until features.length()) {
                val f = features.getJSONObject(i)
                val coords = f.getJSONObject("geometry").getJSONArray("coordinates")
                val lon = coords.getDouble(0)
                val lat = coords.getDouble(1)
                val props = f.getJSONObject("properties")
                val country = props.optString("countrycode", "")
                if (country.isNotEmpty() && !country.equals("ID", ignoreCase = true)) continue

                val name = props.optString("name", "").ifBlank { props.optString("street", query) }
                val city = listOfNotNull(
                    props.optString("street", "").takeIf { it.isNotBlank() && it != name },
                    props.optString("district", "").takeIf { it.isNotBlank() },
                    props.optString("city", "").takeIf { it.isNotBlank() },
                    props.optString("state", "").takeIf { it.isNotBlank() }
                ).joinToString(", ")
                results.add(PlaceSuggestion(name, city, lat, lon))
            }
        }
    } catch (_: Exception) {}

    if (results.isEmpty()) {
        try {
            val encoded = URLEncoder.encode("$query, Kalimantan, Indonesia", "UTF-8")
            val url = URL("https://nominatim.openstreetmap.org/search?q=$encoded&format=json&limit=4&countrycodes=id")
            val conn = url.openConnection() as HttpURLConnection
            conn.setRequestProperty("User-Agent", "MijekTrackerApp/2.0")
            conn.connectTimeout = 8000
            conn.readTimeout = 8000
            val text = conn.inputStream.bufferedReader().readText()
            val arr = JSONArray(text)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val display = obj.getString("display_name")
                val parts = display.split(",")
                results.add(
                    PlaceSuggestion(
                        name = parts.firstOrNull()?.trim() ?: query,
                        detail = parts.drop(1).take(3).joinToString(", ").trim(),
                        lat = obj.getDouble("lat"),
                        lon = obj.getDouble("lon")
                    )
                )
            }
        } catch (_: Exception) {}
    }
    results
}

suspend fun hitungRuteLengkap(lat1: Double, lon1: Double, lat2: Double, lon2: Double): RouteResult = withContext(Dispatchers.IO) {
    val servers = listOf(
        "https://router.project-osrm.org/route/v1/driving/$lon1,$lat1;$lon2,$lat2?overview=full&geometries=geojson",
        "https://routing.openstreetmap.de/routed-car/route/v1/driving/$lon1,$lat1;$lon2,$lat2?overview=full&geometries=geojson"
    )
    for (endpoint in servers) {
        try {
            val url = URL(endpoint)
            val conn = url.openConnection() as HttpURLConnection
            conn.setRequestProperty("User-Agent", "MijekTrackerApp/2.0")
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            if (conn.responseCode == 200) {
                val text = conn.inputStream.bufferedReader().readText()
                val root = JSONObject(text)
                val routes = root.getJSONArray("routes")
                if (routes.length() > 0) {
                    val r0 = routes.getJSONObject(0)
                    val meters = r0.getDouble("distance")
                    val seconds = r0.getDouble("duration")
                    val coordsArr = r0.getJSONObject("geometry").getJSONArray("coordinates")
                    val pts = mutableListOf<GeoPoint>()
                    for (i in 0 until coordsArr.length()) {
                        val pair = coordsArr.getJSONArray(i)
                        pts.add(GeoPoint(pair.getDouble(1), pair.getDouble(0)))
                    }
                    return@withContext RouteResult(
                        distanceKm = meters / 1000.0,
                        durationMin = (seconds / 60.0).roundToInt(),
                        points = pts,
                        isFallback = false
                    )
                }
            }
        } catch (_: Exception) {}
    }

    val r = 6371.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2).pow(2.0) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2.0)
    val straightKm = 2 * r * asin(sqrt(a))
    val estRoadKm = straightKm * 1.32
    val estMin = ((estRoadKm / 45.0) * 60.0).roundToInt()
    RouteResult(estRoadKm, estMin, listOf(GeoPoint(lat1, lon1), GeoPoint(lat2, lon2)), true)
}
