@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.laksakanda.collector

import android.app.Activity
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.hardware.Camera
import android.net.Uri
import android.os.Bundle
import android.os.Build
import java.security.MessageDigest
import android.provider.Settings
import android.view.ViewGroup
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.core.content.ContextCompat
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.common.api.ApiException
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Calendar
import java.util.Locale
import java.util.UUID
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import androidx.compose.animation.core.FastOutSlowInEasing
import android.util.Base64
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

private val DarkTop = Color(0xFF00180F)
private val DeepGreen = Color(0xFF012719)
private val Forest = Color(0xFF053B27)
private val MainGreen = Color(0xFF006A3C)
private val ButtonGreen = Color(0xFF00A86B)
private val Gold = Color(0xFFD6B15A)
private val SoftGold = Color(0xFFE8D598)
private const val FIXED_EMAIL_WEBHOOK_URL = "https://script.google.com/macros/s/AKfycbzqTX_RzEZ5Yoyly87GRBNL8dOJasxQuha9N2UADmF8zYjkYPI6cGzLDckM_hGFO3NC/exec"
private val Cream = Color(0xFFFFF7E8)
private val Paper = Color(0xFFF5F1E7)
private val TextDark = Color(0xFF0A3024)
private val Muted = Color(0xFF6F685D)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { CollectorApp() }
    }
}

enum class Screen {
    Activation, Welcome, Home, Records, Reports, About,
    AdminLogin, AdminDashboard, CustomerRegister, CustomerEdit,
    FactorySettings, RouteQrLogin, RouteManagement, DeviceSettings, Backup, CollectorSettings, PendingPrints
}


private const val ACTIVATION_SECRET = "LK_WEIGHING_SOLUTIONS_2026_DEVICE_LOCK_V75"

fun sha256Hex(value: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    return bytes.joinToString("") { "%02x".format(it) }.uppercase(Locale.US)
}

fun groupCode(value: String, groupSize: Int = 4, groups: Int = 4): String {
    val cleaned = value.filter { it.isLetterOrDigit() }.uppercase(Locale.US)
    val needed = groupSize * groups
    val padded = cleaned.padEnd(needed, '0').take(needed)
    return padded.chunked(groupSize).joinToString("-")
}

fun appDeviceCode(context: Context): String {
    val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "UNKNOWN_DEVICE"
    val raw = "${androidId}|${Build.MANUFACTURER}|${Build.MODEL}|LK_COLLECTOR"
    return "LK-" + groupCode(sha256Hex(raw), groupSize = 4, groups = 3)
}

fun activationKeyForDeviceCode(deviceCode: String): String {
    val normalized = deviceCode.trim().uppercase(Locale.US)
    return groupCode(sha256Hex("$normalized|$ACTIVATION_SECRET"), groupSize = 4, groups = 4)
}


fun isAdminMode(settings: FactorySettings): Boolean = settings.appMode.equals("Admin", ignoreCase = true)
fun isCollectorMode(settings: FactorySettings): Boolean = !isAdminMode(settings)

fun enqueueCollectorSync(context: Context) {
    val req = OneTimeWorkRequestBuilder<CollectorSyncWorker>()
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .build()
    WorkManager.getInstance(context).enqueue(req)
}

fun scheduleCollectorPeriodicSync(context: Context) {
    val req = PeriodicWorkRequestBuilder<CollectorSyncWorker>(15, TimeUnit.MINUTES)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .build()
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        "collector_auto_sync",
        ExistingPeriodicWorkPolicy.UPDATE,
        req
    )
}

data class Customer(
    val customerNo: String,
    val name: String,
    val phone: String,
    val route: String,
    val address: String,
    val lastCollection: String = ""
)

data class CollectionRecord(
    val id: String,
    val customerNo: String,
    val customerName: String,
    val route: String,
    val leafType: String,
    val grossKg: Double,
    val deductionKg: Double,
    val netKg: Double,
    val remarks: String,
    val date: String,
    val time: String,
    val syncStatus: String = "Pending",
    val source: String = "MANUAL",
    val waterDeductionKg: Double = 0.0,
    val bagDeductionKg: Double = 0.0,
    val factoryId: String = "laksakanda",
    val routeNumber: String = "",
    val routeName: String = "",
    val collectorName: String = "",
    val itemMode: String = "ගෝනි",
    val bagCount: Int = 0,
    val boxCount: Int = 0,
    val boxDeductionKg: Double = 0.0
)

data class PendingPrint(
    val id: String,
    val receiptText: String,
    val customerNo: String,
    val customerName: String,
    val date: String,
    val time: String
)

data class FactorySettings(
    val name: String = "Vinds Tea Factory",
    val address: String = "Laksakanda, Galle.",
    val phone: String = "091 223 4456",
    val email: String = "info@vindstea.com",
    val logoUri: String = "",
    val emailWebhookUrl: String = FIXED_EMAIL_WEBHOOK_URL,
    val appMode: String = "Collector"
)

data class RouteItem(val id: String, val name: String, val collector: String = "")

data class CollectorInfo(
    val name: String = "Collector 01",
    val route: String = "R001 - Laksakanda",
    val factoryId: String = "laksakanda",
    val routeNumber: String = "R001",
    val routeName: String = "Laksakanda",
    val collectorName: String = "Collector 01"
)

data class DeviceSettingsState(
    val scaleName: String = "Not selected",
    val scaleAddress: String = "",
    val printerName: String = "Not selected",
    val printerAddress: String = "",
    val scaleConnected: Boolean = false,
    val printerConnected: Boolean = false,
    val lastScaleKg: Double = 0.0,
    val scaleMode: String = "SPP"
)

class LocalStore(context: Context) {
    private val prefs = context.getSharedPreferences("collector_store_v16", Context.MODE_PRIVATE)

    fun isActivated(context: Context): Boolean {
        val savedKey = prefs.getString("activation_key", "") ?: ""
        val savedDevice = prefs.getString("activation_device", "") ?: ""
        val currentDevice = appDeviceCode(context)
        return prefs.getBoolean("activated", false) &&
            savedDevice == currentDevice &&
            savedKey == activationKeyForDeviceCode(currentDevice)
    }

    fun saveActivation(context: Context, key: String): Boolean {
        val currentDevice = appDeviceCode(context)
        val ok = key.trim().uppercase(Locale.US) == activationKeyForDeviceCode(currentDevice)
        if (ok) {
            prefs.edit()
                .putBoolean("activated", true)
                .putString("activation_device", currentDevice)
                .putString("activation_key", key.trim().uppercase(Locale.US))
                .apply()
        }
        return ok
    }


    fun customers(): List<Customer> {
        val raw = prefs.getString("customers", null)
        if (raw == null) {
            return emptyList()
        }
        val arr = JSONArray(raw)
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            Customer(o.getString("customerNo"), o.optString("name"), normalizePhone(o.optString("phone")), o.optString("route"), normalizeAddress(o.optString("address")), o.optString("lastCollection"))
        }
    }

    fun saveCustomers(list: List<Customer>) {
        val arr = JSONArray()
        list.forEach { c ->
            arr.put(JSONObject().apply {
                put("customerNo", c.customerNo); put("name", c.name); put("phone", c.phone); put("route", c.route); put("address", c.address); put("lastCollection", c.lastCollection)
            })
        }
        prefs.edit().putString("customers", arr.toString()).apply()
    }

    fun records(): List<CollectionRecord> {
        val raw = prefs.getString("records", "[]") ?: "[]"
        val arr = JSONArray(raw)
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            CollectionRecord(
                o.getString("id"), o.optString("customerNo"), o.optString("customerName"), o.optString("route"),
                o.optString("leafType", "Normal"), o.optDouble("grossKg", 0.0), o.optDouble("deductionKg", 0.0),
                o.optDouble("netKg", 0.0), o.optString("remarks"), o.optString("date"), o.optString("time"),
                o.optString("syncStatus", "Pending"), o.optString("source", "MANUAL"),
                o.optDouble("waterDeductionKg", 0.0), o.optDouble("bagDeductionKg", 0.0),
                o.optString("factoryId", "laksakanda"), o.optString("routeNumber", routeNumberFromRoute(o.optString("route"))),
                o.optString("routeName", routeNameFromRoute(o.optString("route"))), o.optString("collectorName"),
                o.optString("itemMode", "ගෝනි"), o.optInt("bagCount", 0), o.optInt("boxCount", 0), o.optDouble("boxDeductionKg", 0.0)
            )
        }
    }

    fun saveRecords(list: List<CollectionRecord>) {
        val arr = JSONArray()
        list.forEach { r ->
            arr.put(JSONObject().apply {
                put("id", r.id); put("customerNo", r.customerNo); put("customerName", r.customerName); put("route", r.route)
                put("leafType", r.leafType); put("grossKg", r.grossKg); put("deductionKg", r.deductionKg); put("waterDeductionKg", r.waterDeductionKg); put("bagDeductionKg", r.bagDeductionKg); put("netKg", r.netKg)
                put("factoryId", r.factoryId); put("routeNumber", r.routeNumber); put("routeName", r.routeName); put("collectorName", r.collectorName)
                put("itemMode", r.itemMode); put("bagCount", r.bagCount); put("boxCount", r.boxCount); put("boxDeductionKg", r.boxDeductionKg)
                put("remarks", r.remarks); put("date", r.date); put("time", r.time); put("syncStatus", r.syncStatus); put("source", r.source)
            })
        }
        prefs.edit().putString("records", arr.toString()).apply()
    }

    fun settings(): FactorySettings {
        val raw = prefs.getString("settings", null) ?: return FactorySettings()
        val o = JSONObject(raw)
        return FactorySettings(
            o.optString("name", "Vinds Tea Factory"),
            o.optString("address", "Laksakanda, Galle."),
            o.optString("phone", "091 223 4456"),
            o.optString("email", "info@vindstea.com"),
            o.optString("logoUri", ""),
            o.optString("emailWebhookUrl", FIXED_EMAIL_WEBHOOK_URL).ifBlank { FIXED_EMAIL_WEBHOOK_URL },
            o.optString("appMode", "Collector")
        )
    }

    fun saveSettings(s: FactorySettings) {
        prefs.edit().putString("settings", JSONObject().apply {
            put("name", s.name)
            put("address", s.address)
            put("phone", s.phone)
            put("email", s.email)
            put("logoUri", s.logoUri)
            put("emailWebhookUrl", s.emailWebhookUrl)
            put("appMode", s.appMode)
        }.toString()).apply()
    }

    fun routes(): List<RouteItem> {
        val raw = prefs.getString("routes", null)
        if (raw == null) {
            return emptyList()
        }
        val arr = JSONArray(raw)
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            RouteItem(o.getString("id"), o.optString("name"), o.optString("collector"))
        }
    }

    fun saveRoutes(list: List<RouteItem>) {
        val arr = JSONArray()
        list.forEach { r -> arr.put(JSONObject().apply { put("id", r.id); put("name", r.name); put("collector", r.collector) }) }
        prefs.edit().putString("routes", arr.toString()).apply()
    }

    fun collectorInfo(): CollectorInfo {
        val raw = prefs.getString("collectorInfo", null) ?: return CollectorInfo()
        val o = JSONObject(raw)
        val route = o.optString("route", "R001 - Laksakanda")
        val routeNo = o.optString("routeNumber", routeNumberFromRoute(route))
        val routeNm = o.optString("routeName", routeNameFromRoute(route))
        val collectorNm = o.optString("collectorName", o.optString("name", "Collector 01"))
        return CollectorInfo(
            name = o.optString("name", collectorNm),
            route = o.optString("route", routeDisplayLabel(routeNo, routeNm)),
            factoryId = o.optString("factoryId", "laksakanda"),
            routeNumber = routeNo,
            routeName = routeNm,
            collectorName = collectorNm
        )
    }

    fun saveCollectorInfo(c: CollectorInfo) {
        prefs.edit().putString("collectorInfo", JSONObject().apply {
            put("name", c.name)
            put("route", c.route)
            put("factoryId", c.factoryId)
            put("routeNumber", c.routeNumber)
            put("routeName", c.routeName)
            put("collectorName", c.collectorName)
        }.toString()).apply()
    }

    fun shouldShowRouteLoginOnStart(): Boolean {
        val active = prefs.getBoolean("routeSessionActive", false)
        val hasCollection = prefs.getBoolean("routeSessionHasCollection", false)
        return !active || !hasCollection
    }

    fun startRouteSession() {
        prefs.edit()
            .putBoolean("routeSessionActive", true)
            .putBoolean("routeSessionHasCollection", false)
            .putString("routeSessionStartedAt", today() + " " + nowTime())
            .apply()
    }

    fun markRouteSessionHasCollection() {
        prefs.edit()
            .putBoolean("routeSessionActive", true)
            .putBoolean("routeSessionHasCollection", true)
            .putString("routeSessionLastCollectionAt", today() + " " + nowTime())
            .apply()
    }

    fun finishRouteSession() {
        prefs.edit()
            .putBoolean("routeSessionActive", false)
            .putBoolean("routeSessionHasCollection", false)
            .putString("routeSessionFinishedAt", today() + " " + nowTime())
            .apply()
    }



    fun allRecords(): List<CollectionRecord> {
        val raw = prefs.getString("allRecords", null) ?: return emptyList()
        val arr = JSONArray(raw)
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            CollectionRecord(
                o.getString("id"), o.optString("customerNo"), o.optString("customerName"), o.optString("route"),
                o.optString("leafType", "Normal"), o.optDouble("grossKg", 0.0), o.optDouble("deductionKg", 0.0),
                o.optDouble("netKg", 0.0), o.optString("remarks"), o.optString("date"), o.optString("time"),
                o.optString("syncStatus", "Pending"), o.optString("source", "MANUAL"),
                o.optDouble("waterDeductionKg", 0.0), o.optDouble("bagDeductionKg", 0.0),
                o.optString("factoryId", "laksakanda"), o.optString("routeNumber", routeNumberFromRoute(o.optString("route"))),
                o.optString("routeName", routeNameFromRoute(o.optString("route"))), o.optString("collectorName"),
                o.optString("itemMode", "ගෝනි"), o.optInt("bagCount", 0), o.optInt("boxCount", 0), o.optDouble("boxDeductionKg", 0.0)
            )
        }
    }

    fun saveAllRecords(list: List<CollectionRecord>) {
        val arr = JSONArray()
        list.forEach { r ->
            arr.put(JSONObject().apply {
                put("id", r.id); put("customerNo", r.customerNo); put("customerName", r.customerName); put("route", r.route)
                put("leafType", r.leafType); put("grossKg", r.grossKg); put("deductionKg", r.deductionKg); put("waterDeductionKg", r.waterDeductionKg); put("bagDeductionKg", r.bagDeductionKg); put("netKg", r.netKg)
                put("factoryId", r.factoryId); put("routeNumber", r.routeNumber); put("routeName", r.routeName); put("collectorName", r.collectorName)
                put("itemMode", r.itemMode); put("bagCount", r.bagCount); put("boxCount", r.boxCount); put("boxDeductionKg", r.boxDeductionKg)
                put("remarks", r.remarks); put("date", r.date); put("time", r.time); put("syncStatus", r.syncStatus); put("source", r.source)
            })
        }
        prefs.edit().putString("allRecords", arr.toString()).apply()
    }

    fun pendingPrints(): List<PendingPrint> {
        val raw = prefs.getString("pendingPrints", "[]") ?: "[]"
        val arr = JSONArray(raw)
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            PendingPrint(
                o.getString("id"),
                o.optString("receiptText"),
                o.optString("customerNo"),
                o.optString("customerName"),
                o.optString("date"),
                o.optString("time")
            )
        }
    }

    fun savePendingPrints(list: List<PendingPrint>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.id); put("receiptText", p.receiptText); put("customerNo", p.customerNo)
                put("customerName", p.customerName); put("date", p.date); put("time", p.time)
            })
        }
        prefs.edit().putString("pendingPrints", arr.toString()).apply()
    }

    fun lastEveningFinishReminderDate(): String = prefs.getString("lastEveningFinishReminderDate", "") ?: ""
    fun markEveningFinishReminder(date: String = today()) { prefs.edit().putString("lastEveningFinishReminderDate", date).apply() }
    fun lastAutoDayFinishDate(): String = prefs.getString("lastAutoDayFinishDate", "") ?: ""
    fun markAutoDayFinish(date: String) { prefs.edit().putString("lastAutoDayFinishDate", date).apply() }
    fun lastManualDayFinishDate(): String = prefs.getString("lastManualDayFinishDate", "") ?: ""
    fun markManualDayFinish(date: String) { prefs.edit().putString("lastManualDayFinishDate", date).apply() }

    fun deviceSettings(): DeviceSettingsState {
        val raw = prefs.getString("devices", null) ?: return DeviceSettingsState()
        val o = JSONObject(raw)
        return DeviceSettingsState(
            scaleName = o.optString("scaleName", "Not selected"),
            scaleAddress = o.optString("scaleAddress", ""),
            printerName = o.optString("printerName", "Not selected"),
            printerAddress = o.optString("printerAddress", ""),
            scaleConnected = o.optBoolean("scaleConnected", false),
            printerConnected = o.optBoolean("printerConnected", false),
            lastScaleKg = o.optDouble("lastScaleKg", 0.0),
            scaleMode = o.optString("scaleMode", "SPP")
        )
    }

    fun saveDeviceSettings(d: DeviceSettingsState) {
        prefs.edit().putString("devices", JSONObject().apply {
            put("scaleName", d.scaleName); put("scaleAddress", d.scaleAddress); put("printerName", d.printerName); put("printerAddress", d.printerAddress)
            put("scaleConnected", d.scaleConnected); put("printerConnected", d.printerConnected); put("lastScaleKg", d.lastScaleKg); put("scaleMode", d.scaleMode)
        }.toString()).apply()
    }
}

