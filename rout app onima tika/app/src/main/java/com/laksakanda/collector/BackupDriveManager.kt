package com.laksakanda.collector

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class BackupStatus(
    val selectedUri: String = "",
    val lastBackup: String = "",
    val lastExcel: String = ""
)

class BackupDriveManager(private val context: Context) {
    private val prefs = context.getSharedPreferences("collector_drive_backup_v26", Context.MODE_PRIVATE)

    fun status(): BackupStatus {
        return BackupStatus(
            prefs.getString("folderUri", "") ?: "",
            prefs.getString("lastBackup", "") ?: "",
            prefs.getString("lastExcel", "") ?: ""
        )
    }

    fun saveFolder(uri: Uri) {
        context.contentResolver.takePersistableUriPermission(
            uri,
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        prefs.edit().putString("folderUri", uri.toString()).apply()
    }

    fun backupAll(
        settings: FactorySettings,
        customers: List<Customer>,
        routes: List<RouteItem>,
        collectorInfo: CollectorInfo,
        allRecords: List<CollectionRecord>,
        pendingPrints: List<PendingPrint>
    ): Boolean {
        val root = rootFactoryFolder(settings) ?: return false
        val backupDir = childDir(root, "backup") ?: return false
        val jsonFile = createOrReplaceFile(backupDir, "application/json", "laksakanda_backup.json") ?: return false
        val json = buildBackupJson(settings, customers, routes, collectorInfo, allRecords, pendingPrints)
        context.contentResolver.openOutputStream(jsonFile.uri, "wt")?.use {
            it.write(json.toString(2).toByteArray(Charsets.UTF_8))
        } ?: return false
        prefs.edit().putString("lastBackup", now()).apply()
        return true
    }

    fun saveExcelReport(
        settings: FactorySettings,
        routeName: String,
        records: List<CollectionRecord>,
        fileLabel: String = todayFile()
    ): Uri? {
        val root = rootFactoryFolder(settings) ?: return null
        val routesRoot = childDir(root, "Routes") ?: return null
        val routeFolder = childDir(routesRoot, sanitize(routeName.ifBlank { "All Routes" })) ?: return null
        val excelRoot = childDir(routeFolder, "excel report") ?: return null
        val fileName = "${sanitize(fileLabel)}.xlsx"
        val reportFile = createOrReplaceFile(excelRoot, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", fileName) ?: return null
        val bytes = buildReportXlsxBytes(settings, records)
        context.contentResolver.openOutputStream(reportFile.uri, "w")?.use {
            it.write(bytes)
        } ?: return null
        prefs.edit().putString("lastExcel", now()).apply()
        return reportFile.uri
    }

    fun saveReportExcel(
        settings: FactorySettings,
        routeName: String,
        records: List<CollectionRecord>,
        fromDate: String,
        toDate: String
    ): Uri? {
        val root = rootFactoryFolder(settings) ?: return null
        val reportRoot = childDir(root, "Report") ?: return null
        val routeLabel = sanitize(routeName.ifBlank { "All Routes" })
        val fileName = "${sanitize(fromDate)}_${sanitize(toDate)}_${routeLabel}.xlsx"
        val reportFile = createOrReplaceFile(reportRoot, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", fileName) ?: return null
        val bytes = buildReportXlsxBytes(settings, records)
        context.contentResolver.openOutputStream(reportFile.uri, "w")?.use {
            it.write(bytes)
        } ?: return null
        prefs.edit().putString("lastExcel", now()).apply()
        return reportFile.uri
    }



    fun restoreJson(): JSONObject? {
        val st = status()
        if (st.selectedUri.isBlank()) return null
        val root = DocumentFile.fromTreeUri(context, Uri.parse(st.selectedUri)) ?: return null
        val factory = root.findFileSafe("") ?: root
        // Try current selected root recursively at expected path is not reliable without factory name; handled by UI later.
        return null
    }


    fun savePcJsonReport(
        settings: FactorySettings,
        routeName: String,
        records: List<CollectionRecord>,
        fileLabel: String = todayFile()
    ): Uri? {
        val root = rootFactoryFolder(settings) ?: return null
        val routesRoot = childDir(root, "Routes") ?: return null
        val routeFolder = childDir(routesRoot, sanitize(routeName.ifBlank { "All Routes" })) ?: return null
        val pcRoot = childDir(routeFolder, "pc json") ?: return null
        val fileName = "${sanitize(fileLabel)}.json"
        val jsonFile = createOrReplaceFile(pcRoot, "application/json", fileName) ?: return null
        val json = buildPcJson(settings, routeName, records)
        context.contentResolver.openOutputStream(jsonFile.uri, "wt")?.use {
            it.write(json.toString(2).toByteArray(Charsets.UTF_8))
        } ?: return null
        return jsonFile.uri
    }

    private fun buildPcJson(settings: FactorySettings, routeName: String, records: List<CollectionRecord>): JSONObject {
        return JSONObject().apply {
            put("factoryName", settings.name)
            put("route", routeName)
            put("date", records.firstOrNull()?.date ?: todayFile())
            put("recordCount", records.size)
            put("totalGrossKg", records.sumOf { it.grossKg })
            put("totalWaterKg", records.sumOf { it.waterDeductionKg })
            put("totalBagKg", records.sumOf { it.bagDeductionKg })
            put("totalBoxKg", records.sumOf { it.boxDeductionKg })
            put("totalBagCount", records.sumOf { it.bagCount })
            put("totalBoxCount", records.sumOf { it.boxCount })
            put("totalNetKg", records.sumOf { it.netKg })
            put("records", JSONArray().apply {
                records.forEach { r ->
                    put(JSONObject().apply {
                        put("id", r.id)
                        put("factoryId", r.factoryId)
                        put("routeNumber", r.routeNumber)
                        put("routeName", r.routeName)
                        put("collectorName", r.collectorName)
                        put("itemMode", r.itemMode)
                        put("bagCount", r.bagCount)
                        put("boxCount", r.boxCount)
                        put("customerNo", r.customerNo)
                        put("customerName", r.customerName)
                        put("grossKg", r.grossKg)
                        put("waterDeductionKg", r.waterDeductionKg)
                        put("bagDeductionKg", r.bagDeductionKg)
                        put("boxDeductionKg", r.boxDeductionKg)
                        put("deductionKg", r.deductionKg)
                        put("netKg", r.netKg)
                        put("date", r.date)
                        put("time", r.time)
                    })
                }
            })
        }
    }

    private fun rootFactoryFolder(settings: FactorySettings): DocumentFile? {
        val st = status()
        if (st.selectedUri.isBlank()) return null
        val root = DocumentFile.fromTreeUri(context, Uri.parse(st.selectedUri)) ?: return null
        return childDir(root, sanitize(settings.name.ifBlank { "Laksakanda" }))
    }

    private fun childDir(parent: DocumentFile, name: String): DocumentFile? {
        val found = parent.listFiles().firstOrNull { it.isDirectory && it.name == name }
        if (found != null) return found
        return parent.createDirectory(name)
    }

    private fun createOrReplaceFile(parent: DocumentFile, mime: String, name: String): DocumentFile? {
        parent.listFiles().filter { it.name == name }.forEach { runCatching { it.delete() } }
        return parent.createFile(mime, name)
    }

    private fun DocumentFile.findFileSafe(name: String): DocumentFile? {
        return try { findFile(name) } catch (_: Exception) { null }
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
            put("backupVersion", 26)
            put("createdAt", now())
            put("factory", JSONObject().apply {
                put("name", settings.name); put("address", settings.address); put("phone", settings.phone); put("email", settings.email); put("logoUri", settings.logoUri)
            })
            put("collector", JSONObject().apply { put("name", collectorInfo.name); put("route", collectorInfo.route) })
            put("customers", JSONArray().apply {
                customers.forEach { c -> put(JSONObject().apply {
                    put("customerNo", c.customerNo); put("name", c.name); put("phone", c.phone); put("route", c.route); put("address", c.address); put("lastCollection", c.lastCollection)
                }) }
            })
            put("routes", JSONArray().apply {
                routes.forEach { r -> put(JSONObject().apply { put("id", r.id); put("name", r.name); put("collector", r.collector) }) }
            })
            put("records", JSONArray().apply {
                allRecords.forEach { r -> put(recordJson(r)) }
            })
            put("pendingPrints", JSONArray().apply {
                pendingPrints.forEach { p -> put(JSONObject().apply {
                    put("id", p.id); put("receiptText", p.receiptText); put("customerNo", p.customerNo); put("customerName", p.customerName); put("date", p.date); put("time", p.time)
                }) }
            })
        }
    }

    private fun recordJson(r: CollectionRecord): JSONObject = JSONObject().apply {
        put("id", r.id); put("customerNo", r.customerNo); put("customerName", r.customerName); put("route", r.route)
        put("leafType", r.leafType); put("grossKg", r.grossKg); put("deductionKg", r.deductionKg); put("waterDeductionKg", r.waterDeductionKg); put("bagDeductionKg", r.bagDeductionKg); put("netKg", r.netKg)
        put("remarks", r.remarks); put("date", r.date); put("time", r.time); put("syncStatus", r.syncStatus); put("source", r.source)
    }

    private fun buildExcelHtml(settings: FactorySettings, records: List<CollectionRecord>): String {
        val routeLabel = records.firstOrNull()?.let { routeDisplayLabel(it.routeNumber, it.routeName) } ?: "All Routes"
        val routeNo = records.firstOrNull()?.routeNumber?.ifBlank { routeNumberFromRoute(routeLabel) } ?: routeNumberFromRoute(routeLabel)
        val routeName = records.firstOrNull()?.routeName?.ifBlank { routeNameFromRoute(routeLabel) } ?: routeNameFromRoute(routeLabel)
        val collector = records.firstOrNull()?.collectorName.orEmpty()
        val reportDate = records.firstOrNull()?.date ?: todayFile()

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
            <tr><th>Date</th><th>Time</th><th>Customer No</th><th>Customer Name</th><th>Route</th><th>Gross kg</th><th>Wathura kg</th><th>Bag kg</th><th>Total Deduction kg</th><th>Net kg</th><th>Source</th></tr>
            $rows
            <tr class="total"><td colspan="5">TOTAL WEIGHT</td><td class="num">${fmt(gross)}</td><td class="num">${fmt(water)}</td><td class="num">${fmt(bag)}</td><td class="num">${fmt(ded)}</td><td class="num">${fmt(net)}</td><td></td></tr>
            </table></body></html>
        """.trimIndent()
    }

    private fun esc(v: String): String = v.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
    private fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v)
    private fun sanitize(v: String): String = v.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "Laksakanda" }
    private fun now(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
    private fun todayFile(): String = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
}
