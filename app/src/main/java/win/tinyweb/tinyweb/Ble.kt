package win.tinyweb.tinyweb

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import win.tinyweb.wire.JoinerPresenceMachine
import win.tinyweb.wire.ParentExchangeMachine
import win.tinyweb.wire.Presence
import win.tinyweb.wire.PresenceBluetoothState
import win.tinyweb.wire.RssiBand
import java.util.UUID
import kotlin.coroutines.resume

/** BLE permissions to request in context, by Android version. */
object BlePermissions {
    fun required(): Array<String> = if (Build.VERSION.SDK_INT >= 31) {
        arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT,
        )
    } else {
        // Older Android: BLE scan required location permission.
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

    fun granted(context: Context): Boolean =
        required().all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
}

private fun serviceUuid(): UUID = UUID.fromString(Presence.SERVICE_UUID)
private fun nameUuid(): UUID = UUID.fromString(Presence.NAME_UUID)
private fun challengeUuid(): UUID = UUID.fromString(Presence.CHALLENGE_UUID)
private fun responseUuid(): UUID = UUID.fromString(Presence.RESPONSE_UUID)
private val CCCD_UUID: UUID = UUID.fromString("00002902-0001-1000-8000-00805f9b34fb")

private fun bluetoothAdapter(context: Context): BluetoothAdapter? =
    (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

/** Logcat tag for all BLE diagnostics. */
internal const val BLE_LOG_TAG = "TinyWebBLE"

/** Legacy advertising packet limit in bytes. */
internal const val LEGACY_ADVERTISE_LIMIT_BYTES = 31

/**
 * On-air size of the whole presence payload in one legacy packet:
 * 3 bytes of flags the stack adds, the 128-bit service UUID AD
 * structure (2 + 16), and the service-data AD structure
 * (2 + 16 + payload). With the 8-byte service data this is 47 bytes,
 * over [LEGACY_ADVERTISE_LIMIT_BYTES] — hence the split below.
 */
internal fun legacyAdvertisePacketBytes(serviceDataBytes: Int): Int =
    3 + (2 + 16) + (2 + 16 + serviceDataBytes)

/** Legacy primary packet: flags (3) + 128-bit service UUID AD (2 + 16) = 21 bytes. */
internal fun legacyPrimaryPacketBytes(): Int = 3 + (2 + 16)

/** Legacy scan-response packet: service-data AD (2 + 16 + payload) = 26 bytes for 8-byte data. */
internal fun legacyScanResponsePacketBytes(serviceDataBytes: Int): Int = (2 + 16 + serviceDataBytes)

/** Extended advertising is a fallback only, tried once after a legacy start error. */
internal fun shouldTryExtendedFallback(extendedAlreadyTried: Boolean): Boolean = !extendedAlreadyTried

/** One radio sighting of a joining phone advertising the presence service. */
data class BleSighting(
    val address: String,
    val serviceData: ByteArray,
    val rssi: Int,
    var name: String? = null,
) {
    val band: RssiBand get() = RssiBand.of(rssi)

    override fun equals(other: Any?): Boolean =
        other is BleSighting && address == other.address && serviceData.contentEquals(other.serviceData) && rssi == other.rssi && name == other.name

    override fun hashCode(): Int = address.hashCode()
}

/**
 * Joiner side: advertises the presence service with the enrollment
 * service-data, serves NAME, answers CHALLENGE with the device key's
 * signature (via [Presence] + the wire state machine), exposes it on
 * RESPONSE. Mirror of iOS PresenceAdvertiser.
 */
@SuppressLint("MissingPermission")
class PresenceAdvertiser(private val context: Context) {
    var onState: ((PresenceBluetoothState, String?) -> Unit)? = null
    var onError: ((String) -> Unit)? = null

    private var gattServer: BluetoothGattServer? = null
    private var responseChar: BluetoothGattCharacteristic? = null
    private var usingExtendedAdvertising = false
    private var extendedFallbackTried = false
    private var pendingServiceData: ByteArray? = null
    private var displayName: String = ""
    private val machine = JoinerPresenceMachine()
    private val writeBuffers = mutableMapOf<String, ByteArray>()

    val isAdvertising: Boolean get() = machine.state == win.tinyweb.wire.JoinerPresenceState.ADVERTISING ||
        machine.state == win.tinyweb.wire.JoinerPresenceState.RESPONDED

    fun start(displayName: String, serviceData: ByteArray, signer: (nonce: ByteArray, parentPubkey: ByteArray) -> ByteArray) {
        this.displayName = displayName
        val adapter = bluetoothAdapter(context)
        if (adapter == null) { onState?.invoke(PresenceBluetoothState.UNSUPPORTED, null); return }
        if (!adapter.isEnabled) { onState?.invoke(PresenceBluetoothState.BLUETOOTH_OFF, null); return }
        if (!BlePermissions.granted(context)) { onState?.invoke(PresenceBluetoothState.PERMISSION_DENIED, null); return }
        machine.onStart()

        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        if (gattServer == null) {
            val server = manager.openGattServer(context, object : BluetoothGattServerCallback() {
                override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                    Log.i(BLE_LOG_TAG, "GATT server connection state device=${device.address} status=$status newState=$newState")
                }

                override fun onCharacteristicReadRequest(
                    device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic,
                ) {
                    val value = when (characteristic.uuid) {
                        nameUuid() -> displayName.toByteArray(Charsets.UTF_8)
                        responseUuid() -> machine.signature ?: ByteArray(0)
                        else -> { gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, 0, null); return }
                    }
                    if (offset > value.size) {
                        gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, 0, null); return
                    }
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value.copyOfRange(offset, value.size))
                }

                override fun onCharacteristicWriteRequest(
                    device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
                    preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray,
                ) {
                    if (characteristic.uuid != challengeUuid()) {
                        if (responseNeeded) gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_FAILURE, 0, null)
                        return
                    }
                    val key = device.address
                    val assembled: ByteArray
                    if (preparedWrite) {
                        val prev = writeBuffers[key] ?: ByteArray(0)
                        val buf = ByteArray(maxOf(prev.size, offset + value.size))
                        prev.copyInto(buf); value.copyInto(buf, offset)
                        writeBuffers[key] = buf; assembled = buf
                    } else {
                        assembled = if (offset == 0) value else {
                            val prev = writeBuffers[key] ?: ByteArray(0)
                            val buf = ByteArray(maxOf(prev.size, offset + value.size))
                            prev.copyInto(buf); value.copyInto(buf, offset); buf
                        }
                        writeBuffers.remove(key)
                    }
                    if (preparedWrite) {
                        if (responseNeeded) gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
                        return
                    }
                    val ok = machine.onChallenge(assembled, signer)
                    if (ok) {
                        responseChar?.let { rc ->
                            rc.value = machine.signature
                            try { gattServer?.notifyCharacteristicChanged(device, rc, false) } catch (e: Exception) { /* read still works */ }
                        }
                    } else {
                        onError?.invoke("This phone could not answer the parent nearby. Try again.")
                    }
                    if (responseNeeded) {
                        gattServer?.sendResponse(
                            device, requestId,
                            if (ok) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE, 0, null,
                        )
                    }
                }
            })
            gattServer = server
            val nameChar = BluetoothGattCharacteristic(nameUuid(), BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ)
            val challengeChar = BluetoothGattCharacteristic(
                challengeUuid(),
                BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE,
            )
            val respChar = BluetoothGattCharacteristic(
                responseUuid(),
                BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ,
            )
            respChar.addDescriptor(BluetoothGattDescriptor(CCCD_UUID, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE))
            responseChar = respChar
            val service = BluetoothGattService(serviceUuid(), BluetoothGattService.SERVICE_TYPE_PRIMARY)
            service.addCharacteristic(nameChar); service.addCharacteristic(challengeChar); service.addCharacteristic(respChar)
            server.addService(service)
        }

        if (adapter.bluetoothLeAdvertiser == null) {
            Log.e(BLE_LOG_TAG, "advertising unsupported: no BluetoothLeAdvertiser")
            onState?.invoke(PresenceBluetoothState.UNSUPPORTED, null); return
        }
        // Legacy-first split (same payload, iOS-style overflow handling):
        // primary packet carries the 128-bit service UUID only
        // (21 bytes, fits 31), scan response carries the service data
        // (26 bytes, fits 31). Extended advertising is only a fallback
        // if the legacy start reports an error (see advertiseCallback).
        pendingServiceData = serviceData.copyOf()
        extendedFallbackTried = false
        startLegacyAdvertising()
    }

    private fun startLegacyAdvertising() {
        val advertiser = bluetoothAdapter(context)?.bluetoothLeAdvertiser ?: run {
            Log.e(BLE_LOG_TAG, "legacy advertising failed: no BluetoothLeAdvertiser")
            onState?.invoke(PresenceBluetoothState.UNSUPPORTED, null); return
        }
        val serviceData = pendingServiceData ?: return
        usingExtendedAdvertising = false
        val primary = AdvertiseData.Builder()
            .setIncludeDeviceName(false).setIncludeTxPowerLevel(false)
            .addServiceUuid(ParcelUuid(serviceUuid()))
            .build()
        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(false).setIncludeTxPowerLevel(false)
            .addServiceData(ParcelUuid(serviceUuid()), serviceData)
            .build()
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setConnectable(true).setTimeout(0).build()
        try { advertiser.stopAdvertising(advertiseCallback) } catch (e: Exception) { }
        Log.i(BLE_LOG_TAG, "starting legacy advertising primary=${legacyPrimaryPacketBytes()}B scanResponse=${legacyScanResponsePacketBytes(serviceData.size)}B")
        try {
            advertiser.startAdvertising(settings, primary, scanResponse, advertiseCallback)
        } catch (e: Exception) {
            Log.e(BLE_LOG_TAG, "legacy advertising start threw: ${e.message}", e)
            handleLegacyStartFailure(errorCode = -1)
        }
    }

    private fun startExtendedAdvertising() {
        val adapter = bluetoothAdapter(context) ?: run {
            Log.e(BLE_LOG_TAG, "extended advertising fallback failed: no adapter")
            machine.onFail()
            onError?.invoke("Bluetooth could not start advertising. Try again.")
            return
        }
        val advertiser = adapter.bluetoothLeAdvertiser ?: run {
            Log.e(BLE_LOG_TAG, "extended advertising fallback failed: no BluetoothLeAdvertiser")
            machine.onFail()
            onError?.invoke("Bluetooth could not start advertising. Try again.")
            return
        }
        val serviceData = pendingServiceData ?: run {
            Log.e(BLE_LOG_TAG, "extended advertising fallback failed: no service data")
            machine.onFail()
            onError?.invoke("Bluetooth could not start advertising. Try again.")
            return
        }
        if (!adapter.isLeExtendedAdvertisingSupported) {
            Log.e(BLE_LOG_TAG, "extended advertising fallback unavailable: adapter does not support it")
            machine.onFail()
            onError?.invoke("Bluetooth could not start advertising. Try again.")
            return
        }
        usingExtendedAdvertising = true
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false).setIncludeTxPowerLevel(false)
            .addServiceUuid(ParcelUuid(serviceUuid()))
            .addServiceData(ParcelUuid(serviceUuid()), serviceData)
            .build()
        val parameters = AdvertisingSetParameters.Builder()
            .setLegacyMode(false)
            .setConnectable(true)
            .build()
        try { advertiser.stopAdvertisingSet(advertisingSetCallback) } catch (e: Exception) { }
        Log.i(BLE_LOG_TAG, "starting extended advertising fallback")
        try {
            advertiser.startAdvertisingSet(parameters, data, null, null, null, advertisingSetCallback)
        } catch (e: Exception) {
            Log.e(BLE_LOG_TAG, "extended advertising start threw: ${e.message}", e)
            usingExtendedAdvertising = false
            machine.onFail()
            onError?.invoke("Bluetooth could not start advertising. Try again.")
        }
    }

    private fun handleLegacyStartFailure(errorCode: Int) {
        Log.e(BLE_LOG_TAG, "legacy advertising start failed errorCode=$errorCode")
        if (pendingServiceData == null) {
            Log.i(BLE_LOG_TAG, "ignoring legacy failure after stop")
            return
        }
        if (shouldTryExtendedFallback(extendedFallbackTried)) {
            extendedFallbackTried = true
            Log.i(BLE_LOG_TAG, "trying extended advertising fallback after legacy failure errorCode=$errorCode")
            startExtendedAdvertising()
        } else {
            machine.onFail()
            onError?.invoke("Bluetooth could not start advertising (error $errorCode). Try again.")
        }
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            usingExtendedAdvertising = false
            Log.i(BLE_LOG_TAG, "advertising started via legacy (primary=service UUID, scanResponse=service data)")
            onState?.invoke(PresenceBluetoothState.READY, null)
        }
        override fun onStartFailure(errorCode: Int) {
            handleLegacyStartFailure(errorCode)
        }
    }

    private val advertisingSetCallback = object : AdvertisingSetCallback() {
        override fun onAdvertisingSetStarted(advertisingSet: AdvertisingSet?, txPower: Int, status: Int) {
            if (status == AdvertisingSetCallback.ADVERTISE_SUCCESS) {
                usingExtendedAdvertising = true
                Log.i(BLE_LOG_TAG, "advertising started via extended fallback")
                onState?.invoke(PresenceBluetoothState.READY, null)
            } else {
                Log.e(BLE_LOG_TAG, "extended advertising start failed status=$status")
                usingExtendedAdvertising = false
                machine.onFail()
                onError?.invoke("Bluetooth could not start advertising (error $status). Try again.")
            }
        }
        override fun onAdvertisingSetStopped(advertisingSet: AdvertisingSet?) {
            Log.i(BLE_LOG_TAG, "extended advertising set stopped")
        }
    }

    fun stop() {
        machine.onStop()
        Log.i(BLE_LOG_TAG, "advertising stopped via ${if (usingExtendedAdvertising) "extended" else "legacy"}")
        pendingServiceData = null
        try {
            val advertiser = bluetoothAdapter(context)?.bluetoothLeAdvertiser
            if (usingExtendedAdvertising) advertiser?.stopAdvertisingSet(advertisingSetCallback)
            else advertiser?.stopAdvertising(advertiseCallback)
        } catch (e: Exception) {
            Log.e(BLE_LOG_TAG, "advertising stop threw: ${e.message}", e)
        }
        usingExtendedAdvertising = false
        extendedFallbackTried = false
    }

    fun close() {
        stop()
        try { gattServer?.close() } catch (e: Exception) { }
        gattServer = null
    }
}