@Composable
fun CollectorApp() {
    val context = LocalContext.current
    val store = remember(context) { LocalStore(context) }
    val scope = rememberCoroutineScope()
    val syncManager = remember(context) { FirestoreSyncManager(context) }
    val backupExporter = remember(context) { BackupExporter(context) }
    val driveBackup = remember(context) { BackupDriveManager(context) }
    val driveApi = remember(context) { GoogleDriveApiManager(context) }
    val btManager = remember { BluetoothScalePrinterManager() }
    val blePrinter = remember(context) { BlePrinterManager(context) }

    var activated by remember { mutableStateOf(store.isActivated(context)) }
    var screen by remember { mutableStateOf(if (activated) Screen.Welcome else Screen.Activation) }
    var adminUnlocked by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf(store.settings()) }
    var customers by remember { mutableStateOf(store.customers()) }
    var records by remember { mutableStateOf(store.records()) }
    var allRecords by remember { mutableStateOf(store.allRecords().ifEmpty { store.records() }) }
    var pendingPrints by remember { mutableStateOf(store.pendingPrints()) }
    var driveStatus by remember { mutableStateOf(driveApi.status()) }
    var firebaseOnline by remember { mutableStateOf(false) }
    var syncPopup by remember { mutableStateOf<String?>(null) }
    var appNotice by remember { mutableStateOf<String?>(null) }
    var routes by remember { mutableStateOf(store.routes()) }
    var devices by remember { mutableStateOf(store.deviceSettings()) }
    var collectorInfo by remember { mutableStateOf(store.collectorInfo().let { it.copy(factoryId = normalizeFactoryId(it.factoryId)) }) }
    var editingCustomer by remember { mutableStateOf<Customer?>(null) }
    var prefillCustomerNo by remember { mutableStateOf("") }
    var finishDialog by remember { mutableStateOf(false) }
    var dayFinishSuccessClose by remember { mutableStateOf(false) }

    fun adminScreens() = listOf(Screen.AdminDashboard, Screen.CustomerRegister, Screen.CustomerEdit, Screen.FactorySettings, Screen.DeviceSettings, Screen.Backup, Screen.CollectorSettings, Screen.PendingPrints)
    fun open(target: Screen) {
        if (target !in adminScreens()) adminUnlocked = false
        screen = if (target in adminScreens() && !adminUnlocked) Screen.AdminLogin else target
    }
    fun goBack() {
        screen = when (screen) {
            Screen.CustomerEdit, Screen.CustomerRegister, Screen.FactorySettings, Screen.DeviceSettings, Screen.Backup, Screen.CollectorSettings, Screen.AdminDashboard -> Screen.Home
            Screen.AdminLogin -> Screen.Home
            else -> Screen.Home
        }
        if (screen !in adminScreens()) adminUnlocked = false
    }

    fun notice(msg: String) { appNotice = msg }

    suspend fun checkFirebaseOnlineNow(): Boolean {
        return isInternetAvailable(context) && syncManager.checkConnection()
    }

    fun routeDayRecordsFor(date: String): List<CollectionRecord> {
        val rNo = normalizeRouteNumber(collectorInfo.routeNumber.ifBlank { routeNumberFromRoute(collectorInfo.route) })
        val label = routeDisplayLabel(collectorInfo)
        return allRecords.filter { rec ->
            rec.date == date && (rNo.isBlank() || normalizeRouteNumber(rec.routeNumber.ifBlank { routeNumberFromRoute(rec.route) }) == rNo || rec.route == label)
        }.distinctBy { it.id }.sortedWith(compareBy<CollectionRecord> { it.date }.thenBy { it.time })
    }

    fun performDayFinish(finishDate: String = today(), auto: Boolean = false) {
        val routeLabel = routeDisplayLabel(collectorInfo)
        val dayRecords = routeDayRecordsFor(finishDate).ifEmpty { records.filter { it.date == finishDate } }
        if (dayRecords.isEmpty()) {
            if (!auto) Toast.makeText(context, "Day Finish records නැහැ. Email send නොවුණා.", Toast.LENGTH_LONG).show()
            finishDialog = false
            return
        }
        driveBackup.saveExcelReport(settings, routeLabel, dayRecords, "day_finish_${finishDate.replace("-", "")}")
        driveBackup.savePcJsonReport(settings, routeLabel, dayRecords, finishDate.replace("-", ""))
        driveBackup.backupAll(settings, customers, routes, collectorInfo, allRecords, pendingPrints)
        enqueueCollectorSync(context)
        scope.launch {
            val pendingDayRecords = dayRecords.filter { it.syncStatus != "Synced" }
            var directSyncOk = true
            if (pendingDayRecords.isNotEmpty()) {
                for (pendingRecord in pendingDayRecords) {
                    val ok = try { syncManager.syncRecord(pendingRecord) } catch (_: Exception) { false }
                    if (ok) {
                        records = records.map { if (it.id == pendingRecord.id) it.copy(syncStatus = "Synced") else it }
                        allRecords = allRecords.map { if (it.id == pendingRecord.id) it.copy(syncStatus = "Synced") else it }
                    } else {
                        directSyncOk = false
                    }
                }
                store.saveRecords(records)
                store.saveAllRecords(allRecords)
            }
            try { syncManager.queueDailyEmailReport(settings, dayRecords, routeLabel) } catch (_: Exception) {}
            val emailResult = sendDayFinishWebhookDebug(settings, dayRecords, routeLabel)
            val emailOk = emailResult.startsWith("OK:")
            if (isAdminMode(settings)) {
                val driveOk = try { driveApi.uploadAll(settings, customers, routes, collectorInfo, allRecords, pendingPrints, routeLabel, dayRecords) } catch (_: Exception) { false }
                driveStatus = driveApi.status()
                syncPopup = when {
                    emailOk && driveOk -> "Day Finish email sent + Drive uploaded"
                    emailOk -> "Day Finish email sent"
                    else -> emailResult
                }
            } else {
                syncPopup = if (emailOk && directSyncOk) "Collector Day Finish email sent + Firebase synced" else if (emailOk) "Collector Day Finish email sent. Firebase pending sync queued." else "Collector Day Finish saved. Email issue: $emailResult"
            }
            Toast.makeText(context, syncPopup ?: if (auto) "Auto Day Finish completed" else "Day Finish completed", Toast.LENGTH_LONG).show()
            if (emailOk && directSyncOk) {
                delay(700)
                dayFinishSuccessClose = true
            } else if (!directSyncOk) {
                enqueueCollectorSync(context)
                notice("Email යැවුණා. Firebase pending sync internet ආවම/ඇප් එක open කළාම නැවත sync වේ.")
            }
        }
        store.finishRouteSession()
        if (auto) store.markAutoDayFinish(finishDate) else store.markManualDayFinish(finishDate)
        records = records.filterNot { it.date == finishDate }
        store.saveRecords(records)
        finishDialog = false
        Toast.makeText(context, if (auto) "දවස ස්වයංක්‍රීයව අවසන් විය" else "Day finished. Auto email started.", Toast.LENGTH_LONG).show()
    }

    fun runAutoBackup() {
        if (isAdminMode(settings)) {
            val localOk = driveBackup.backupAll(settings, customers, routes, collectorInfo, allRecords, pendingPrints)
            scope.launch {
                val driveOk = driveApi.uploadAll(settings, customers, routes, collectorInfo, allRecords, pendingPrints, routeDisplayLabel(collectorInfo), allRecords.filter { it.date == today() && (it.routeNumber == collectorInfo.routeNumber || it.route == routeDisplayLabel(collectorInfo)) })
                driveStatus = driveApi.status()
                if (driveOk) syncPopup = "All data synced to Google Drive: ${driveStatus.syncedCount}"
                else if (!localOk) notice("Offline backup pending. Sign in/select backup folder.")
            }
        } else {
            enqueueCollectorSync(context)
            notice("Collector Mode: local save OK. Firebase auto sync queued.")
        }
    }

    LaunchedEffect(activated) {
        if (activated) scheduleCollectorPeriodicSync(context)
        if (activated && screen == Screen.Welcome) {
            delay(1850)
            screen = if (store.shouldShowRouteLoginOnStart()) Screen.RouteQrLogin else Screen.Home
        }
        var lastCleanupMs = 0L
        while (true) {
            firebaseOnline = checkFirebaseOnlineNow()
            val nowMs = System.currentTimeMillis()
            if (firebaseOnline && nowMs - lastCleanupMs > 6 * 60 * 60 * 1000L) {
                try { syncManager.cleanupOldRouteData(retentionDays = 7) } catch (_: Exception) {}
                lastCleanupMs = nowMs
            }
            if (activated && firebaseOnline && records.isNotEmpty()) {
                val dateToFinish = records.map { it.date }.filter { it.isNotBlank() }.minOrNull() ?: ""
                if (dateToFinish.isNotBlank() && dateToFinish != today() && store.lastAutoDayFinishDate() != dateToFinish) {
                    performDayFinish(dateToFinish, auto = true)
                }
            }
            delay(10000)
        }
    }


    LaunchedEffect(allRecords, customers, routes, collectorInfo, pendingPrints, settings) {
        while (true) {
            delay(30000)

            val hadPendingRecords = allRecords.any { it.syncStatus != "Synced" }
            val hadPendingDrive = driveStatus.pendingUpload || driveStatus.pendingCount > 0
            val shouldTrySync = hadPendingRecords || hadPendingDrive || pendingPrints.isNotEmpty()

            if (shouldTrySync) {
                var changed = false
                var workingRecords = allRecords

                workingRecords.filter { it.syncStatus != "Synced" }.forEach { pendingRecord ->
                    val ok = syncManager.syncRecord(pendingRecord)
                    if (ok) {
                        workingRecords = workingRecords.map { if (it.id == pendingRecord.id) it.copy(syncStatus = "Synced") else it }
                        changed = true
                    }
                }

                if (changed) {
                    allRecords = workingRecords
                    store.saveAllRecords(workingRecords)
                    records = records.map { current ->
                        workingRecords.firstOrNull { it.id == current.id } ?: current
                    }
                    store.saveRecords(records)
                    firebaseOnline = true
                } else {
                    firebaseOnline = checkFirebaseOnlineNow()
                }

                if (isAdminMode(settings)) {
                    val localOk = driveBackup.backupAll(settings, customers, routes, collectorInfo, allRecords, pendingPrints)
                    val driveOk = driveApi.uploadAll(settings, customers, routes, collectorInfo, allRecords, pendingPrints, routeDisplayLabel(collectorInfo), allRecords.filter { it.date == today() && (it.routeNumber == collectorInfo.routeNumber || it.route == routeDisplayLabel(collectorInfo)) })
                    driveStatus = driveApi.status()

                    if ((changed || hadPendingDrive) && driveOk) {
                        syncPopup = "Pending data synced"
                    } else if (!localOk && driveStatus.pendingUpload) {
                        notice("Drive sync pending. Internet/sign-in needed.")
                    }
                } else {
                    enqueueCollectorSync(context)
                    if (changed) syncPopup = "Collector data synced to Firebase"
                }
            } else {
                firebaseOnline = checkFirebaseOnlineNow()
                driveStatus = driveApi.status()
            }
        }
    }

    BackHandler { goBack() }

    Scaffold(
        bottomBar = { if (screen != Screen.Activation && screen != Screen.RouteQrLogin && screen != Screen.Welcome) BottomBar(screen) { open(it) } },
        containerColor = Paper
    ) { inner ->
        val pagePadding = if (screen == Screen.Activation || screen == Screen.RouteQrLogin || screen == Screen.Welcome) PaddingValues(0.dp) else inner
        Box(Modifier.fillMaxSize().padding(pagePadding).imePadding().background(Paper)) {
            when (screen) {
                Screen.Activation -> ActivationScreen(settings, store, onActivated = {
                    activated = true
                    screen = Screen.Welcome
                })
                Screen.Welcome -> WelcomeScreen(settings)
                Screen.Home -> HomeScreen(
                    settings = settings,
                    customers = customers,
                    records = records,
                    allRecords = allRecords,
                    driveStatus = driveStatus,
                    firebaseOnline = firebaseOnline,
                    devices = devices,
                    collectorInfo = collectorInfo,
                    prefillCustomerNo = prefillCustomerNo,
                    onPrefillConsumed = { prefillCustomerNo = "" },
                    onAddCustomer = { editingCustomer = null; screen = Screen.CustomerEdit },
                    pendingPrints = pendingPrints,
                    onPendingPrint = { p ->
                        scope.launch {
                            var printed = if (devices.printerAddress.isNotBlank()) try { blePrinter.printWithLogo(devices.printerAddress, p.receiptText, settings.logoUri) } catch (_: Exception) { false } else false
                            if (!printed && devices.printerAddress.isNotBlank()) {
                                val printer = try { btManager.pairedDevices().find { it.address == devices.printerAddress } } catch (_: Exception) { null }
                                if (printer != null) printed = btManager.printPlain57mm(printer, p.receiptText)
                            }
                            if (printed) {
                                pendingPrints = pendingPrints.filterNot { it.id == p.id }
                                store.savePendingPrints(pendingPrints)
                            }
                            Toast.makeText(context, if (printed) "Pending receipt printed" else "Print failed. Pending list එකෙන් ඉවත් නොවුණි.", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onPendingDelete = { p ->
                        pendingPrints = pendingPrints.filterNot { it.id == p.id }
                        store.savePendingPrints(pendingPrints)
                    },
                    onPendingDeleteAll = {
                        pendingPrints = emptyList()
                        store.savePendingPrints(pendingPrints)
                    },
                    onFinishCollection = { rec ->
                        store.markRouteSessionHasCollection()
                        records = listOf(rec) + records
                        store.saveRecords(records)
                        allRecords = listOf(rec) + allRecords
                        store.saveAllRecords(allRecords)
                        runAutoBackup()
                        scope.launch {
                            if (devices.printerAddress.isNotBlank()) {
                                var printed = try { blePrinter.printWithLogo(devices.printerAddress, makeReceipt57mm(settings, rec), settings.logoUri) } catch (_: Exception) { false }
                                if (!printed) {
                                    val printer = try { btManager.pairedDevices().find { it.address == devices.printerAddress } } catch (_: Exception) { null }
                                    if (printer != null) printed = btManager.printPlain57mm(printer, makeReceipt57mm(settings, rec))
                                }
                                if (!printed) {
                                    val pending = PendingPrint(rec.id, makeReceipt57mm(settings, rec), rec.customerNo, rec.customerName, rec.date, rec.time)
                                    pendingPrints = listOf(pending) + pendingPrints.filterNot { it.id == pending.id }
                                    store.savePendingPrints(pendingPrints)
                                    runAutoBackup()
                                }
                                Toast.makeText(context, if (printed) "Receipt printed" else "Receipt pending. දවස අවසන් button එකට උඩ red pending button බලන්න.", Toast.LENGTH_SHORT).show()
                            }
                        }
                        scope.launch {
                            val ok = syncManager.syncRecord(rec)
                            if (ok) {
                                records = records.map { if (it.id == rec.id) it.copy(syncStatus = "Synced") else it }
                                allRecords = allRecords.map { if (it.id == rec.id) it.copy(syncStatus = "Synced") else it }
                                store.saveRecords(records)
                                store.saveAllRecords(allRecords)
                                Toast.makeText(context, "Data saved + Firebase synced", Toast.LENGTH_SHORT).show()
                            } else {
                                enqueueCollectorSync(context)
                                Toast.makeText(context, "Saved offline. WorkManager sync later.", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onFinishDay = { finishDialog = true }
                )
                Screen.Records -> RecordsScreen(records, onBack = { goBack() })
                Screen.Reports -> ReportsScreen(settings, allRecords, routes, collectorInfo, backupExporter, driveBackup, onBack = { goBack() })
                Screen.About -> AboutScreen(settings)
                Screen.AdminLogin -> AdminLoginScreen(onBack = { goBack() }) { adminUnlocked = true; screen = Screen.AdminDashboard }
                Screen.AdminDashboard -> AdminDashboardScreen(onBack = { goBack() }, pendingCount = pendingPrints.size, onPending = { screen = Screen.PendingPrints }, onCustomers = { screen = Screen.CustomerRegister }, onSettings = { screen = Screen.FactorySettings }, onDevices = { screen = Screen.DeviceSettings }, onBackup = { screen = Screen.Backup }, onCollector = { screen = Screen.CollectorSettings })

                Screen.PendingPrints -> PendingPrintsScreen(
                    pendingPrints,
                    onBack = { screen = Screen.AdminDashboard },
                    onPrint = { p ->
                        scope.launch {
                            var printed = false
                            if (devices.printerAddress.isNotBlank()) {
                                printed = try { blePrinter.printWithLogo(devices.printerAddress, p.receiptText, settings.logoUri) } catch (_: Exception) { false }
                                if (!printed) {
                                    val printer = try { btManager.pairedDevices().find { it.address == devices.printerAddress } } catch (_: Exception) { null }
                                    if (printer != null) printed = btManager.printPlain57mm(printer, p.receiptText)
                                }
                            }
                            if (printed) {
                                pendingPrints = pendingPrints.filterNot { it.id == p.id }
                                store.savePendingPrints(pendingPrints)
                            }
                            Toast.makeText(context, if (printed) "Pending receipt printed" else "Print failed", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onDelete = { p ->
                        pendingPrints = pendingPrints.filterNot { it.id == p.id }
                        store.savePendingPrints(pendingPrints)
                    },
                    onDeleteAll = {
                        pendingPrints = emptyList()
                        store.savePendingPrints(pendingPrints)
                    }
                )
                Screen.CustomerRegister -> CustomerRegisterScreen(
                    customers = customers,
                    collectorInfo = collectorInfo,
                    onBack = { screen = Screen.AdminDashboard },
                    onAdd = { editingCustomer = null; screen = Screen.CustomerEdit },
                    onEdit = { editingCustomer = it; screen = Screen.CustomerEdit },
                    onDelete = { c ->
                        customers = customers.filterNot { customerUniqueKey(it) == customerUniqueKey(c) }
                        store.saveCustomers(customers)
                        runAutoBackup()
                        scope.launch { syncManager.deleteCustomer(c) }
                        Toast.makeText(context, "Customer deleted", Toast.LENGTH_SHORT).show()
                    },
                    onImport = { imported ->
                        if (imported.isNotEmpty()) {
                            val importKeys = imported.map { customerUniqueKey(it) }.toSet()
                            customers = (imported + customers.filterNot { customerUniqueKey(it) in importKeys })
                                .sortedWith(compareBy<Customer> { customerRouteNumber(it).toIntOrNull() ?: Int.MAX_VALUE }.thenBy { it.customerNo.toIntOrNull() ?: Int.MAX_VALUE })
                            store.saveCustomers(customers)
                            runAutoBackup()
                            scope.launch {
                                imported.forEach { syncManager.syncCustomer(it) }
                            }
                            Toast.makeText(context, "${imported.size} customers imported", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(context, "No valid customer rows found", Toast.LENGTH_LONG).show()
                        }
                    }
                )
                Screen.CustomerEdit -> CustomerEditScreen(editingCustomer, routes, collectorInfo, onBack = { screen = Screen.CustomerRegister }, onSave = { c ->
                    if (c.customerNo.isBlank()) {
                        val nextIndex = (customers.mapNotNull { Regex("^NEW(\\d+)$", RegexOption.IGNORE_CASE).find(it.customerNo.trim())?.groupValues?.getOrNull(1)?.toIntOrNull() }.maxOrNull() ?: 0) + 1
                        val tempNo = "NEW$nextIndex"
                        val tempCustomer = c.copy(customerNo = tempNo, route = c.route.ifBlank { routeDisplayLabel(collectorInfo) })
                        customers = listOf(tempCustomer) + customers.filterNot { customerUniqueKey(it) == customerUniqueKey(tempCustomer) }
                        store.saveCustomers(customers)
                        runAutoBackup()
                        scope.launch {
                            val ok = syncManager.queueNewCustomerRequest(tempCustomer, collectorInfo)
                            Toast.makeText(context, if (ok) "New customer request Owner App එකට යැව්වා: $tempNo" else "New customer request pending/offline: $tempNo", Toast.LENGTH_LONG).show()
                        }
                        prefillCustomerNo = tempNo
                        screen = Screen.Home
                    } else {
                        val oldKey = editingCustomer?.let { customerUniqueKey(it) }
                        val newKey = customerUniqueKey(c)
                        customers = if (editingCustomer != null) {
                            listOf(c) + customers.filterNot { customerUniqueKey(it) == oldKey || customerUniqueKey(it) == newKey }
                        } else if (customers.any { customerUniqueKey(it) == newKey }) {
                            customers.map { if (customerUniqueKey(it) == newKey) c else it }
                        } else listOf(c) + customers
                        store.saveCustomers(customers)
                        runAutoBackup()
                        scope.launch { syncManager.syncCustomer(c) }
                        Toast.makeText(context, "Customer saved", Toast.LENGTH_SHORT).show()
                        screen = Screen.CustomerRegister
                    }
                }, onDelete = { c ->
                    customers = customers.filterNot { customerUniqueKey(it) == customerUniqueKey(c) }
                    store.saveCustomers(customers)
                    runAutoBackup()
                    scope.launch { syncManager.deleteCustomer(c) }
                    Toast.makeText(context, "Customer deleted", Toast.LENGTH_SHORT).show()
                    screen = Screen.CustomerRegister
                })
                Screen.FactorySettings -> FactorySettingsScreen(settings, onBack = { screen = Screen.AdminDashboard }) { settings = it; store.saveSettings(it); runAutoBackup(); Toast.makeText(context, "Factory settings saved", Toast.LENGTH_SHORT).show() }
                Screen.RouteQrLogin -> RouteQrLoginScreen(settings, collectorInfo, onBack = { screen = Screen.Home }) { info ->
                    collectorInfo = info.copy(factoryId = normalizeFactoryId(info.factoryId))
                    store.saveCollectorInfo(collectorInfo)
                    store.startRouteSession()
                    runAutoBackup()
                    scope.launch {
                        val downloaded = syncManager.downloadCustomersForRoute(collectorInfo.factoryId, collectorInfo.routeNumber)
                        if (downloaded.isNotEmpty()) {
                            val keys = downloaded.map { customerUniqueKey(it) }.toSet()
                            customers = (downloaded + customers.filterNot { customerUniqueKey(it) in keys })
                                .sortedWith(compareBy<Customer> { customerRouteNumber(it).toIntOrNull() ?: Int.MAX_VALUE }.thenBy { it.customerNo.toIntOrNull() ?: Int.MAX_VALUE })
                            store.saveCustomers(customers)
                            Toast.makeText(context, "Route customers downloaded: ${downloaded.size}", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(context, "Route QR login saved. Firebase customer list not found/offline.", Toast.LENGTH_LONG).show()
                        }
                    }
                    screen = Screen.Home
                    Toast.makeText(context, "Route QR login saved", Toast.LENGTH_LONG).show()
                }
                Screen.RouteManagement -> RouteQrLoginScreen(settings, collectorInfo, onBack = { screen = Screen.Home }) { info ->
                    collectorInfo = info.copy(factoryId = normalizeFactoryId(info.factoryId))
                    store.saveCollectorInfo(collectorInfo)
                    store.startRouteSession()
                    runAutoBackup()
                    scope.launch {
                        val downloaded = syncManager.downloadCustomersForRoute(collectorInfo.factoryId, collectorInfo.routeNumber)
                        if (downloaded.isNotEmpty()) {
                            val keys = downloaded.map { customerUniqueKey(it) }.toSet()
                            customers = (downloaded + customers.filterNot { customerUniqueKey(it) in keys })
                                .sortedWith(compareBy<Customer> { customerRouteNumber(it).toIntOrNull() ?: Int.MAX_VALUE }.thenBy { it.customerNo.toIntOrNull() ?: Int.MAX_VALUE })
                            store.saveCustomers(customers)
                            Toast.makeText(context, "Route customers downloaded: ${downloaded.size}", Toast.LENGTH_LONG).show()
                        }
                    }
                    screen = Screen.Home
                }
                Screen.DeviceSettings -> DeviceSettingsScreen(devices, onBack = { screen = Screen.AdminDashboard }) { devices = it; store.saveDeviceSettings(it) }
                Screen.Backup -> BackupScreen(settings, customers, routes, collectorInfo, allRecords, pendingPrints, backupExporter, driveBackup, driveApi, onStatus = { driveStatus = it }, onBack = { screen = Screen.AdminDashboard })
                Screen.CollectorSettings -> CollectorSettingsScreen(collectorInfo, routes, onBack = { screen = Screen.AdminDashboard }) { collectorInfo = it.copy(factoryId = normalizeFactoryId(it.factoryId)); store.saveCollectorInfo(collectorInfo); runAutoBackup() }
            }

            appNotice?.let { msg ->
                Box(Modifier.fillMaxSize().padding(bottom = 92.dp, start = 18.dp, end = 18.dp), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth()
                            .shadow(14.dp, RoundedCornerShape(18.dp))
                            .clip(RoundedCornerShape(18.dp))
                            .background(Brush.verticalGradient(listOf(Color(0xFF00351F), Color(0xFF001F12))))
                            .border(1.dp, Gold.copy(alpha = 0.65f), RoundedCornerShape(18.dp))
                            .padding(14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(msg, color = Color.White, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    }
                }
                LaunchedEffect(msg) {
                    delay(2800)
                    appNotice = null
                }
            }

            syncPopup?.let { msg ->
                Box(Modifier.fillMaxSize().padding(bottom = 92.dp, start = 18.dp, end = 18.dp), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier.fillMaxWidth()
                            .shadow(14.dp, RoundedCornerShape(18.dp))
                            .clip(RoundedCornerShape(18.dp))
                            .background(Brush.verticalGradient(listOf(Color(0xFF007A43), Color(0xFF00351F))))
                            .border(1.dp, Gold.copy(alpha = 0.7f), RoundedCornerShape(18.dp))
                            .padding(14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("✅ $msg", color = Color.White, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    }
                }
                LaunchedEffect(msg) {
                    delay(3500)
                    syncPopup = null
                }
            }

            if (dayFinishSuccessClose) {
                AlertDialog(
                    onDismissRequest = {},
                    shape = RoundedCornerShape(30.dp),
                    containerColor = Color(0xFF002B1B),
                    tonalElevation = 14.dp,
                    icon = {
                        Box(
                            Modifier.size(82.dp).clip(CircleShape)
                                .background(Brush.verticalGradient(listOf(Color(0xFF00A86B), Color(0xFF004D2D))))
                                .border(3.dp, Gold, CircleShape),
                            contentAlignment = Alignment.Center
                        ) { Text("✓", color = Color.White, fontSize = 42.sp, fontWeight = FontWeight.ExtraBold) }
                    },
                    title = { Text("දවස සාර්ථකයි", color = Gold, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
                    text = {
                        Text(
                            "අද දවසේ වැඩ සාර්ථකව අවසන් වුණා.\nඔබට සුභ දවසක්!\n\nඇප් එක තත්පර කිහිපයකින් auto close වේ.",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    },
                    confirmButton = {}
                )
                LaunchedEffect(Unit) {
                    delay(3600)
                    val activity = context as? Activity
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) activity?.finishAndRemoveTask() else activity?.finishAffinity()
                }
            }

            if (finishDialog) {
                AlertDialog(
                    onDismissRequest = { finishDialog = false },
                    shape = RoundedCornerShape(28.dp),
                    containerColor = DeepGreen,
                    tonalElevation = 10.dp,
                    icon = { LogoPreview(settings.logoUri, Modifier.size(76.dp)) },
                    title = {
                        Text("Day Finish", color = Gold, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    },
                    text = {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(22.dp))
                                .background(Color(0xFF00351F))
                                .border(1.dp, Gold, RoundedCornerShape(22.dp))
                                .padding(14.dp)
                        ) {
                            Text(
                                "ඔබගේ අද දවසේ කිරුම් සියල්ලම සාර්ථකව සිදු උනාද?\n\nOK කළාම අද records clear වෙයි. Firebase/backup/report data නොමැකේ.",
                                color = Color.White,
                                textAlign = TextAlign.Center,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    },
                    confirmButton = {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Box(
                                Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF8B1E1E)).clickable { finishDialog = false },
                                contentAlignment = Alignment.Center
                            ) { Text("CANCEL", color = Color.White, fontWeight = FontWeight.Bold) }
                            Spacer(Modifier.width(12.dp))
                            Box(
                                Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(16.dp)).background(Brush.verticalGradient(listOf(Color(0xFF00A86B), Color(0xFF006A3C)))).border(1.dp, Gold.copy(alpha = 0.6f), RoundedCornerShape(16.dp)).clickable {
                                    performDayFinish(today(), auto = false)
                                },
                                contentAlignment = Alignment.Center
                            ) { Text("OK", color = Color.White, fontWeight = FontWeight.ExtraBold) }
                        }
                    },
                    dismissButton = {}
                )
            }
        }
    }
}



@Composable
fun ActivationScreen(settings: FactorySettings, store: LocalStore, onActivated: () -> Unit) {
    val context = LocalContext.current
    val deviceCode = remember { appDeviceCode(context) }
    var key by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }

    fun copyText(text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Device Code", text))
        Toast.makeText(context, "Device Code copy වුණා", Toast.LENGTH_SHORT).show()
    }

    PremiumDarkBackground {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(22.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item {
                Image(
                    painterResource(R.drawable.vinds_logo_transparent),
                    null,
                    modifier = Modifier.size(136.dp),
                    contentScale = ContentScale.Fit
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    "Activation Required",
                    color = Color.White,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 25.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    settings.name.ifBlank { "Laksakanda Tea Factory" },
                    color = SoftGold,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(18.dp))
            }

            item {
                PremiumCard {
                    Text(
                        "මෙම app එක unlock කිරීමට Device Code එක LK Weighing Solutions වෙත යවන්න.",
                        color = TextDark,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(14.dp))
                    Text("Device Code", color = MainGreen, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xFFEAF7EF))
                            .border(1.dp, Gold, RoundedCornerShape(18.dp))
                            .padding(14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(deviceCode, color = TextDark, fontWeight = FontWeight.Black, fontSize = 21.sp, textAlign = TextAlign.Center)
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlineGoldButton("COPY DEVICE CODE", Modifier.fillMaxWidth()) { copyText(deviceCode) }

                    Spacer(Modifier.height(18.dp))
                    PremiumField(
                        value = key,
                        onValueChange = { key = it.uppercase(Locale.US).filter { ch -> ch.isLetterOrDigit() || ch == '-' } },
                        label = "Activation Key",
                        keyboardType = KeyboardType.Text
                    )
                    Spacer(Modifier.height(12.dp))
                    GreenButton("ACTIVATE", Modifier.fillMaxWidth()) {
                        if (store.saveActivation(context, key)) {
                            Toast.makeText(context, "App Activated", Toast.LENGTH_LONG).show()
                            onActivated()
                        } else {
                            message = "Activation Key වැරදියි. Device Code එකට අදාල key එක දාන්න."
                        }
                    }

                    if (message.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Text(message, color = Color(0xFFB00020), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Phone: 0717008553\nEmail: tllankaweb@gmail.com",
                        color = Muted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
fun WelcomeScreen(settings: FactorySettings) {
    val transition = rememberInfiniteTransition(label = "welcome_clean_animation")
    val titleAlpha by transition.animateFloat(
        initialValue = 0.72f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1450, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "title_soft_fade"
    )
    val underlineWidth by transition.animateFloat(
        initialValue = 0.42f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "gold_underline"
    )

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xFF00180F),
                        Color(0xFF003B25),
                        Color(0xFF006633),
                        Color(0xFF002014)
                    )
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp)
        ) {
            Image(
                painterResource(R.drawable.vinds_logo_transparent),
                null,
                modifier = Modifier.size(178.dp),
                contentScale = ContentScale.Fit
            )

            Spacer(Modifier.height(28.dp))

            Text(
                settings.name.ifBlank { "Laksakanda Tea Factory" },
                color = Color.White.copy(alpha = titleAlpha),
                fontWeight = FontWeight.Black,
                fontSize = 31.sp,
                textAlign = TextAlign.Center,
                lineHeight = 36.sp,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(10.dp))

            Box(
                Modifier
                    .fillMaxWidth(underlineWidth)
                    .height(3.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                Color.Transparent,
                                Gold.copy(alpha = 0.95f),
                                Color.Transparent
                            )
                        )
                    )
            )

            Spacer(Modifier.height(12.dp))

            Text(
                "Tea Leaf Collection System",
                color = Gold.copy(alpha = 0.92f),
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}



fun nextItemMode(mode: String): String = when (mode) {
    "ගෝනි" -> "පෙට්ටි"
    "පෙට්ටි" -> "ගෝනි/පෙට්ටි"
    else -> "ගෝනි"
}

fun itemModeCounts(mode: String): Pair<Int, Int> = when (mode) {
    "ගෝනි" -> 1 to 0
    "පෙට්ටි" -> 0 to 1
    else -> 1 to 1
}

fun itemDeductionLabel(mode: String): String = when (mode) {
    "පෙට්ටි" -> "පෙට්ටි බර"
    "ගෝනි/පෙට්ටි" -> "ගෝනි බර"
    else -> "ගෝනි බර"
}

fun itemCountText(mode: String, bagCount: Int, boxCount: Int): String = when (mode) {
    "ගෝනි" -> "ගෝනි ${if (bagCount > 0) bagCount.toString() else "-"}"
    "පෙට්ටි" -> "පෙට්ටි ${if (boxCount > 0) boxCount.toString() else "-"}"
    else -> "ගෝනි ${if (bagCount > 0) bagCount.toString() else "-"} | පෙට්ටි ${if (boxCount > 0) boxCount.toString() else "-"}"
}

fun formatKgShort(value: Double): String = if (value % 1.0 == 0.0) String.format(Locale.US, "%.0fkg", value) else String.format(Locale.US, "%.2fkg", value)

@Composable
fun ItemModeButton(mode: String, bagCount: Int, boxCount: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = when (mode) {
        "ගෝනි" -> listOf(Color(0xFF0BA84A), Color(0xFF006B2F))
        "පෙට්ටි" -> listOf(Color(0xFF1478FF), Color(0xFF063E95))
        else -> listOf(Color(0xFFFF9F1C), Color(0xFFC45A00))
    }
    Box(
        modifier
            .height(54.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Brush.verticalGradient(colors))
            .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(
            mode,
            color = Color.White,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 15.sp,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun PlusAddWeightButton(onClick: () -> Unit) {
    Box(
        Modifier
            .size(54.dp)
            .clip(CircleShape)
            .background(Brush.verticalGradient(listOf(Color(0xFFFFC857), Color(0xFFFF7A00))))
            .border(2.dp, Color.White.copy(alpha = 0.75f), CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text("+", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
fun HomeScreen(
    settings: FactorySettings,
    customers: List<Customer>,
    records: List<CollectionRecord>,
    allRecords: List<CollectionRecord>,
    driveStatus: DriveApiStatus,
    firebaseOnline: Boolean,
    devices: DeviceSettingsState,
    collectorInfo: CollectorInfo,
    prefillCustomerNo: String = "",
    onPrefillConsumed: () -> Unit = {},
    onAddCustomer: () -> Unit = {},
    pendingPrints: List<PendingPrint> = emptyList(),
    onPendingPrint: (PendingPrint) -> Unit = {},
    onPendingDelete: (PendingPrint) -> Unit = {},
    onPendingDeleteAll: () -> Unit = {},
    onFinishCollection: (CollectionRecord) -> Unit,
    onFinishDay: () -> Unit
) {
    val context = LocalContext.current
    var customerNo by remember { mutableStateOf("") }
    var grossText by remember { mutableStateOf("") }
    var grossPartsText by remember { mutableStateOf("") }
    var waterDeductionText by remember { mutableStateOf("") }
    var bagDeductionText by remember { mutableStateOf("") }
    var boxDeductionText by remember { mutableStateOf("") }
    var itemMode by remember { mutableStateOf("ගෝනි") }
    var leafType by remember { mutableStateOf("Normal") }
    var showPendingDialog by remember { mutableStateOf(false) }
    var showEveningReminder by remember { mutableStateOf(false) }
    var highlightFinish by remember { mutableStateOf(false) }
    var bagCount by remember { mutableStateOf(0) }
    var boxCount by remember { mutableStateOf(0) }
    var accumulatedGross by remember { mutableStateOf(0.0) }
    var keypadTarget by remember { mutableStateOf<String?>(null) }
    var noInternetDayFinishDialog by remember { mutableStateOf(false) }
    var pendingItemChoiceWeight by remember { mutableStateOf<Double?>(null) }

    LaunchedEffect(prefillCustomerNo) {
        if (prefillCustomerNo.isNotBlank()) {
            customerNo = prefillCustomerNo
            onPrefillConsumed()
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            val cal = Calendar.getInstance()
            val hour = cal.get(Calendar.HOUR_OF_DAY)
            if (hour >= 17 && records.isNotEmpty() && LocalStore(context).lastEveningFinishReminderDate() != today()) {
                showEveningReminder = true
                highlightFinish = true
                LocalStore(context).markEveningFinishReminder(today())
            }
            delay(60000)
        }
    }

    fun addGrossWeight(weight: Double, selectedItem: String? = null) {
        val add = when {
            itemMode == "ගෝනි/පෙට්ටි" && selectedItem == "පෙට්ටි" -> 0 to 1
            itemMode == "ගෝනි/පෙට්ටි" -> 1 to 0
            else -> itemModeCounts(itemMode)
        }
        accumulatedGross += weight
        bagCount += add.first
        boxCount += add.second
        grossPartsText = if (grossPartsText.isBlank()) formatKgShort(weight) else grossPartsText + "+" + formatKgShort(weight)
        grossText = ""
    }

    val activeRouteNo = normalizeRouteNumber(collectorInfo.routeNumber.ifBlank { routeNumberFromRoute(collectorInfo.route) })
    val activeCustomers = customers.filter { customerMatchesRoute(it, collectorInfo) }
    val customer = activeCustomers.find { normalizeCustomerNo(it.customerNo) == normalizeCustomerNo(customerNo) }
    val successfulCustomerCount = allRecords
        .filter { it.date == today() }
        .filter { normalizeRouteNumber(it.routeNumber.ifBlank { routeNumberFromRoute(it.route) }) == activeRouteNo || activeRouteNo.isBlank() }
        .map { it.customerNo }
        .filter { it.isNotBlank() }
        .distinct()
        .size
    val internetNow = isInternetAvailable(context)
    val firebaseOk = internetNow && firebaseOnline
    val pendingRecords = (allRecords + records).distinctBy { it.id }.count { it.syncStatus != "Synced" }
    val syncedRecords = allRecords.count { it.syncStatus == "Synced" }
    val driveOk = if (settings.appMode.equals("Collector", ignoreCase = true)) true else driveStatus.lastUpload.isNotBlank() && driveStatus.pendingCount == 0 && !driveStatus.pendingUpload
    val btManager = remember { BluetoothScalePrinterManager() }
    val blePrinter = remember(context) { BlePrinterManager(context) }
    var printerLive by remember { mutableStateOf(false) }
    var scaleLive by remember { mutableStateOf(false) }
    var liveScaleKg by remember { mutableStateOf(devices.lastScaleKg) }
    var bluetoothOn by remember { mutableStateOf(BluetoothAdapter.getDefaultAdapter()?.isEnabled == true) }
    LaunchedEffect(devices.scaleAddress, devices.printerAddress) {
        while (true) {
            bluetoothOn = BluetoothAdapter.getDefaultAdapter()?.isEnabled == true
            if (!bluetoothOn) {
                scaleLive = false
                printerLive = false
            } else {
                printerLive = if (devices.printerAddress.isNotBlank()) try { blePrinter.ping(devices.printerAddress) } catch (_: Exception) { false } else false
                if (devices.scaleAddress.isNotBlank()) {
                    var raw = if (devices.scaleMode == "BLU") {
                        try { blePrinter.readBleScaleOnce(devices.scaleAddress) } catch (_: Exception) { null }
                    } else {
                        null
                    }
                    if (raw == null) {
                        val device = try { btManager.pairedDevices().find { it.address == devices.scaleAddress } } catch (_: Exception) { null }
                        raw = if (device != null) try { btManager.readScaleStable(device, timeoutMs = 3500) } catch (_: Exception) { null } else null
                    }
                    val kg = raw?.let { btManager.extractKg(it) }
                    scaleLive = kg != null
                    if (kg != null) liveScaleKg = kg
                } else {
                    scaleLive = false
                }
            }
            delay(1200)
        }
    }
    val scaleConnected = bluetoothOn && scaleLive
    val gross = if (scaleConnected) liveScaleKg else (grossText.toDoubleOrNull() ?: 0.0)
    val waterDeduction = waterDeductionText.toDoubleOrNull() ?: 0.0
    val bagDeduction = bagDeductionText.toDoubleOrNull() ?: 0.0
    val boxDeduction = boxDeductionText.toDoubleOrNull() ?: 0.0
    val totalGross = if (scaleConnected) gross else if (accumulatedGross > 0.0) accumulatedGross else gross
    val recordGross = if (accumulatedGross > 0.0) accumulatedGross else gross
    val displayBagCount = bagCount
    val displayBoxCount = boxCount
    val deduction = waterDeduction + bagDeduction + boxDeduction
    val net = (recordGross - deduction).coerceAtLeast(0.0)

    Column(Modifier.fillMaxSize()) {
        MainHeader(settings.name, onAddCustomer)
        LazyColumn(
            Modifier.fillMaxSize().clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)).background(Paper),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ColorStatCard("Today", records.size.toString(), R.drawable.ic_list, Modifier.weight(1f))
                    ColorStatCard("Customers", "$successfulCustomerCount/${activeCustomers.size}", R.drawable.ic_people, Modifier.weight(1f))
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SyncStatusCard(successfulCustomerCount, firebaseOk, driveOk, pendingRecords, syncedRecords, settings.appMode, Modifier.weight(1f))
                    ColorStatCard("Mode", if (scaleConnected) "SCALE" else "MANUAL", R.drawable.ic_weight, Modifier.weight(1f))
                }
            }
            item { DeviceStatusBox(devices, scaleLive, printerLive) }
            item {
                FirebaseStatusNotice(firebaseOk, pendingRecords, syncedRecords, settings.appMode)
            }
            item {
                PremiumCard {
                    Text("සජීවී බර", color = Muted, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    Text(String.format(Locale.getDefault(), "%.2f kg", totalGross), color = MainGreen, fontWeight = FontWeight.ExtraBold, fontSize = 40.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WeightMiniBox("වතුර", if (waterDeductionText.isBlank()) "-" else String.format(Locale.getDefault(), "%.2f kg", waterDeduction), Modifier.weight(1f))
                        WeightMiniBox(itemMode, itemCountText(itemMode, displayBagCount, displayBoxCount), Modifier.weight(1f))
                        WeightMiniBox("ශුද්ධ", String.format(Locale.getDefault(), "%.2f kg", net), Modifier.weight(1f))
                    }
                    if (scaleConnected) {
                        Spacer(Modifier.height(10.dp))
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                PlusAddWeightButton {
                                    if (gross <= 0.0) {
                                        Toast.makeText(context, "බර 0 ට වැඩි විය යුතුයි", Toast.LENGTH_SHORT).show()
                                    } else if (itemMode == "ගෝනි/පෙට්ටි") {
                                        pendingItemChoiceWeight = gross
                                    } else {
                                        addGrossWeight(gross)
                                        Toast.makeText(context, "$itemMode එකතු වුණා", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                if (grossPartsText.isNotBlank()) {
                                    Spacer(Modifier.height(6.dp))
                                    Text(grossPartsText, color = Color(0xFFFF7A00), fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
                                }
                            }
                        }
                    }
                }
            }
            item {
                PremiumCard {
                    Text("Active Route: ${routeDisplayLabel(collectorInfo)}", color = MainGreen, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    Text("මෙම route එකේ customers පමණක් active වේ.", color = Muted, fontSize = 11.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    Spacer(Modifier.height(8.dp))
                    ClickField("පාරිභෝගික අංකය", if (customerNo.isBlank()) "Tap to enter" else customerNo) { keypadTarget = "customer" }
                    Spacer(Modifier.height(8.dp))
                    ItemModeButton(itemMode, displayBagCount, displayBoxCount, Modifier.fillMaxWidth()) {
                        itemMode = nextItemMode(itemMode)
                        if (accumulatedGross <= 0.0) {
                            bagCount = 0
                            boxCount = 0
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    LeafTypeButton(leafType, Modifier.fillMaxWidth()) { leafType = nextLeafType(leafType) }
                    if (customer != null) {
                        Spacer(Modifier.height(8.dp))
                        Text("නම: ${customer.name}", color = TextDark, fontWeight = FontWeight.Bold)
                        Text("දුරකථනය: ${customer.phone}", color = Muted, fontSize = 12.sp)
                        Text("ලිපිනය: ${customer.address}", color = Muted, fontSize = 12.sp)
                        Text("මාර්ගය: ${customer.route}", color = Muted, fontSize = 12.sp)
                    } else if (customerNo.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "මෙම QR route එකට Customer No $customerNo සොයාගැනීමට නොහැක.",
                            color = Color(0xFFB00020),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            "Active Route: ${routeDisplayLabel(collectorInfo)} | Active Customers: ${activeCustomers.size}",
                            color = Muted,
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
            item {
                PremiumCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        ClickField("බර", if (scaleConnected) String.format(Locale.getDefault(), "%.2f kg", gross) else if (grossPartsText.isNotBlank()) grossPartsText else if (grossText.isBlank()) "" else "$grossText kg", Modifier.weight(1f)) {
                            if (scaleConnected) Toast.makeText(context, "Scale connected. Manual typing disabled.", Toast.LENGTH_SHORT).show() else keypadTarget = "weight"
                        }
                        if (!scaleConnected) {
                            PlusAddWeightButton {
                                if (gross <= 0.0) {
                                    Toast.makeText(context, "බර 0 ට වැඩි විය යුතුයි", Toast.LENGTH_SHORT).show()
                                } else if (itemMode == "ගෝනි/පෙට්ටි") {
                                    pendingItemChoiceWeight = gross
                                } else {
                                    addGrossWeight(gross)
                                    Toast.makeText(context, "$itemMode එකතු වුණා", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ClickField("වතුර බර", if (waterDeductionText.isBlank()) "" else "$waterDeductionText kg", Modifier.weight(1f)) { keypadTarget = "water" }
                        ClickField(itemDeductionLabel(itemMode), if (bagDeductionText.isBlank()) "" else "$bagDeductionText kg", Modifier.weight(1f)) { keypadTarget = "bag" }
                    }
                    if (itemMode == "ගෝනි/පෙට්ටි") {
                        Spacer(Modifier.height(8.dp))
                        ClickField("පෙට්ටි බර", if (boxDeductionText.isBlank()) "" else "$boxDeductionText kg", Modifier.fillMaxWidth()) { keypadTarget = "box" }
                    }
                }
            }
            item {
                GreenButton("🧾   බර කිරලා අවසන්", Modifier.fillMaxWidth().height(76.dp)) {
                    if (customer == null) {
                        Toast.makeText(context, "මෙම route එකට අදාළ customer number එකක් ඇතුළත් කරන්න", Toast.LENGTH_SHORT).show()
                    } else if (recordGross <= 0.0) {
                        Toast.makeText(context, "බර 0 ට වැඩියෙන් තිබිය යුතුයි", Toast.LENGTH_SHORT).show()
                    } else {
                        val rec = CollectionRecord(
                            id = UUID.randomUUID().toString(),
                            customerNo = customer.customerNo,
                            customerName = customer.name,
                            route = routeDisplayLabel(collectorInfo),
                            leafType = leafType,
                            grossKg = recordGross,
                            deductionKg = deduction,
                            netKg = (recordGross - deduction).coerceAtLeast(0.0),
                            remarks = "",
                            waterDeductionKg = waterDeduction,
                            bagDeductionKg = bagDeduction,
                            itemMode = itemMode,
                            bagCount = if (bagCount == 0 && boxCount == 0) itemModeCounts(itemMode).first else bagCount,
                            boxCount = if (bagCount == 0 && boxCount == 0) itemModeCounts(itemMode).second else boxCount,
                            boxDeductionKg = boxDeduction,
                            factoryId = normalizeFactoryId(collectorInfo.factoryId),
                            routeNumber = collectorInfo.routeNumber,
                            routeName = collectorInfo.routeName,
                            collectorName = collectorInfo.collectorName.ifBlank { collectorInfo.name },
                            date = today(),
                            time = nowTime(),
                            syncStatus = "Pending",
                            source = if (scaleConnected) "SCALE" else "MANUAL"
                        )
                        onFinishCollection(rec)
                        customerNo = ""
                        grossText = ""
                        grossPartsText = ""
                        waterDeductionText = ""
                        bagDeductionText = ""
                        boxDeductionText = ""
                        accumulatedGross = 0.0
                        bagCount = 0
                        boxCount = 0
                        itemMode = "ගෝනි"
                        leafType = "Normal"
                    }
                }
            }
            if (pendingPrints.isNotEmpty()) {
                item {
                    Box(
                        Modifier.fillMaxWidth().height(54.dp).shadow(12.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
                            .background(Brush.verticalGradient(listOf(Color(0xFF8B0000), Color(0xFF3A0000))))
                            .border(1.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(16.dp)).clickable { showPendingDialog = true },
                        contentAlignment = Alignment.Center
                    ) { Text("⚠ Print නොවූ receipts (${pendingPrints.size})", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp) }
                }
            }
            item {
                val finishBorder = if (highlightFinish) Color(0xFFFFD700) else SoftGold
                Box(
                    Modifier.fillMaxWidth().height(if (highlightFinish) 66.dp else 58.dp).shadow(if (highlightFinish) 18.dp else 10.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
                        .background(Brush.verticalGradient(listOf(Color(0xFFB46B00), Color(0xFF6B3A00))))
                        .border(if (highlightFinish) 3.dp else 1.dp, finishBorder, RoundedCornerShape(16.dp)).clickable {
                            if (isInternetAvailable(context)) { highlightFinish = false; onFinishDay() } else noInternetDayFinishDialog = true
                        }, contentAlignment = Alignment.Center
                ) { Text("දවස අවසන්", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = if (highlightFinish) 20.sp else 18.sp) }
            }
        }
    }

    if (showEveningReminder) {
        AlertDialog(
            onDismissRequest = { showEveningReminder = false },
            shape = RoundedCornerShape(28.dp),
            containerColor = Color(0xFF00351F),
            title = { Text("දවස අවසන් මතක් කිරීම", color = Gold, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
            text = { Text("සවස 5යි. ඔබගේ අද වැඩ අවසන් නම් කරුණාකර ප්‍රධාන පිටුවේ ‘දවස අවසන්’ බටනය press කරන්න.", color = Color.White, textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold) },
            confirmButton = {
                Box(Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(16.dp)).background(Brush.verticalGradient(listOf(Color(0xFF00A86B), Color(0xFF006A3C)))).clickable { showEveningReminder = false }, contentAlignment = Alignment.Center) {
                    Text("OK", color = Color.White, fontWeight = FontWeight.ExtraBold)
                }
            }
        )
    }

    if (showPendingDialog) {
        PendingPrintHomeDialog(
            pending = pendingPrints,
            onClose = { showPendingDialog = false },
            onPrint = onPendingPrint,
            onDelete = onPendingDelete,
            onDeleteAll = onPendingDeleteAll
        )
    }

    if (noInternetDayFinishDialog) {
        AlertDialog(
            onDismissRequest = { noInternetDayFinishDialog = false },
            shape = RoundedCornerShape(28.dp),
            containerColor = Color(0xFF002014),
            tonalElevation = 12.dp,
            icon = {
                Box(
                    Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF8B1E1E))
                        .border(2.dp, Gold, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text("!", color = Color.White, fontWeight = FontWeight.Black, fontSize = 36.sp)
                }
            },
            title = {
                Text(
                    "Internet නැහැ",
                    color = Gold,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            text = {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Brush.verticalGradient(listOf(Color(0xFF00351F), Color(0xFF00180F))))
                        .border(1.dp, Gold.copy(alpha = 0.75f), RoundedCornerShape(22.dp))
                        .padding(16.dp)
                ) {
                    Text(
                        "දවස අවසන් කිරීම සඳහා Internet අවශ්‍යයි.\n\nInternet නැති නිසා අද දවසේ වැඩ finish කරන්න බැහැ. Internet ON කරලා නැවත උත්සාහ කරන්න.",
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Brush.verticalGradient(listOf(Color(0xFF007A43), Color(0xFF004D2F))))
                        .border(1.dp, Gold.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                        .clickable { noInternetDayFinishDialog = false },
                    contentAlignment = Alignment.Center
                ) {
                    Text("OK", color = Color.White, fontWeight = FontWeight.ExtraBold)
                }
            },
            dismissButton = {}
        )
    }

    pendingItemChoiceWeight?.let { weightForChoice ->
        AlertDialog(
            onDismissRequest = { pendingItemChoiceWeight = null },
            shape = RoundedCornerShape(26.dp),
            containerColor = Color(0xFF002014),
            title = {
                Text("මෙම බර කුමකටද?", color = Gold, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${formatKgShort(weightForChoice)}", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("Default: ගෝනි. පෙට්ටි නම් පෙට්ටි button එක press කරන්න.", color = Color.White.copy(alpha = 0.82f), textAlign = TextAlign.Center, fontSize = 12.sp)
                }
            },
            confirmButton = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier.weight(1f).height(54.dp).clip(RoundedCornerShape(16.dp))
                            .background(Brush.verticalGradient(listOf(Color(0xFF00A86B), Color(0xFF006A3C))))
                            .border(1.dp, Gold.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                            .clickable {
                                addGrossWeight(weightForChoice, "ගෝනි")
                                pendingItemChoiceWeight = null
                            },
                        contentAlignment = Alignment.Center
                    ) { Text("ගෝනි", color = Color.White, fontWeight = FontWeight.ExtraBold) }
                    Box(
                        Modifier.weight(1f).height(54.dp).clip(RoundedCornerShape(16.dp))
                            .background(Brush.verticalGradient(listOf(Color(0xFF3D9DFF), Color(0xFF075DAD))))
                            .border(1.dp, Gold.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                            .clickable {
                                addGrossWeight(weightForChoice, "පෙට්ටි")
                                pendingItemChoiceWeight = null
                            },
                        contentAlignment = Alignment.Center
                    ) { Text("පෙට්ටි", color = Color.White, fontWeight = FontWeight.ExtraBold) }
                }
            },
            dismissButton = {}
        )
    }

    if (keypadTarget != null) {
        val title = when (keypadTarget) {
            "customer" -> "පාරිභෝගික අංකය"
            "weight" -> "බර (kg)"
            "water" -> "වතුර බර (kg)"
            "bag" -> itemDeductionLabel(itemMode) + " (kg)"
            "box" -> "පෙට්ටි බර (kg)"
            else -> "Deduction (kg)"
        }
        val currentValue = when (keypadTarget) {
            "customer" -> customerNo
            "weight" -> grossText
            "water" -> waterDeductionText
            "bag" -> bagDeductionText
            "box" -> boxDeductionText
            else -> ""
        }
        NumberKeypadDialog(title = title, value = currentValue, allowDecimal = keypadTarget != "customer", onValueChange = { v ->
            when (keypadTarget) {
                "customer" -> customerNo = v.filter { it.isDigit() }
                "weight" -> grossText = v
                "water" -> waterDeductionText = v
                "bag" -> bagDeductionText = v
                "box" -> boxDeductionText = v
            }
        }, onEnter = {
            if (keypadTarget == "weight" && itemMode == "ගෝනි/පෙට්ටි" && grossText.toDoubleOrNull() != null && (grossText.toDoubleOrNull() ?: 0.0) > 0.0) {
                val w = grossText.toDoubleOrNull() ?: 0.0
                keypadTarget = null
                pendingItemChoiceWeight = w
            } else {
                keypadTarget = null
            }
        }, onClose = { keypadTarget = null })
    }
}

@Composable
fun MainHeader(factoryName: String, onAddCustomer: () -> Unit = {}) {
    Box(Modifier.fillMaxWidth().height(122.dp).background(Brush.verticalGradient(listOf(DarkTop, DeepGreen, Forest)))) {
        Row(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.vinds_logo_transparent), null, Modifier.size(88.dp), contentScale = ContentScale.Fit)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(factoryName, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 21.sp)
                Text("තේ දළු එකතු කිරීම", color = SoftGold, fontSize = 13.sp)
            }
            Box(
                Modifier.height(44.dp).clip(RoundedCornerShape(18.dp))
                    .background(Brush.verticalGradient(listOf(Color(0xFFFFC857), Color(0xFFFF7A00))))
                    .border(1.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(18.dp))
                    .clickable { onAddCustomer() }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("+ Customer", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
            }
        }
    }
}



@Composable
fun FirebaseStatusNotice(firebaseOk: Boolean, pendingRecords: Int, syncedRecords: Int, appMode: String) {
    val collectorMode = appMode.equals("Collector", ignoreCase = true)
    val pendingOffline = !firebaseOk && pendingRecords > 0
    val bg = when {
        firebaseOk -> Color(0xFFEAF7EF)
        pendingOffline -> Color(0xFFFFF2D8)
        else -> Color(0xFFFFEDED)
    }
    val border = when {
        firebaseOk -> MainGreen.copy(alpha = 0.75f)
        pendingOffline -> Color(0xFF8A5A13)
        else -> Color(0xFFB00020)
    }
    val textColor = when {
        firebaseOk -> MainGreen
        pendingOffline -> Color(0xFF8A5A13)
        else -> Color(0xFFB00020)
    }
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(18.dp))
            .padding(10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            if (firebaseOk) {
                if (pendingRecords > 0) "Firebase සම්බන්ධයි • Pending records: $pendingRecords • Auto sync ක්‍රියාත්මකයි"
                else "Firebase සම්බන්ධයි • Records synced: $syncedRecords"
            } else {
                if (pendingRecords > 0) "DB OFF • Pending records: $pendingRecords • Internet ආවම auto sync වේ"
                else if (collectorMode) "DB OFF • Data phone storage එකේ save වේ"
                else "DB OFF • Internet/Google sign-in/Firebase rules බලන්න"
            },
            color = textColor,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
fun SyncStatusCard(
    count: Int,
    firebaseOk: Boolean,
    driveOk: Boolean,
    pendingRecords: Int = 0,
    syncedRecords: Int = 0,
    appMode: String = "Collector",
    modifier: Modifier = Modifier
) {
val collectorMode = appMode.equals("Collector", ignoreCase = true)
    val pendingOffline = !firebaseOk && pendingRecords > 0
    val statusText = when {
        firebaseOk -> "Firebase ON"
        pendingOffline -> "Firebase OFF"
        else -> "Firebase OFF"
    }
    val valueText = if (pendingRecords > 0) "P:$pendingRecords" else if (syncedRecords > 0) "OK" else count.toString()
    val top = when {
        firebaseOk -> Color(0xFF00A86B)
        pendingOffline -> Color(0xFF9A6A22)
        else -> Color(0xFF8B1E1E)
    }
    val bottom = when {
        firebaseOk -> Color(0xFF006633)
        pendingOffline -> Color(0xFF5B3510)
        else -> Color(0xFF4A0D0D)
    }

    GlossyStatCard(
        label = "Firebase",
        value = valueText,
        icon = R.drawable.ic_cloud,
        topColor = top,
        bottomColor = bottom,
        modifier = modifier,
        extraContent = {
            Spacer(Modifier.height(3.dp))
            Text(
                statusText,
                color = Color.White,
                fontSize = 8.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TinyDot(firebaseOk)
                Spacer(Modifier.width(3.dp))
                Text("DB", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.ExtraBold)
                if (!collectorMode) {
                    Spacer(Modifier.width(8.dp))
                    TinyDot(driveOk)
                    Spacer(Modifier.width(3.dp))
                    Text("Drive", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
        }
    )
}

@Composable
fun TinyDot(ok: Boolean) {
    Box(
        Modifier
            .size(9.dp)
            .clip(CircleShape)
            .background(if (ok) Color(0xFF00F060) else Color(0xFFFF2E2E))
            .border(1.dp, Color.White.copy(alpha = 0.90f), CircleShape)
    )
}

@Composable
fun ColorStatCard(label: String, value: String, icon: Int, modifier: Modifier = Modifier) {
    val colors = when (label) {
        "Customers" -> Pair(Color(0xFF14B8A6), Color(0xFF006B70)) // teal / cyan green
        "Today" -> Pair(Color(0xFFFF7A36), Color(0xFFC83A06))     // orange
        "Mode" -> Pair(Color(0xFF53C7FF), Color(0xFF1478C8))      // light blue
        "Pending" -> Pair(Color(0xFF8E55E8), Color(0xFF4A1AA2))   // purple
        "Synced" -> Pair(Color(0xFF8E55E8), Color(0xFF4A1AA2))    // purple
        else -> Pair(Color(0xFF22C36E), Color(0xFF007C3D))
    }

    GlossyStatCard(
        label = label,
        value = value,
        icon = icon,
        topColor = colors.first,
        bottomColor = colors.second,
        modifier = modifier
    )
}

@Composable
fun GlossyStatCard(
    label: String,
    value: String,
    icon: Int,
    topColor: Color,
    bottomColor: Color,
    modifier: Modifier = Modifier,
    extraContent: @Composable ColumnScope.() -> Unit = {}
) {
    Box(
        modifier
            .height(92.dp)
            .shadow(14.dp, RoundedCornerShape(22.dp), ambientColor = Color(0x55000000), spotColor = Color(0x66000000))
            .clip(RoundedCornerShape(22.dp))
            .background(Brush.verticalGradient(listOf(topColor, bottomColor)))
            .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(22.dp))
    ) {
        Box(
            Modifier
                .matchParentSize()
                .clip(RoundedCornerShape(22.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = 0.30f),
                            Color.White.copy(alpha = 0.08f),
                            Color.Transparent
                        )
                    )
                )
        )

        Box(
            Modifier
                .size(128.dp)
                .align(Alignment.BottomEnd)
                .graphicsLayer {
                    translationX = 38f
                    translationY = 36f
                }
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.11f))
        )

        Box(
            Modifier
                .size(94.dp)
                .align(Alignment.TopEnd)
                .graphicsLayer {
                    translationX = 26f
                    translationY = -16f
                }
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.075f))
        )

        Box(
            Modifier
                .fillMaxWidth()
                .height(32.dp)
                .align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.16f))))
        )

        Icon(
            painterResource(icon),
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.92f),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 14.dp, top = 12.dp)
                .size(24.dp)
        )

        Column(
            Modifier
                .fillMaxSize()
                .padding(start = 44.dp, end = 10.dp, top = 14.dp, bottom = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                value,
                color = Color.White,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 25.sp,
                maxLines = 1,
                letterSpacing = 2.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(2.dp))
            Text(
                label.uppercase(),
                color = Color.White.copy(alpha = 0.94f),
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                letterSpacing = 2.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            extraContent()
        }
    }
}

@Composable
fun DeviceStatusBox(devices: DeviceSettingsState, scaleLive: Boolean, printerLive: Boolean) {
    val bluetoothOn = BluetoothAdapter.getDefaultAdapter()?.isEnabled == true
    PremiumCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            DeviceDotStatus("Scale", bluetoothOn && scaleLive, devices.scaleName, Modifier.weight(1f))
            DeviceDotStatus("Printer", bluetoothOn && printerLive, devices.printerName, Modifier.weight(1f))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (!bluetoothOn) "Phone Bluetooth OFF. Devices disconnected."
            else if (scaleLive) "Scale live data receiving. Manual weight typing disabled."
            else "Scale not receiving data. Manual weight typing enabled.",
            color = Muted,
            fontSize = 11.sp
        )
    }
}

@Composable
fun DeviceDotStatus(title: String, active: Boolean, name: String, modifier: Modifier = Modifier) {
    val inf = rememberInfiniteTransition(label = "dot")
    val a by inf.animateFloat(initialValue = 0.35f, targetValue = 1f, animationSpec = infiniteRepeatable(animation = tween(700), repeatMode = RepeatMode.Reverse), label = "alpha")
    Row(modifier.background(Color.White.copy(alpha = 0.45f), RoundedCornerShape(16.dp)).border(1.dp, Gold.copy(alpha = 0.35f), RoundedCornerShape(16.dp)).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).graphicsLayer(alpha = if (active) a else 1f).clip(CircleShape).background(if (active) Color(0xFF16B45B) else Color(0xFFD23636)))
        Spacer(Modifier.width(8.dp))
        Column {
            Text(title, color = TextDark, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            Text(if (name.isBlank()) "Not selected" else name, color = Muted, fontSize = 10.sp, maxLines = 1)
        }
    }
}

@Composable
fun ClickField(label: String, value: String, modifier: Modifier = Modifier.fillMaxWidth(), onClick: () -> Unit) {
    Column(modifier.clickable { onClick() }, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = TextDark, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(15.dp)).background(Color.White.copy(alpha = 0.55f)).border(1.dp, Gold.copy(alpha = 0.45f), RoundedCornerShape(15.dp)).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(if (value.isBlank()) "" else value, color = TextDark, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
        }
    }
}


@Composable
fun RedBlackButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(48.dp)
            .shadow(7.dp, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFFB71C1C), Color(0xFF111111))))
            .border(1.dp, Color(0xFFFF8A80).copy(alpha = 0.65f), RoundedCornerShape(14.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
fun NumberKeypadDialog(title: String, value: String, allowDecimal: Boolean, onValueChange: (String) -> Unit, onEnter: () -> Unit, onClose: () -> Unit, maskValue: Boolean = false) {
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = Color(0xFF063A2A),
        titleContentColor = Color.White,
        textContentColor = Color.White,
        title = { Text(title, color = Color.White, fontWeight = FontWeight.ExtraBold) },
        text = {
            Column {
                Box(Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(16.dp)).background(Brush.verticalGradient(listOf(Color(0xFFF9FFF9), Cream))).border(1.dp, Gold.copy(alpha = 0.8f), RoundedCornerShape(16.dp)).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                    Text(if (maskValue) "*".repeat(value.length) else value, color = MainGreen, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp)
                }
                Spacer(Modifier.height(12.dp))
                val rows = listOf(listOf("1","2","3"), listOf("4","5","6"), listOf("7","8","9"), listOf(if (allowDecimal) "." else "C","0","⌫"))
                rows.forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { k -> KeyButton(k, Modifier.weight(1f)) { onValueChange(when(k){"C"->"";"⌫"->value.dropLast(1);"."-> if(value.contains(".")) value else value+"."; else -> value+k}) } }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        },
        confirmButton = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                RedBlackButton("CANCEL", Modifier.weight(1f).height(50.dp)) { onClose() }
                Spacer(Modifier.width(12.dp))
                GreenButton("ENTER", Modifier.weight(1f).height(50.dp)) { onEnter() }
            }
        },
        dismissButton = {}
    )
}

@Composable
fun KeyButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.height(50.dp).shadow(8.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp)).background(Brush.verticalGradient(listOf(Color(0xFF0D5C49), Color(0xFF023527)))).border(1.dp, Gold.copy(alpha = 0.60f), RoundedCornerShape(14.dp)).clickable { onClick() }, contentAlignment = Alignment.Center) {
        Text(text, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
    }
}

@Composable
fun WeightMiniBox(title: String, value: String, modifier: Modifier = Modifier) {
    Box(modifier.clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.50f)).border(1.dp, Gold.copy(alpha = 0.35f), RoundedCornerShape(14.dp)).padding(10.dp)) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = Muted, fontSize = 11.sp)
            Text(value, color = TextDark, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
fun AdminLoginScreen(onBack: () -> Unit, onLogin: () -> Unit) {
    var pass by remember { mutableStateOf("") }
    var showKeypad by remember { mutableStateOf(false) }
    LaunchedEffect(pass) { if (pass == "2122") onLogin() }
    PremiumDarkBackground {
        Column(Modifier.fillMaxSize().padding(horizontal = 30.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.size(104.dp).clip(CircleShape).background(Cream).border(1.dp, Gold, CircleShape), contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_shield), null, tint = MainGreen, modifier = Modifier.size(50.dp)) }
            Spacer(Modifier.height(20.dp))
            Text("Enter Admin Password", color = Color.White, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(14.dp))
            Box(Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(16.dp)).background(Cream).border(1.dp, Gold, RoundedCornerShape(16.dp)).clickable { showKeypad = true }.padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                Text("*".repeat(pass.length), color = MainGreen, fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, letterSpacing = 3.sp)
            }
            Spacer(Modifier.height(12.dp))
            RedBlackButton("BACK", Modifier.fillMaxWidth().height(50.dp)) { onBack() }
        }
    }
    if (showKeypad) {
        NumberKeypadDialog("Admin Password", pass, false, { pass = it.filter { ch -> ch.isDigit() } }, onEnter = { if (pass == "2122") onLogin(); showKeypad = false }, onClose = { showKeypad = false }, maskValue = true)
    }
}

@Composable
fun AdminDashboardScreen(onBack: () -> Unit, pendingCount: Int, onPending: () -> Unit, onCustomers: () -> Unit, onSettings: () -> Unit, onDevices: () -> Unit, onBackup: () -> Unit, onCollector: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        PageHeader("Admin Dashboard", onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { AdminMenuRow(R.drawable.ic_people, "Customer Register", "Add / Edit / Delete Customers", onCustomers) }
            item { AdminMenuRow(R.drawable.ic_user, "Tea Collector", "Current route and collector details", onCollector) }
            item { AdminMenuRow(R.drawable.ic_report, "Factory Settings", "Logo / Name / Address / Email", onSettings) }
            item { AdminMenuRow(R.drawable.ic_weight, "Devices", "Bluetooth scale and printer", onDevices) }
            if (pendingCount > 0) item { AdminMenuRow(R.drawable.ic_report, "Pending Prints ($pendingCount)", "Print failed receipts", onPending) }
            item { AdminMenuRow(R.drawable.ic_cloud, "Backup & Restore", "Google Drive backup", onBackup) }
        }
    }
}


data class CustomerImportResult(val customers: List<Customer>, val message: String)

fun importCustomersFromUri(context: Context, uri: Uri, defaultRoute: String): CustomerImportResult {
    return try {
        val text = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        val customers = parseCustomerImportText(text, defaultRoute)
        CustomerImportResult(
            customers,
            if (customers.isEmpty()) "Valid rows not found. Order: Number, Name, Phone, Address" else "${customers.size} customers ready to import"
        )
    } catch (e: Exception) {
        CustomerImportResult(emptyList(), "Import failed: ${e.message ?: "unknown error"}")
    }
}

fun parseCustomerImportText(text: String, defaultRoute: String): List<Customer> {
    val fallbackRoute = defaultRoute.ifBlank { "1 - Laksakanda" }
    return text
        .replace("\uFEFF", "")
        .lines()
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .mapNotNull { line ->
            val clean = line.trim()
            if (clean.startsWith("#")) return@mapNotNull null
            val lower = clean.lowercase(Locale.getDefault())
            if (
                lower.contains("customer") && lower.contains("name") ||
                lower.contains("පාරිභෝගික") ||
                lower.contains("number") && lower.contains("phone")
            ) return@mapNotNull null

            val parts = splitCustomerImportLine(clean).map { it.trim().trim('"', '\'') }
            if (parts.size < 2) return@mapNotNull null

            val no = normalizeCustomerNo(parts.getOrNull(0).orEmpty())
            val name = parts.getOrNull(1).orEmpty().trim()
            val phone = normalizePhone(parts.getOrNull(2).orEmpty())
            val address = normalizeAddress(parts.getOrNull(3).orEmpty())

            val importRouteNo = normalizeRouteNumber(parts.getOrNull(4).orEmpty())
            val importRouteName = parts.getOrNull(5).orEmpty().trim()
            val route = when {
                importRouteNo.isNotBlank() && importRouteName.isNotBlank() -> routeDisplayLabel(importRouteNo, importRouteName)
                importRouteNo.isNotBlank() -> importRouteNo
                else -> fallbackRoute
            }

            if (no.isBlank() || name.isBlank()) null
            else Customer(
                customerNo = no,
                name = name,
                phone = phone,
                route = route,
                address = address
            )
        }
        .distinctBy { customerUniqueKey(it) }
        .sortedWith(compareBy<Customer> { customerRouteNumber(it).toIntOrNull() ?: Int.MAX_VALUE }.thenBy { it.customerNo.toIntOrNull() ?: Int.MAX_VALUE })
}

fun splitCustomerImportLine(line: String): List<String> {
    val delimiter = when {
        line.contains('\t') -> '\t'
        line.contains('|') -> '|'
        line.contains(';') -> ';'
        else -> ','
    }

    if (delimiter != ',') return line.split(delimiter)

    val out = mutableListOf<String>()
    val current = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < line.length) {
        val ch = line[i]
        when {
            ch == '"' -> {
                if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                    current.append('"')
                    i++
                } else {
                    inQuotes = !inQuotes
                }
            }
            ch == ',' && !inQuotes -> {
                out.add(current.toString())
                current.clear()
            }
            else -> current.append(ch)
        }
        i++
    }
    out.add(current.toString())
    return out
}

@Composable
fun CustomerRegisterScreen(
    customers: List<Customer>,
    collectorInfo: CollectorInfo,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (Customer) -> Unit,
    onDelete: (Customer) -> Unit,
    onImport: (List<Customer>) -> Unit
) {
    val context = LocalContext.current
    var page by remember { mutableStateOf(0) }
    val currentRoute = routeDisplayLabel(collectorInfo)
    val activeRouteNo = normalizeRouteNumber(collectorInfo.routeNumber.ifBlank { routeNumberFromRoute(collectorInfo.route) })
    val ordered = customers
        .filter { customerMatchesRoute(it, collectorInfo) }
        .sortedWith(compareBy<Customer> { customerRouteNumber(it).toIntOrNull() ?: Int.MAX_VALUE }.thenBy { it.customerNo.toIntOrNull() ?: Int.MAX_VALUE })
    val pageSize = 20
    val totalPages = ((ordered.size + pageSize - 1) / pageSize).coerceAtLeast(1)
    val shown = ordered.drop(page * pageSize).take(pageSize)

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val result = importCustomersFromUri(context, uri, currentRoute)
            onImport(result.customers)
            if (result.message.isNotBlank()) {
                Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
            }
            page = 0
        }
    }

    var deleteTarget by remember { mutableStateOf<Customer?>(null) }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete customer?") },
            text = { Text("${target.customerNo} - ${target.name}\nමෙම customer record එක මකන්නද?") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    onDelete(target)
                }) { Text("DELETE", color = Color(0xFF8B1E1E), fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("CANCEL") }
            }
        )
    }

    Column(Modifier.fillMaxSize()) {
        PageHeader("Customer Register", onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                PremiumCard {
                    GreenButton("ADD CUSTOMER", Modifier.fillMaxWidth().height(58.dp)) { onAdd() }
                    Spacer(Modifier.height(8.dp))
                    Text("Active QR Route: $currentRoute | ${ordered.size} customers", color = MainGreen, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    Text("මෙතැන පෙන්වන්නේ scan කළ QR route එකේ customer list එක පමණයි. Edit/Delete නැහැ.", color = Muted, fontSize = 11.sp)
                    Text("20 customers per page. Customer number order.", color = Muted, fontSize = 12.sp)
                }
            }
            items(shown) { c ->
                PremiumCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${c.customerNo} - ${c.name}", color = TextDark, fontWeight = FontWeight.Bold)
                            Text("Route: ${c.route}   Phone: ${c.phone}", color = Muted, fontSize = 12.sp)
                            if (c.address.isNotBlank()) Text(c.address, color = Muted, fontSize = 11.sp)
                        }
                        Text("LIST", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            item {
                if (ordered.size > pageSize) {
                    PremiumCard {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            OutlineGoldButton("PREV", Modifier.width(95.dp).height(46.dp)) { if (page > 0) page-- }
                            Text("${page + 1} / $totalPages", color = TextDark, fontWeight = FontWeight.Bold)
                            OutlineGoldButton("NEXT", Modifier.width(95.dp).height(46.dp)) { if (page < totalPages - 1) page++ }
                        }
                    }
                }
            }
        }
    }
}


