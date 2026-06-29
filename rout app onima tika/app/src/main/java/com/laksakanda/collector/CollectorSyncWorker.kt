package com.laksakanda.collector

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class CollectorSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val store = LocalStore(applicationContext)
        val sync = FirestoreSyncManager(applicationContext)
        val collectorInfo = store.collectorInfo().copy(factoryId = normalizeFactoryId(store.collectorInfo().factoryId))
        var allRecords = store.allRecords()
        var records = store.records()
        var changed = false

        allRecords.filter { it.syncStatus != "Synced" }.forEach { record ->
            val ok = sync.syncRecord(record)
            if (ok) {
                allRecords = allRecords.map { if (it.id == record.id) it.copy(syncStatus = "Synced") else it }
                records = records.map { if (it.id == record.id) it.copy(syncStatus = "Synced") else it }
                changed = true
            }
        }

        if (changed) {
            store.saveAllRecords(allRecords)
            store.saveRecords(records)
        }

        // Owner/Admin app can update Firebase customer list.
        // Route app downloads its active route customer list when internet is available.
        val routeNo = normalizeRouteNumber(collectorInfo.routeNumber.ifBlank { routeNumberFromRoute(collectorInfo.route) })
        if (routeNo.isNotBlank()) {
            val downloaded = sync.downloadCustomersForRoute(collectorInfo.factoryId, routeNo)
            if (downloaded.isNotEmpty()) {
                val existing = store.customers()
                val updated = downloaded + existing.filterNot { customerRouteNumber(it) == routeNo }
                store.saveCustomers(updated.sortedWith(compareBy<Customer> { customerRouteNumber(it).toIntOrNull() ?: Int.MAX_VALUE }.thenBy { it.customerNo.toIntOrNull() ?: Int.MAX_VALUE }))
            }
        }

        return if (allRecords.any { it.syncStatus != "Synced" }) Result.retry() else Result.success()
    }
}
