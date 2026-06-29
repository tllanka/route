
package com.laksakanda.collector

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.FieldValue
import kotlinx.coroutines.tasks.await
import java.util.UUID

class FirestoreSyncManager(private val context: Context) {
    private fun dbOrNull(): FirebaseFirestore? {
        return try {
            if (FirebaseApp.getApps(context).isEmpty()) FirebaseApp.initializeApp(context)
            if (FirebaseApp.getApps(context).isEmpty()) null else FirebaseFirestore.getInstance()
        } catch (e: Exception) {
            null
        }
    }

    suspend fun syncRecord(record: CollectionRecord): Boolean {
        val db = dbOrNull() ?: return false
        return try {
            val factoryId = normalizeFactoryId(record.factoryId)
            val routeNo = record.routeNumber.ifBlank { routeNumberFromRoute(record.route).ifBlank { "UNKNOWN" } }
            val routeNm = record.routeName.ifBlank { routeNameFromRoute(record.route) }
            val collectorNm = record.collectorName.ifBlank { "Collector" }
            val day = record.date.ifBlank { today() }

            val data = mapOf(
                "id" to record.id,
                "factoryId" to factoryId,
                "customerNo" to record.customerNo,
                "customerName" to record.customerName,
                "route" to routeDisplayLabel(routeNo, routeNm),
                "routeNumber" to routeNo,
                "routeName" to routeNm,
                "collectorName" to collectorNm,
                "leafType" to record.leafType,
                "grossKg" to record.grossKg,
                "deductionKg" to record.deductionKg,
                "waterDeductionKg" to record.waterDeductionKg,
                "bagDeductionKg" to record.bagDeductionKg,
                "boxDeductionKg" to record.boxDeductionKg,
                "itemMode" to record.itemMode,
                "bagCount" to record.bagCount,
                "boxCount" to record.boxCount,
                "netKg" to record.netKg,
                "remarks" to record.remarks,
                "date" to day,
                "time" to record.time,
                "syncStatus" to "Synced",
                "source" to record.source,
                "createdAt" to System.currentTimeMillis(),
                "retentionDays" to 7
            )

            val routeDoc = db.collection("factories")
                .document(factoryId)
                .collection("routes")
                .document(routeNo)

            routeDoc.set(
                mapOf(
                    "factoryId" to factoryId,
                    "routeNumber" to routeNo,
                    "routeName" to routeNm,
                    "collectorName" to collectorNm,
                    "active" to true,
                    "updatedAt" to System.currentTimeMillis()
                ),
                SetOptions.merge()
            ).await()

            db.collection("factories")
                .document(factoryId)
                .collection("routeCollections")
                .document(routeNo)
                .collection("days")
                .document(day)
                .collection("records")
                .document(record.id)
                .set(data)
                .await()

            // v82: PC JSON marker must be written even if the summary query fails.
            // Some Firestore rules allow record write but reject collector-side aggregate reads;
            // in that case the old code stopped before pcJson was written.
            try { syncPcJsonMarkerIncremental(factoryId, routeNo, routeNm, collectorNm, day, data) } catch (_: Exception) {}
            try { syncDailySummary(factoryId, routeNo, routeNm, collectorNm, day) } catch (_: Exception) {}
            try { syncPcJsonMarker(factoryId, routeNo, day, data) } catch (_: Exception) {}
            true
        } catch (e: Exception) {
            false
        }
    }