@Composable
fun CustomerEditScreen(customer: Customer?, routes: List<RouteItem>, collectorInfo: CollectorInfo, onBack: () -> Unit, onSave: (Customer) -> Unit, onDelete: (Customer) -> Unit) {
    var no by remember { mutableStateOf(customer?.customerNo ?: "") }
    var name by remember { mutableStateOf(customer?.name ?: "") }
    var phone by remember { mutableStateOf(customer?.phone ?: "-") }
    var address by remember { mutableStateOf(customer?.address ?: "-") }
    var route by remember { mutableStateOf(customer?.route ?: routeDisplayLabel(collectorInfo).ifBlank { routes.firstOrNull()?.let { "${it.id} - ${it.name}" } ?: "" }) }
    var confirmDelete by remember { mutableStateOf(false) }

    if (confirmDelete && customer != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete customer?") },
            text = { Text("${customer.customerNo} - ${customer.name}\nමෙම customer record එක මකන්නද?") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete(customer)
                }) { Text("DELETE", color = Color(0xFF8B1E1E), fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("CANCEL") }
            }
        )
    }

    Column(Modifier.fillMaxSize()) {
        PageHeader(if (customer == null) "New Customer" else "Edit Customer", onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp)) {
            item {
                PremiumCard {
                    Text("පාරිභෝගික අංකය", color = Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Box(
                        Modifier.fillMaxWidth()
                            .height(54.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFFE9E2D2))
                            .border(1.dp, Gold.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Text(
                            if (no.isBlank()) "Owner App එකෙන් customer number දාන්න" else no,
                            color = Muted,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    PremiumField(name, { name = it }, "Name")
                    Spacer(Modifier.height(8.dp))
                    PremiumField(phone, { phone = it }, "Phone Number (- if none)", keyboardType = KeyboardType.Phone)
                    Spacer(Modifier.height(8.dp))
                    PremiumField(address, { address = it }, "Address")
                    Spacer(Modifier.height(8.dp))
                    PremiumField(route, { route = it }, "Route")
                    Spacer(Modifier.height(4.dp))
                    Text("QR scan කළ route එක auto fill වේ.", color = Muted, fontSize = 11.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                    Spacer(Modifier.height(14.dp))
                    GreenButton("SAVE CUSTOMER", Modifier.fillMaxWidth()) { onSave(Customer(normalizeCustomerNo(no), name, normalizePhone(phone), route, normalizeAddress(address), customer?.lastCollection ?: "")) }
                    Spacer(Modifier.height(8.dp))
                    OutlineGoldButton("BACK", Modifier.fillMaxWidth()) { onBack() }
                    if (customer != null) {
                        Spacer(Modifier.height(8.dp))
                        Box(Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF8B1E1E)).clickable { confirmDelete = true }, contentAlignment = Alignment.Center) { Text("DELETE", color = Color.White, fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
    }
}

@Composable
fun FactorySettingsScreen(settings: FactorySettings, onBack: () -> Unit, onSave: (FactorySettings) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(settings.name) }
    var address by remember { mutableStateOf(settings.address) }
    var phone by remember { mutableStateOf(settings.phone) }
    var email by remember { mutableStateOf(settings.email) }
    var emailWebhookUrl by remember { mutableStateOf(settings.emailWebhookUrl.ifBlank { FIXED_EMAIL_WEBHOOK_URL }) }
    var appMode by remember { mutableStateOf(settings.appMode.ifBlank { "Collector" }) }
    var logoUri by remember { mutableStateOf(settings.logoUri) }

    val logoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) { }
            logoUri = uri.toString()
        }
    }

    Column(Modifier.fillMaxSize()) {
        PageHeader("Factory Settings", onBack)
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                PremiumCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LogoPreview(logoUri, Modifier.size(92.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(if (logoUri.isBlank()) "Default logo selected" else "Custom logo selected", color = TextDark, fontWeight = FontWeight.Bold)
                            Text("Selected logo preview shown here and used for receipt.", color = Muted, fontSize = 11.sp)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlineGoldButton("BROWSE LOGO", Modifier.fillMaxWidth().height(48.dp)) { logoPicker.launch("image/*") }
                    Spacer(Modifier.height(10.dp))
                    PremiumField(name, { name = it }, "Factory Name")
                    Spacer(Modifier.height(8.dp))
                    PremiumField(address, { address = it }, "Address")
                    Spacer(Modifier.height(8.dp))
                    PremiumField(phone, { phone = it }, "Phone")
                    Spacer(Modifier.height(8.dp))
                    PremiumField(email, { email = it }, "Factory Email")
                    Spacer(Modifier.height(8.dp))

                    Text("App Mode", color = MainGreen, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(16.dp))
                                .background(if (appMode.equals("Collector", true)) MainGreen else Cream)
                                .border(1.dp, Gold, RoundedCornerShape(16.dp))
                                .clickable { appMode = "Collector" },
                            contentAlignment = Alignment.Center
                        ) { Text("Collector", color = if (appMode.equals("Collector", true)) Color.White else TextDark, fontWeight = FontWeight.Bold) }
                        Box(
                            Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(16.dp))
                                .background(if (appMode.equals("Admin", true)) MainGreen else Cream)
                                .border(1.dp, Gold, RoundedCornerShape(16.dp))
                                .clickable { appMode = "Admin" },
                            contentAlignment = Alignment.Center
                        ) { Text("Admin/Main", color = if (appMode.equals("Admin", true)) Color.White else TextDark, fontWeight = FontWeight.Bold) }
                    }
                    Text(
                        if (appMode.equals("Collector", true)) "Collector Mode: Google Drive backup OFF. Firebase pending queue + WorkManager auto sync." else "Admin/Main Mode: Drive backup, reports, pc soft JSON, email controls ON.",
                        color = Muted, fontSize = 11.sp
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlineGoldButton("TEST AUTO EMAIL", Modifier.fillMaxWidth().height(52.dp)) {
                        val testSettings = FactorySettings(name, address, phone, email, logoUri, emailWebhookUrl, appMode)
                        if (testSettings.email.isBlank() || testSettings.emailWebhookUrl.isBlank()) {
                            Toast.makeText(context, "Factory Email සහ Apps Script URL දෙකම දාන්න", Toast.LENGTH_LONG).show()
                        } else {
                            scope.launch {
                                val testRecord = CollectionRecord(
                                    id = "TEST-${System.currentTimeMillis()}",
                                    customerNo = "TEST",
                                    customerName = "TEST CUSTOMER",
                                    route = "TEST ROUTE",
                                    leafType = "Normal",
                                    grossKg = 10.0,
                                    waterDeductionKg = 0.30,
                                    bagDeductionKg = 0.20,
                                    deductionKg = 0.50,
                                    netKg = 9.50,
                                    remarks = "Test email",
                                    date = today(),
                                    time = nowTime(),
                                    syncStatus = "Test",
                                    source = "TEST"
                                )
                                val result = sendDayFinishWebhookDebug(testSettings, listOf(testRecord), "TEST ROUTE")
                                Toast.makeText(context, result, Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    GreenButton("SAVE SETTINGS", Modifier.fillMaxWidth().height(56.dp)) { onSave(FactorySettings(name, address, phone, email, logoUri, emailWebhookUrl, appMode)) }
                }
            }
        }
    }
}


@Composable
fun RouteQrLoginScreen(settings: FactorySettings, current: CollectorInfo, onBack: () -> Unit, onLogin: (CollectorInfo) -> Unit) {
    val context = LocalContext.current
    var qrText by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var showCamera by remember { mutableStateOf(false) }
    var cameraAllowed by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraAllowed = granted
        showCamera = granted
        if (!granted) {
            Toast.makeText(context, "Camera permission denied. App Settings > Permissions බලන්න.", Toast.LENGTH_LONG).show()
        }
    }

    val infinite = rememberInfiniteTransition(label = "qr-scan")
    val scanY by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(animation = tween(1150), repeatMode = RepeatMode.Reverse),
        label = "qr-line"
    )
    val pulse by infinite.animateFloat(
        initialValue = 0.86f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(animation = tween(850), repeatMode = RepeatMode.Reverse),
        label = "qr-pulse"
    )

    fun saveFromQr(raw: String) {
        val parsed = parseRouteQr(raw)
        if (parsed == null) {
            error = "QR data වැරදියි. factoryId, routeNumber, routeName, collectorName තිබිය යුතුයි."
        } else {
            error = ""
            onLogin(parsed)
        }
    }

    fun onQrValue(raw: String) {
        if (raw.isBlank()) return
        qrText = raw
        showCamera = false
        parseRouteQr(raw)?.let { onLogin(it) } ?: run {
            error = "QR data වැරදියි. Owner app route QR එක scan කරන්න."
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF00180F), Color(0xFF00351F), Color(0xFF00180F))))
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 26.dp, bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item {
                Image(
                    painterResource(R.drawable.vinds_logo_transparent),
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(92.dp),
                    contentScale = ContentScale.Fit
                )
            }

            item {
                Text(
                    "Route QR Login",
                    color = Gold,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 26.sp,
                    textAlign = TextAlign.Center
                )
                Text(
                    "Owner App එකෙන් issue කරන route QR එක scan කරන්න",
                    color = Color.White.copy(alpha = 0.86f),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )
            }

            item {
                Box(
                    Modifier
                        .graphicsLayer(scaleX = pulse, scaleY = pulse)
                        .size(330.dp)
                        .clip(RoundedCornerShape(34.dp))
                        .background(Color.Black.copy(alpha = 0.23f))
                        .border(3.dp, Gold.copy(alpha = 0.95f), RoundedCornerShape(34.dp))
                ) {
                    if (showCamera && cameraAllowed) {
                        DirectQrCameraScanner(
                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(34.dp)),
                            onQr = { onQrValue(it) }
                        )
                    } else {
                        Box(
                            Modifier
                                .align(Alignment.Center)
                                .size(205.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .border(2.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(24.dp))
                        )
                        Text(
                            "QR",
                            color = Color.White.copy(alpha = 0.30f),
                            fontSize = 75.sp,
                            fontWeight = FontWeight.Black,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    }

                    Box(
                        Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .offset(y = (scanY * 286).dp)
                            .height(5.dp)
                            .background(Brush.horizontalGradient(listOf(Color.Transparent, Color(0xFF00FF9D), Color.Transparent)))
                    )
                }
            }

            item {
                GreenButton(if (showCamera) "📷   SCANNING..." else "📷   OPEN CAMERA SCANNER", Modifier.fillMaxWidth().height(62.dp)) {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        cameraAllowed = true
                        showCamera = true
                    } else {
                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlineGoldButton("USE SAVED ROUTE THIS TIME", Modifier.fillMaxWidth().height(48.dp)) {
                    onBack()
                }
                if (error.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFFFFF7E8))
                            .border(1.dp, Gold, RoundedCornerShape(16.dp))
                            .padding(10.dp)
                    ) {
                        Text(error, color = Color(0xFF8B1E1E), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            item {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.White.copy(alpha = 0.10f))
                        .border(1.dp, Gold.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                        .padding(12.dp)
                ) {
                    Column {
                        Text("Current Route", color = Gold, fontWeight = FontWeight.ExtraBold)
                        Text("Factory: ${current.factoryId}", color = Color.White.copy(alpha = 0.86f))
                        Text("Route No: ${current.routeNumber}", color = Color.White.copy(alpha = 0.86f))
                        Text("Route Name: ${current.routeName}", color = Color.White.copy(alpha = 0.86f))
                        Text("Collector: ${current.collectorName.ifBlank { current.name }}", color = Color.White.copy(alpha = 0.86f))
                    }
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
fun DirectQrCameraScanner(modifier: Modifier = Modifier, onQr: (String) -> Unit) {
    val context = LocalContext.current
    val executor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        onDispose { executor.shutdown() }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            var camera: Camera? = null
            var analyzing = false
            var found = false
            val scanner = BarcodeScanning.getClient()

            fun stopCamera() {
                try { camera?.setPreviewCallback(null) } catch (_: Exception) {}
                try { camera?.stopPreview() } catch (_: Exception) {}
                try { camera?.release() } catch (_: Exception) {}
                camera = null
            }

            val surfaceView = SurfaceView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }

            surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    try {
                        stopCamera()
                        camera = Camera.open()
                        val cam = camera ?: return
                        val params = cam.parameters
                        val size = params.supportedPreviewSizes
                            ?.filter { it.width >= 640 && it.height >= 480 }
                            ?.minByOrNull { kotlin.math.abs(it.width - 1280) + kotlin.math.abs(it.height - 720) }
                            ?: params.previewSize

                        params.setPreviewSize(size.width, size.height)
                        params.previewFormat = ImageFormat.NV21
                        if (params.supportedFocusModes?.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE) == true) {
                            params.focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
                        }
                        cam.parameters = params
                        cam.setDisplayOrientation(90)
                        cam.setPreviewDisplay(holder)

                        cam.setPreviewCallback { data, c ->
                            if (found || analyzing) return@setPreviewCallback
                            analyzing = true
                            val previewSize = c.parameters.previewSize
                            val image = InputImage.fromByteArray(
                                data,
                                previewSize.width,
                                previewSize.height,
                                90,
                                InputImage.IMAGE_FORMAT_NV21
                            )

                            scanner.process(image)
                                .addOnSuccessListener { codes ->
                                    val value = codes.firstOrNull { !it.rawValue.isNullOrBlank() }?.rawValue
                                    if (!value.isNullOrBlank() && !found) {
                                        found = true
                                        onQr(value)
                                        stopCamera()
                                    }
                                }
                                .addOnCompleteListener {
                                    analyzing = false
                                }
                        }

                        cam.startPreview()
                    } catch (e: Exception) {
                        Toast.makeText(context, "Camera open failed: ${e.message ?: "unknown"}", Toast.LENGTH_LONG).show()
                        stopCamera()
                    }
                }

                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                    try {
                        camera?.stopPreview()
                        camera?.setPreviewDisplay(holder)
                        camera?.startPreview()
                    } catch (_: Exception) {
                    }
                }

                override fun surfaceDestroyed(holder: SurfaceHolder) {
                    stopCamera()
                }
            })

            surfaceView
        }
    )
}



