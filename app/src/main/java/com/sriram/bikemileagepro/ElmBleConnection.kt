package com.sriram.bikemileagepro

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.UUID

enum class ObdState { DISCONNECTED, CONNECTING, DISCOVERING, ADAPTER_READY, ECU_READY, ERROR }

/**
 * BLE GATT transport for ELM327-style adapters.
 *
 * Supports Nordic UART (6E40...) and HM-10 style (FFE0/FFE1) layouts first, then falls back to the
 * first service that has both a writable and a notifiable characteristic (many clones use FFF0/FFF1/FFF2).
 * After the UART is ready it runs the init sequence ATZ, ATE0, ATL0, ATS0, ATH0, ATSP0 and then asks the
 * bike "0100" (supported PIDs) so the UI can tell "adapter connected" apart from "ECU answered".
 *
 * Classic Bluetooth (SPP) ELM327 adapters are NOT BLE and cannot be used with this class.
 */
class ElmBleConnection(
    context: Context,
    private val onReadings: (ObdReadings) -> Unit,
    private val onState: (ObdState, String) -> Unit
) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var tx: BluetoothGattCharacteristic? = null
    private val rx = StringBuilder()
    private val pending = ArrayDeque<String>()
    private var current: String? = null
    private var ready = false
    private var refreshingReadings = false
    private var ecuAnswered = false
    private var fuelLevelPercent: Double? = null
    private var fuelRateLitresPerHour: Double? = null
    private var odometerKm: Double? = null
    private var timeout: Runnable? = null
    private var connectionTimeout: Runnable? = null
    private var retry: Runnable? = null
    private var retriesRemaining = 0
    private var connectedDeviceName: String = ""

    private val knownServices = listOf(
        UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E"),
        UUID.fromString("0000FFE0-0000-1000-8000-00805F9B34FB")
    )
    private val knownTx = listOf(
        UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E"),
        UUID.fromString("0000FFE1-0000-1000-8000-00805F9B34FB")
    )
    private val knownRx = listOf(
        UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E"),
        UUID.fromString("0000FFE1-0000-1000-8000-00805F9B34FB")
    )
    private val cccd = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice) {
        disconnectSession()
        val name = try { device.name } catch (_: SecurityException) { null }
        connectedDeviceName = name ?: "OBD Device"
        retriesRemaining = 2
        onState(ObdState.CONNECTING, "Connecting to $connectedDeviceName…")
        openGatt(device)
    }

    @SuppressLint("MissingPermission")
    private fun openGatt(device: BluetoothDevice) {
        try {
            val connection = device.connectGatt(appContext, false, callback, BluetoothDevice.TRANSPORT_LE)
            gatt = connection
            if (connection == null) {
                fail("Could not start the BLE connection.")
                return
            }
            val deadline = Runnable {
                if (gatt === connection && !ready) retryConnection(device, "BLE setup timed out.")
            }
            connectionTimeout = deadline
            main.postDelayed(deadline, 20_000L)
        } catch (_: SecurityException) {
            fail("Bluetooth permission denied.")
        }
    }

    fun disconnect() {
        disconnectSession()
    }

    private fun fail(message: String) {
        disconnectSession()
        onState(ObdState.ERROR, message)
    }

    private fun retryConnection(device: BluetoothDevice, message: String) {
        if (ready || retriesRemaining == 0) {
            fail(message)
            return
        }
        disconnectSession()
        retriesRemaining--
        onState(ObdState.CONNECTING, "$message Retrying…")
        val next = Runnable {
            retry = null
            openGatt(device)
        }
        retry = next
        main.postDelayed(next, 1_000L)
    }

    fun refreshReadings() {
        main.post {
            if (!ready || gatt == null || current != null) return@post
            refreshingReadings = true
            resetReadings()
            pending.addAll(listOf("012F", "015E", "01A6"))
            sendNext()
        }
    }

    @SuppressLint("MissingPermission")
    private fun disconnectSession() {
        retry?.let { main.removeCallbacks(it) }
        retry = null
        cancelConnectionTimeout()
        cancelTimeout()
        pending.clear()
        current = null
        ready = false
        refreshingReadings = false
        rx.setLength(0)
        val g = gatt
        gatt = null
        tx = null
        try { g?.disconnect() } catch (_: SecurityException) {}
        try { g?.close() } catch (_: SecurityException) {}
        onReadings(ObdReadings())
    }

    private fun cancelConnectionTimeout() {
        connectionTimeout?.let { main.removeCallbacks(it) }
        connectionTimeout = null
    }

    private fun cancelTimeout() {
        timeout?.let { main.removeCallbacks(it) }
        timeout = null
    }

    @SuppressLint("MissingPermission")
    private fun write(command: String): Boolean {
        val g = gatt ?: return false
        val c = tx ?: return false
        val bytes = (command + "\r").toByteArray(Charsets.US_ASCII)
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        return try {
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(c, bytes, type) == BluetoothStatusCodes.SUCCESS
            } else {
                c.writeType = type
                @Suppress("DEPRECATION") c.value = bytes
                @Suppress("DEPRECATION") g.writeCharacteristic(c)
            }
        } catch (_: SecurityException) {
            false
        }
    }

    // ------------------------------------------------------ init sequence (main thread)

    private fun startInit() {
        pending.clear()
        pending.addAll(listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP0", "0100", "012F", "015E", "01A6"))
        ecuAnswered = false
        resetReadings()
        rx.setLength(0)
        sendNext()
    }

    private fun resetReadings() {
        fuelLevelPercent = null
        fuelRateLitresPerHour = null
        odometerKm = null
    }

    private fun sendNext() {
        cancelTimeout()
        if (pending.isEmpty()) { finishInit(); return }
        val cmd = pending.removeFirst()
        current = cmd
        rx.setLength(0)
        if (!write(cmd)) {
            if (ready) {
                pending.clear()
                finishInit()
            } else {
                fail("Could not write '$cmd' to the adapter.")
            }
            return
        }
        val limit = if (cmd == "0100") 15_000L else 5_000L
        val r = Runnable { onTimeout(cmd) }
        timeout = r
        main.postDelayed(r, limit)
    }

    private fun onTimeout(cmd: String) {
        if (current != cmd) return
        current = null
        when (cmd) {
            "ATZ" -> {
                val connection = gatt ?: return
                retryConnection(connection.device, "Connected over BLE, but the adapter did not answer ATZ.")
            }
            else -> sendNext()
        }
    }

    private fun onData(text: String) {
        rx.append(text)
        val end = rx.indexOf(">")
        if (end < 0) return
        val reply = rx.substring(0, end)
        rx.delete(0, end + 1)
        val cmd = current ?: return
        current = null
        val clean = reply.replace('\r', ' ').replace('\n', ' ').trim()
        val compact = clean.replace(" ", "").uppercase()
        when (cmd) {
            "ATZ" -> {
                if (compact.isEmpty() || compact == "?" || compact == "ATZ") return fail("The adapter returned no usable ATZ response.")
                cancelConnectionTimeout()
                ready = true
                onState(ObdState.ADAPTER_READY, "Bluetooth adapter connected. Checking bike diagnostics…")
            }
            "0100" -> ecuAnswered = compact.contains("4100")
            "012F" -> fuelLevelPercent = obdValue(reply, "412F", 2)?.let { it * 100.0 / 255.0 }
            "015E" -> fuelRateLitresPerHour = obdValue(reply, "415E", 4)?.let { it / 20.0 }
            "01A6" -> odometerKm = obdValue(reply, "41A6", 8)?.let { it / 10.0 }
        }
        sendNext()
    }

    private fun finishInit() {
        current = null
        ready = true
        val readings = ObdReadings(odometerKm, fuelLevelPercent, fuelRateLitresPerHour)
        onReadings(readings)
        if (refreshingReadings) {
            refreshingReadings = false
            return
        }
        if (!ecuAnswered && readings == ObdReadings()) {
            onState(
                ObdState.ADAPTER_READY,
                "Bluetooth adapter connected, but the bike ECU did not answer OBD-II request 0100. " +
                    "Odometer and fuel readings are unavailable. Use manual odometer/fuel entry or a bike-compatible diagnostic adapter."
            )
            return
        }

        val findings = buildList {
            add("ECU responded")
            add(readings.odometerKm?.let { "Odometer: ${fmt(it)} km" } ?: "Odometer PID 01A6: unsupported/no response")
            add(readings.fuelLevelPercent?.let { "Fuel level: ${fmt(it)}%" } ?: "Fuel level PID 012F: unsupported/no response")
            add(readings.fuelRateLitresPerHour?.let { "Fuel rate: ${fmt(it, 2)} L/h" } ?: "Fuel rate PID 015E: unsupported/no response")
        }
        val anyLiveData = readings != ObdReadings()
        onState(
            ObdState.ECU_READY,
            if (anyLiveData) "${connectedDeviceName}: ${findings.joinToString(" • ")}."
            else "${connectedDeviceName}: ECU responded, but no supported odometer/fuel PIDs were returned. Manual entry remains available."
        )
    }

    // --------------------------------------------------------------- GATT callback

    private val callback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            main.post {
                if (g !== gatt) return@post
                when {
                    status != BluetoothGatt.GATT_SUCCESS ->
                        retryConnection(g.device, "BLE connection error (status $status).")
                    newState == BluetoothProfile.STATE_CONNECTED -> {
                        onState(ObdState.DISCOVERING, "Connected; discovering adapter services…")
                        if (!runCatching { g.discoverServices() }.getOrDefault(false)) {
                            retryConnection(g.device, "Could not start BLE service discovery.")
                        }
                    }
                    newState == BluetoothProfile.STATE_DISCONNECTED -> {
                        if (!ready) {
                            retryConnection(g.device, "BLE disconnected during setup.")
                        } else {
                            disconnectSession()
                            onState(ObdState.DISCONNECTED, "Bluetooth connection lost.")
                        }
                    }
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            main.post { if (g === gatt) configureUart(g, status) }
        }

        @SuppressLint("MissingPermission")
        private fun configureUart(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                retryConnection(g.device, "Service discovery failed (status $status).")
                return
            }
            var write: BluetoothGattCharacteristic? = null
            var notify: BluetoothGattCharacteristic? = null
            for (i in knownServices.indices) {
                val s = g.getService(knownServices[i]) ?: continue
                val w = s.getCharacteristic(knownTx[i])
                val n = s.getCharacteristic(knownRx[i])
                if (w != null && n != null) { write = w; notify = n; break }
            }
            if (write == null || notify == null) {
                val writeMask = BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
                val notifyMask = BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE
                for (s in g.services) {
                    val w = s.characteristics.firstOrNull { it.properties and writeMask != 0 }
                    val n = s.characteristics.firstOrNull { it.properties and notifyMask != 0 }
                    if (w != null && n != null) { write = w; notify = n; break }
                }
            }
            if (write == null || notify == null) {
                fail("Connected, but no serial (UART) characteristic pair was found on this device.")
                return
            }
            tx = write
            try {
                if (!g.setCharacteristicNotification(notify, true)) {
                    retryConnection(g.device, "Could not subscribe to adapter notifications.")
                    return
                }
                val descriptor = notify.getDescriptor(cccd)
                if (descriptor == null) {
                    startInit()
                    return
                }
                val enable = if (notify.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0)
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                val queued = if (Build.VERSION.SDK_INT >= 33) {
                    g.writeDescriptor(descriptor, enable) == BluetoothStatusCodes.SUCCESS
                } else {
                    @Suppress("DEPRECATION") descriptor.value = enable
                    @Suppress("DEPRECATION") g.writeDescriptor(descriptor)
                }
                if (!queued) retryConnection(g.device, "Could not request adapter notifications.")
            } catch (_: SecurityException) {
                fail("Bluetooth permission denied.")
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            main.post {
                if (g !== gatt || descriptor.uuid != cccd) return@post
                if (status == BluetoothGatt.GATT_SUCCESS) startInit()
                else retryConnection(g.device, "Could not enable adapter notifications (status $status).")
            }
        }

        @Deprecated("Deprecated in Android 13")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION") val v = c.value ?: return
            val text = String(v, Charsets.US_ASCII)
            main.post { if (g === gatt) onData(text) }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            val text = String(value, Charsets.US_ASCII)
            main.post { if (g === gatt) onData(text) }
        }
    }
}
