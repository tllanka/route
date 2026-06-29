package com.laksakanda.collector

import android.accounts.Account
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInAccount
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.Scope
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Calendar
import java.util.Locale
import java.util.UUID

data class DriveApiStatus(
    val email: String = "",
    val lastUpload: String = "",
    val pendingUpload: Boolean = false,
    val syncedCount: Int = 0,
    val pendingCount: Int = 0,
    val lastError: String = ""
)

class GoogleDriveApiManager(private val context: Context) {
    private val prefs = context.getSharedPreferences("drive_api_v28", Context.MODE_PRIVATE)
    private val scope = "oauth2:https://www.googleapis.com/auth/drive.file"

    private fun defaultWebClientId(): String {
        return try {
            val id = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
            if (id == 0) "" else context.getString(id)
        } catch (_: Exception) {
            ""
        }
    }

    fun signInOptions(): GoogleSignInOptions {
        val builder = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestScopes(Scope("https://www.googleapis.com/auth/drive.file"))

        val webClientId = defaultWebClientId()
        if (webClientId.isNotBlank()) {
            builder.requestIdToken(webClientId)
        }

        return builder.build()
    }

    fun firebaseOnlySignInOptions(): GoogleSignInOptions {
        val builder = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()

        val webClientId = defaultWebClientId()
        if (webClientId.isNotBlank()) {
            builder.requestIdToken(webClientId)
        }

        return builder.build()
    }