/**
 * Parent side: scans for the presence service and runs the
 * connect / read-name / write-challenge / read-response exchange.
 * Mirror of iOS PresenceScanner.
 */
@SuppressLint("MissingPermission")
class PresenceScanner(private val context: Context) {
    var onState: ((PresenceBluetoothState, String?) -> Unit)? = null
    var onSightings: ((List<BleSighting>) -> Unit)? = null

    private val sightings = LinkedHashMap<String, BleSighting>()
    private var scanning = false

    fun bluetoothStateNow(): PresenceBluetoothState {
        val adapter = bluetoothAdapter(context) ?: return PresenceBluetoothState.UNSUPPORTED
        if (!BlePermissions.granted(context)) return PresenceBluetoothState.PERMISSION_DENIED
        if (!adapter.isEnabled) return PresenceBluetoothState.BLUETOOTH_OFF
        return PresenceBluetoothState.READY
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val data = result.scanRecord?.getServiceData(ParcelUuid(serviceUuid())) ?: return
            val address = result.device?.address ?: return
            val existing = sightings[address]
            if (existing == null) sightings[address] = BleSighting(address, data, result.rssi)
            else { sightings[address] = BleSighting(address, data, result.rssi, existing.name) }
            onSightings?.invoke(sightings.values.sortedByDescending { it.rssi })
        }