@Composable
fun CollectorSettingsScreen(info: CollectorInfo, routes: List<RouteItem>, onBack: () -> Unit, onSave: (CollectorInfo) -> Unit) {
    var factoryId by remember { mutableStateOf(info.factoryId) }
    var routeNumber by remember { mutableStateOf(info.routeNumber) }
    var routeName by remember { mutableStateOf(info.routeName) }
    var collectorName by remember { mutableStateOf(info.collectorName.ifBlank { info.name }) }

    Column(Modifier.fillMaxSize()) {
        PageHeader("Tea Collector", onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                PremiumCard {
                    Text("Current Route Login", color = TextDark, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                    Text("Route QR Login page එකෙන් scan කළ route details මෙතැන පෙන්වයි.", color = Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(12.dp))
                    PremiumField(factoryId, { factoryId = it }, "Factory ID")
                    Spacer(Modifier.height(8.dp))
                    PremiumField(routeNumber, { routeNumber = it }, "Route Number")
                    Spacer(Modifier.height(8.dp))
                    PremiumField(routeName, { routeName = it }, "Route Name")
                    Spacer(Modifier.height(8.dp))
                    PremiumField(collectorName, { collectorName = it }, "Collector Name")
                    Spacer(Modifier.height(12.dp))
                    GreenButton("SAVE COLLECTOR", Modifier.fillMaxWidth()) {
                        val route = routeDisplayLabel(routeNumber, routeName)
                        onSave(CollectorInfo(name = collectorName, route = route, factoryId = normalizeFactoryId(factoryId), routeNumber = routeNumber, routeName = routeName, collectorName = collectorName))
                    }
                }
            }
        }
    }
}