    suspend fun signInFirebaseAuth(account: GoogleSignInAccount): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val email = account.email.orEmpty()
        val idToken = account.idToken
        if (idToken.isNullOrBlank()) {
            val msg = "Firebase Auth idToken missing. Re-download google-services.json after enabling Google Auth."
            prefs.edit().putString("lastError", msg).apply()
            return@withContext false to msg
        }
        return@withContext try {
            val credential = GoogleAuthProvider.getCredential(idToken, null)
            FirebaseAuth.getInstance().signInWithCredential(credential).await()
            val signedEmail = FirebaseAuth.getInstance().currentUser?.email ?: email
            prefs.edit().putString("email", signedEmail).putString("lastError", "").apply()
            true to "Firebase Auth signed in: $signedEmail"
        } catch (e: Exception) {
            val msg = "Firebase Auth failed: ${e.message ?: e.javaClass.simpleName}"
            prefs.edit().putString("lastError", msg).apply()
            false to msg
        }
    }

    fun signedInEmail(): String {
        return GoogleSignIn.getLastSignedInAccount(context)?.email ?: prefs.getString("email", "").orEmpty()
    }


    fun signOut(onDone: () -> Unit = {}) {
        try { FirebaseAuth.getInstance().signOut() } catch (_: Exception) {}
        try {
            val client = GoogleSignIn.getClient(context, signInOptions())
            client.signOut().addOnCompleteListener {
                prefs.edit()
                    .putString("email", "")
                    .putString("lastUpload", "")
                    .putBoolean("pendingUpload", false)
                    .putInt("syncedCount", 0)
                    .putInt("pendingCount", 0)
                    .putString("lastError", "")
                    .apply()
                onDone()
            }
        } catch (_: Exception) {
            prefs.edit()
                .putString("email", "")
                .putString("lastUpload", "")
                .putBoolean("pendingUpload", false)
                .putInt("syncedCount", 0)
                .putInt("pendingCount", 0)
                .putString("lastError", "")
                .apply()
            onDone()
        }
    }

    fun status(): DriveApiStatus {
        return DriveApiStatus(
            email = signedInEmail(),
            lastUpload = prefs.getString("lastUpload", "") ?: "",
            pendingUpload = prefs.getBoolean("pendingUpload", false),
            syncedCount = prefs.getInt("syncedCount", 0),
            pendingCount = prefs.getInt("pendingCount", 0),
            lastError = prefs.getString("lastError", "") ?: ""
        )
    }

    fun markPending(count: Int) {
        prefs.edit()
            .putBoolean("pendingUpload", true)
            .putInt("pendingCount", count)
            .putString("lastError", "Offline or Drive upload failed")
            .apply()
    }

    fun isOnline(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    suspend fun uploadAll(
        settings: FactorySettings,
        customers: List<Customer>,
        routes: List<RouteItem>,
        collectorInfo: CollectorInfo,
        allRecords: List<CollectionRecord>,
        pendingPrints: List<PendingPrint>,
        routeLabel: String = collectorInfo.route.ifBlank { "All Routes" },
        todayRecords: List<CollectionRecord> = allRecords.filter { it.date == today() }
    ): Boolean = withContext(Dispatchers.IO) {
        if (!isOnline()) {
            markPending(allRecords.count { it.syncStatus != "Synced" })
            return@withContext false
        }

        val account = GoogleSignIn.getLastSignedInAccount(context)?.account
        if (account == null) {
            prefs.edit().putBoolean("pendingUpload", true).putString("lastError", "Google account not signed in").apply()
            return@withContext false
        }
        val token = getToken(account)
        if (token == null) {
            prefs.edit().putBoolean("pendingUpload", true).putString("lastError", "Google auth token failed. Check OAuth SHA-1/scope/test user.").apply()
            return@withContext false
        }

        return@withContext try {
            val rootId = findOrCreateFolder(token, sanitize(settings.name.ifBlank { "Laksakanda" }), "root")
            val backupId = findOrCreateFolder(token, "backup", rootId)
            val routesRootId = findOrCreateFolder(token, "Routes", rootId)
            val routeId = findOrCreateFolder(token, sanitize(routeLabel.ifBlank { "All Routes" }), routesRootId)
            val excelRootId = findOrCreateFolder(token, "excel report", routeId)
            val pcJsonRootId = findOrCreateFolder(token, "pc json", routeId)

            // Auto clean Google Drive route report data older than 30 days.
            // This uses drive.file scope, so it deletes/trashes only files created by this app.
            try { cleanupOldDriveReports(token, listOf(excelRootId, pcJsonRootId), retentionDays = 30) } catch (_: Exception) {}

            val json = buildBackupJson(settings, customers, routes, collectorInfo, allRecords, pendingPrints).toString(2)
            uploadOrUpdate(token, backupId, "laksakanda_backup.json", "application/json", json.toByteArray(Charsets.UTF_8))

            val excelName = "${todayFileName()}.xlsx"
            val excelBytes = buildReportXlsxBytes(settings, todayRecords)
            uploadOrUpdate(token, excelRootId, excelName, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", excelBytes)

            val pcJsonName = "${todayFileName()}.json"
            val pcJson = buildPcJson(settings, collectorInfo, routeLabel, todayRecords).toString(2)
            uploadOrUpdate(token, pcJsonRootId, pcJsonName, "application/json", pcJson.toByteArray(Charsets.UTF_8))

            // PC software compatible JSON:
            // LK Weighing-TEA LEAF / yyyy-MM-dd / tag / tag.json
            // Existing PC Apps Script reads json.totalKg from this file.
            savePcSoftwareRouteTotalJson(token, settings, collectorInfo, routeLabel, todayRecords)

            prefs.edit()
                .putString("email", account.name ?: "")
                .putString("lastUpload", now())
                .putBoolean("pendingUpload", false)
                .putInt("syncedCount", allRecords.size)
                .putInt("pendingCount", 0)
                .putString("lastError", "")
                .apply()
            true
        } catch (e: Exception) {
            prefs.edit()
                .putBoolean("pendingUpload", true)
                .putInt("pendingCount", allRecords.count { it.syncStatus != "Synced" }.coerceAtLeast(1))
                .putString("lastError", e.message ?: e.javaClass.simpleName)
                .apply()
            false
        }
    }

    private fun getToken(account: Account): String? {
        return try {
            GoogleAuthUtil.getToken(context, account, scope)
        } catch (e: Exception) {
            null
        }
    }

    private fun findOrCreateFolder(token: String, name: String, parentId: String): String {
        findFolder(token, name, parentId)?.let { return it }
        val meta = JSONObject().apply {
            put("name", name)
            put("mimeType", "application/vnd.google-apps.folder")
            put("parents", JSONArray().put(parentId))
        }
        val conn = jsonRequest("https://www.googleapis.com/drive/v3/files?fields=id", token)
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.outputStream.use { it.write(meta.toString().toByteArray(Charsets.UTF_8)) }
        val res = readJson(conn)
        return res.getString("id")
    }

    private fun findFolder(token: String, name: String, parentId: String): String? {
        val q = "mimeType='application/vnd.google-apps.folder' and trashed=false and name='${escapeQuery(name)}' and '${parentId}' in parents"
        val url = "https://www.googleapis.com/drive/v3/files?q=${java.net.URLEncoder.encode(q, "UTF-8")}&fields=files(id,name)&spaces=drive"
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("Authorization", "Bearer $token")
        val res = readJson(conn)
        val files = res.optJSONArray("files") ?: return null
        return if (files.length() > 0) files.getJSONObject(0).getString("id") else null
    }

    private fun findFile(token: String, name: String, parentId: String): String? {
        val q = "mimeType!='application/vnd.google-apps.folder' and trashed=false and name='${escapeQuery(name)}' and '${parentId}' in parents"
        val url = "https://www.googleapis.com/drive/v3/files?q=${java.net.URLEncoder.encode(q, "UTF-8")}&fields=files(id,name)&spaces=drive"
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("Authorization", "Bearer $token")
        val res = readJson(conn)
        val files = res.optJSONArray("files") ?: return null
        return if (files.length() > 0) files.getJSONObject(0).getString("id") else null
    }

    private fun cleanupOldDriveReports(token: String, parentIds: List<String>, retentionDays: Int = 30) {
        val cutoff = cutoffDateString(retentionDays)
        parentIds.forEach { parentId ->
            val files = listFiles(token, parentId)
            files.forEach { file ->
                val name = file.optString("name")
                val datePart = Regex("(\\d{4}-\\d{2}-\\d{2})").find(name)?.value ?: return@forEach
                if (datePart < cutoff) {
                    val id = file.optString("id")
                    if (id.isNotBlank()) deleteDriveFile(token, id)
                }
            }
        }
    }

    private fun cutoffDateString(retentionDays: Int): String {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -retentionDays)
        return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(cal.time)
    }

    private fun listFiles(token: String, parentId: String): List<JSONObject> {
        val q = "mimeType!='application/vnd.google-apps.folder' and trashed=false and '${parentId}' in parents"
        val url = "https://www.googleapis.com/drive/v3/files?q=${java.net.URLEncoder.encode(q, "UTF-8")}&fields=files(id,name)&spaces=drive&pageSize=1000"
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("Authorization", "Bearer $token")
        val res = readJson(conn)
        val arr = res.optJSONArray("files") ?: return emptyList()
        val out = mutableListOf<JSONObject>()
        for (i in 0 until arr.length()) out.add(arr.getJSONObject(i))
        return out
    }

    private fun deleteDriveFile(token: String, fileId: String) {
        val conn = URL("https://www.googleapis.com/drive/v3/files/$fileId").openConnection() as HttpURLConnection
        conn.requestMethod = "DELETE"
        conn.setRequestProperty("Authorization", "Bearer $token")
        if (conn.responseCode !in listOf(200, 202, 204, 404)) {
            throw RuntimeException("Drive cleanup delete failed ${conn.responseCode}")
        }
    }

    private fun uploadOrUpdate(token: String, parentId: String, name: String, mime: String, bytes: ByteArray) {
        val existingId = findFile(token, name, parentId)
        if (existingId == null) {
            multipartUpload(token, "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id", name, parentId, mime, bytes)
        } else {
            mediaUpdate(token, "https://www.googleapis.com/upload/drive/v3/files/$existingId?uploadType=media", mime, bytes)
        }
    }

    private fun multipartUpload(token: String, url: String, name: String, parentId: String, mime: String, bytes: ByteArray) {
        val boundary = "laksakanda_${UUID.randomUUID()}"
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Content-Type", "multipart/related; boundary=$boundary")
        conn.doOutput = true
        val meta = JSONObject().apply {
            put("name", name)
            put("parents", JSONArray().put(parentId))
        }.toString()
        conn.outputStream.use { out ->
            OutputStreamWriter(out, Charsets.UTF_8).use { w ->
                w.write("--$boundary\r\n")
                w.write("Content-Type: application/json; charset=UTF-8\r\n\r\n")
                w.write(meta)
                w.write("\r\n--$boundary\r\n")
                w.write("Content-Type: $mime\r\n\r\n")
                w.flush()
                out.write(bytes)
                out.flush()
                w.write("\r\n--$boundary--\r\n")
            }
        }
        if (conn.responseCode !in 200..299) throw RuntimeException("Drive upload failed ${conn.responseCode}")
    }

    private fun mediaUpdate(token: String, url: String, mime: String, bytes: ByteArray) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "PATCH"
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Content-Type", mime)
        conn.doOutput = true
        conn.outputStream.use { it.write(bytes) }
        if (conn.responseCode !in 200..299) throw RuntimeException("Drive update failed ${conn.responseCode}")
    }

    private fun jsonRequest(url: String, token: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("Authorization", "Bearer $token")
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
        return conn
    }

    private fun readJson(conn: HttpURLConnection): JSONObject {
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (conn.responseCode !in 200..299) throw RuntimeException(text.ifBlank { "HTTP ${conn.responseCode}" })
        return if (text.isBlank()) JSONObject() else JSONObject(text)
    }

    private fun buildBackupJson(
        settings: FactorySettings,
        customers: List<Customer>,
        routes: List<RouteItem>,
        collectorInfo: CollectorInfo,
        allRecords: List<CollectionRecord>,
        pendingPrints: List<PendingPrint>
    ): JSONObject {
        return JSONObject().apply {
            put("backupVersion", 28)
            put("createdAt", now())
            put("factory", JSONObject().apply {
                put("name", settings.name); put("address", settings.address); put("phone", settings.phone); put("email", settings.email); put("logoUri", settings.logoUri)
            })
            put("collector", JSONObject().apply { put("name", collectorInfo.name); put("route", collectorInfo.route) })
            put("customers", JSONArray().apply { customers.forEach { c ->
                put(JSONObject().apply { put("customerNo", c.customerNo); put("name", c.name); put("phone", c.phone); put("route", c.route); put("address", c.address) })
            }})
            put("routes", JSONArray().apply { routes.forEach { r ->
                put(JSONObject().apply { put("id", r.id); put("name", r.name); put("collector", r.collector) })
            }})
            put("records", JSONArray().apply { allRecords.forEach { r -> put(recordJson(r)) } })
            put("pendingPrints", JSONArray().apply { pendingPrints.forEach { p ->
                put(JSONObject().apply { put("id", p.id); put("customerNo", p.customerNo); put("customerName", p.customerName); put("date", p.date); put("time", p.time); put("receiptText", p.receiptText) })
            }})
        }
    }

    private fun recordJson(r: CollectionRecord): JSONObject = JSONObject().apply {
        put("id", r.id); put("customerNo", r.customerNo); put("customerName", r.customerName); put("route", r.route)
        put("leafType", r.leafType); put("itemMode", r.itemMode); put("bagCount", r.bagCount); put("boxCount", r.boxCount)
        put("grossKg", r.grossKg); put("deductionKg", r.deductionKg); put("waterDeductionKg", r.waterDeductionKg); put("bagDeductionKg", r.bagDeductionKg); put("boxDeductionKg", r.boxDeductionKg); put("netKg", r.netKg)
        put("date", r.date); put("time", r.time); put("syncStatus", r.syncStatus); put("source", r.source)
    }



    private fun savePcSoftwareRouteTotalJson(
        token: String,
        settings: FactorySettings,
        collectorInfo: CollectorInfo,
        routeLabel: String,
        records: List<CollectionRecord>
    ) {
        if (records.isEmpty()) return

        val routeNoRaw = records.firstOrNull()?.routeNumber
            ?.ifBlank { collectorInfo.routeNumber }
            ?.ifBlank { routeNumberFromRoute(routeLabel) }
            ?: routeNumberFromRoute(routeLabel)

        val routeNo = normalizeRouteNumber(routeNoRaw)
        if (routeNo.isBlank()) return

        val routeName = records.firstOrNull()?.routeName
            ?.ifBlank { collectorInfo.routeName }
            ?.ifBlank { routeNameFromRoute(routeLabel) }
            ?: routeNameFromRoute(routeLabel)

        val date = records.firstOrNull()?.date ?: todayFileName()
        val totalKg = records.sumOf { it.netKg }

        val json = JSONObject().apply {
            put("type", "pc_soft_route_day_total")
            put("factoryId", normalizeFactoryId(collectorInfo.factoryId.ifBlank { "laksakanda" }))
            put("factoryName", settings.name.ifBlank { "Laksakanda" })
            put("date", date)
            put("routeNumber", routeNo)
            put("routeName", routeName)
            put("routeLabel", routeDisplayLabel(routeNo, routeName))
            put("totalKg", totalKg)
            put("netWeightKg", totalKg)
            put("recordCount", records.size)
            put("finishedAt", now())
        }.toString(2).toByteArray(Charsets.UTF_8)

        // New PC software structure requested:
        // {Factory Folder}/pc soft/{Route No - Route Name}/{date}.json
        // Example:
        // Laksakanda/pc soft/24 - puakpitiya/2026-06-13.json
        //
        // uploadOrUpdate overwrites the same date file if Day Finish is pressed again after 6.00 a.m.
        val factoryRootId = findOrCreateFolder(token, sanitize(settings.name.ifBlank { "Laksakanda" }), "root")
        val pcSoftRootId = findOrCreateFolder(token, "pc soft", factoryRootId)
        val routeFolderName = sanitize(routeDisplayLabel(routeNo, routeName))
        val routeFolderId = findOrCreateFolder(token, routeFolderName, pcSoftRootId)
        uploadOrUpdate(token, routeFolderId, "$date.json", "application/json", json)
    }


    private fun buildPcJson(settings: FactorySettings, collectorInfo: CollectorInfo, routeLabel: String, records: List<CollectionRecord>): JSONObject {
        return JSONObject().apply {
            put("factoryName", settings.name)
            put("factoryId", collectorInfo.factoryId)
            put("route", routeLabel)
            put("routeNumber", collectorInfo.routeNumber)
            put("routeName", collectorInfo.routeName)
            put("collectorName", collectorInfo.collectorName.ifBlank { collectorInfo.name })
            put("date", records.firstOrNull()?.date ?: today())
            put("recordCount", records.size)
            put("totalGrossKg", records.sumOf { it.grossKg })
            put("totalWaterKg", records.sumOf { it.waterDeductionKg })
            put("totalBagKg", records.sumOf { it.bagDeductionKg })
            put("totalNetKg", records.sumOf { it.netKg })
            put("records", JSONArray().apply {
                records.forEach { r ->
                    put(JSONObject().apply {
                        put("id", r.id)
                        put("factoryId", r.factoryId)
                        put("routeNumber", r.routeNumber)
                        put("routeName", r.routeName)
                        put("collectorName", r.collectorName)
                        put("customerNo", r.customerNo)
                        put("customerName", r.customerName)
                        put("grossKg", r.grossKg)
                        put("waterDeductionKg", r.waterDeductionKg)
                        put("bagDeductionKg", r.bagDeductionKg)
                        put("deductionKg", r.deductionKg)
                        put("netKg", r.netKg)
                        put("date", r.date)
                        put("time", r.time)
                        put("source", r.source)
                    })
                }
            })
        }
    }

    private fun buildExcelHtml(settings: FactorySettings, records: List<CollectionRecord>): String {
        val routeLabel = records.firstOrNull()?.let { routeDisplayLabel(it.routeNumber, it.routeName) } ?: "All Routes"
        val routeNo = records.firstOrNull()?.routeNumber?.ifBlank { routeNumberFromRoute(routeLabel) } ?: routeNumberFromRoute(routeLabel)
        val routeName = records.firstOrNull()?.routeName?.ifBlank { routeNameFromRoute(routeLabel) } ?: routeNameFromRoute(routeLabel)
        val collector = records.firstOrNull()?.collectorName.orEmpty()
        val reportDate = records.firstOrNull()?.date ?: todayFileName()

        val rows = records.joinToString("\n") { r ->
            "<tr><td>${esc(r.date)}</td><td>${esc(r.time)}</td><td>${esc(r.customerNo)}</td><td>${esc(r.customerName)}</td><td>${esc(routeDisplayLabel(r.routeNumber, r.routeName))}</td><td class='num'>${fmt(r.grossKg)}</td><td class='num'>${fmt(r.waterDeductionKg)}</td><td class='num'>${fmt(r.bagDeductionKg)}</td><td class='num'>${fmt(r.deductionKg)}</td><td class='num'>${fmt(r.netKg)}</td><td>${esc(r.source)}</td></tr>"
        }
        val gross = records.sumOf { it.grossKg }
        val water = records.sumOf { it.waterDeductionKg }
        val bag = records.sumOf { it.bagDeductionKg }
        val ded = records.sumOf { it.deductionKg }
        val net = records.sumOf { it.netKg }

        return """
        <html><head><meta charset="UTF-8">
        <style>
        body{font-family:Arial,Helvetica,sans-serif;background:#ffffff;color:#123226}
        .title{font-size:24px;font-weight:bold;color:#006633;text-align:center}
        .subtitle{font-size:15px;color:#333;text-align:center}
        .routeBox{margin-top:12px;margin-bottom:14px;padding:10px;border:2px solid #006633;background:#EAF7EF;color:#003D25;font-size:17px;font-weight:bold}
        .routeBox span{color:#8B6508}
        .gap{height:16px}
        table{border-collapse:collapse;font-size:12px;width:100%}
        th{background:#006633;color:white;border:2px solid #004D2F;padding:7px;font-weight:bold;text-align:center}
        td{border:1px solid #006633;padding:6px}
        .num{text-align:right;mso-number-format:"0.00"}
        .total{background:#DFF2E6;color:#003D25;font-weight:bold;border-top:3px solid #006633}
        .total td{border:2px solid #006633}
        </style></head><body>
        <div class="title">${esc(settings.name)} - Tea Collection Excel Report</div>
        <div class="subtitle">${esc(settings.address)} | ${esc(settings.phone)} | ${esc(settings.email)}</div>
        <div class="routeBox">
            Route No: <span>${esc(routeNo)}</span> &nbsp;&nbsp; Route Name: <span>${esc(routeName)}</span> &nbsp;&nbsp; Collector: <span>${esc(collector)}</span> &nbsp;&nbsp; Date: <span>${esc(reportDate)}</span>
        </div>
        <div class="gap"></div>
        <table>
        <tr><th>Date</th><th>Time</th><th>Customer No</th><th>Name</th><th>Route</th><th>Gross kg</th><th>Wathura kg</th><th>Bag kg</th><th>Total Deduction kg</th><th>Net kg</th><th>Source</th></tr>
        $rows
        <tr class="total"><td colspan="5">TOTAL WEIGHT</td><td class="num">${fmt(gross)}</td><td class="num">${fmt(water)}</td><td class="num">${fmt(bag)}</td><td class="num">${fmt(ded)}</td><td class="num">${fmt(net)}</td><td></td></tr>
        </table></body></html>
        """.trimIndent()
    }

    private fun esc(v: String): String = v.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
    private fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v)
    private fun sanitize(v: String): String = v.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "Laksakanda" }
    private fun escapeQuery(v: String): String = v.replace("'", "\\'")
    private fun now(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
}
