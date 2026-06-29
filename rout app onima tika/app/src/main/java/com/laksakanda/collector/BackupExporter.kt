
package com.laksakanda.collector

import android.content.Context
import java.io.File

class BackupExporter(private val context: Context) {
    fun exportCollectionsCsv(records: List<CollectionRecord>): File {
        val dir = File(context.filesDir, "Laksakanda")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, "collections_backup.csv")
        val header = "id,date,time,factoryId,routeNumber,routeName,collectorName,customerNo,customerName,route,leafType,itemMode,bagCount,boxCount,grossKg,waterDeductionKg,bagDeductionKg,boxDeductionKg,deductionKg,netKg,source,syncStatus,remarks\n"
        val body = records.joinToString("\n") { r ->
            listOf(
                r.id, r.date, r.time, r.factoryId, r.routeNumber, r.routeName, r.collectorName, r.customerNo, r.customerName, r.route, r.leafType,
                r.itemMode, r.bagCount.toString(), r.boxCount.toString(),
                "%.2f".format(r.grossKg), "%.2f".format(r.waterDeductionKg), "%.2f".format(r.bagDeductionKg), "%.2f".format(r.boxDeductionKg), "%.2f".format(r.deductionKg), "%.2f".format(r.netKg),
                r.source, r.syncStatus, r.remarks
            ).joinToString(",") { it.replace(",", " ") }
        }
        file.writeText(header + body)
        return file
    }

    fun exportCollectionsXlsHtml(records: List<CollectionRecord>): File {
        val dir = File(context.filesDir, "Laksakanda")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, "report_${System.currentTimeMillis()}.xlsx")
        file.writeBytes(buildReportXlsxBytes(FactorySettings(), records))
        return file
    }

    private fun escape(v: String): String {
        return v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    }


}