fun nextLeafType(current: String): String = when (current) {
    "Normal" -> "Super"
    "Super" -> "Super+"
    else -> "Normal"
}

@Composable
fun LeafTypeButton(type: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = when (type) {
        "Super" -> listOf(Color(0xFFFF5AA5), Color(0xFFB00063))
        "Super+" -> listOf(Color(0xFF8E44FF), Color(0xFF4B0082))
        else -> listOf(Color(0xFF004D2D), Color(0xFF001F12))
    }
    Box(
        modifier.height(52.dp).shadow(8.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
            .background(Brush.verticalGradient(colors))
            .border(1.dp, Gold.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text("Leaf Type : $type", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
    }
}

@Composable
fun PendingPrintHomeDialog(
    pending: List<PendingPrint>,
    onClose: () -> Unit,
    onPrint: (PendingPrint) -> Unit,
    onDelete: (PendingPrint) -> Unit,
    onDeleteAll: () -> Unit
) {
    var deleteTarget by remember { mutableStateOf<PendingPrint?>(null) }
    var deleteAllPrompt by remember { mutableStateOf(false) }
    var adminPass by remember { mutableStateOf("") }
    var passError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onClose,
        shape = RoundedCornerShape(24.dp),
        containerColor = Color(0xFF002B1B),
        tonalElevation = 12.dp,
        title = { Text("Print නොවූ receipts", color = Gold, fontWeight = FontWeight.ExtraBold, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Text("Print වූ විට පමණක් list එකෙන් ඉවත් වේ. Delete සඳහා admin password අවශ්‍යයි.", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(pending) { p ->
                        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFFFFF8F0)).border(1.dp, Gold.copy(alpha = 0.8f), RoundedCornerShape(16.dp)).padding(10.dp)) {
                            Column {
                                Text("${p.customerNo} - ${p.customerName}", color = TextDark, fontWeight = FontWeight.Bold)
                                Text("${p.date} ${p.time}", color = Muted, fontSize = 11.sp)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(12.dp)).background(Brush.verticalGradient(listOf(Color(0xFF00A86B), Color(0xFF006A3C)))).clickable { onPrint(p) }, contentAlignment = Alignment.Center) { Text("PRINT", color = Color.White, fontWeight = FontWeight.Bold) }
                                    Box(Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(12.dp)).background(Brush.verticalGradient(listOf(Color(0xFF8B0000), Color(0xFF3A0000)))).clickable { deleteTarget = p; adminPass = ""; passError = false }, contentAlignment = Alignment.Center) { Text("DELETE", color = Color.White, fontWeight = FontWeight.Bold) }
                                }
                            }
                        }
                    }
                }
                if (pending.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(14.dp)).background(Brush.verticalGradient(listOf(Color(0xFF8B0000), Color(0xFF3A0000)))).border(1.dp, Gold.copy(alpha = 0.7f), RoundedCornerShape(14.dp)).clickable { deleteAllPrompt = true; adminPass = ""; passError = false }, contentAlignment = Alignment.Center) { Text("DELETE ALL", color = Color.White, fontWeight = FontWeight.ExtraBold) }
                }
            }
        },
        confirmButton = { Box(Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(14.dp)).background(Brush.verticalGradient(listOf(Color(0xFFD6B15A), Color(0xFF8A6500)))).clickable { onClose() }, contentAlignment = Alignment.Center) { Text("CLOSE", color = Color.White, fontWeight = FontWeight.Bold) } }
    )

    if (deleteTarget != null || deleteAllPrompt) {
        AlertDialog(
            onDismissRequest = { deleteTarget = null; deleteAllPrompt = false },
            containerColor = Color(0xFF002B1B),
            title = { Text("Admin Password", color = Gold, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) },
            text = {
                Column {
                    OutlinedTextField(value = adminPass, onValueChange = { adminPass = it.filter { ch -> ch.isDigit() } }, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                    if (passError) Text("Password වැරදියි", color = Color(0xFFFF6B6B), fontSize = 12.sp)
                }
            },
            confirmButton = { TextButton(onClick = {
                if (adminPass == "2122") {
                    deleteTarget?.let { onDelete(it) }
                    if (deleteAllPrompt) onDeleteAll()
                    deleteTarget = null; deleteAllPrompt = false
                } else passError = true
            }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { deleteTarget = null; deleteAllPrompt = false }) { Text("Cancel") } }
        )
    }
}

