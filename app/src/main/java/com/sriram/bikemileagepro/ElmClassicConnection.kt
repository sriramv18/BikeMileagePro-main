package com.sriram.bikemileagepro

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors

/** An RFCOMM session owned by [RideObdConnection], with a blocking read to detect link loss. */
internal class ElmClassicConnection(
    private val onReadings: (ObdReadings) -> Unit,
    private val onState: (ObdState, String) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val lock = Any()
    @Volatile private var closed = false
    private var socket: BluetoothSocket? = null

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice) {
        executor.execute {
            var ready = false
            try {
                val link = device.createRfcommSocketToServiceRecord(UUID.fromString("00001101-0000-1000-8000-00805F9B34FB"))
                synchronized(lock) {
                    if (closed) {
                        link.close()
                        return@execute
                    }
                    socket = link
                }
                link.connect()
                report(ObdState.DISCOVERING, "Connected. Checking the bike ECU…")
                query(link, "ATZ").ifBlank { throw IOException("The adapter did not answer ATZ.") }
                listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATSP0").forEach { query(link, it) }
                val ecuReady = query(link, "0100").filterNot(Char::isWhitespace).contains("4100", ignoreCase = true)
                if (ecuReady) {
                    val level = obdValue(query(link, "012F"), "412F", 2)?.let { it * 100.0 / 255.0 }
                    val rate = obdValue(query(link, "015E"), "415E", 4)?.let { it / 20.0 }
                    val odometer = obdValue(query(link, "01A6"), "41A6", 8)?.let { it / 10.0 }
                    main.post { if (!closed) onReadings(ObdReadings(odometer, level, rate)) }
                }
                ready = true
                report(
                    if (ecuReady) ObdState.ECU_READY else ObdState.ADAPTER_READY,
                    if (ecuReady) "Bike ECU connected." else "Adapter connected. ECU data unavailable."
                )

                // RFCOMM can end while Android still has other profiles connected to the same device.
                val buffer = ByteArray(256)
                while (!closed && link.inputStream.read(buffer) != -1) { /* Drain unsolicited data. */ }
                if (!closed) report(ObdState.DISCONNECTED, "Bluetooth connection lost.")
            } catch (error: Exception) {
                if (!closed) report(
                    if (ready) ObdState.DISCONNECTED else ObdState.ERROR,
                    if (ready) "Bluetooth connection lost." else (error.localizedMessage ?: "Could not connect.")
                )
            } finally {
                releaseSocket()
                executor.shutdown()
            }
        }
    }

    fun close() {
        closed = true
        releaseSocket()
        executor.shutdownNow()
    }

    private fun releaseSocket() {
        val link = synchronized(lock) { socket.also { socket = null } }
        runCatching { link?.close() }
    }

    private fun report(state: ObdState, message: String) {
        main.post { if (!closed) onState(state, message) }
    }

    private fun query(link: BluetoothSocket, command: String): String {
        if (closed) throw IOException("Connection closed.")
        val output = link.outputStream
        val input = link.inputStream
        output.write("$command\r".toByteArray(Charsets.US_ASCII))
        output.flush()
        val deadline = SystemClock.elapsedRealtime() + if (command == "0100") 15_000 else 5_000
        val result = StringBuilder()
        val buffer = ByteArray(256)
        while (!closed && SystemClock.elapsedRealtime() < deadline) {
            if (input.available() == 0) {
                Thread.sleep(40)
                continue
            }
            val count = input.read(buffer)
            if (count < 0) throw IOException("Bluetooth connection closed.")
            result.append(String(buffer, 0, count, Charsets.US_ASCII))
            if ('>' in result) break
        }
        return result.toString()
    }
}
