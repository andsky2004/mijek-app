package com.mijek.tracker

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.roundToLong

data class Transaksi(
    val id: String,
    val tipe: String, // "MASUK" atau "KELUAR"
    val judul: String,
    val nominal: Long,
    val jarakKm: Double,
    val waktu: String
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

fun formatRupiahNumber(value: Long): String {
    return NumberFormat.getNumberInstance(Locale("in", "ID")).format(value)
}

fun formatRp(value: Long): String {
    return "Rp${formatRupiahNumber(value)}"
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val greenPrimary = Color(0xFF00880D)
            val greenDark = Color(0xFF005C08)
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = greenPrimary,
                    secondary = greenDark,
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
    val scope = rememberCoroutineScope()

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
                        Text("Midin Ojek • Tanpa Potongan Pajak", fontSize = 11.sp, color = Color(0xFFD8F3DC))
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
                    icon = { Icon(Icons.Default.Navigation, contentDescription = null) },
                    label = { Text("Cek Tarif") }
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

    var jarakManual by remember { mutableStateOf("") }
    var hasilJarakKm by remember { mutableStateOf<Double?>(null) }
    var hargaNego by remember { mutableStateOf("") }
    var isPP by remember { mutableStateOf(false) }
    var loadingMsg by remember { mutableStateOf<String?>(null) }

    @SuppressLint("MissingPermission")
    fun ambilGpsSekarang() {
        loadingMsg = "Mencari titik GPS..."
        fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
            .addOnSuccessListener { loc ->
                if (loc != null) {
                    jemputLat = loc.latitude
                    jemputLon = loc.longitude
                    jemputText = "Posisi GPS (${String.format("%.4f", loc.latitude)}, ${String.format("%.4f", loc.longitude)})"
                    loadingMsg = null
                } else {
                    loadingMsg = null
                    Toast.makeText(context, "GPS belum dapat sinyal, pastikan Lokasi aktif", Toast.LENGTH_SHORT).show()
                }
            }
            .addOnFailureListener {
                loadingMsg = null
                Toast.makeText(context, "Gagal ambil GPS", Toast.LENGTH_SHORT).show()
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

    val tarifPerKm = ratePerKmStr.filter { it.isDigit() }.toLongOrNull() ?: 3500L
    val jarakEfektif = (hasilJarakKm ?: 0.0) * (if (isPP) 2.0 else 1.0)
    val estimasiHarga = ((jarakEfektif * tarifPerKm) / 1000.0).roundToLong() * 1000L

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("1. Atur Tarif per KM", fontWeight = FontWeight.Bold, color = Color(0xFF00880D))
                    OutlinedTextField(
                        value = ratePerKmStr,
                        onValueChange = { onRateChange(it.filter { c -> c.isDigit() }) },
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
                                onClick = { onRateChange(valStr) },
                                label = { Text(label, fontSize = 12.sp) }
                            )
                        }
                    }
                }
            }
        }

        item {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), shape = RoundedCornerShape(14.dp)) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("2. Posisi Jemput & Tujuan", fontWeight = FontWeight.Bold, color = Color(0xFF00880D))

                    OutlinedTextField(
                        value = jemputText,
                        onValueChange = {
                            jemputText = it
                            jemputLat = null
                            jemputLon = null
                        },
                        label = { Text("Titik Jemput (atau klik GPS)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Button(
                        onClick = {
                            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                            if (granted) ambilGpsSekarang()
                            else permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1B4332)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Pakai Posisi Saya Sekarang (GPS)")
                    }

                    OutlinedTextField(
                        value = tujuanText,
                        onValueChange = {
                            tujuanText = it
                            tujuanLat = null
                            tujuanLon = null
                        },
                        label = { Text("Tujuan (Contoh: Kasongan / Bandarmasih)") },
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
                                loadingMsg = "Menghitung rute jalan..."
                                val startCoord = if (jemputLat != null && jemputLon != null) {
                                    Pair(jemputLat!!, jemputLon!!)
                                } else {
                                    geocodeAlamat(jemputText)
                                }
                                val endCoord = geocodeAlamat(tujuanText)
                                if (startCoord == null || endCoord == null) {
                                    loadingMsg = null
                                    Toast.makeText(context, "Lokasi tidak ketemu, coba tambah nama kota/kabupaten", Toast.LENGTH_LONG).show()
                                    return@launch
                                }
                                jemputLat = startCoord.first
                                jemputLon = startCoord.second
                                tujuanLat = endCoord.first
                                tujuanLon = endCoord.second

                                val km = hitungJarakOsrm(startCoord.first, startCoord.second, endCoord.first, endCoord.second)
                                loadingMsg = null
                                if (km != null) {
                                    hasilJarakKm = km
                                    jarakManual = String.format(Locale.US, "%.1f", km)
                                    val calc = (((km * (if (isPP) 2.0 else 1.0)) * tarifPerKm) / 1000.0).roundToLong() * 1000L
                                    hargaNego = calc.toString()
                                } else {
                                    Toast.makeText(context, "Gagal tarik rute jalan, cek internet", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Search, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Hitung Jarak & Harga Otomatis")
                    }

                    if (loadingMsg != null) {
                        Text(loadingMsg!!, color = Color(0xFF00880D), fontSize = 13.sp)
                    }

                    HorizontalDivider()
                    Text("Atau input jarak manual (km):", fontSize = 12.sp, color = Color.Gray)
                    OutlinedTextField(
                        value = jarakManual,
                        onValueChange = {
                            jarakManual = it
                            val d = it.replace(",", ".").toDoubleOrNull()
                            hasilJarakKm = d
                            if (d != null) {
                                val calc = (((d * (if (isPP) 2.0 else 1.0)) * tarifPerKm) / 1000.0).roundToLong() * 1000L
                                hargaNego = calc.toString()
                            }
                        },
                        label = { Text("Jarak (KM)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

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

        if (hasilJarakKm != null && hasilJarakKm!! > 0.0) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFE8F5E9)),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Hasil Estimasi Tarif Mijek", fontWeight = FontWeight.Bold, color = Color(0xFF1B4332))
                        Text(
                            "Jarak Rute: ${String.format(Locale.US, "%.1f", jarakEfektif)} km ${if (isPP) "(PP)" else "(Sekali Jalan)"}",
                            fontSize = 15.sp
                        )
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
                Button(
                    onClick = { showDialogMasuk = true },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("+ Order Manual")
                }
                OutlinedButton(
                    onClick = { showDialogKeluar = true },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("- Bensin / Makan")
                }
            }
        }

        item {
            Text("Riwayat Transaksi", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }

        if (transaksiList.isEmpty()) {
            item {
                Text("Belum ada catatan order atau pengeluaran.", color = Color.Gray, fontSize = 14.sp)
            }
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
                        OutlinedTextField(
                            value = ketLain,
                            onValueChange = { ketLain = it },
                            label = { Text("Keterangan") },
                            singleLine = true
                        )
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
            dismissButton = {
                TextButton(onClick = { showDialogKeluar = false }) { Text("Batal") }
            }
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
                    OutlinedTextField(
                        value = ket,
                        onValueChange = { ket = it },
                        label = { Text("Tujuan / Keterangan") },
                        singleLine = true
                    )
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
            dismissButton = {
                TextButton(onClick = { showDialogMasuk = false }) { Text("Batal") }
            }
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

suspend fun geocodeAlamat(query: String): Pair<Double, Double>? = withContext(Dispatchers.IO) {
    try {
        val encoded = URLEncoder.encode("$query, Indonesia", "UTF-8")
        val url = URL("https://nominatim.openstreetmap.org/search?q=$encoded&format=json&limit=1")
        val conn = url.openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", "MijekTrackerApp/1.0")
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        val text = conn.inputStream.bufferedReader().readText()
        val arr = JSONArray(text)
        if (arr.length() > 0) {
            val obj = arr.getJSONObject(0)
            Pair(obj.getDouble("lat"), obj.getDouble("lon"))
        } else null
    } catch (_: Exception) {
        null
    }
}

suspend fun hitungJarakOsrm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double? = withContext(Dispatchers.IO) {
    try {
        val url = URL("https://router.project-osrm.org/route/v1/driving/$lon1,$lat1;$lon2,$lat2?overview=false")
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        val text = conn.inputStream.bufferedReader().readText()
        val root = JSONObject(text)
        val routes = root.getJSONArray("routes")
        if (routes.length() > 0) {
            val meters = routes.getJSONObject(0).getDouble("distance")
            meters / 1000.0
        } else null
    } catch (_: Exception) {
        null
    }
}