@Composable
fun PendingPrintsScreen(
    pending: List<PendingPrint>,
    onBack: () -> Unit,
    onPrint: (PendingPrint) -> Unit,
    onDelete: (PendingPrint) -> Unit,
    onDeleteAll: () -> Unit
) {
    var confirmDeleteAll by remember { mutableStateOf(false) }

    if (confirmDeleteAll) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAll = false },
            title = { Text("Delete all pending prints?") },
            text = { Text("මෙම pending print සියල්ල මකන්නද? මේක undo කරන්න බැහැ.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteAll = false
                    onDeleteAll()
                }) { Text("DELETE", color = Color(0xFF8B1E1E), fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteAll = false }) { Text("CANCEL") }
            }
        )
    }

    Column(Modifier.fillMaxSize()) {
        PageHeader("Pending Prints", onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                PremiumCard {
                    Text("Pending receipts: ${pending.size}", color = TextDark, fontWeight = FontWeight.ExtraBold)
                    if (pending.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Box(
                            Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF8B1E1E)).clickable { confirmDeleteAll = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("DELETE ALL", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            items(pending) { p ->
                PremiumCard {
                    Text("${p.customerNo} - ${p.customerName}", color = TextDark, fontWeight = FontWeight.Bold)
                    Text("${p.date}  ${p.time}", color = Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GreenButton("PRINT", Modifier.weight(1f).height(50.dp)) { onPrint(p) }
                        OutlineGoldButton("DELETE", Modifier.weight(1f).height(50.dp)) { onDelete(p) }
                    }
                }
            }
        }
    }
}

@Composable
fun LogoPreview(logoUri: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bitmap = remember(logoUri) {
        try {
            if (logoUri.isBlank()) null
            else context.contentResolver.openInputStream(Uri.parse(logoUri))?.use { BitmapFactory.decodeStream(it) }
        } catch (_: Exception) { null }
    }
    if (bitmap != null) {
        Image(bitmap.asImageBitmap(), null, modifier.clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.Fit)
    } else {
        Image(painterResource(R.drawable.vinds_logo_transparent), null, modifier.clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.Fit)
    }
}


@Composable
fun RouteManagementScreen(routes: List<RouteItem>, onBack: () -> Unit, onSaveAll: (List<RouteItem>) -> Unit) {
    var list by remember { mutableStateOf(routes) }
    var id by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var collector by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        PageHeader("Route Management", onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                PremiumCard {
                    PremiumField(id, { id = it }, "Route ID")
                    Spacer(Modifier.height(8.dp))
                    PremiumField(name, { name = it }, "Route Name")
                    Spacer(Modifier.height(8.dp))
                    PremiumField(collector, { collector = it }, "Collector")
                    Spacer(Modifier.height(10.dp))
                    GreenButton("ADD / UPDATE ROUTE", Modifier.fillMaxWidth()) {
                        if (id.isNotBlank() && name.isNotBlank()) {
                            val r = RouteItem(id, name, collector)
                            list = if (list.any { it.id == id }) list.map { if (it.id == id) r else it } else listOf(r) + list
                            onSaveAll(list)
                            id = ""; name = ""; collector = ""
                        }
                    }
                }
            }
            item {
                PremiumCard {
                    list.forEach { r ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("${r.id} - ${r.name}", fontWeight = FontWeight.Bold)
                                Text(r.collector, color = Muted, fontSize = 12.sp)
                            }
                            OutlineGoldButton("EDIT", Modifier.width(70.dp)) { id = r.id; name = r.name; collector = r.collector }
                            Spacer(Modifier.width(6.dp))
                            OutlineGoldButton("DEL", Modifier.width(64.dp)) {
                                list = list.filterNot { it.id == r.id }
                                onSaveAll(list)
                            }
                        }
                        DividerLine()
                    }
                }
            }
        }
    }
}

