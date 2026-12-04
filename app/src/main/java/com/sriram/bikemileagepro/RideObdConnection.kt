package com.sriram.bikemileagepro

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class RideObdState(
    val status: ObdState = ObdState.DISCONNECTED,
    val deviceName: String = "",
    val address: String? = null,
    val vehicleId: Long? = null,
    val link: RideLink? = null,
    val message: String = "Not connected",
    val readings: ObdReadings = ObdReadings()
) {
    val ready: Boolean get() = status == ObdState.ADAPTER_READY || status == ObdState.ECU_READY
}

internal enum class RideLink { BLE, CLASSIC }

internal fun matchesRideLink(expectedAddress: String?, expectedLink: RideLink?, address: String?, link: RideLink?): Boolean =
    !expectedAddress.isNullOrBlank() && expectedAddress.equals(address, ignoreCase = true) &&
        (expectedLink == null || link == null || expectedLink == link)

internal fun looksLikeObd(name: String): Boolean {
    val upper = name.uppercase(java.util.Locale.ROOT)
    return listOf("OBD", "ELM", "VLINK", "VGATE", "ICAR", "LELINK", "VIECAR", "CARISTA", "KONNWEI", "V-LINK")
        .any { it in upper }
}

/** Owns the link for the whole process. UI and foreground service only subscribe to its state. */
internal class RideObdConnection private constructor(private val context: Context) {
    private val mutableState = MutableStateFlow(RideObdState())
    val state = mutableState.asStateFlow()
    private var generation = 0L
    private var autoDiscoverySuppressed = false
    private var ble: ElmBleConnection? = null
    private var classic: ElmClassicConnection? = null
    var pendingAutoStart = false
        private set

    private val prefs = context.getSharedPreferences("ride_obd", Context.MODE_PRIVATE)

    @SuppressLint("MissingPermission")
    fun connect(device: ScannedDevice, vehicleId: Long) {
        val current = state.value
        if (current.address == device.address && current.status != ObdState.DISCONNECTED && current.status != ObdState.ERROR) return
        autoDiscoverySuppressed = false
        disconnect()
        val connection = generation
        val link = if (device.classic) RideLink.CLASSIC else RideLink.BLE
        mutableState.value = RideObdState(
            status = ObdState.CONNECTING, deviceName = device.name, address = device.address,
            vehicleId = vehicleId, link = link, message = "Connecting to ${device.name}…"
        )
        fun update(status: ObdState, message: String) {
            if (connection != generation) return
            val old = mutableState.value
            val new = old.copy(
                status = status, message = message,
                readings = if (status == ObdState.ERROR || status == ObdState.DISCONNECTED) ObdReadings() else old.readings
            )
            if (new.ready && !old.ready) {
                prefs.edit().putString("last_address", device.address).apply()
                pendingAutoStart = true
            }
            if (status == ObdState.ERROR || status == ObdState.DISCONNECTED) pendingAutoStart = false
            mutableState.value = new
        }
        val onReadings: (ObdReadings) -> Unit = { readings ->
            if (connection == generation) mutableState.value = mutableState.value.copy(readings = readings)
        }
        if (link == RideLink.CLASSIC) {
            classic = ElmClassicConnection(onReadings, ::update).also { it.connect(device.device) }
        } else {
            ble = ElmBleConnection(context, onReadings, ::update).also { it.connect(device.device) }
        }
    }

    fun disconnect(byUser: Boolean = false) {
        if (byUser) autoDiscoverySuppressed = true
        generation++
        pendingAutoStart = false
        ble?.disconnect()
        classic?.close()
        ble = null
        classic = null
        val old = mutableState.value
        if (old.address != null) {
            mutableState.value = old.copy(status = ObdState.DISCONNECTED, message = "Disconnected", readings = ObdReadings())
        }
    }

    fun markAutoStartHandled() { pendingAutoStart = false }
    fun refreshReadings() { ble?.refreshReadings() }

    @SuppressLint("MissingPermission")
    fun pairedClassicDevices(): List<ScannedDevice> = try {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter?.isEnabled != true) emptyList()
        else adapter.bondedDevices.orEmpty()
            .filter { it.type == BluetoothDevice.DEVICE_TYPE_CLASSIC || it.type == BluetoothDevice.DEVICE_TYPE_DUAL }
            .map { device ->
                val name = device.name ?: "Paired Bluetooth adapter"
                ScannedDevice(name, device.address, 0, looksLikeObd(name), device, classic = true)
            }.sortedWith(compareByDescending<ScannedDevice> { it.likelyObd }.thenBy { it.name })
    } catch (_: SecurityException) {
        emptyList()
    }

    fun findConnectedClassic(): ScannedDevice? {
        if (autoDiscoverySuppressed || state.value.status !in listOf(ObdState.DISCONNECTED, ObdState.ERROR)) return null
        val knownAddress = prefs.getString("last_address", null)
        return pairedClassicDevices().firstOrNull {
            (it.likelyObd || it.address == knownAddress) && runCatching {
                // Some Android builds expose the connection of a system-paired adapter here.
                it.device.javaClass.getMethod("isConnected").invoke(it.device) == true
            }.getOrDefault(false)
        }
    }

    companion object {
        private var instance: RideObdConnection? = null

        fun get(context: Context): RideObdConnection =
            instance ?: RideObdConnection(context.applicationContext).also { instance = it }
    }
}