    private suspend fun syncPcJsonMarkerIncremental(
        factoryId: String,
        routeNo: String,
        routeName: String,
        collectorName: String,
        day: String,
        latestRecord: Map<String, Any>
    ) {
        val db = dbOrNull() ?: return
        val routeLabel = routeDisplayLabel(routeNo, routeName)
        val gross = (latestRecord["grossKg"] as? Number)?.toDouble() ?: 0.0
        val water = (latestRecord["waterDeductionKg"] as? Number)?.toDouble() ?: 0.0
        val bag = (latestRecord["bagDeductionKg"] as? Number)?.toDouble() ?: 0.0
        val box = (latestRecord["boxDeductionKg"] as? Number)?.toDouble() ?: 0.0
        val deduction = (latestRecord["deductionKg"] as? Number)?.toDouble() ?: 0.0
        val net = (latestRecord["netKg"] as? Number)?.toDouble() ?: 0.0
        val now = System.currentTimeMillis()

        // v83: no transaction / no aggregate read.
        // The record write already proves auth/rules are OK. This simple merge write is the
        // safest way to force pcJson creation on route phones and it works with Firestore's
        // offline queue as well.
        db.collection("factories")
            .document(factoryId)
            .collection("pcJson")
            .document(routeNo)
            .collection("days")
            .document(day)
            .set(
                mapOf(
                    "type" to "pc_soft_route_day_total",
                    "factoryId" to factoryId,
                    "routeNumber" to routeNo,
                    "routeName" to routeName,
                    "routeLabel" to routeLabel,
                    "collectorName" to collectorName,
                    "date" to day,
                    "totalKg" to FieldValue.increment(net),
                    "netWeightKg" to FieldValue.increment(net),
                    "totalGrossKg" to FieldValue.increment(gross),
                    "totalWaterKg" to FieldValue.increment(water),
                    "totalBagKg" to FieldValue.increment(bag),
                    "totalBoxKg" to FieldValue.increment(box),
                    "totalDeductionKg" to FieldValue.increment(deduction),
                    "recordCount" to FieldValue.increment(1),
                    "latestRecord" to latestRecord,
                    "updatedAt" to now,
                    "retentionDays" to 7,
                    "pcSoftwareStatus" to "ready",
                    "syncMethod" to "direct_increment_v83"
                ),
                SetOptions.merge()
            )
            .await()
    }

    private suspend fun syncDailySummary(factoryId: String, routeNo: String, routeName: String, collectorName: String, day: String) {
        val db = dbOrNull() ?: return
        val records = db.collection("factories")
            .document(factoryId)
            .collection("routeCollections")
            .document(routeNo)
            .collection("days")
            .document(day)
            .collection("records")
            .get()
            .await()
            .documents

        val recordCount = records.size
        val totalGross = records.sumOf { it.getDouble("grossKg") ?: 0.0 }
        val totalWater = records.sumOf { it.getDouble("waterDeductionKg") ?: 0.0 }
        val totalBag = records.sumOf { it.getDouble("bagDeductionKg") ?: 0.0 }
        val totalNet = records.sumOf { it.getDouble("netKg") ?: 0.0 }

        db.collection("factories")
            .document(factoryId)
            .collection("routeCollections")
            .document(routeNo)
            .collection("days")
            .document(day)
            .set(
                mapOf(
                    "factoryId" to factoryId,
                    "routeNumber" to routeNo,
                    "routeName" to routeName,
                    "collectorName" to collectorName,
                    "date" to day,
                    "recordCount" to recordCount,
                    "totalGrossKg" to totalGross,
                    "totalWaterKg" to totalWater,
                    "totalBagKg" to totalBag,
                    "totalNetKg" to totalNet,
                    "lastSyncAt" to System.currentTimeMillis(),
                    "retentionDays" to 7
                ),
                SetOptions.merge()
            )
            .await()
    }

    private suspend fun syncPcJsonMarker(factoryId: String, routeNo: String, day: String, latestRecord: Map<String, Any>) {
        val db = dbOrNull() ?: return

        val records = db.collection("factories")
            .document(factoryId)
            .collection("routeCollections")
            .document(routeNo)
            .collection("days")
            .document(day)
            .collection("records")
            .get()
            .await()
            .documents

        val routeName = (latestRecord["routeName"] as? String).orEmpty()
        val routeLabel = routeDisplayLabel(routeNo, routeName)
        val recordCount = records.size
        val totalGross = records.sumOf { it.getDouble("grossKg") ?: 0.0 }
        val totalWater = records.sumOf { it.getDouble("waterDeductionKg") ?: 0.0 }
        val totalBag = records.sumOf { it.getDouble("bagDeductionKg") ?: 0.0 }
        val totalBox = records.sumOf { it.getDouble("boxDeductionKg") ?: 0.0 }
        val totalDeduction = records.sumOf { it.getDouble("deductionKg") ?: 0.0 }
        val totalNet = records.sumOf { it.getDouble("netKg") ?: 0.0 }

        db.collection("factories")
            .document(factoryId)
            .collection("pcJson")
            .document(routeNo)
            .collection("days")
            .document(day)
            .set(
                mapOf(
                    "type" to "pc_soft_route_day_total",
                    "factoryId" to factoryId,
                    "routeNumber" to routeNo,
                    "routeName" to routeName,
                    "routeLabel" to routeLabel,
                    "date" to day,
                    "totalKg" to totalNet,
                    "netWeightKg" to totalNet,
                    "totalGrossKg" to totalGross,
                    "totalWaterKg" to totalWater,
                    "totalBagKg" to totalBag,
                    "totalBoxKg" to totalBox,
                    "totalDeductionKg" to totalDeduction,
                    "recordCount" to recordCount,
                    "latestRecord" to latestRecord,
                    "updatedAt" to System.currentTimeMillis(),
                    "retentionDays" to 7,
                    "pcSoftwareStatus" to "ready"
                ),
                SetOptions.merge()
            )
            .await()
    }