@Composable
fun DeviceSettingsScreen(devices: DeviceSettingsState, onBack: () -> Unit, onSave: (DeviceSettingsState) -> Unit) {
    val context = LocalContext.current
    var bluetoothOn by remember { mutableStateOf(BluetoothAdapter.getDefaultAdapter()?.isEnabled == true) }
    LaunchedEffect(Unit) {
        while (true) {
            bluetoothOn = BluetoothAdapter.getDefaultAdapter()?.isEnabled == true
            delay(1200)
        }
    }
    val manager = remember { BluetoothScalePrinterManager() }
    val blePrinter = remember(context) { BlePrinterManager(context) }
    val scope = rememberCoroutineScope()
    var deviceState by remember { mutableStateOf(devices) }
    LaunchedEffect(bluetoothOn) {
        if (!bluetoothOn && (deviceState.scaleConnected || deviceState.printerConnected)) {
            deviceState = deviceState.copy(scaleConnected = false, printerConnected = false, lastScaleKg = 0.0)
            onSave(deviceState)
        }
    }
    var showScalePicker by remember { mutableStateOf(false) }
    var showScaleModePicker by remember { mutableStateOf(false) }
    var showPrinterPicker by remember { mutableStateOf(false) }
    var scaleCandidates by remember { mutableStateOf(listOf<Pair<String,String>>()) }
    var printerCandidates by remember { mutableStateOf(listOf<Pair<String,String>>()) }
    val btPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT
        )
    } else {
        arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.BLUETOOTH,
            Manifest.permission.BLUETOOTH_ADMIN
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val granted = it.values.all { ok -> ok }
        Toast.makeText(context, if (granted) "Bluetooth permission OK" else "Bluetooth permission denied. App Settings > Permissions බලන්න.", Toast.LENGTH_LONG).show()
    }

    fun safePaired(): List<Pair<String,String>> = try {
        manager.pairedDevices().map { (it.name ?: "Unknown Bluetooth") to it.address.orEmpty() }
    } catch (e: Exception) {
        Toast.makeText(context, "Bluetooth permission අවශ්‍යයි", Toast.LENGTH_LONG).show()
        emptyList()
    }

    Column(Modifier.fillMaxSize()) {
        PageHeader("උපාංග සැකසුම්", onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                PremiumCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DeviceDotStatus("බර තරාදිය", bluetoothOn && deviceState.scaleConnected, "${deviceState.scaleName} (${deviceState.scaleMode})", Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("තෝරාගත් තරාදිය: ${deviceState.scaleName}", color = TextDark, fontWeight = FontWeight.Bold)
                    Text("සම්බන්ධ ක්‍රමය: ${if (deviceState.scaleMode == "BLU") "BLU / BLE" else "SPP / Classic"}", color = Muted, fontSize = 12.sp)
                    Text("ST,NT +10.00 kg වගේ continuous data එන paired scale එකක් නම් SPP / Classic තෝරන්න.", color = Muted, fontSize = 12.sp)
                    Text("Scale connected වූ විට පමණක් main page manual weight disable වේ.", color = Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(12.dp))
                    OutlineGoldButton("SCALE METHOD: ${if (deviceState.scaleMode == "BLU") "BLU / BLE" else "SPP / CLASSIC"}", Modifier.fillMaxWidth().height(48.dp)) {
                        showScaleModePicker = true
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlineGoldButton("SCALE තෝරන්න", Modifier.weight(1f).height(50.dp)) {
                            permissionLauncher.launch(btPermissions)
                            if (deviceState.scaleMode == "BLU") {
                                Toast.makeText(context, "Scanning BLU/BLE scale...", Toast.LENGTH_SHORT).show()
                                scope.launch {
                                    val bleList = try { blePrinter.scanPrinters().map { it.name to it.address } } catch (_: Exception) { emptyList() }
                                    val pairedList = safePaired()
                                    scaleCandidates = (bleList + pairedList).distinctBy { it.second }
                                    if (scaleCandidates.isEmpty()) {
                                        Toast.makeText(context, "Device list නැහැ. Phone Bluetooth pair කරලා නැවත try කරන්න.", Toast.LENGTH_LONG).show()
                                    }
                                    showScalePicker = true
                                }
                            } else {
                                scaleCandidates = safePaired()
                                if (scaleCandidates.isEmpty()) {
                                    Toast.makeText(context, "Paired list නැහැ. Phone Bluetooth settings වලින් pair කරලා try කරන්න.", Toast.LENGTH_LONG).show()
                                }
                                showScalePicker = true
                            }
                        }
                        GreenButton("CONNECT", Modifier.weight(1f).height(50.dp)) {
                            permissionLauncher.launch(btPermissions)
                            if (deviceState.scaleAddress.isBlank()) {
                                Toast.makeText(context, "මුලින් scale එක select කරන්න", Toast.LENGTH_SHORT).show()
                            } else {
                                scope.launch {
                                    var usedMethod = deviceState.scaleMode
                                    var raw = if (deviceState.scaleMode == "BLU") {
                                        try { blePrinter.readBleScaleOnce(deviceState.scaleAddress) } catch (_: Exception) { null }
                                    } else {
                                        null
                                    }

                                    if (raw == null) {
                                        val device = try { manager.pairedDevices().find { it.address == deviceState.scaleAddress } } catch (_: Exception) { null }
                                        if (device != null) {
                                            raw = try { manager.readScaleStable(device, timeoutMs = 4500) } catch (_: Exception) { null }
                                            if (raw != null) usedMethod = "SPP"
                                        }
                                    }

                                    val kg = raw?.let { manager.extractKg(it) } ?: 0.0
                                    deviceState = deviceState.copy(scaleConnected = raw != null, lastScaleKg = kg, scaleMode = usedMethod)
                                    onSave(deviceState)
                                    Toast.makeText(context, if (raw != null) "Scale connected (${if (usedMethod == "BLU") "BLE" else "SPP"}): ${String.format(Locale.getDefault(), "%.2f kg", kg)}" else "Scale data නැහැ. මේ scale එක BLE weight notify නොකරන model එකක් නම් SPP/Classic method එකෙන් try කරන්න.", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlineGoldButton("SCALE DISCONNECT", Modifier.fillMaxWidth().height(46.dp)) {
                        deviceState = deviceState.copy(scaleConnected = false, lastScaleKg = 0.0)
                        onSave(deviceState)
                    }
                }
            }
            item {
                PremiumCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DeviceDotStatus("Printer", bluetoothOn && deviceState.printerConnected, deviceState.printerName, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(10.dp))
                    Text("තෝරාගත් Printer: ${deviceState.printerName}", color = TextDark, fontWeight = FontWeight.Bold)
                    Text("Finish button press කළාම receipt print වෙන printer එක.", color = Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlineGoldButton("SELECT PRINTER", Modifier.weight(1f).height(50.dp)) {
                            permissionLauncher.launch(btPermissions)
                            Toast.makeText(context, "Scanning BLE printer...", Toast.LENGTH_SHORT).show()
                            scope.launch {
                                val bleList = try { blePrinter.scanPrinters().map { it.name to it.address } } catch (_: Exception) { emptyList() }
                                val pairedList = safePaired()
                                printerCandidates = (bleList + pairedList).distinctBy { it.second }
                                if (printerCandidates.isEmpty()) {
                                    Toast.makeText(context, "Printer list නැහැ. Phone Bluetooth settings වලින් pair කරලා try කරන්න.", Toast.LENGTH_LONG).show()
                                }
                                showPrinterPicker = true
                            }
                        }
                        GreenButton("TEST PRINT", Modifier.weight(1f).height(50.dp)) {
                            permissionLauncher.launch(btPermissions)
                            val device = try { manager.pairedDevices().find { it.address == deviceState.printerAddress } } catch (_: Exception) { null }
                            if (device == null) {
                                Toast.makeText(context, "Pair list එකෙන් printer එක select කරන්න", Toast.LENGTH_SHORT).show()
                            } else {
                                scope.launch {
                                    var ok = false
                                    if (deviceState.printerAddress.isNotBlank()) {
                                        ok = try { blePrinter.printWithLogo(deviceState.printerAddress, testReceipt57mm(), "") } catch (_: Exception) { false }
                                    }
                                    if (!ok) ok = try { manager.printPlain57mm(device, testReceipt57mm()) } catch (_: Exception) { false }
                                    deviceState = deviceState.copy(printerConnected = ok)
                                    onSave(deviceState)
                                    Toast.makeText(context, if (ok) "Printer test sent" else "Printer failed. Check selected BLE/SPP printer.", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlineGoldButton("DISCONNECT PRINTER", Modifier.fillMaxWidth().height(46.dp)) {
                        deviceState = deviceState.copy(printerConnected = false)
                        onSave(deviceState)
                    }
                }
            }
        }
    }

    if (showScaleModePicker) {
        OptionPickerDialog("Scale Method", listOf("BLU / BLE", "SPP / Classic"), onChoose = {
            val mode = if (it.startsWith("BLU")) "BLU" else "SPP"
            deviceState = deviceState.copy(scaleMode = mode, scaleName = "Not selected", scaleAddress = "", scaleConnected = false, lastScaleKg = 0.0)
            onSave(deviceState)
            showScaleModePicker = false
        }, onClose = { showScaleModePicker = false })
    }

    if (showScalePicker) {
        OptionPickerDialog("Scale තෝරන්න", if (scaleCandidates.isEmpty()) listOf("No paired devices found") else scaleCandidates.map { "${it.first} | ${it.second}" }, onChoose = {
            val index = scaleCandidates.map { p -> "${p.first} | ${p.second}" }.indexOf(it)
            val pair = scaleCandidates.getOrNull(index)
            if (pair != null) {
                deviceState = deviceState.copy(scaleName = pair.first, scaleAddress = pair.second, scaleConnected = false, lastScaleKg = 0.0)
                onSave(deviceState)
            }
            showScalePicker = false
        }, onClose = { showScalePicker = false })
    }
    if (showPrinterPicker) {
        OptionPickerDialog("Select Printer", if (printerCandidates.isEmpty()) listOf("No paired devices found") else printerCandidates.map { "${it.first} | ${it.second}" }, onChoose = {
            val index = printerCandidates.map { p -> "${p.first} | ${p.second}" }.indexOf(it)
            val pair = printerCandidates.getOrNull(index)
            if (pair != null) {
                deviceState = deviceState.copy(printerName = pair.first, printerAddress = pair.second, printerConnected = false)
                onSave(deviceState)
            }
            showPrinterPicker = false
        }, onClose = { showPrinterPicker = false })
    }
}

@Composable
fun RecordsScreen(records: List<CollectionRecord>, onBack: () -> Unit) {
    var page by remember { mutableStateOf(0) }
    val pageSize = 20
    val pages = ((records.size + pageSize - 1) / pageSize).coerceAtLeast(1)
    val shown = records.drop(page * pageSize).take(pageSize)
    Column(Modifier.fillMaxSize()) {
        PageHeader("Records", onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                PremiumCard {
                    shown.forEach { RecordRow(it); Spacer(Modifier.height(8.dp)) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        OutlineGoldButton("PREV", Modifier.weight(1f)) { if (page > 0) page-- }
                        Text("Page ${page + 1} / $pages", Modifier.weight(1f), textAlign = TextAlign.Center, color = TextDark, fontWeight = FontWeight.Bold)
                        OutlineGoldButton("NEXT", Modifier.weight(1f)) { if (page < pages - 1) page++ }
                    }
                }
            }
        }
    }
}

@Composable
fun ReportsScreen(settings: FactorySettings, records: List<CollectionRecord>, routes: List<RouteItem>, collectorInfo: CollectorInfo, backupExporter: BackupExporter, driveBackup: BackupDriveManager, onBack: () -> Unit) {
    val context = LocalContext.current
    var fromDate by remember { mutableStateOf(today()) }
    var toDate by remember { mutableStateOf(today()) }
    var route by remember { mutableStateOf(routeDisplayLabel(collectorInfo)) }
    var customerNo by remember { mutableStateOf("") }
    var showFrom by remember { mutableStateOf(false) }
    var showTo by remember { mutableStateOf(false) }
    var showRoutes by remember { mutableStateOf(false) }
    var exportedReportUri by remember { mutableStateOf<Uri?>(null) }
    var exportedReportMessage by remember { mutableStateOf("") }

    fun openReport(uri: Uri) {
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Open Excel Report"))
        } catch (_: Exception) {
            Toast.makeText(context, "Report open කරන්න app එකක් නැහැ", Toast.LENGTH_LONG).show()
        }
    }

    val filtered = records.filter { r ->
        val dateOk = r.date >= fromDate && r.date <= toDate
        val selectedRouteNo = normalizeRouteNumber(routeNumberFromRoute(route))
        val selectedRouteName = routeNameFromRoute(route)
        val recordRouteNo = normalizeRouteNumber(r.routeNumber.ifBlank { routeNumberFromRoute(r.route) })
        val recordRouteName = r.routeName.ifBlank { routeNameFromRoute(r.route) }
        val routeOk = route.isBlank() || route == "All Routes" ||
            (selectedRouteNo.isNotBlank() && selectedRouteNo == recordRouteNo) ||
            (selectedRouteName.isNotBlank() && selectedRouteName.equals(recordRouteName, ignoreCase = true))
        val custOk = customerNo.isBlank() || r.customerNo == customerNo
        dateOk && routeOk && custOk
    }

    Column(Modifier.fillMaxSize()) {
        PageHeader("Reports", onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                PremiumCard {
                    Text("Report Summary", color = TextDark, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                    Text("Day Finish කලින් අද records පෙන්වයි. Day Finish පසුව From/To date අනුව old records පෙන්වයි.", color = Muted, fontSize = 11.sp)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PremiumMiniBox("Records", filtered.size.toString(), Modifier.weight(1f))
                        PremiumMiniBox("Net Weight", totalWeight(filtered), Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(12.dp))
                    ClickField("From Date", fromDate) { showFrom = true }
                    Spacer(Modifier.height(8.dp))
                    ClickField("To Date", toDate) { showTo = true }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Active Route: ${routeDisplayLabel(collectorInfo)}",
                        color = MainGreen,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    ClickField("Route", route) { showRoutes = true }
                    Spacer(Modifier.height(8.dp))
                    PremiumField(customerNo, { customerNo = it.filter { ch -> ch.isDigit() } }, "Customer Number (blank = all)", keyboardType = KeyboardType.Number)
                    Spacer(Modifier.height(12.dp))
                    GreenButton("EXPORT EXCEL", Modifier.fillMaxWidth()) {
                        val uri = driveBackup.saveReportExcel(settings, route, filtered, fromDate, toDate)
                        if (uri != null) {
                            exportedReportUri = uri
                            exportedReportMessage = "Report folder එකට Excel report save වුණා."
                        } else {
                            val file = backupExporter.exportCollectionsXlsHtml(filtered)
                            exportedReportUri = null
                            exportedReportMessage = "Backup folder select කර නැති නිසා phone local report save වුණා:\n${file.absolutePath}"
                        }
                    }
                }
            }

            items(filtered.take(150)) { record ->
                RecordRow(record)
            }
        }
    }
    if (exportedReportMessage.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { exportedReportMessage = ""; exportedReportUri = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = Color(0xFFFFFDF5),
            title = {
                Text("Report Saved", color = MainGreen, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            },
            text = {
                Text(exportedReportMessage, color = TextDark, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF8B1E1E)).clickable {
                            exportedReportMessage = ""
                            exportedReportUri = null
                        },
                        contentAlignment = Alignment.Center
                    ) { Text("CLOSE", color = Color.White, fontWeight = FontWeight.Bold) }

                    Box(
                        Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(14.dp)).background(Brush.verticalGradient(listOf(Color(0xFF007A43), Color(0xFF004D2F)))).clickable {
                            exportedReportUri?.let { openReport(it) }
                            exportedReportMessage = ""
                            exportedReportUri = null
                        },
                        contentAlignment = Alignment.Center
                    ) { Text("OPEN", color = Color.White, fontWeight = FontWeight.Bold) }
                }
            },
            dismissButton = {}
        )
    }

    if (showRoutes) {
        val activeRoute = routeDisplayLabel(collectorInfo)
        val routeList = routes.sortedBy { it.id }.map { "${it.id} - ${it.name}" }
        val opts = listOf(activeRoute, "All Routes") + routeList.filterNot { it.equals(activeRoute, ignoreCase = true) }
        OptionPickerDialog("Select Route", opts, onChoose = { route = it; showRoutes = false }, onClose = { showRoutes = false })
    }
    if (showFrom) DatePickerPopup(onDate = { fromDate = it; showFrom = false }, onClose = { showFrom = false })
    if (showTo) DatePickerPopup(onDate = { toDate = it; showTo = false }, onClose = { showTo = false })
}


@Composable
fun BackupScreen(
    settings: FactorySettings,
    customers: List<Customer>,
    routes: List<RouteItem>,
    collectorInfo: CollectorInfo,
    allRecords: List<CollectionRecord>,
    pendingPrints: List<PendingPrint>,
    backupExporter: BackupExporter,
    driveBackup: BackupDriveManager,
    driveApi: GoogleDriveApiManager,
    onStatus: (DriveApiStatus) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf(driveBackup.status()) }
    var driveStatus by remember { mutableStateOf(driveApi.status()) }

    val signInLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        try {
            val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
            val account = task.getResult(ApiException::class.java)
            driveStatus = driveApi.status().copy(email = account.email.orEmpty())
            onStatus(driveStatus)
            Toast.makeText(context, "Google signed in: ${account.email}. Firebase Auth starting...", Toast.LENGTH_LONG).show()
            scope.launch {
                val (authOk, authMsg) = driveApi.signInFirebaseAuth(account)
                if (!authOk) {
                    driveStatus = driveApi.status()
                    onStatus(driveStatus)
                    Toast.makeText(context, authMsg, Toast.LENGTH_LONG).show()
                    return@launch
                }
                if (isCollectorMode(settings)) {
                    driveStatus = driveApi.status()
                    onStatus(driveStatus)
                    Toast.makeText(context, "Firebase Auth OK. Collector Mode නිසා Drive upload OFF.", Toast.LENGTH_LONG).show()
                    return@launch
                }
                val ok = driveApi.uploadAll(settings, customers, routes, collectorInfo, allRecords, pendingPrints, collectorInfo.route, allRecords.filter { it.date == today() })
                driveStatus = driveApi.status()
                onStatus(driveStatus)
                Toast.makeText(context, if (ok) "Firebase Auth OK + Google Drive sync completed" else "Firebase Auth OK, but Drive upload pending. Check Drive API/scope/internet.", Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            Toast.makeText(context, "Google sign-in failed: ${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
        }
    }

    val firebaseOnlySignInLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        try {
            val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
            val account = task.getResult(ApiException::class.java)
            driveStatus = driveApi.status().copy(email = account.email.orEmpty())
            onStatus(driveStatus)
            Toast.makeText(context, "Firebase login starting: ${account.email}", Toast.LENGTH_LONG).show()
            scope.launch {
                val (authOk, authMsg) = driveApi.signInFirebaseAuth(account)
                driveStatus = driveApi.status()
                onStatus(driveStatus)
                Toast.makeText(context, if (authOk) "Firebase Auth OK: ${account.email}" else authMsg, Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            Toast.makeText(context, "Firebase Sign-In failed: ${e.message ?: e.javaClass.simpleName}", Toast.LENGTH_LONG).show()
        }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                driveBackup.saveFolder(uri)
                status = driveBackup.status()
                val ok = driveBackup.backupAll(settings, customers, routes, collectorInfo, allRecords, pendingPrints)
                Toast.makeText(context, if (ok) "Phone/Drive folder backup saved" else "Folder selected. Backup failed.", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(context, "Folder permission failed", Toast.LENGTH_LONG).show()
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        PageHeader("Backup & Sync", onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (isCollectorMode(settings)) {
                item {
                    PremiumCard {
                        Text("Collector Mode", color = MainGreen, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
                        Text("මෙම phone එකේ Google Drive backup භාවිතා නොකරයි. Data මුලින්ම app local storage එකේ save වී, අවශ්‍ය නම් Phone Backup Folder එකට copy backup එකක් save කරගන්න පුළුවන්. Internet ආවම Firebase pending queue හරහා WorkManager auto sync වේ.", color = TextDark, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            item {
                PremiumCard {
                    Box(
                        Modifier.fillMaxWidth().height(50.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF8B1E1E))
                            .clickable {
                                driveApi.signOut {
                                    onStatus(driveApi.status())
                                    Toast.makeText(context, "Google account signed out", Toast.LENGTH_LONG).show()
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("SIGN OUT GOOGLE ACCOUNT", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(if (isCollectorMode(settings)) "Firebase Login" else "Google Drive API Sync", fontWeight = FontWeight.ExtraBold, color = TextDark)
                    Text(if (driveStatus.email.isBlank()) "Not signed in" else "Signed in: ${driveStatus.email}", color = if (driveStatus.email.isBlank()) Color(0xFF8B1E1E) else MainGreen, fontWeight = FontWeight.Bold)
                    if (!isCollectorMode(settings) && driveStatus.lastUpload.isNotBlank()) Text("Last upload: ${driveStatus.lastUpload}", color = Muted, fontSize = 12.sp)
                    if (driveStatus.lastError.isNotBlank()) Text("Last issue: ${driveStatus.lastError}", color = Color(0xFF8B1E1E), fontSize = 11.sp)
                    Text(if (isCollectorMode(settings)) "Collector Mode: Firebase Auth පමණයි. Google Drive permission අවශ්‍ය නැහැ." else "Firebase Synced: ${driveStatus.syncedCount}   Offline/Drive Pending: ${driveStatus.pendingCount}", color = Muted, fontSize = 12.sp)
                    Text(if (isCollectorMode(settings)) "මෙම phone එකේ data Firebase pending queue හරහා auto sync වේ." else "Sign-in එකෙන් account set වෙනවා. Sign-in වූ ගමන් auto sync කරයි.", color = Muted, fontSize = 11.sp)
                    Spacer(Modifier.height(12.dp))
                    GreenButton("FIREBASE SIGN-IN", Modifier.fillMaxWidth().height(54.dp)) {
                        val client = GoogleSignIn.getClient(context, driveApi.firebaseOnlySignInOptions())
                        firebaseOnlySignInLauncher.launch(client.signInIntent)
                    }
                    if (!isCollectorMode(settings)) {
                        Spacer(Modifier.height(8.dp))
                        GreenButton("GOOGLE DRIVE SIGN-IN", Modifier.fillMaxWidth().height(54.dp)) {
                            val client = GoogleSignIn.getClient(context, driveApi.signInOptions())
                            signInLauncher.launch(client.signInIntent)
                        }
                        Spacer(Modifier.height(8.dp))
                        GreenButton("SYNC GOOGLE DRIVE NOW", Modifier.fillMaxWidth().height(54.dp)) {
                            scope.launch {
                                val ok = driveApi.uploadAll(settings, customers, routes, collectorInfo, allRecords, pendingPrints, collectorInfo.route, allRecords.filter { it.date == today() })
                                driveStatus = driveApi.status()
                                onStatus(driveStatus)
                                Toast.makeText(context, if (ok) "Google Drive sync completed. Pending cleared." else "Drive sync still pending. Check Drive API enabled, drive.file scope, test user, internet.", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                }
            }
            item {
                PremiumCard {
                    val collectorMode = isCollectorMode(settings)
                    Text(if (collectorMode) "Phone Backup Folder" else "Phone / Google Drive Folder Backup", fontWeight = FontWeight.ExtraBold, color = TextDark)
                    Text(
                        if (collectorMode)
                            "Internet නැතිව/තිබුණත් records phone storage එකේ save වෙනවා. මෙතනින් ඔබ තෝරන phone folder එකට JSON/XLSX copy backup එකක් තියාගන්න පුළුවන්. Google Drive login අවශ්‍ය නැහැ."
                        else
                            "This is the folder-picker method. Drive API sync above is the professional auto-upload method.",
                        color = Muted,
                        fontSize = 12.sp
                    )
                    if (status.lastBackup.isNotBlank()) Text("Last JSON backup: ${status.lastBackup}", color = Muted, fontSize = 12.sp)
                    if (status.lastExcel.isNotBlank()) Text("Last Excel report: ${status.lastExcel}", color = Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(12.dp))
                    OutlineGoldButton(if (collectorMode) "SELECT PHONE BACKUP FOLDER" else "SELECT PHONE/DRIVE FOLDER", Modifier.fillMaxWidth().height(50.dp)) {
                        folderPicker.launch(null)
                    }
                    Spacer(Modifier.height(8.dp))
                    GreenButton(if (collectorMode) "BACKUP PHONE FOLDER NOW" else "BACKUP SELECTED FOLDER NOW", Modifier.fillMaxWidth().height(54.dp)) {
                        val ok = driveBackup.backupAll(settings, customers, routes, collectorInfo, allRecords, pendingPrints)
                        status = driveBackup.status()
                        Toast.makeText(context, if (ok) "Selected backup folder overwritten" else "Select backup folder first", Toast.LENGTH_LONG).show()
                    }
                }
            }
            item {
                PremiumCard {
                    Text("Excel Report", fontWeight = FontWeight.ExtraBold, color = TextDark)
                    Text("Google Drive API creates: Factory Name / excel report / Route / yyyy-mm-dd.xls", color = Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    GreenButton("SAVE TODAY EXCEL\nTO SELECTED FOLDER", Modifier.fillMaxWidth().height(68.dp)) {
                        val routeLabel = routeDisplayLabel(collectorInfo)
                        val uri = driveBackup.saveExcelReport(settings, routeLabel, allRecords.filter { it.date == today() }, todayFileName())
                        status = driveBackup.status()
                        Toast.makeText(context, if (uri != null) "Excel saved to selected folder" else "Select backup folder first", Toast.LENGTH_LONG).show()
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlineGoldButton("EXPORT INTERNAL EXCEL", Modifier.fillMaxWidth().height(54.dp)) {
                        val file = backupExporter.exportCollectionsXlsHtml(allRecords)
                        try {
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(intent, "Open Excel Report"))
                        } catch (e: Exception) {
                            Toast.makeText(context, "Excel saved: ${file.absolutePath}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            item {
                PremiumCard {
                    Text("Email Report", fontWeight = FontWeight.ExtraBold, color = TextDark)
                    Text("Day Finish creates Firestore dailyEmailQueue. A Cloud Function/backend must send the email attachment.", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}


@Composable
fun AboutScreen(settings: FactorySettings) {
    val context = LocalContext.current

    fun openUrl(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(context, "Link open කරන්න බැහැ", Toast.LENGTH_SHORT).show()
        }
    }

    PremiumDarkBackground {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item {
                Spacer(Modifier.height(10.dp))
                Text(
                    "About",
                    color = Color.White,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 25.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            item {
                Card(
                    Modifier
                        .fillMaxWidth()
                        .shadow(18.dp, RoundedCornerShape(26.dp)),
                    shape = RoundedCornerShape(26.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF00180F))
                ) {
                    Image(
                        painterResource(R.drawable.lk_weighing_about_banner),
                        null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(190.dp)
                            .clip(RoundedCornerShape(26.dp))
                            .border(1.dp, Gold.copy(alpha = 0.75f), RoundedCornerShape(26.dp)),
                        contentScale = ContentScale.Crop
                    )
                }
            }

            item {
                PremiumCard {
                    Text(
                        "LK Weighing Solutions",
                        color = TextDark,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 22.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Smart Tea Leaf Weighing & Collection System",
                        color = MainGreen,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "මෙම app එක tea factory route collection, customer management, receipt print, Firebase sync, Google Drive backup සහ daily report පහසුකම් සඳහා නිර්මාණය කර ඇත.",
                        color = TextDark,
                        textAlign = TextAlign.Center,
                        fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            item {
                PremiumCard {
                    Text(
                        "Factory Details",
                        color = TextDark,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 18.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(settings.name, color = MainGreen, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    Text(settings.address, color = Muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(10.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Brush.verticalGradient(listOf(Color(0xFFEAF7EF), Color(0xFFFFFFFF))))
                            .border(1.dp, Gold.copy(alpha = 0.75f), RoundedCornerShape(18.dp))
                            .padding(12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("LK Weighing Solutions - Ratnapura", color = MainGreen, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
                            Spacer(Modifier.height(6.dp))
                            Text("Phone: 0717008553", color = TextDark, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                            Text("Email: tllankaweb@gmail.com", color = Muted, textAlign = TextAlign.Center)
                            Text("Email: lkweighing.ratnapura@gmail.com", color = Muted, textAlign = TextAlign.Center)
                        }
                    }
                }
            }

            item {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(58.dp)
                            .shadow(8.dp, RoundedCornerShape(18.dp))
                            .clip(RoundedCornerShape(18.dp))
                            .background(Brush.verticalGradient(listOf(Color(0xFFE53935), Color(0xFF9B111E))))
                            .border(1.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
                            .clickable { openUrl("https://www.youtube.com/@LK_Weighing_Solutions") },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("YouTube", color = Color.White, fontWeight = FontWeight.ExtraBold)
                    }

                    Box(
                        Modifier
                            .weight(1f)
                            .height(58.dp)
                            .shadow(8.dp, RoundedCornerShape(18.dp))
                            .clip(RoundedCornerShape(18.dp))
                            .background(Brush.verticalGradient(listOf(Color(0xFF1877F2), Color(0xFF0A3B8F))))
                            .border(1.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
                            .clickable { openUrl("https://www.facebook.com/people/LK-Weighing-Solutions/61578465340952/") },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("Facebook", color = Color.White, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }

            item {
                Text(
                    "Designed by LK Weighing Solutions",
                    color = SoftGold,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}


@Composable
fun PremiumDarkBackground(content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF00110B), DeepGreen, MainGreen))), content = content)
}

@Composable
fun PageHeader(title: String, onBack: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(72.dp).background(Brush.horizontalGradient(listOf(DeepGreen, MainGreen, DeepGreen))).padding(horizontal = 16.dp)) {
        Text("‹", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 30.sp, modifier = Modifier.align(Alignment.CenterStart).clickable { onBack() })
        Text(title, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp, modifier = Modifier.align(Alignment.Center), textAlign = TextAlign.Center)
    }
}

@Composable
fun PremiumCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(modifier.fillMaxWidth().shadow(16.dp, RoundedCornerShape(22.dp)), shape = RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = Cream)) {
        Column(Modifier.background(Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFFFF8E8), Color(0xFFF2EAD8)))).border(1.dp, Gold.copy(alpha = 0.62f), RoundedCornerShape(22.dp)).padding(14.dp), content = content)
    }
}

@Composable
fun PremiumField(value: String, onValueChange: (String) -> Unit, label: String, password: Boolean = false, readOnly: Boolean = false, keyboardType: KeyboardType = KeyboardType.Text, modifier: Modifier = Modifier.fillMaxWidth()) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.shadow(5.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)).border(1.dp, Gold.copy(alpha = 0.45f), RoundedCornerShape(16.dp)),
        label = { Text(label, color = Muted, fontSize = 12.sp) },
        singleLine = true,
        readOnly = readOnly,
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        colors = TextFieldDefaults.colors(focusedContainerColor = Cream, unfocusedContainerColor = Cream, disabledContainerColor = Cream, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, cursorColor = MainGreen)
    )
}

@Composable
fun GreenButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.heightIn(min = 54.dp).shadow(10.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)).background(Brush.verticalGradient(listOf(ButtonGreen, DeepGreen))).border(1.dp, Gold.copy(alpha = 0.7f), RoundedCornerShape(16.dp)).clickable { onClick() }, contentAlignment = Alignment.Center) {
        Text(text, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
    }
}

@Composable
fun OutlineGoldButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(Cream).border(1.dp, Gold, RoundedCornerShape(14.dp)).clickable { onClick() }, contentAlignment = Alignment.Center) {
        Text(text, color = TextDark, fontWeight = FontWeight.Bold, fontSize = 12.sp)
    }
}

@Composable
fun CircleIcon(icon: Int) {
    Box(Modifier.size(42.dp).clip(CircleShape).background(Color(0xFFFFF4DC)).border(1.dp, Gold.copy(alpha = 0.4f), CircleShape), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, tint = MainGreen, modifier = Modifier.size(21.dp))
    }
}

@Composable
fun AdminMenuRow(icon: Int, title: String, sub: String, onClick: () -> Unit) {
    PremiumCard(Modifier.clickable { onClick() }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircleIcon(icon)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = TextDark, fontWeight = FontWeight.Bold)
                Text(sub, color = Muted, fontSize = 12.sp)
            }
            Text("›", color = TextDark, fontSize = 24.sp)
        }
    }
}


@Composable
fun PremiumMiniBox(label: String, value: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .height(74.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFFFF3D0))))
            .border(1.dp, Gold.copy(alpha = 0.65f), RoundedCornerShape(18.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(label, color = Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Text(value, color = TextDark, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
        }
    }
}

@Composable
fun RecordRow(record: CollectionRecord) {
    Row(Modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.42f), RoundedCornerShape(12.dp)).border(1.dp, Gold.copy(alpha = 0.25f), RoundedCornerShape(12.dp)).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(record.customerNo, color = TextDark, fontWeight = FontWeight.Bold)
            Text(record.customerName, color = Muted, fontSize = 12.sp)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(String.format(Locale.getDefault(), "%.2f kg", record.netKg), color = MainGreen, fontWeight = FontWeight.Bold)
            Text(record.time, color = Muted, fontSize = 11.sp)
        }
    }
}

@Composable
fun DividerLine() { Box(Modifier.fillMaxWidth().height(1.dp).background(Gold.copy(alpha = 0.25f))) }

@Composable
fun BottomBar(current: Screen, onNav: (Screen) -> Unit) {
    Box(Modifier.fillMaxWidth().shadow(18.dp, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(Cream, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).border(1.dp, Gold.copy(alpha = 0.35f), RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))) {
        NavigationBar(containerColor = Color.Transparent, tonalElevation = 0.dp) {
            NavItem(current == Screen.Home, R.drawable.ic_home, "Home") { onNav(Screen.Home) }
            NavItem(current == Screen.Records, R.drawable.ic_list, "Records") { onNav(Screen.Records) }
            NavItem(current == Screen.Reports, R.drawable.ic_report, "Reports") { onNav(Screen.Reports) }
            NavItem(current in listOf(Screen.AdminLogin, Screen.AdminDashboard, Screen.CustomerRegister, Screen.CustomerEdit, Screen.FactorySettings, Screen.RouteManagement, Screen.DeviceSettings, Screen.Backup, Screen.CollectorSettings, Screen.PendingPrints), R.drawable.ic_shield, "Admin") { onNav(Screen.AdminDashboard) }
            NavItem(current == Screen.About, R.drawable.ic_more, "About") { onNav(Screen.About) }
        }
    }
}

@Composable
fun RowScope.NavItem(selected: Boolean, icon: Int, label: String, onClick: () -> Unit) {
    NavigationBarItem(selected = selected, onClick = onClick, icon = {
        Box(Modifier.shadow(if (selected) 6.dp else 0.dp, RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp)).background(if (selected) MainGreen else Color.Transparent).padding(horizontal = 13.dp, vertical = 7.dp)) {
            Icon(painterResource(icon), null, tint = if (selected) Color.White else Muted, modifier = Modifier.size(22.dp))
        }
    }, label = { Text(label, color = if (selected) MainGreen else Muted, fontSize = 11.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal) }, colors = NavigationBarItemDefaults.colors(indicatorColor = Color.Transparent))
}

@Composable
fun DatePickerPopup(onDate: (String) -> Unit, onClose: () -> Unit) {
    val state = rememberDatePickerState()
    DatePickerDialog(onDismissRequest = onClose, confirmButton = { TextButton(onClick = {
        val millis = state.selectedDateMillis ?: System.currentTimeMillis()
        val formatted = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(millis))
        onDate(formatted)
    }) { Text("OK") } }, dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } }) {
        DatePicker(state = state)
    }
}

@Composable
fun OptionPickerDialog(title: String, options: List<String>, onChoose: (String) -> Unit, onClose: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, title = { Text(title) }, text = {
        LazyColumn(Modifier.heightIn(max = 320.dp)) {
            items(options) { item ->
                Box(Modifier.fillMaxWidth().clickable { onChoose(item) }.padding(vertical = 12.dp)) { Text(item, color = TextDark) }
                DividerLine()
            }
        }
    }, confirmButton = {}, dismissButton = { TextButton(onClick = onClose) { Text("Close") } })
}

fun line32(): String = "--------------------------------"

fun cleanPrintText(value: String): String {
    return value.replace(Regex("[^A-Za-z0-9 .,:;_/@#()+\\-]"), " ").take(32)
}


fun todayFileName(): String = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())

fun nowTime(): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

fun testReceipt57mm(): String {
    return buildString {
        appendLine("LK WEIGHING")
        appendLine("TEA FACTORY")
        appendLine("Ratnapura")
        appendLine("0770000000")
        appendLine(line32())
        appendLine("DATE : ${today()}")
        appendLine("TIME : ${nowTime()}")
        appendLine("CUSTOMER NO : 1001")
        appendLine("CUSTOMER    : TEST CUSTOMER")
        appendLine(line32())
        appendLine("GROSS       : 10.00 kg")
        appendLine("Wathura Bara: 0.30 kg")
        appendLine("Bag Bara    : 0.20 kg")
        appendLine("NET.W: 9.50 kg")
        appendLine(line32())
        append("THANK YOU")
    }
}


fun makeReceipt57mm(factory: FactorySettings, record: CollectionRecord): String {
    val factoryName = cleanPrintText(factory.name)
    val addr = cleanPrintText(factory.address)
    val phone = cleanPrintText(factory.phone)
    val cNo = cleanPrintText(record.customerNo)
    val cName = cleanPrintText(record.customerName)

    return buildString {
        appendLine(factoryName)
        appendLine("TEA FACTORY")
        appendLine(addr)
        appendLine(phone)
        appendLine(line32())
        appendLine("DATE : ${record.date}")
        appendLine("TIME : ${record.time}")
        appendLine("CUSTOMER NO : $cNo")
        appendLine("CUSTOMER    : $cName")
        appendLine(line32())
        appendLine("ROUTE NAME  : ${cleanPrintText(routeDisplayLabel(record.routeNumber, record.routeName))}")
        if (record.bagCount > 0) appendLine("GONI COUNT  : ${record.bagCount}")
        if (record.boxCount > 0) appendLine("PETTI COUNT : ${record.boxCount}")
        appendLine("GROSS       : ${String.format(Locale.getDefault(), "%.2f", record.grossKg)} kg")
        if (record.waterDeductionKg > 0.0) appendLine("Wathura Bara: ${String.format(Locale.getDefault(), "%.2f", record.waterDeductionKg)} kg")
        if (record.bagDeductionKg > 0.0) appendLine("${if (record.itemMode == "පෙට්ටි") "Petti Bara " else "Goni Bara  "}: ${String.format(Locale.getDefault(), "%.2f", record.bagDeductionKg)} kg")
        if (record.boxDeductionKg > 0.0) appendLine("Petti Bara : ${String.format(Locale.getDefault(), "%.2f", record.boxDeductionKg)} kg")
        appendLine("NET.W: ${String.format(Locale.getDefault(), "%.2f", record.netKg)} kg")
        appendLine(line32())
        append("THANK YOU")
    }
}




fun buildDayFinishCsv(records: List<CollectionRecord>): String {
    val routeLabel = records.firstOrNull()?.let { routeDisplayLabel(it.routeNumber, it.routeName) } ?: "All Routes"
    val routeNo = records.firstOrNull()?.routeNumber?.ifBlank { routeNumberFromRoute(routeLabel) } ?: routeNumberFromRoute(routeLabel)
    val routeName = records.firstOrNull()?.routeName?.ifBlank { routeNameFromRoute(routeLabel) } ?: routeNameFromRoute(routeLabel)
    val collector = records.firstOrNull()?.collectorName.orEmpty()
    val gross = records.sumOf { it.grossKg }
    val water = records.sumOf { it.waterDeductionKg }
    val bag = records.sumOf { it.bagDeductionKg }
    val ded = records.sumOf { it.deductionKg }
    val net = records.sumOf { it.netKg }

    val top = listOf(
        listOf("Route No", routeNo),
        listOf("Route Name", routeName),
        listOf("Collector", collector),
        listOf("Records", records.size.toString()),
        emptyList<String>()
    ).joinToString("\n") { row -> row.joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" } }

    val header = "Date,Time,Customer No,Customer Name,Route,Leaf Type,Item Mode,Goni Count,Petti Count,Gross Kg,Wathura Bara Kg,Goni/Petti Bara Kg,Petti Bara Kg,Total Deduction Kg,Net Kg\n"
    val body = records.joinToString("\n") { r ->
        listOf(
            r.date,
            r.time,
            r.customerNo,
            r.customerName,
            routeDisplayLabel(r.routeNumber, r.routeName),
            r.leafType,
            r.itemMode,
            r.bagCount.toString(),
            r.boxCount.toString(),
            String.format(Locale.US, "%.2f", r.grossKg),
            String.format(Locale.US, "%.2f", r.waterDeductionKg),
            String.format(Locale.US, "%.2f", r.bagDeductionKg),
            String.format(Locale.US, "%.2f", r.boxDeductionKg),
            String.format(Locale.US, "%.2f", r.deductionKg),
            String.format(Locale.US, "%.2f", r.netKg)
        ).joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" }
    }
    val total = listOf(
        "TOTAL WEIGHT", "", "", "", "", "", "",
        records.sumOf { it.bagCount }.toString(),
        records.sumOf { it.boxCount }.toString(),
        String.format(Locale.US, "%.2f", gross),
        String.format(Locale.US, "%.2f", water),
        String.format(Locale.US, "%.2f", bag),
        String.format(Locale.US, "%.2f", records.sumOf { it.boxDeductionKg }),
        String.format(Locale.US, "%.2f", ded),
        String.format(Locale.US, "%.2f", net)
    ).joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" }
    return top + "\n" + header + body + "\n" + total
}


fun htmlEsc(v: String): String = v
    .replace("&", "&amp;")
    .replace("<", "&lt;")
    .replace(">", "&gt;")
    .replace("\"", "&quot;")

fun buildDayFinishHtml(settings: FactorySettings, records: List<CollectionRecord>, routeLabel: String): String {
    val routeNo = records.firstOrNull()?.routeNumber?.ifBlank { routeNumberFromRoute(routeLabel) } ?: routeNumberFromRoute(routeLabel)
    val routeName = records.firstOrNull()?.routeName?.ifBlank { routeNameFromRoute(routeLabel) } ?: routeNameFromRoute(routeLabel)
    val collector = records.firstOrNull()?.collectorName.orEmpty()
    val totalGross = records.sumOf { it.grossKg }
    val totalWater = records.sumOf { it.waterDeductionKg }
    val totalBag = records.sumOf { it.bagDeductionKg }
    val totalBox = records.sumOf { it.boxDeductionKg }
    val totalBagCount = records.sumOf { it.bagCount }
    val totalBoxCount = records.sumOf { it.boxCount }
    val totalDeduction = records.sumOf { it.deductionKg }
    val totalNet = records.sumOf { it.netKg }
    val rows = records.joinToString("") { r ->
        """
        <tr>
          <td>${htmlEsc(r.date)}</td><td>${htmlEsc(r.time)}</td><td>${htmlEsc(r.customerNo)}</td><td>${htmlEsc(r.customerName)}</td>
          <td>${htmlEsc(routeDisplayLabel(r.routeNumber, r.routeName))}</td><td>${htmlEsc(r.leafType)}</td>
          <td style='text-align:center'>${r.bagCount}</td><td style='text-align:center'>${r.boxCount}</td>
          <td style='text-align:right'>${String.format(Locale.US, "%.2f", r.grossKg)}</td>
          <td style='text-align:right'>${String.format(Locale.US, "%.2f", r.waterDeductionKg)}</td>
          <td style='text-align:right'>${String.format(Locale.US, "%.2f", r.bagDeductionKg)}</td>
          <td style='text-align:right'>${String.format(Locale.US, "%.2f", r.boxDeductionKg)}</td>
          <td style='text-align:right'>${String.format(Locale.US, "%.2f", r.deductionKg)}</td>
          <td style='text-align:right;font-weight:bold'>${String.format(Locale.US, "%.2f", r.netKg)}</td>
        </tr>
        """.trimIndent()
    }
    return """
        <div style="font-family:Arial, sans-serif; color:#003D25; max-width:1200px; margin:auto;">
          <div style="background:#003D25;color:white;border:3px solid #0B6B3A;border-radius:14px;padding:16px;text-align:center;">
            <div style="font-size:22px;font-weight:800;letter-spacing:.5px;">${htmlEsc(settings.name.ifBlank { "Laksakanda Tea Factory" })}</div>
            <div style="font-size:16px;font-weight:700;margin-top:4px;">DAILY TEA COLLECTION REPORT</div>
            <div style="font-size:12px;margin-top:5px;color:#DFF2E6;">${htmlEsc(settings.address)} | ${htmlEsc(settings.phone)} | ${htmlEsc(settings.email)}</div>
          </div>
          <div style="margin-top:12px;background:#EAF7EF;border:2px solid #006633;border-radius:12px;padding:12px;font-size:14px;line-height:1.8;">
            <b>Route No:</b> <span style="color:#8B6508;font-weight:800">${htmlEsc(routeNo)}</span> &nbsp;&nbsp;
            <b>Route Name:</b> <span style="color:#8B6508;font-weight:800">${htmlEsc(routeName)}</span> &nbsp;&nbsp;
            <b>Collector:</b> <span style="color:#8B6508;font-weight:800">${htmlEsc(collector)}</span> &nbsp;&nbsp;
            <b>Records:</b> <span style="color:#8B6508;font-weight:800">${records.size}</span>
          </div>
          <table cellpadding="7" cellspacing="0" style="border-collapse:collapse;font-size:12px;width:100%;margin-top:12px;border:2px solid #003D25;">
            <thead>
              <tr style="background:#006633;color:white;">
                <th>Date</th><th>Time</th><th>Customer No</th><th>Name</th><th>Route</th><th>Leaf Type</th>
                <th>Goni</th><th>Petti</th><th>Gross kg</th><th>Wathura kg</th><th>Goni kg</th><th>Petti kg</th><th>Deduction kg</th><th>Net kg</th>
              </tr>
            </thead>
            <tbody>
              $rows
              <tr style="background:#003D25;color:white;font-weight:800;">
                <td colspan="6">TOTAL LINE</td>
                <td style="text-align:center">$totalBagCount</td><td style="text-align:center">$totalBoxCount</td>
                <td style="text-align:right">${String.format(Locale.US, "%.2f", totalGross)}</td>
                <td style="text-align:right">${String.format(Locale.US, "%.2f", totalWater)}</td>
                <td style="text-align:right">${String.format(Locale.US, "%.2f", totalBag)}</td>
                <td style="text-align:right">${String.format(Locale.US, "%.2f", totalBox)}</td>
                <td style="text-align:right">${String.format(Locale.US, "%.2f", totalDeduction)}</td>
                <td style="text-align:right">${String.format(Locale.US, "%.2f", totalNet)}</td>
              </tr>
            </tbody>
          </table>
          <div style="margin-top:10px;color:#555;font-size:11px;text-align:center;">XLSX attachment includes the same dark green table with Leaf Type column.</div>
        </div>
    """.trimIndent()
}

fun buildDayFinishExcelHtmlAttachment(settings: FactorySettings, records: List<CollectionRecord>, routeLabel: String): String {
    val routeNo = records.firstOrNull()?.routeNumber?.ifBlank { routeNumberFromRoute(routeLabel) } ?: routeNumberFromRoute(routeLabel)
    val routeName = records.firstOrNull()?.routeName?.ifBlank { routeNameFromRoute(routeLabel) } ?: routeNameFromRoute(routeLabel)
    val collector = records.firstOrNull()?.collectorName.orEmpty()
    val reportDate = if (records.isEmpty()) today() else records.first().date
    val totalGross = records.sumOf { it.grossKg }
    val totalWater = records.sumOf { it.waterDeductionKg }
    val totalBag = records.sumOf { it.bagDeductionKg }
    val totalBox = records.sumOf { it.boxDeductionKg }
    val totalBagCount = records.sumOf { it.bagCount }
    val totalBoxCount = records.sumOf { it.boxCount }
    val totalDeduction = records.sumOf { it.deductionKg }
    val totalNet = records.sumOf { it.netKg }
    val rows = records.joinToString("\n") { r ->
        """
        <tr>
          <td>${htmlEsc(r.date)}</td>
          <td>${htmlEsc(r.time)}</td>
          <td>${htmlEsc(r.customerNo)}</td>
          <td>${htmlEsc(r.customerName)}</td>
          <td>${htmlEsc(routeDisplayLabel(r.routeNumber, r.routeName))}</td>
          <td>${htmlEsc(r.leafType)}</td>
          <td>${htmlEsc(r.itemMode)}</td>
          <td class="num">${r.bagCount}</td>
          <td class="num">${r.boxCount}</td>
          <td class="num">${String.format(Locale.US, "%.2f", r.grossKg)}</td>
          <td class="num">${String.format(Locale.US, "%.2f", r.waterDeductionKg)}</td>
          <td class="num">${String.format(Locale.US, "%.2f", r.bagDeductionKg)}</td>
          <td class="num">${String.format(Locale.US, "%.2f", r.boxDeductionKg)}</td>
          <td class="num">${String.format(Locale.US, "%.2f", r.deductionKg)}</td>
          <td class="num net">${String.format(Locale.US, "%.2f", r.netKg)}</td>
        </tr>
        """.trimIndent()
    }
    return """
    <html>
    <head>
      <meta charset="UTF-8" />
      <style>
        body { font-family: Arial, sans-serif; }
        .title { background:#003D25; color:#FFFFFF; font-size:22px; font-weight:bold; text-align:center; padding:12px; border:2px solid #003D25; }
        .subtitle { background:#006633; color:#FFFFFF; font-size:14px; font-weight:bold; text-align:center; padding:8px; border:1px solid #003D25; }
        .info td { border:1px solid #006633; padding:7px; font-weight:bold; color:#003D25; background:#EAF7EF; }
        table { border-collapse:collapse; width:100%; }
        th { background:#006633; color:#FFFFFF; border:1px solid #003D25; padding:7px; font-weight:bold; text-align:center; }
        td { border:1px solid #0B5D36; padding:6px; }
        .num { text-align:right; mso-number-format:"0.00"; }
        .net { font-weight:bold; color:#003D25; }
        .total td { background:#003D25; color:#FFFFFF; font-weight:bold; border:2px solid #FFFFFF; }
      </style>
    </head>
    <body>
      <table>
        <tr><td colspan="15" class="title">${htmlEsc(settings.name.ifBlank { "Laksakanda Tea Factory" })}</td></tr>
        <tr><td colspan="15" class="subtitle">DAILY TEA COLLECTION REPORT - PREMIUM TABLE</td></tr>
      </table>
      <table class="info">
        <tr>
          <td>Route No</td><td>${htmlEsc(routeNo)}</td><td>Route Name</td><td>${htmlEsc(routeName)}</td><td>Collector</td><td>${htmlEsc(collector)}</td><td>Date</td><td>${htmlEsc(reportDate)}</td>
        </tr>
        <tr>
          <td>Records</td><td>${records.size}</td><td>Goni Count</td><td>$totalBagCount</td><td>Petti Count</td><td>$totalBoxCount</td><td>Total Net kg</td><td>${String.format(Locale.US, "%.2f", totalNet)}</td>
        </tr>
      </table>
      <br/>
      <table>
        <tr>
          <th>Date</th><th>Time</th><th>Customer No</th><th>Customer Name</th><th>Route</th><th>Leaf Type</th><th>Item Mode</th>
          <th>Goni Count</th><th>Petti Count</th><th>Gross kg</th><th>Wathura kg</th><th>Goni/Petti kg</th><th>Petti kg</th><th>Deduction kg</th><th>Net kg</th>
        </tr>
        $rows
        <tr class="total">
          <td colspan="7">TOTAL LINE</td>
          <td class="num">$totalBagCount</td>
          <td class="num">$totalBoxCount</td>
          <td class="num">${String.format(Locale.US, "%.2f", totalGross)}</td>
          <td class="num">${String.format(Locale.US, "%.2f", totalWater)}</td>
          <td class="num">${String.format(Locale.US, "%.2f", totalBag)}</td>
          <td class="num">${String.format(Locale.US, "%.2f", totalBox)}</td>
          <td class="num">${String.format(Locale.US, "%.2f", totalDeduction)}</td>
          <td class="num">${String.format(Locale.US, "%.2f", totalNet)}</td>
        </tr>
      </table>
    </body>
    </html>
    """.trimIndent()
}


suspend fun sendDayFinishWebhook(settings: FactorySettings, records: List<CollectionRecord>, routeLabel: String): Boolean = withContext(Dispatchers.IO) {
    if (settings.email.isBlank() || settings.emailWebhookUrl.isBlank() || records.isEmpty()) return@withContext false

    val payload = JSONObject().apply {
        put("to", settings.email)
        put("toEmail", settings.email)
        put("subject", "${settings.name} - $routeLabel Day Finish Report ${today()}")
        put("htmlBody", buildDayFinishHtml(settings, records, routeLabel))
        put("reportVersion", "V84_6_PREMIUM_XLSX")
        put("xlsxBase64", Base64.encodeToString(buildReportXlsxBytes(settings, records), Base64.NO_WRAP))
        put("xlsxFilename", "day_finish_${todayFileName()}_premium.xlsx")
        put("excelHtml", buildDayFinishExcelHtmlAttachment(settings, records, routeLabel))
        put("excelFilename", "day_finish_${todayFileName()}_premium.xls")
        put("csv", buildDayFinishCsv(records))
        put("filename", "day_finish_${todayFileName()}_backup.csv")
        put("factoryName", settings.name)
        put("route", routeLabel)
        put("recordCount", records.size)
    }.toString()

    try {
        val connection = (URL(settings.emailWebhookUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 20000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        try {
            if (code in 200..299) connection.inputStream.bufferedReader().readText()
            else connection.errorStream?.bufferedReader()?.readText()
        } catch (_: Exception) {
        }
        connection.disconnect()
        code in 200..299
    } catch (_: Exception) {
        false
    }
}


suspend fun sendDayFinishWebhookDebug(settings: FactorySettings, records: List<CollectionRecord>, routeLabel: String): String = withContext(Dispatchers.IO) {
    if (settings.email.isBlank()) return@withContext "FAILED: Factory Email is blank"
    if (settings.emailWebhookUrl.isBlank()) return@withContext "FAILED: Apps Script Web App URL is blank"
    if (records.isEmpty()) return@withContext "FAILED: Records list is empty"

    val payload = JSONObject().apply {
        put("to", settings.email)
        put("toEmail", settings.email)
        put("subject", "${settings.name} - $routeLabel Day Finish Test ${today()}")
        put("htmlBody", buildDayFinishHtml(settings, records, routeLabel))
        put("reportVersion", "V84_6_PREMIUM_XLSX")
        put("xlsxBase64", Base64.encodeToString(buildReportXlsxBytes(settings, records), Base64.NO_WRAP))
        put("xlsxFilename", "day_finish_${todayFileName()}_premium.xlsx")
        put("excelHtml", buildDayFinishExcelHtmlAttachment(settings, records, routeLabel))
        put("excelFilename", "day_finish_${todayFileName()}_premium.xls")
        put("csv", buildDayFinishCsv(records))
        put("filename", "day_finish_${todayFileName()}_backup.csv")
        put("factoryName", settings.name)
        put("route", routeLabel)
        put("recordCount", records.size)
    }.toString()

    try {
        val connection = (URL(settings.emailWebhookUrl.trim()).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 25000
            instanceFollowRedirects = true
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "LaksakandaCollectorAndroid")
        }

        connection.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }

        val code = connection.responseCode
        val body = try {
            if (code in 200..299) connection.inputStream.bufferedReader().readText()
            else connection.errorStream?.bufferedReader()?.readText().orEmpty()
        } catch (e: Exception) {
            "body-read-error: ${e.message}"
        }
        connection.disconnect()

        if (code in 200..299 && body.contains("\"ok\":true", ignoreCase = true)) {
            "OK: Email webhook accepted"
        } else if (code in 200..299) {
            "FAILED: HTTP $code but Apps Script returned: ${body.take(180)}"
        } else {
            "FAILED: HTTP $code ${body.take(180)}"
        }
    } catch (e: Exception) {
        "FAILED: ${e.javaClass.simpleName}: ${e.message ?: "unknown error"}"
    }
}


fun sendDayFinishEmail(context: Context, toEmail: String, reportFile: File) {
    if (toEmail.isBlank()) {
        Toast.makeText(context, "Factory email not set", Toast.LENGTH_LONG).show()
        return
    }

    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", reportFile)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.ms-excel"
            putExtra(Intent.EXTRA_EMAIL, arrayOf(toEmail))
            putExtra(Intent.EXTRA_SUBJECT, "Day Finish Excel Report ${today()}")
            putExtra(Intent.EXTRA_TEXT, "Day Finish Excel report attached.")
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Send Day Finish Email"))
    } catch (e: Exception) {
        Toast.makeText(context, "Email app open failed. Report saved locally.", Toast.LENGTH_LONG).show()
    }
}



fun isInternetAvailable(context: Context): Boolean {
    return try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } catch (_: Exception) {
        false
    }
}

fun routeDisplayLabel(info: CollectorInfo): String = routeDisplayLabel(info.routeNumber, info.routeName)

fun routeDisplayLabel(routeNumber: String, routeName: String): String {
    val rn = routeNumber.trim()
    val nm = routeName.trim()
    return when {
        rn.isNotBlank() && nm.isNotBlank() -> "$rn - $nm"
        rn.isNotBlank() -> rn
        nm.isNotBlank() -> nm
        else -> "All Routes"
    }
}



fun normalizePhone(value: String): String {
    val cleaned = value.trim()
    return if (cleaned.isBlank() || cleaned == "-") "-" else cleaned
}

fun normalizeAddress(value: String): String {
    val cleaned = value.trim()
    return if (cleaned.isBlank() || cleaned == "-") "-" else cleaned
}

fun normalizeCustomerNo(value: String): String {
    val digits = value.filter { it.isDigit() }
    return digits.toIntOrNull()?.toString() ?: digits.trimStart('0').ifBlank { digits.ifBlank { value.trim() } }
}

fun normalizeFactoryId(value: String): String {
    val cleaned = value.trim().ifBlank { "laksakanda" }
    return cleaned.lowercase(Locale.getDefault())
}


fun normalizeRouteNumber(value: String): String {
    val trimmed = value.trim()
    val digits = trimmed.filter { it.isDigit() }
    return if (digits.isNotBlank()) {
        digits.toIntOrNull()?.toString() ?: digits.trimStart('0').ifBlank { digits }
    } else trimmed.uppercase(Locale.getDefault()).removePrefix("R").trimStart('0').ifBlank { trimmed }
}

fun customerRouteNumber(customer: Customer): String = normalizeRouteNumber(routeNumberFromRoute(customer.route))

fun customerUniqueKey(customer: Customer): String {
    return "${customerRouteNumber(customer)}-${customer.customerNo.trim()}"
}

fun customerDocId(customer: Customer): String {
    val routeNo = customerRouteNumber(customer).ifBlank { "0" }
    val customerNo = customer.customerNo.trim()
    return "R${routeNo}-CUST-${customerNo}"
}

fun customerDocId(routeNo: String, customerNo: String): String {
    val rn = normalizeRouteNumber(routeNo).ifBlank { "0" }
    return "R${rn}-CUST-${customerNo.trim()}"
}


fun customerMatchesRoute(customer: Customer, collectorInfo: CollectorInfo): Boolean {
    val activeNo = normalizeRouteNumber(collectorInfo.routeNumber.ifBlank { routeNumberFromRoute(collectorInfo.route) })
    val customerNo = customerRouteNumber(customer)
    if (activeNo.isNotBlank() && customerNo.isNotBlank() && activeNo == customerNo) return true

    val activeName = collectorInfo.routeName.ifBlank { routeNameFromRoute(collectorInfo.route) }.trim()
    val customerName = routeNameFromRoute(customer.route).trim()
    if (activeName.isNotBlank() && customerName.isNotBlank() && activeName.equals(customerName, ignoreCase = true)) return true

    if (activeNo.isBlank() || activeNo.equals("All Routes", ignoreCase = true)) return true
    return false
}

fun routeNumberFromRoute(route: String): String {
    return route.substringBefore(" - ").trim().ifBlank { route.trim() }
}

fun routeNameFromRoute(route: String): String {
    return if (route.contains(" - ")) route.substringAfter(" - ").trim() else route.trim()
}

fun parseRouteQr(raw: String): CollectorInfo? {
    val text = raw.trim()
    if (text.isBlank()) return null

    return try {
        val obj = JSONObject(text)
        val factoryId = obj.optString("factoryId", "laksakanda").ifBlank { "laksakanda" }
        val routeNumber = obj.optString("routeNumber", obj.optString("routeNo", obj.optString("routeId", ""))).trim()
        val routeName = obj.optString("routeName", obj.optString("name", "")).trim()
        val collectorName = obj.optString("collectorName", obj.optString("collector", "")).trim()
        if (routeNumber.isBlank() || routeName.isBlank() || collectorName.isBlank()) null
        else CollectorInfo(
            name = collectorName,
            route = routeDisplayLabel(routeNumber, routeName),
            factoryId = normalizeFactoryId(factoryId),
            routeNumber = routeNumber,
            routeName = routeName,
            collectorName = collectorName
        )
    } catch (_: Exception) {
        val parts = text.split("|", ",").map { it.substringAfter("=").trim() }
        if (parts.size >= 4) {
            val factoryId = parts[0].ifBlank { "laksakanda" }
            val routeNumber = parts[1]
            val routeName = parts[2]
            val collectorName = parts[3]
            if (routeNumber.isBlank() || routeName.isBlank() || collectorName.isBlank()) null
            else CollectorInfo(collectorName, routeDisplayLabel(routeNumber, routeName), normalizeFactoryId(factoryId), routeNumber, routeName, collectorName)
        } else null
    }
}

fun cutoffDateForRetention(retentionDays: Int = 7): String {
    val millis = System.currentTimeMillis() - (retentionDays.toLong() * 24L * 60L * 60L * 1000L)
    return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(millis))
}

fun totalWeight(records: List<CollectionRecord>): String = "${String.format(Locale.getDefault(), "%.2f", records.sumOf { it.netKg })} kg"
