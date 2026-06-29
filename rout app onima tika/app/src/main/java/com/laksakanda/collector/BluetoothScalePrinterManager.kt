
package com.laksakanda.collector

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.annotation.RequiresPermission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.OutputStream
import java.util.UUID

class BluetoothScalePrinterManager {
    private val sppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    @SuppressLint("MissingPermission")
    fun pairedDevices(): List<BluetoothDevice> {
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: return emptyList()
        return try { adapter.bondedDevices?.toList() ?: emptyList() } catch (e: Exception) { emptyList() }
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    suspend fun printReceipt(device: BluetoothDevice, receipt: String): Boolean = withContext(Dispatchers.IO) {
        var socket: BluetoothSocket? = null
        return@withContext try {
            socket = device.createRfcommSocketToServiceRecord(sppUuid)
            socket.connect()
            val out: OutputStream = socket.outputStream
            out.write(byteArrayOf(0x1B, 0x40)) // ESC/POS init
            out.write(receipt.toByteArray(Charsets.UTF_8))
            out.write(byteArrayOf(0x0A, 0x0A, 0x0A))
            out.flush()
            true
        } catch (e: Exception) {
            false
        } finally {
            try { socket?.close() } catch (_: Exception) {}
        }
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    suspend fun readScaleOnce(device: BluetoothDevice): String? = readScaleStable(device, timeoutMs = 4500)

    @SuppressLint("MissingPermission")
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    suspend fun readScaleStable(device: BluetoothDevice, timeoutMs: Long = 4500): String? = withContext(Dispatchers.IO) {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        var socket: BluetoothSocket? = null
        val deadline = System.currentTimeMillis() + timeoutMs
        val collected = StringBuilder()

        fun hasKgLine(text: String): Boolean {
            val upper = text.uppercase()
            return upper.contains("KG") || upper.contains("ST") || extractKg(text) != null
        }

        return@withContext try {
            try { adapter?.cancelDiscovery() } catch (_: Exception) {}

            socket = try {
                device.createInsecureRfcommSocketToServiceRecord(sppUuid)
            } catch (_: Exception) {
                device.createRfcommSocketToServiceRecord(sppUuid)
            }

            try {
                socket?.connect()
            } catch (_: Exception) {
                try { socket?.close() } catch (_: Exception) {}
                socket = device.createRfcommSocketToServiceRecord(sppUuid)
                socket?.connect()
            }

            val input = socket?.inputStream ?: return@withContext null
            val buffer = ByteArray(256)

            while (System.currentTimeMillis() < deadline) {
                val available = try { input.available() } catch (_: Exception) { 0 }
                val len = if (available > 0) {
                    input.read(buffer, 0, minOf(buffer.size, available))
                } else {
                    try {
                        // Many weighing scales stream continuously. Wait briefly for the next frame.
                        input.read(buffer)
                    } catch (_: Exception) {
                        -1
                    }
                }

                if (len > 0) {
                    val chunk = String(buffer, 0, len, Charsets.US_ASCII)
                    collected.append(chunk)
                    val text = collected.toString()
                    val lines = text.split('\n', '\r').map { it.trim() }.filter { it.isNotBlank() }
                    val bestLine = lines.lastOrNull { hasKgLine(it) }
                    if (bestLine != null && extractKg(bestLine) != null) return@withContext bestLine
                    if (extractKg(text) != null && text.length >= 6) return@withContext text.trim()
                    if (collected.length > 1024) collected.delete(0, collected.length - 512)
                }
            }

            collected.toString().trim().takeIf { extractKg(it) != null }
        } catch (e: Exception) {
            null
        } finally {
            try { socket?.close() } catch (_: Exception) {}
        }
    }

    fun extractKg(raw: String): Double? {
        val cleaned = raw
            .replace(",", " ")
            .replace("kg", " KG", ignoreCase = true)
            .replace("kgs", " KG", ignoreCase = true)

        // Supports examples:
        // ST,NT +10.00 kg
        // ST,NT,+ 10.00kg
        // ST,GS, +12.34 kg
        val regex = Regex("""[-+]?\s*\d+(?:\.\d+)?""")
        val values = regex.findAll(cleaned)
            .mapNotNull { it.value.replace(" ", "").toDoubleOrNull() }
            .toList()

        if (values.isEmpty()) return null

        // If there are multiple numbers, the actual weight is normally the last signed/decimal value.
        return values.last()
    }


    @SuppressLint("MissingPermission")
    suspend fun printReceipt57mm(context: Context, device: BluetoothDevice, receipt: String, logoUri: String): Boolean {
        return printPlain57mm(device, receipt)
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    suspend fun printReceiptWithLogo(context: Context, device: BluetoothDevice, receipt: String, logoUri: String): Boolean {
        return printReceipt57mm(context, device, receipt, "")
    }

    private fun decodeLogo(context: Context, logoUri: String): Bitmap? {
        return try {
            if (logoUri.isBlank()) {
                BitmapFactory.decodeResource(context.resources, context.resources.getIdentifier("vinds_logo", "drawable", context.packageName))
            } else {
                context.contentResolver.openInputStream(Uri.parse(logoUri))?.use { BitmapFactory.decodeStream(it) }
            }
        } catch (e: Exception) { null }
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
        return byteArrayOf(0x1D, 0x76, 0x30, 0x00, xL.toByte(), xH.toByte(), yL.toByte(), yH.toByte()) + imageBytes
    }


    @SuppressLint("MissingPermission")
    private fun openPrinterSocket(device: BluetoothDevice): BluetoothSocket {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        try { adapter?.cancelDiscovery() } catch (_: Exception) {}

        // 1) Standard SPP
        try {
            val s = device.createRfcommSocketToServiceRecord(sppUuid)
            s.connect()
            return s
        } catch (_: Exception) { }

        // 2) Insecure SPP, useful for some cheap POS printers
        try {
            val s = device.createInsecureRfcommSocketToServiceRecord(sppUuid)
            s.connect()
            return s
        } catch (_: Exception) { }

        // 3) Reflection channel 1, common workaround for Chinese Bluetooth printers
        val method = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
        val s = method.invoke(device, 1) as BluetoothSocket
        s.connect()
        return s
    }

    @SuppressLint("MissingPermission")
    suspend fun printPlain57mm(device: BluetoothDevice, receipt: String): Boolean = withContext(Dispatchers.IO) {
        var socket: BluetoothSocket? = null
        return@withContext try {
            socket = openPrinterSocket(device)
            val out = socket.outputStream

            // Plain ASCII only: no logo, no bitmap, no cut command, no Sinhala.
            // This is the most compatible mode for 57mm Bluetooth printers.
            val safe = receipt
                .replace("\r", "")
                .replace(Regex("[^A-Za-z0-9 .,:;_/@#()+\\-\\n]"), " ")

            out.write("\n".toByteArray(Charsets.US_ASCII))
            out.write(safe.toByteArray(Charsets.US_ASCII))
            out.write("\n\n\n".toByteArray(Charsets.US_ASCII))
            out.flush()
            true
        } catch (e: Exception) {
            false
        } finally {
            try { socket?.close() } catch (_: Exception) {}
        }
    }


}