    suspend fun syncCustomer(customer: Customer): Boolean {
        val db = dbOrNull() ?: return false
        return try {
            val data = mapOf(
                "customerNo" to customer.customerNo,
                "name" to customer.name,
                "phone" to normalizePhone(customer.phone),
                "route" to customer.route,
                "routeNumber" to normalizeRouteNumber(routeNumberFromRoute(customer.route)),
                "routeName" to routeNameFromRoute(customer.route),
                "address" to normalizeAddress(customer.address),
                "lastCollection" to customer.lastCollection,
                "updatedAt" to System.currentTimeMillis()
            )
            db.collection("factories")
                .document("laksakanda")
                .collection("customers")
                .document(customerDocId(customer))
                .set(data)
                .await()

            val routeNo = normalizeRouteNumber(routeNumberFromRoute(customer.route))
            if (routeNo.isNotBlank()) {
                db.collection("factories")
                    .document("laksakanda")
                    .collection("routeCustomers")
                    .document(routeNo)
                    .collection("customers")
                    .document(customerDocId(customer))
                    .set(data)
                    .await()
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    suspend fun deleteCustomer(customer: Customer): Boolean {
        val db = dbOrNull() ?: return false
        val routeNo = normalizeRouteNumber(routeNumberFromRoute(customer.route))
        val docId = customerDocId(customer)
        return try {
            db.collection("factories")
                .document("laksakanda")
                .collection("customers")
                .document(docId)
                .delete()
                .await()

            if (routeNo.isNotBlank()) {
                db.collection("factories")
                    .document("laksakanda")
                    .collection("routeCustomers")
                    .document(routeNo)
                    .collection("customers")
                    .document(docId)
                    .delete()
                    .await()
            }
            true
        } catch (e: Exception) {
            false
        }
    }


    suspend fun queueDailyEmailReport(settings: FactorySettings, records: List<CollectionRecord>, routeLabel: String): Boolean {
        val db = dbOrNull() ?: return false
        return try {
            val totalGross = records.sumOf { it.grossKg }
            val totalDeduction = records.sumOf { it.deductionKg }
            val totalNet = records.sumOf { it.netKg }
            val data = mapOf(
                "factoryName" to settings.name,
                "factoryEmail" to settings.email,
                "toEmail" to settings.email,
                "emailTo" to settings.email,
                "route" to routeLabel,
                "factoryId" to normalizeFactoryId(records.firstOrNull()?.factoryId ?: "laksakanda"),
                "routeNumber" to (records.firstOrNull()?.routeNumber ?: routeNumberFromRoute(routeLabel)),
                "routeName" to (records.firstOrNull()?.routeName ?: routeNameFromRoute(routeLabel)),
                "collectorName" to (records.firstOrNull()?.collectorName ?: ""),
                "date" to (records.firstOrNull()?.date ?: ""),
                "recordCount" to records.size,
                "totalGrossKg" to totalGross,
                "totalDeductionKg" to totalDeduction,
                "totalNetKg" to totalNet,
                "status" to "pending",
                "type" to "day_finish_excel_report",
                "createdAt" to System.currentTimeMillis(),
                "records" to records.map { r ->
                    mapOf(
                        "customerNo" to r.customerNo,
                        "customerName" to r.customerName,
                        "route" to r.route,
                        "routeNumber" to r.routeNumber,
                        "routeName" to r.routeName,
                        "collectorName" to r.collectorName,
                        "factoryId" to normalizeFactoryId(r.factoryId),
                        "grossKg" to r.grossKg,
                        "deductionKg" to r.deductionKg,
                        "waterDeductionKg" to r.waterDeductionKg,
                        "bagDeductionKg" to r.bagDeductionKg,
                        "netKg" to r.netKg,
                        "date" to r.date,
                        "time" to r.time
                    )
                }
            )
            db.collection("factories")
                .document("laksakanda")
                .collection("dailyEmailQueue")
                .document("REPORT-${System.currentTimeMillis()}")
                .set(data)
                .await()
            true
        } catch (e: Exception) {
            false
        }
    }


    suspend fun cleanupOldRouteData(retentionDays: Int = 7): Boolean {
        val db = dbOrNull() ?: return false
        val cutoff = cutoffDateForRetention(retentionDays)
        return try {
            val factories = db.collection("factories").get().await().documents
            factories.forEach { factoryDoc ->
                val factoryId = factoryDoc.id
                val routes = db.collection("factories")
                    .document(factoryId)
                    .collection("routeCollections")
                    .get()
                    .await()
                    .documents

                routes.forEach { routeDoc ->
                    val routeNo = routeDoc.id
                    val days = db.collection("factories")
                        .document(factoryId)
                        .collection("routeCollections")
                        .document(routeNo)
                        .collection("days")
                        .get()
                        .await()
                        .documents

                    days.filter { it.id < cutoff }.forEach { dayDoc ->
                        val recordsRef = db.collection("factories")
                            .document(factoryId)
                            .collection("routeCollections")
                            .document(routeNo)
                            .collection("days")
                            .document(dayDoc.id)
                            .collection("records")

                        val oldRecords = recordsRef.get().await().documents
                        oldRecords.forEach { it.reference.delete().await() }

                        // Delete raw day document after raw records are deleted.
                        dayDoc.reference.delete().await()

                        // Delete matching PC JSON marker for the same old day.
                        try {
                            db.collection("factories")
                                .document(factoryId)
                                .collection("pcJson")
                                .document(routeNo)
                                .collection("days")
                                .document(dayDoc.id)
                                .delete()
                                .await()
                        } catch (_: Exception) {}
                    }
                }
            }
            true
        } catch (e: Exception) {
            false
        }
    }


    suspend fun downloadCustomersForRoute(factoryIdInput: String, routeNoInput: String): List<Customer> {
        val db = dbOrNull() ?: return emptyList()
        val factoryId = normalizeFactoryId(factoryIdInput.ifBlank { "laksakanda" })
        val routeNo = normalizeRouteNumber(routeNoInput)
        if (routeNo.isBlank()) return emptyList()
        return try {
            val docs = db.collection("factories")
                .document(factoryId)
                .collection("routeCustomers")
                .document(routeNo)
                .collection("customers")
                .get()
                .await()
                .documents

            docs.mapNotNull { d ->
                val customerNo = d.getString("customerNo") ?: return@mapNotNull null
                val name = d.getString("name") ?: return@mapNotNull null
                val rNo = normalizeRouteNumber(d.getString("routeNumber") ?: routeNo)
                val rName = d.getString("routeName") ?: ""
                Customer(
                    customerNo = normalizeCustomerNo(customerNo),
                    name = name,
                    phone = normalizePhone(d.getString("phone") ?: "-"),
                    route = routeDisplayLabel(rNo, rName),
                    address = normalizeAddress(d.getString("address") ?: ""),
                    lastCollection = d.getString("lastCollection") ?: ""
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }


    suspend fun queueNewCustomerRequest(customer: Customer, collectorInfo: CollectorInfo): Boolean {
        val db = dbOrNull() ?: return false
        return try {
            val routeNo = normalizeRouteNumber(collectorInfo.routeNumber.ifBlank { routeNumberFromRoute(customer.route) })
            val routeName = collectorInfo.routeName.ifBlank { routeNameFromRoute(customer.route) }
            val docId = UUID.randomUUID().toString()
            val data = mapOf(
                "id" to docId,
                "factoryId" to normalizeFactoryId(collectorInfo.factoryId),
                "routeNumber" to routeNo,
                "routeName" to routeName,
                "route" to routeDisplayLabel(routeNo, routeName),
                "collectorName" to collectorInfo.collectorName.ifBlank { collectorInfo.name },
                "customerNo" to "",
                "tempCustomerNo" to customer.customerNo,
                "customerName" to customer.name,
                "name" to customer.name,
                "phone" to normalizePhone(customer.phone),
                "address" to normalizeAddress(customer.address),
                "status" to "pending",
                "createdAt" to System.currentTimeMillis(),
                "source" to "route_app"
            )
            db.collection("factories")
                .document("laksakanda")
                .collection("newCustomerRequests")
                .document(docId)
                .set(data)
                .await()
            true
        } catch (e: Exception) {
            false
        }
    }

    suspend fun checkConnection(): Boolean {
        val db = dbOrNull() ?: return false
        return try {
            val email = FirebaseAuth.getInstance().currentUser?.email?.trim().orEmpty()
            if (email.isBlank()) return false

            val allowed = db.collection("factories")
                .document("laksakanda")
                .collection("allowedUsers")
                .document(email)
                .get()
                .await()

            if (!allowed.exists()) return false
            val active = allowed.getBoolean("active") ?: false
            active
        } catch (e: Exception) {
            false
        }
    }
}