        override fun onScanFailed(errorCode: Int) {
            Log.e(BLE_LOG_TAG, "scan failed errorCode=$errorCode")
            scanning = false
            onError("Bluetooth scanning could not start (error $errorCode). Try again.")
        }
    }

    private fun onError(message: String) {
        onState?.invoke(PresenceBluetoothState.FAILED, message)
    }

    fun startScanning() {
        val state = bluetoothStateNow()
        onState?.invoke(state, null)
        if (state != PresenceBluetoothState.READY) return
        val scanner = bluetoothAdapter(context)?.bluetoothLeScanner ?: run {
            onState?.invoke(PresenceBluetoothState.UNSUPPORTED, null); return
        }
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(serviceUuid())).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            scanner.startScan(listOf(filter), settings, scanCallback)
            scanning = true
        } catch (e: Exception) {
            onError("Bluetooth scanning could not start. Try again.")
        }
    }

    fun stopScanning() {
        if (!scanning) return
        scanning = false
        try { bluetoothAdapter(context)?.bluetoothLeScanner?.stopScan(scanCallback) } catch (e: Exception) { }
    }

    fun sighting(address: String): BleSighting? = sightings[address]

    /** Result of one GATT presence exchange: the name read and the joiner's signature. */
    data class ExchangeResult(val joinerName: String?, val signature: ByteArray)

    /**
     * Connects to one sighting, reads NAME, writes CHALLENGE
     * (nonce || our device pubkey), reads RESPONSE. Throws with a
     * plain-words message on any failure; times out after 20s.
     */
    suspend fun runExchange(address: String, challengeValue: ByteArray): ExchangeResult {
        val state = bluetoothStateNow()
        when (state) {
            PresenceBluetoothState.BLUETOOTH_OFF -> throw IllegalStateException("Turn on Bluetooth to join in person.")
            PresenceBluetoothState.PERMISSION_DENIED -> throw IllegalStateException(
                "Bluetooth is off for TinyWeb. Open Settings, tap Apps, TinyWeb, Permissions, allow Nearby devices, then try again.")
            PresenceBluetoothState.UNSUPPORTED -> throw IllegalStateException("This phone cannot use Bluetooth to approve in person.")
            else -> { }
        }
        val adapter = bluetoothAdapter(context) ?: throw IllegalStateException("Turn on Bluetooth to join in person.")
        val device = try { adapter.getRemoteDevice(address) } catch (e: Exception) {
            throw IllegalStateException("We could not find them nearby anymore. Ask them to keep their waiting screen open and try again.")
        }
        val result = withTimeoutOrNull(20_000) {
            suspendCancellableCoroutine<ExchangeResult> { cont ->
                val machine = ParentExchangeMachine()
                var gatt: BluetoothGatt? = null
                var nameChar: BluetoothGattCharacteristic? = null
                var challengeChar: BluetoothGattCharacteristic? = null
                var responseChar: BluetoothGattCharacteristic? = null

                fun finishOk() {
                    try { gatt?.disconnect(); gatt?.close() } catch (e: Exception) { }
                    if (cont.isActive) cont.resume(ExchangeResult(machine.joinerName, machine.signature!!))
                }
                fun finishFail(message: String) {
                    machine.fail(message)
                    try { gatt?.disconnect(); gatt?.close() } catch (e: Exception) { }
                    if (cont.isActive) cont.resumeWith(Result.failure(IllegalStateException(message)))
                }
                fun writeChallenge() {
                    val ch = challengeChar ?: run { finishFail("We could not talk to their phone. Move closer together and try again."); return }
                    val ok = if (Build.VERSION.SDK_INT >= 33) {
                        gatt?.writeCharacteristic(ch, challengeValue, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothGatt.GATT_SUCCESS
                    } else {
                        @Suppress("DEPRECATION") ch.value = challengeValue
                        @Suppress("DEPRECATION") (gatt?.writeCharacteristic(ch) ?: false)
                    }
                    if (!ok) finishFail("We could not talk to their phone. Move closer together and try again.")
                }
                fun readResponse() {
                    val rc = responseChar ?: run { finishFail("We could not talk to their phone. Move closer together and try again."); return }
                    try { gatt?.setCharacteristicNotification(rc, true) } catch (e: Exception) { }
                    val ok = gatt?.readCharacteristic(rc) ?: false
                    if (!ok) finishFail("We could not talk to their phone. Move closer together and try again.")
                }

                val callback = object : BluetoothGattCallback() {
                    override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                        Log.i(BLE_LOG_TAG, "GATT client connection state address=$address status=$status newState=$newState")
                        if (newState == BluetoothProfile.STATE_CONNECTED) {
                            machine.onConnected(); g.discoverServices()
                        } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                            if (machine.step != win.tinyweb.wire.ParentExchangeStep.DONE) {
                                finishFail("We could not talk to their phone. Move closer together and try again.")
                            }
                        }
                    }

                    override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                        val service = g.getService(serviceUuid())
                        nameChar = service?.getCharacteristic(nameUuid())
                        challengeChar = service?.getCharacteristic(challengeUuid())
                        responseChar = service?.getCharacteristic(responseUuid())
                        if (challengeChar == null || responseChar == null) {
                            finishFail("We could not talk to their phone. Move closer together and try again."); return
                        }
                        machine.onDiscovered(hasName = nameChar != null)
                        val nc = nameChar
                        if (nc != null) {
                            if (g.readCharacteristic(nc) != true) writeChallenge()
                        } else writeChallenge()
                    }

                    @Deprecated("Deprecated in API 33")
                    override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                        @Suppress("DEPRECATION") handleRead(characteristic, characteristic.value, status)
                    }

                    override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
                        handleRead(characteristic, value, status)
                    }

                    private fun handleRead(characteristic: BluetoothGattCharacteristic, value: ByteArray?, status: Int) {
                        when (characteristic.uuid) {
                            nameUuid() -> {
                                val name = value?.let { String(it, Charsets.UTF_8) }
                                machine.onNameRead(name)
                                sightings[address]?.name = machine.joinerName
                                onSightings?.invoke(sightings.values.sortedByDescending { it.rssi })
                                writeChallenge()
                            }
                            responseUuid() -> {
                                if (value != null && machine.onResponse(value)) finishOk()
                                else if (value == null || value.size != Presence.SIGNATURE_SIZE) {
                                    // Signature not ready yet: wait for the notification.
                                }
                            }
                        }
                    }

                    override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                        if (characteristic.uuid != challengeUuid()) return
                        if (status != BluetoothGatt.GATT_SUCCESS) {
                            finishFail("We could not talk to their phone. Move closer together and try again."); return
                        }
                        machine.onChallengeWritten(); readResponse()
                    }

                    @Deprecated("Deprecated in API 33")
                    override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                        @Suppress("DEPRECATION") handleChanged(characteristic, characteristic.value)
                    }

                    override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
                        handleChanged(characteristic, value)
                    }

                    private fun handleChanged(characteristic: BluetoothGattCharacteristic, value: ByteArray?) {
                        if (characteristic.uuid != responseUuid()) return
                        if (value != null && machine.onResponse(value)) finishOk()
                    }
                }

                machine.begin()
                gatt = if (Build.VERSION.SDK_INT >= 23) {
                    device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
                } else {
                    @Suppress("DEPRECATION") device.connectGatt(context, false, callback)
                }
                cont.invokeOnCancellation { try { gatt?.disconnect(); gatt?.close() } catch (e: Exception) { } }
            }
        }
        return result ?: throw IllegalStateException(win.tinyweb.wire.PresenceFailure.TOO_LONG_MESSAGE)
    }
}
