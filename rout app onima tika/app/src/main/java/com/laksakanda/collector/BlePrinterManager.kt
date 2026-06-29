package com.laksakanda.collector

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.coroutines.resume

data class BlePrinterItem(val name: String, val address: String)

class BlePrinterManager(private val context: Context) {
    private val printerServiceUuids = listOf(
        UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb"),
        UUID.fromString("0000ff00-0000-1000-8000-00805f9b34fb"),
        UUID.fromString("000018f0-0000-1000-8000-00805f9b34fb"),
        UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
    )

    @SuppressLint("MissingPermission")
    private fun adapter(): BluetoothAdapter? = BluetoothAdapter.getDefaultAdapter()

    @SuppressLint("MissingPermission")
    suspend fun scanPrinters(timeoutMs: Long = 8000): List<BlePrinterItem> = withContext(Dispatchers.IO) {
        val btAdapter = adapter() ?: return@withContext emptyList()
        if (!btAdapter.isEnabled) return@withContext emptyList()
        val scanner = btAdapter.bluetoothLeScanner ?: return@withContext emptyList()

        val found = linkedMapOf<String, BlePrinterItem>()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val name = device.name ?: result.scanRecord?.deviceName ?: "BLE Printer"
                found[device.address] = BlePrinterItem(name, device.address)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { result ->
                    val device = result.device ?: return@forEach
                    val name = device.name ?: result.scanRecord?.deviceName ?: "BLE Printer"
                    found[device.address] = BlePrinterItem(name, device.address)
                }
            }
        }

        try {
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            scanner.startScan(null, settings, callback)
            delay(timeoutMs)
        } catch (_: Exception) {
        } finally {
            try { scanner.stopScan(callback) } catch (_: Exception) {}
        }

        found.values.toList()
    }

    @SuppressLint("MissingPermission")
    suspend fun ping(address: String): Boolean = withContext(Dispatchers.IO) {
        val btAdapter = adapter() ?: return@withContext false
        if (!btAdapter.isEnabled || address.isBlank()) return@withContext false

        val device = try { btAdapter.getRemoteDevice(address) } catch (_: Exception) { null }
            ?: return@withContext false
        val result = connect(device) ?: return@withContext false
        val (gatt, _) = result
        try {
            gatt.disconnect()
            gatt.close()
        } catch (_: Exception) {
        }
        true
    }

    @SuppressLint("MissingPermission")
    suspend fun print(address: String, text: String): Boolean {
        return printWithLogo(address, text, "")
    }

    @SuppressLint("MissingPermission")
    suspend fun printWithLogo(address: String, text: String, logoUri: String): Boolean = withContext(Dispatchers.IO) {
        val btAdapter = adapter() ?: return@withContext false
        if (!btAdapter.isEnabled || address.isBlank()) return@withContext false

        val device = try { btAdapter.getRemoteDevice(address) } catch (_: Exception) { null }
            ?: return@withContext false
        val result = connect(device) ?: return@withContext false
        val (gatt, characteristic) = result

        return@withContext try {
            val data = buildEnglishBytesWithLogo(text, logoUri)
            writeChunks(gatt, characteristic, data)
        } catch (_: Exception) {
            false
        } finally {
            try {
                gatt.disconnect()
                gatt.close()
            } catch (_: Exception) {
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun connect(device: BluetoothDevice): Pair<BluetoothGatt, BluetoothGattCharacteristic>? {
        return suspendCancellableCoroutine { continuation ->
            var gattRef: BluetoothGatt? = null

            val callback = object : BluetoothGattCallback() {
                override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        if (continuation.isActive) continuation.resume(null)
                        return
                    }

                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        gatt.discoverServices()
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        if (continuation.isActive) continuation.resume(null)
                    }
                }

                override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        if (continuation.isActive) continuation.resume(null)
                        return
                    }

                    val writable = findWritableCharacteristic(gatt)
                    if (continuation.isActive) {
                        continuation.resume(if (writable != null) gatt to writable else null)
                    }
                }
            }

            gattRef = try {
                device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            } catch (_: Exception) {
                null
            }

            if (gattRef == null && continuation.isActive) {
                continuation.resume(null)
            }

            continuation.invokeOnCancellation {
                try { gattRef?.close() } catch (_: Exception) {}
            }
        }
    }

    private fun findWritableCharacteristic(gatt: BluetoothGatt): BluetoothGattCharacteristic? {
        for (uuid in printerServiceUuids) {
            val service = gatt.getService(uuid) ?: continue
            val characteristic = service.characteristics.firstOrNull { c ->
                val properties = c.properties
                (properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0 ||
                    (properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
            }
            if (characteristic != null) return characteristic
        }

        for (service in gatt.services) {
            val characteristic = service.characteristics.firstOrNull { c ->
                val properties = c.properties
                (properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0 ||
                    (properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
            }
            if (characteristic != null) return characteristic
        }

        return null
    }

    @SuppressLint("MissingPermission")
    private suspend fun writeChunks(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        data: ByteArray
    ): Boolean {
        val chunkSize = 20
        var offset = 0

        while (offset < data.size) {
            val end = minOf(offset + chunkSize, data.size)
            val chunk = data.copyOfRange(offset, end)

            characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            characteristic.value = chunk

            val started = try { gatt.writeCharacteristic(characteristic) } catch (_: Exception) { false }
            if (!started) return false

            delay(35)
            offset = end
        }

        return true
    }


    @SuppressLint("MissingPermission")
    suspend fun readBleScaleOnce(address: String, timeoutMs: Long = 4500): String? = withContext(Dispatchers.IO) {
        val btAdapter = adapter() ?: return@withContext null
        if (!btAdapter.isEnabled || address.isBlank()) return@withContext null

        val device = try { btAdapter.getRemoteDevice(address) } catch (_: Exception) { null }
            ?: return@withContext null

        val result = CompletableDeferred<String?>()
        var gattRef: BluetoothGatt? = null

        fun complete(value: String?) {
            if (!result.isCompleted) result.complete(value)
        }

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    complete(null)
                    return
                }
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    try { gatt.discoverServices() } catch (_: Exception) { complete(null) }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    complete(null)
                }
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    complete(null)
                    return
                }

                val characteristic = findScaleReadableCharacteristic(gatt)
                if (characteristic == null) {
                    complete(null)
                    return
                }

                val props = characteristic.properties
                val canRead = (props and BluetoothGattCharacteristic.PROPERTY_READ) != 0
                val canNotify = (props and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 ||
                    (props and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0

                if (canNotify) {
                    try {
                        gatt.setCharacteristicNotification(characteristic, true)
                        val cccd = characteristic.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
                        if (cccd != null) {
                            cccd.value = if ((props and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) {
                                BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                            } else {
                                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                            }
                            try { gatt.writeDescriptor(cccd) } catch (_: Exception) {}
                        }
                    } catch (_: Exception) {}
                }

                if (canRead) {
                    try {
                        val started = gatt.readCharacteristic(characteristic)
                        if (!started && !canNotify) complete(null)
                    } catch (_: Exception) {
                        if (!canNotify) complete(null)
                    }
                }

                if (!canRead && !canNotify) complete(null)
            }

            @Deprecated("Deprecated in Java")
            override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    complete(characteristic.value?.toString(Charsets.UTF_8)?.trim())
                } else {
                    complete(null)
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                val raw = characteristic.value?.toString(Charsets.UTF_8)?.trim()
                if (!raw.isNullOrBlank()) complete(raw)
            }
        }

        gattRef = try { device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE) } catch (_: Exception) { null }
        if (gattRef == null) return@withContext null

        val value = try { withTimeoutOrNull(timeoutMs) { result.await() } } catch (_: Exception) { null }

        try { gattRef?.disconnect() } catch (_: Exception) {}
        try { gattRef?.close() } catch (_: Exception) {}
        value
    }

    private fun findScaleReadableCharacteristic(gatt: BluetoothGatt): BluetoothGattCharacteristic? {
        val all = gatt.services.flatMap { service -> service.characteristics }
        val likely = all.firstOrNull { characteristic ->
            val uuid = characteristic.uuid.toString().lowercase()
            val props = characteristic.properties
            val readable = (props and BluetoothGattCharacteristic.PROPERTY_READ) != 0 ||
                (props and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 ||
                (props and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0

            readable && (
                uuid.contains("ffe1") ||
                    uuid.contains("fff1") ||
                    uuid.contains("ffe2") ||
                    uuid.contains("2a9d") ||
                    uuid.contains("2a1d")
                )
        }
        if (likely != null) return likely

        return all.firstOrNull { characteristic ->
            val props = characteristic.properties
            (props and BluetoothGattCharacteristic.PROPERTY_READ) != 0 ||
                (props and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0 ||
                (props and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
        }
    }

    private fun buildEnglishBytesWithLogo(text: String, logoUri: String): ByteArray {
        val safe = text
            .replace("\r", "")
            .replace(Regex("[^A-Za-z0-9 .,:;_/@#()+\\-\\n]"), " ")

        val lines = safe.lines().filter { it.isNotBlank() }
        val factoryName = lines.getOrNull(0).orEmpty()
        val factoryType = lines.getOrNull(1)?.ifBlank { "TEA FACTORY" } ?: "TEA FACTORY"
        val address = lines.getOrNull(2).orEmpty()
        val phone = lines.getOrNull(3).orEmpty()
        val detailLines = if (lines.size > 4) lines.drop(4) else emptyList()

        fun normalizeNet(value: String): String {
            return value.replace("NET WEIGHT", "NET.W")
                .replace("NET.W       :", "NET.W:")
                .replace("NET.W      :", "NET.W:")
                .replace("NET.W     :", "NET.W:")
                .replace("NET.W    :", "NET.W:")
                .replace("NET.W   :", "NET.W:")
                .replace("NET.W  :", "NET.W:")
                .replace("NET.W :", "NET.W:")
        }

        val netLine = detailLines.firstOrNull {
            it.uppercase().contains("NET.W") || it.uppercase().contains("NET WEIGHT")
        }?.let { normalizeNet(it) }.orEmpty()

        val leftLines = detailLines.filterNot {
            it.uppercase().contains("NET.W") ||
                it.uppercase().contains("NET WEIGHT") ||
                it.uppercase().contains("THANK YOU")
        }

        val logoBytes = buildLogoBytes(context, logoUri)
        val logoBlock = if (logoBytes.isEmpty()) byteArrayOf(0x1B, 0x40) else logoBytes

        fun ascii(value: String): ByteArray = value.toByteArray(Charsets.US_ASCII)

        return logoBlock +
            byteArrayOf(0x1B, 0x61, 0x01) +          // CENTER: factory header section
            byteArrayOf(0x1B, 0x21, 0x00) +          // normal/small size
            ascii("$factoryName $factoryType\n") +   // same line, centered
            ascii("$address\n") +                    // centered
            ascii("$phone\n") +                      // centered
            byteArrayOf(0x1B, 0x61, 0x00) +          // LEFT: details section
            byteArrayOf(0x1B, 0x21, 0x00) +
            ascii(leftLines.joinToString("\n") + "\n") +
            byteArrayOf(0x1B, 0x61, 0x01) +          // CENTER: NET.W
            byteArrayOf(0x1B, 0x21, 0x20) +          // bigger/wider net
            ascii(netLine + "\n") +
            byteArrayOf(0x1B, 0x21, 0x00) +          // normal
            byteArrayOf(0x1B, 0x61, 0x01) +          // CENTER: footer
            ascii("------------------------------\nTHANK YOU\n\n\n")
    }

    private fun buildLogoBytes(context: Context, logoUri: String): ByteArray {
        val bitmap = decodeLogo(context, logoUri) ?: return ByteArray(0)
        val resized = resizeToWidth(bitmap, 160)
        return byteArrayOf(0x1B, 0x61, 0x01) +
            bitmapToEscPosRaster(resized) +
            byteArrayOf(0x0A, 0x1B, 0x61, 0x00)
    }

    private fun decodeLogo(context: Context, logoUri: String): Bitmap? {
        return try {
            if (logoUri.isBlank()) {
                val id = context.resources.getIdentifier("lk_default_print_logo", "drawable", context.packageName)
                if (id == 0) null else BitmapFactory.decodeResource(context.resources, id)
            } else {
                context.contentResolver.openInputStream(Uri.parse(logoUri))?.use { input ->
                    BitmapFactory.decodeStream(input)
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun resizeToWidth(src: Bitmap, width: Int): Bitmap {
        val ratio = width.toFloat() / src.width.toFloat()
        val height = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, width, height, true)
    }

    private fun bitmapToEscPosRaster(bitmap: Bitmap): ByteArray {
        val width = bitmap.width
        val height = bitmap.height
        val bytesPerRow = (width + 7) / 8
        val imageBytes = ByteArray(bytesPerRow * height)

        for (y in 0 until height) {
            for (x in 0 until width) {
                val pixel = bitmap.getPixel(x, y)
                val r = (pixel shr 16) and 0xff
                val g = (pixel shr 8) and 0xff
                val b = pixel and 0xff
                val luminance = (r * 0.299 + g * 0.587 + b * 0.114)

                if (luminance < 180) {
                    val index = y * bytesPerRow + x / 8
                    imageBytes[index] = (imageBytes[index].toInt() or (0x80 shr (x % 8))).toByte()
                }
            }
        }

        val xL = bytesPerRow and 0xff
        val xH = (bytesPerRow shr 8) and 0xff
        val yL = height and 0xff
        val yH = (height shr 8) and 0xff

        return byteArrayOf(
            0x1D, 0x76, 0x30, 0x00,
            xL.toByte(), xH.toByte(), yL.toByte(), yH.toByte()
        ) + imageBytes
    }
}
