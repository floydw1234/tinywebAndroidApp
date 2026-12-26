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
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import win.tinyweb.wire.Hex
import win.tinyweb.wire.JoinerPresenceMachine
import win.tinyweb.wire.ParentExchangeMachine
import win.tinyweb.wire.Presence
import win.tinyweb.wire.PresenceBluetoothState
import win.tinyweb.wire.RssiBand
import win.tinyweb.wire.WatchedEnrollment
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
private fun identityUuid(): UUID = UUID.fromString(Presence.IDENTITY_UUID)
private fun challengeUuid(): UUID = UUID.fromString(Presence.CHALLENGE_UUID)
private fun responseUuid(): UUID = UUID.fromString(Presence.RESPONSE_UUID)
private val CCCD_UUID: UUID = UUID.fromString("00002902-0001-1000-8000-00805f9b34fb")

private fun bluetoothAdapter(context: Context): BluetoothAdapter? =
    (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

/** Logcat tag for all BLE diagnostics. */
internal const val BLE_LOG_TAG = "TinyWebBLE"

/** Short UUID for logs: first 8 hex chars of the canonical UUID string. */
internal fun shortUuid(uuid: UUID): String = uuid.toString().substring(0, 8)

/** Short hex prefix for logs: never a full signature, key, or secret. */
internal fun hexPrefix(bytes: ByteArray?, maxBytes: Int = 8): String {
    if (bytes == null || bytes.isEmpty()) return "<empty>"
    val shown = Hex.encode(bytes.copyOf(minOf(bytes.size, maxBytes)))
    return if (bytes.size > maxBytes) "$shown..." else shown
}

/** Plain-words name for a BluetoothProfile connection state. */
internal fun connectionStateName(newState: Int): String = when (newState) {
    BluetoothProfile.STATE_CONNECTED -> "CONNECTED"
    BluetoothProfile.STATE_CONNECTING -> "CONNECTING"
    BluetoothProfile.STATE_DISCONNECTED -> "DISCONNECTED"
    BluetoothProfile.STATE_DISCONNECTING -> "DISCONNECTING"
    else -> "UNKNOWN($newState)"
}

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

/** App-level timeout for one connect-first GATT connection attempt. */
internal const val PRESENCE_CONNECT_TIMEOUT_MS = 10_000L

/**
 * One joining phone identified over GATT: the parent connected, read its
 * IDENTITY characteristic, and matched its token to a watched enrollment.
 * Carries no advertisement bytes — identification happens after connect.
 */
data class BleSighting(
    val address: String,
    val rssi: Int,
    var name: String? = null,
    var code: String? = null,
    var codeHash: String? = null,
) {
    val band: RssiBand get() = RssiBand.of(rssi)

    /** Map key for the matched pending: the raw code when it has one, else its code hash. */
    fun pendingKey(): String? = code?.takeIf { it.isNotBlank() } ?: codeHash?.takeIf { it.isNotBlank() }

    override fun equals(other: Any?): Boolean =
        other is BleSighting && address == other.address && rssi == other.rssi && name == other.name && code == other.code && codeHash == other.codeHash

    override fun hashCode(): Int = address.hashCode()
}

/**
 * Joiner side: advertises only the presence service UUID, serves the
 * IDENTITY characteristic (token bytes + display name) over GATT, answers
 * CHALLENGE with the device key's signature (via [Presence] + the wire
 * state machine), exposes it on RESPONSE. Mirror of iOS PresenceAdvertiser.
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
    private var identityValue: ByteArray = ByteArray(0)
    private var serviceLive = false
    private var advertisingWanted = false
    private var displayName: String = ""
    private val machine = JoinerPresenceMachine()
    private val writeBuffers = mutableMapOf<String, ByteArray>()

    /**
     * This advertiser's claim on [JoinerPresenceSlot]. Every start opens a
     * fresh GATT server under a new generation; callbacks from a server of
     * an older generation (closed, or taken over by another join) are
     * ignored, so they can neither answer for the current join nor mark its
     * service live.
     */
    @Volatile
    private var generation = 0L

    /**
     * The signer the GATT callback answers challenges with. Held in a
     * field and replaced on every [start], because the GATT server (and
     * its callback) outlives any one advertising start: capturing the
     * signer in the callback closure would keep answering with the first
     * enrollment's key and code after a re-begin.
     */
    @Volatile
    private var signer: ((nonce: ByteArray, parentPubkey: ByteArray) -> ByteArray)? = null

    /** Sends one GATT response and logs whether it was actually sent. */
    private fun sendResponseLogged(device: BluetoothDevice, requestId: Int, status: Int, offset: Int, value: ByteArray?, what: String) {
        val server = gattServer
        if (server == null) {
            Log.e(BLE_LOG_TAG, "GATT server sendResponse skipped ($what): no GATT server device=${device.address} requestId=$requestId status=$status offset=$offset responseSent=false")
            return
        }
        val sent = try { server.sendResponse(device, requestId, status, offset, value) } catch (e: Exception) {
            Log.e(BLE_LOG_TAG, "GATT server sendResponse threw ($what): device=${device.address} requestId=$requestId status=$status offset=$offset responseSent=false error=${e.message}", e)
            false
        }
        Log.i(BLE_LOG_TAG, "GATT server sendResponse ($what): device=${device.address} requestId=$requestId status=$status offset=$offset bytes=${value?.size ?: 0} responseSent=$sent")
    }

    fun start(displayName: String, identityToken: ByteArray, signer: (nonce: ByteArray, parentPubkey: ByteArray) -> ByteArray) {
        // Replace the signer on every start: the GATT callback created on
        // the first start reads this field, so a re-begin's signer is the
        // one that answers, not the first start's.
        this.signer = signer
        Log.i(BLE_LOG_TAG, "joiner presence start requested: name=$displayName identityTokenHex=${Hex.encode(identityToken)} identityBytes=${identityToken.size}")
        this.displayName = displayName
        this.identityValue = Presence.identityValue(identityToken, displayName)
        val adapter = bluetoothAdapter(context)
        if (adapter == null) { Log.e(BLE_LOG_TAG, "joiner presence start failed: no Bluetooth adapter (unsupported)"); onState?.invoke(PresenceBluetoothState.UNSUPPORTED, null); return }
        if (!adapter.isEnabled) { Log.e(BLE_LOG_TAG, "joiner presence start failed: Bluetooth is off"); onState?.invoke(PresenceBluetoothState.BLUETOOTH_OFF, null); return }
        if (!BlePermissions.granted(context)) { Log.e(BLE_LOG_TAG, "joiner presence start failed: Bluetooth permissions not granted"); onState?.invoke(PresenceBluetoothState.PERMISSION_DENIED, null); return }
        machine.onStart()

        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        // One joiner GATT server in the whole app: take the slot over, shut
        // down whichever advertiser held it (another family's abandoned join
        // included), and close this advertiser's own earlier server, so the
        // iPhone can only ever reach this join's server.
        val claim = JoinerPresenceSlot.slot.claim(this)
        claim.previous?.let { prev ->
            Log.i(BLE_LOG_TAG, "joiner presence: another join's GATT server was still open, closing it before this join starts")
            prev.stop(reason = "another join started on this phone")
        }
        closeGattServer(reason = "restarting with a fresh GATT server for this join")
        val gen = claim.generation
        generation = gen
        fun current(event: String): Boolean {
            val ok = JoinerPresenceSlot.slot.isCurrent(gen) && generation == gen
            if (!ok) Log.i(BLE_LOG_TAG, "GATT server $event ignored: it came from a closed GATT server (generation $gen, current ${generation})")
            return ok
        }
        run {
            val server = manager.openGattServer(context, object : BluetoothGattServerCallback() {
                override fun onServiceAdded(status: Int, service: BluetoothGattService) {
                    if (!current("onServiceAdded")) return
                    Log.i(BLE_LOG_TAG, "GATT server: service added status=$status uuid=${service.uuid} shortUuid=${shortUuid(service.uuid)} success=${status == BluetoothGatt.GATT_SUCCESS}")
                    if (status == BluetoothGatt.GATT_SUCCESS && service.uuid == serviceUuid()) {
                        serviceLive = true
                        // Never advertise before the service is live: an iOS
                        // central that connects early would find no service.
                        if (advertisingWanted) { Log.i(BLE_LOG_TAG, "GATT server: service is live and advertising was waiting, starting advertising now"); startLegacyAdvertising() }
                    } else {
                        Log.e(BLE_LOG_TAG, "GATT server: service added was not our live service (status=$status uuid=${service.uuid}), advertising not started from here")
                    }
                }

                override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                    if (!current("onConnectionStateChange")) return
                    Log.i(BLE_LOG_TAG, "GATT server onConnectionStateChange: device=${device.address} status=$status newState=$newState (${connectionStateName(newState)})")
                }

                override fun onCharacteristicReadRequest(
                    device: BluetoothDevice, requestId: Int, offset: Int, characteristic: BluetoothGattCharacteristic,
                ) {
                    if (!current("onCharacteristicReadRequest")) return
                    Log.i(BLE_LOG_TAG, "GATT server onCharacteristicReadRequest: device=${device.address} requestId=$requestId characteristic=${shortUuid(characteristic.uuid)} fullUuid=${characteristic.uuid} offset=$offset")
                    val value = when (characteristic.uuid) {
                        identityUuid() -> identityValue
                        responseUuid() -> machine.signature ?: ByteArray(0)
                        else -> {
                            Log.e(BLE_LOG_TAG, "GATT server read request failed: unknown characteristic ${shortUuid(characteristic.uuid)} device=${device.address} requestId=$requestId offset=$offset")
                            sendResponseLogged(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null, "read unknown characteristic ${shortUuid(characteristic.uuid)}"); return
                        }
                    }
                    // Honour offset so the 64-byte signature works as a long read.
                    val slice = Presence.readSlice(value, offset)
                    if (slice == null) {
                        Log.e(BLE_LOG_TAG, "GATT server read request failed: offset $offset is past the end (valueBytes=${value.size}) characteristic=${shortUuid(characteristic.uuid)} device=${device.address} requestId=$requestId")
                        sendResponseLogged(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null, "read offset past end ${shortUuid(characteristic.uuid)}"); return
                    }
                    if (characteristic.uuid == identityUuid()) {
                        val parsed = Presence.parseIdentity(value)
                        Log.i(BLE_LOG_TAG, "GATT server serving identity read: device=${device.address} tokenHex=${parsed?.token?.let { Hex.encode(it) } ?: "<unparsed>"} name=${parsed?.displayName} sliceBytes=${slice.size} offset=$offset")
                    } else {
                        Log.i(BLE_LOG_TAG, "GATT server serving response read: device=${device.address} signaturePrefix=${hexPrefix(machine.signature)} signatureHex=${machine.signature?.let { Hex.encode(it) } ?: "<null>"} sliceBytes=${slice.size} offset=$offset")
                    }
                    sendResponseLogged(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice, "read ${shortUuid(characteristic.uuid)}")
                }

                override fun onDescriptorReadRequest(
                    device: BluetoothDevice, requestId: Int, offset: Int, descriptor: BluetoothGattDescriptor,
                ) {
                    if (!current("onDescriptorReadRequest")) return
                    Log.i(BLE_LOG_TAG, "GATT server onDescriptorReadRequest: device=${device.address} requestId=$requestId descriptor=${shortUuid(descriptor.uuid)} characteristic=${descriptor.characteristic?.let { shortUuid(it.uuid) }} offset=$offset")
                    val slice = Presence.readSlice(descriptor.value ?: ByteArray(0), offset)
                    if (slice == null) {
                        Log.e(BLE_LOG_TAG, "GATT server descriptor read failed: offset $offset past end device=${device.address} requestId=$requestId descriptor=${shortUuid(descriptor.uuid)}")
                        sendResponseLogged(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null, "descriptor read ${shortUuid(descriptor.uuid)}")
                    } else sendResponseLogged(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice, "descriptor read ${shortUuid(descriptor.uuid)}")
                }

                override fun onDescriptorWriteRequest(
                    device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
                    preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray,
                ) {
                    if (!current("onDescriptorWriteRequest")) return
                    Log.i(BLE_LOG_TAG, "GATT server onDescriptorWriteRequest: device=${device.address} requestId=$requestId descriptor=${shortUuid(descriptor.uuid)} characteristic=${descriptor.characteristic?.let { shortUuid(it.uuid) }} preparedWrite=$preparedWrite responseNeeded=$responseNeeded offset=$offset bytes=${value.size} valuePrefix=${hexPrefix(value)}")
                    descriptor.value = value
                    sendResponseLogged(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value, "descriptor write ${shortUuid(descriptor.uuid)}")
                }

                override fun onExecuteWrite(device: BluetoothDevice, requestId: Int, execute: Boolean) {
                    if (!current("onExecuteWrite")) return
                    Log.i(BLE_LOG_TAG, "GATT server onExecuteWrite: device=${device.address} requestId=$requestId execute=$execute bufferedDevices=${writeBuffers.keys} (no response sent here, matching previous behaviour)")
                }

                override fun onNotificationSent(device: BluetoothDevice, status: Int) {
                    if (!current("onNotificationSent")) return
                    Log.i(BLE_LOG_TAG, "GATT server onNotificationSent: device=${device.address} status=$status success=${status == BluetoothGatt.GATT_SUCCESS}")
                }

                override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
                    if (!current("onMtuChanged")) return
                    Log.i(BLE_LOG_TAG, "GATT server onMtuChanged: device=${device.address} mtu=$mtu")
                }

                override fun onPhyRead(device: BluetoothDevice, txPhy: Int, rxPhy: Int, status: Int) {
                    if (!current("onPhyRead")) return
                    Log.i(BLE_LOG_TAG, "GATT server onPhyRead: device=${device.address} txPhy=$txPhy rxPhy=$rxPhy status=$status")
                }

                override fun onPhyUpdate(device: BluetoothDevice, txPhy: Int, rxPhy: Int, status: Int) {
                    if (!current("onPhyUpdate")) return
                    Log.i(BLE_LOG_TAG, "GATT server onPhyUpdate: device=${device.address} txPhy=$txPhy rxPhy=$rxPhy status=$status")
                }

                override fun onCharacteristicWriteRequest(
                    device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
                    preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray,
                ) {
                    if (!current("onCharacteristicWriteRequest")) return
                    Log.i(BLE_LOG_TAG, "GATT server onCharacteristicWriteRequest: device=${device.address} requestId=$requestId characteristic=${shortUuid(characteristic.uuid)} fullUuid=${characteristic.uuid} preparedWrite=$preparedWrite responseNeeded=$responseNeeded offset=$offset bytes=${value.size} valuePrefix=${hexPrefix(value)}")
                    if (characteristic.uuid != challengeUuid()) {
                        Log.e(BLE_LOG_TAG, "GATT server write request failed: not the challenge characteristic (got ${shortUuid(characteristic.uuid)}) device=${device.address} requestId=$requestId offset=$offset")
                        sendResponseLogged(device, requestId, BluetoothGatt.GATT_FAILURE, offset, null, "write wrong characteristic ${shortUuid(characteristic.uuid)}")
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
                    Log.i(BLE_LOG_TAG, "GATT server challenge write assembled: device=${device.address} assembledBytes=${assembled.size} assembledPrefix=${hexPrefix(assembled)} assembledHex=${Hex.encode(assembled)} preparedWrite=$preparedWrite")
                    if (preparedWrite) {
                        Log.i(BLE_LOG_TAG, "GATT server challenge write is a prepared write, buffering and replying success for now: device=${device.address} requestId=$requestId offset=$offset")
                        sendResponseLogged(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value, "challenge prepared write ${shortUuid(characteristic.uuid)}")
                        return
                    }
                    // Read the field, not this start() call's parameter:
                    // this callback outlives the start that created it.
                    val currentSigner = this@PresenceAdvertiser.signer
                    val ok = currentSigner != null && machine.onChallenge(assembled, currentSigner)
                    if (ok) {
                        Log.i(BLE_LOG_TAG, "GATT server challenge answered: device=${device.address} signaturePrefix=${hexPrefix(machine.signature)} signatureBytes=${machine.signature?.size ?: 0}")
                        responseChar?.let { rc ->
                            rc.value = machine.signature
                            try {
                                val notified = gattServer?.notifyCharacteristicChanged(device, rc, false) ?: false
                                Log.i(BLE_LOG_TAG, "GATT server notify response characteristic: device=${device.address} characteristic=${shortUuid(rc.uuid)} notified=$notified")
                            } catch (e: Exception) { Log.e(BLE_LOG_TAG, "GATT server notify response failed (read still works): device=${device.address} error=${e.message}", e) }
                        }
                    } else {
                        Log.e(BLE_LOG_TAG, "GATT server challenge failed: could not sign/answer challenge device=${device.address} assembledBytes=${assembled.size}")
                        onError?.invoke("This phone could not answer the parent nearby. Try again.")
                    }
                    sendResponseLogged(
                        device, requestId,
                        if (ok) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_FAILURE, 0, null, "challenge write ${shortUuid(characteristic.uuid)} ok=$ok",
                    )
                }
            })
            if (server == null) {
                Log.e(BLE_LOG_TAG, "joiner presence start failed: openGattServer returned null")
                JoinerPresenceSlot.slot.release(gen)
                onError?.invoke("Bluetooth could not start. Try again.")
                return
            }
            gattServer = server
            serviceLive = false
            // All permissions stay open: no encryption-required flags, which
            // would trigger pairing flows on iOS centrals.
            val identityChar = BluetoothGattCharacteristic(identityUuid(), BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ)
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
            service.addCharacteristic(identityChar); service.addCharacteristic(challengeChar); service.addCharacteristic(respChar)
            Log.i(BLE_LOG_TAG, "GATT server: adding service uuid=${serviceUuid()} shortUuid=${shortUuid(serviceUuid())} characteristics=identity:${shortUuid(identityUuid())},challenge:${shortUuid(challengeUuid())},response:${shortUuid(responseUuid())}")
            val added = server.addService(service)
            Log.i(BLE_LOG_TAG, "GATT server: addService called result=$added service=${shortUuid(serviceUuid())}, waiting for onServiceAdded")
        }

        if (adapter.bluetoothLeAdvertiser == null) {
            Log.e(BLE_LOG_TAG, "advertising unsupported: no BluetoothLeAdvertiser")
            onState?.invoke(PresenceBluetoothState.UNSUPPORTED, null); return
        }
        // K13 legacy advertising shape stays: primary packet carries the
        // 128-bit service UUID only (21 bytes, fits 31); the scan response
        // keeps the token bytes as a harmless hint (26 bytes, fits 31) that
        // nothing depends on — identification happens over GATT. Extended
        // advertising is only a fallback if the legacy start reports an
        // error (see advertiseCallback). Advertising waits for
        // onServiceAdded when the service was just created.
        pendingServiceData = identityToken.copyOf()
        advertisingWanted = true
        extendedFallbackTried = false
        if (serviceLive) startLegacyAdvertising()
        else Log.i(BLE_LOG_TAG, "waiting for GATT service before advertising")
    }

    private fun startLegacyAdvertising() {
        val advertiser = bluetoothAdapter(context)?.bluetoothLeAdvertiser ?: run {
            Log.e(BLE_LOG_TAG, "legacy advertising failed: no BluetoothLeAdvertiser")
            onState?.invoke(PresenceBluetoothState.UNSUPPORTED, null); return
        }
        val serviceData = pendingServiceData ?: run { Log.e(BLE_LOG_TAG, "legacy advertising start skipped: no pending service data (advertising was stopped or never requested)"); return }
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
        try { advertiser.stopAdvertising(advertiseCallback); Log.i(BLE_LOG_TAG, "advertising stop before restart: stopped any previous legacy advertising (reason: restarting with fresh settings)") } catch (e: Exception) { Log.e(BLE_LOG_TAG, "advertising stop before restart threw: ${e.message}", e) }
        Log.i(BLE_LOG_TAG, "advertising settings used (legacy): mode=ADVERTISE_MODE_LOW_LATENCY (${AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY}) connectable=true timeoutMs=0 (no timeout) serviceUuid=${serviceUuid()} shortUuid=${shortUuid(serviceUuid())} includeDeviceName=false includeTxPower=false serviceDataBytes=${serviceData.size} serviceDataPrefix=${hexPrefix(serviceData)}")
        Log.i(BLE_LOG_TAG, "starting legacy advertising: startAdvertising called primary=${legacyPrimaryPacketBytes()}B scanResponse=${legacyScanResponsePacketBytes(serviceData.size)}B")
        try {
            advertiser.startAdvertising(settings, primary, scanResponse, advertiseCallback)
            Log.i(BLE_LOG_TAG, "legacy advertising: startAdvertising call returned, waiting for onStartSuccess/onStartFailure")
        } catch (e: Exception) {
            Log.e(BLE_LOG_TAG, "legacy advertising start threw: errorCode=-1 (exception) message=${e.message}", e)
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
        try { advertiser.stopAdvertisingSet(advertisingSetCallback); Log.i(BLE_LOG_TAG, "advertising stop before restart: stopped any previous extended advertising set (reason: restarting extended fallback)") } catch (e: Exception) { Log.e(BLE_LOG_TAG, "extended advertising stop before restart threw: ${e.message}", e) }
        Log.i(BLE_LOG_TAG, "advertising settings used (extended fallback): legacyMode=false connectable=true serviceUuid=${serviceUuid()} shortUuid=${shortUuid(serviceUuid())} includeDeviceName=false includeTxPower=false serviceDataBytes=${serviceData.size} serviceDataPrefix=${hexPrefix(serviceData)}")
        Log.i(BLE_LOG_TAG, "starting extended advertising fallback: startAdvertisingSet called")
        try {
            advertiser.startAdvertisingSet(parameters, data, null, null, null, advertisingSetCallback)
            Log.i(BLE_LOG_TAG, "extended advertising: startAdvertisingSet call returned, waiting for onAdvertisingSetStarted")
        } catch (e: Exception) {
            Log.e(BLE_LOG_TAG, "extended advertising start threw: ${e.message}", e)
            usingExtendedAdvertising = false
            machine.onFail()
            onError?.invoke("Bluetooth could not start advertising. Try again.")
        }
    }

    private fun handleLegacyStartFailure(errorCode: Int) {
        Log.e(BLE_LOG_TAG, "advertising start failure (legacy): onStartFailure errorCode=$errorCode")
        if (pendingServiceData == null) {
            Log.i(BLE_LOG_TAG, "advertising start failure ignored: advertising already stopped (reason: stop was called before this failure arrived) errorCode=$errorCode")
            return
        }
        if (shouldTryExtendedFallback(extendedFallbackTried)) {
            extendedFallbackTried = true
            Log.i(BLE_LOG_TAG, "trying extended advertising fallback after legacy failure errorCode=$errorCode")
            startExtendedAdvertising()
        } else {
            machine.onFail()
            onError?.invoke("Bluetooth could not start advertising. Try again.")
        }
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            usingExtendedAdvertising = false
            Log.i(BLE_LOG_TAG, "advertising start success (legacy): onStartSuccess mode=${settingsInEffect.mode} txPowerLevel=${settingsInEffect.txPowerLevel} isConnectable=${settingsInEffect.isConnectable} timeoutMs=${settingsInEffect.timeout} (primary=service UUID, scanResponse=service data)")
            onState?.invoke(PresenceBluetoothState.READY, null)
        }
        override fun onStartFailure(errorCode: Int) {
            Log.e(BLE_LOG_TAG, "advertising start failure (legacy callback): onStartFailure errorCode=$errorCode")
            handleLegacyStartFailure(errorCode)
        }
    }

    private val advertisingSetCallback = object : AdvertisingSetCallback() {
        override fun onAdvertisingSetStarted(advertisingSet: AdvertisingSet?, txPower: Int, status: Int) {
            if (status == AdvertisingSetCallback.ADVERTISE_SUCCESS) {
                usingExtendedAdvertising = true
                Log.i(BLE_LOG_TAG, "advertising start success (extended fallback): onAdvertisingSetStarted status=$status (ADVERTISE_SUCCESS) txPower=$txPower")
                onState?.invoke(PresenceBluetoothState.READY, null)
            } else {
                Log.e(BLE_LOG_TAG, "advertising start failure (extended fallback): onAdvertisingSetStarted status=$status errorCode=$status")
                usingExtendedAdvertising = false
                machine.onFail()
                onError?.invoke("Bluetooth could not start advertising. Try again.")
            }
        }
        override fun onAdvertisingSetStopped(advertisingSet: AdvertisingSet?) {
            Log.i(BLE_LOG_TAG, "advertising stopped: extended advertising set stopped (onAdvertisingSetStopped, reason: stopAdvertisingSet was called or the set ended)")
        }
        override fun onAdvertisingDataSet(advertisingSet: AdvertisingSet?, status: Int) {
            Log.i(BLE_LOG_TAG, "extended advertising data set: status=$status success=${status == AdvertisingSetCallback.ADVERTISE_SUCCESS}")
        }
        override fun onScanResponseDataSet(advertisingSet: AdvertisingSet?, status: Int) {
            Log.i(BLE_LOG_TAG, "extended advertising scan response data set: status=$status success=${status == AdvertisingSetCallback.ADVERTISE_SUCCESS}")
        }
    }

    fun stop(reason: String = "stop() called by the app (join finished, cancelled, or screen closed)") {
        signer = null
        // A join that ends closes its GATT server too: a server left open
        // would keep answering an iPhone with this join's identity and no
        // signer. A stop from an advertiser that was already taken over
        // releases nothing, so it cannot end a newer join.
        closeGattServer(reason = reason)
        JoinerPresenceSlot.slot.release(generation)
        machine.onStop()
        Log.i(BLE_LOG_TAG, "advertising stop requested: reason=$reason via=${if (usingExtendedAdvertising) "extended" else "legacy"} advertisingWanted was $advertisingWanted")
        advertisingWanted = false
        pendingServiceData = null
        try {
            val advertiser = bluetoothAdapter(context)?.bluetoothLeAdvertiser
            if (advertiser == null) Log.e(BLE_LOG_TAG, "advertising stop: no BluetoothLeAdvertiser, nothing to stop (reason=$reason)")
            else if (usingExtendedAdvertising) { advertiser.stopAdvertisingSet(advertisingSetCallback); Log.i(BLE_LOG_TAG, "advertising stopped: stopAdvertisingSet called (reason=$reason)") }
            else { advertiser.stopAdvertising(advertiseCallback); Log.i(BLE_LOG_TAG, "advertising stopped: stopAdvertising called (reason=$reason)") }
        } catch (e: Exception) {
            Log.e(BLE_LOG_TAG, "advertising stop threw: reason=$reason error=${e.message}", e)
        }
        usingExtendedAdvertising = false
        extendedFallbackTried = false
    }

    fun close() {
        Log.i(BLE_LOG_TAG, "joiner presence close requested: closing advertiser and GATT server (reason: close() called)")
        stop(reason = "close() called (advertiser shutting down completely)")
    }

    /** Closes this advertiser's GATT server, if one is open. */
    private fun closeGattServer(reason: String) {
        val server = gattServer ?: return
        gattServer = null
        serviceLive = false
        writeBuffers.clear()
        try { server.clearServices(); server.close(); Log.i(BLE_LOG_TAG, "GATT server closed (reason=$reason)") } catch (e: Exception) { Log.e(BLE_LOG_TAG, "GATT server close threw: reason=$reason error=${e.message}", e) }
    }
}

/**
 * Parent side: scans for the presence service UUID, connects to each
 * discovery (connect-first), reads the IDENTITY characteristic, matches
 * its token against watched pending enrollments, and only then runs the
 * challenge/response exchange. Mirror of iOS PresenceScanner.
 */
@SuppressLint("MissingPermission")
class PresenceScanner(private val context: Context) {
    var onState: ((PresenceBluetoothState, String?) -> Unit)? = null
    var onSightings: ((List<BleSighting>) -> Unit)? = null

    private val identified = LinkedHashMap<String, BleSighting>()
    private val discovered = LinkedHashMap<String, BluetoothDevice>()
    private val discoveredRssi = LinkedHashMap<String, Int>()
    private var scanning = false
    private var watched: List<WatchedEnrollment> = emptyList()
    private var watchedInviteId: String? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val identifyQueue = ArrayDeque<String>()
    private var identifyingAddress: String? = null
    private var identifyGatt: BluetoothGatt? = null
    private var identifyTimeout: Runnable? = null

    fun bluetoothStateNow(): PresenceBluetoothState {
        val adapter = bluetoothAdapter(context) ?: return PresenceBluetoothState.UNSUPPORTED
        if (!BlePermissions.granted(context)) return PresenceBluetoothState.PERMISSION_DENIED
        if (!adapter.isEnabled) return PresenceBluetoothState.BLUETOOTH_OFF
        return PresenceBluetoothState.READY
    }

    /** Enrollments to match identity tokens against, with this screen's invite filter. */
    fun setWatchedEnrollments(enrollments: List<WatchedEnrollment>, inviteId: String?) {
        watched = enrollments
        watchedInviteId = inviteId
        Log.i(BLE_LOG_TAG, "parent scan: watched enrollments updated count=${enrollments.size} inviteIdPrefix=${inviteId?.take(8)} inviteFilter=${inviteId != null} alreadyDiscovered=${discovered.size} alreadyIdentified=${identified.size}")
        for (address in discovered.keys) enqueueIdentify(address)
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            // Connect-first: the advertisement only proves the service UUID
            // is present. No token bytes are read from it here.
            val address = result.device?.address ?: run { Log.e(BLE_LOG_TAG, "parent scan result ignored: no device address (callbackType=$callbackType rssi=${result.rssi})"); return }
            Log.i(BLE_LOG_TAG, "parent scan result for our service: address=$address rssi=${result.rssi} callbackType=$callbackType serviceUuid=${serviceUuid()} shortUuid=${shortUuid(serviceUuid())} isConnectable=${result.isConnectable} alreadyIdentified=${identified.containsKey(address)}")
            discovered[address] = result.device
            discoveredRssi[address] = result.rssi
            val known = identified[address]
            if (known != null) {
                Log.i(BLE_LOG_TAG, "parent scan result is already identified: address=$address rssi=${result.rssi} name=${known.name} code=${known.code}, updating signal strength")
                identified[address] = BleSighting(address, result.rssi, known.name, known.code, known.codeHash)
                emitSightings()
            } else {
                Log.i(BLE_LOG_TAG, "parent scan result is new: queueing GATT identification for address=$address rssi=${result.rssi}")
                enqueueIdentify(address)
            }
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            Log.i(BLE_LOG_TAG, "parent scan batch results: count=${results.size} addresses=${results.map { it.device?.address }} rssis=${results.map { it.rssi }}")
            for (r in results) onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, r)
        }

        override fun onScanFailed(errorCode: Int) {
            Log.e(BLE_LOG_TAG, "parent scan failure: onScanFailed errorCode=$errorCode")
            scanning = false
            onError("Bluetooth scanning could not start. Try again.")
        }
    }

    private fun onError(message: String) {
        Log.e(BLE_LOG_TAG, "parent scan failure: $message")
        onState?.invoke(PresenceBluetoothState.FAILED, message)
    }

    private fun emitSightings() {
        Log.i(BLE_LOG_TAG, "parent sightings updated: identifiedCount=${identified.size} sightings=${identified.values.map { "${it.address} rssi=${it.rssi} name=${it.name} code=${it.code}" }}")
        onSightings?.invoke(identified.values.sortedByDescending { it.rssi })
    }

    fun startScanning() {
        Log.i(BLE_LOG_TAG, "parent scan start requested: checking Bluetooth state first")
        val state = bluetoothStateNow()
        Log.i(BLE_LOG_TAG, "parent scan Bluetooth state: $state watchedCount=${watched.size} inviteIdPrefix=${watchedInviteId?.take(8)}")
        onState?.invoke(state, null)
        if (state != PresenceBluetoothState.READY) { Log.e(BLE_LOG_TAG, "parent scan start failed: Bluetooth not ready, state=$state"); return }
        val scanner = bluetoothAdapter(context)?.bluetoothLeScanner ?: run {
            Log.e(BLE_LOG_TAG, "parent scan start failed: no BluetoothLeScanner (unsupported)")
            onState?.invoke(PresenceBluetoothState.UNSUPPORTED, null); return
        }
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(serviceUuid())).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            Log.i(BLE_LOG_TAG, "parent scan settings used: filter serviceUuid=${serviceUuid()} shortUuid=${shortUuid(serviceUuid())} scanMode=SCAN_MODE_LOW_LATENCY (${ScanSettings.SCAN_MODE_LOW_LATENCY}), calling startScan now")
            scanner.startScan(listOf(filter), settings, scanCallback)
            scanning = true
            Log.i(BLE_LOG_TAG, "parent scan started: startScan call returned, scanning=$scanning, waiting for onScanResult/onScanFailed")
        } catch (e: Exception) {
            Log.e(BLE_LOG_TAG, "parent scan start threw: error=${e.message}", e)
            onError("Bluetooth scanning could not start. Try again.")
        }
    }

    fun stopScanning(reason: String = "stopScanning() called by the app (parent screen closed or approval finished)") {
        Log.i(BLE_LOG_TAG, "parent scan stop requested: reason=$reason scanning=$scanning identifyingAddress=$identifyingAddress queuedIdentify=${identifyQueue.toList()}")
        identifyTimeout?.let { mainHandler.removeCallbacks(it) }
        identifyTimeout = null
        identifyQueue.clear()
        val gatt = identifyGatt
        identifyGatt = null
        identifyingAddress = null
        try { gatt?.disconnect(); gatt?.close(); if (gatt != null) Log.i(BLE_LOG_TAG, "parent scan stop: closed in-progress identification GATT connection (reason=$reason)") } catch (e: Exception) { Log.e(BLE_LOG_TAG, "parent scan stop: closing identification GATT threw: ${e.message}", e) }
        if (!scanning) { Log.i(BLE_LOG_TAG, "parent scan stop: scan was not running, nothing to stop (reason=$reason)"); return }
        scanning = false
        Log.i(BLE_LOG_TAG, "parent scan stopped: calling stopScan (reason=$reason)")
        try { bluetoothAdapter(context)?.bluetoothLeScanner?.stopScan(scanCallback); Log.i(BLE_LOG_TAG, "parent scan stopped: stopScan call returned (reason=$reason)") } catch (e: Exception) { Log.e(BLE_LOG_TAG, "parent scan stop threw: reason=$reason error=${e.message}", e) }
    }

    fun sighting(address: String): BleSighting? = identified[address]

    // ---- Connect-first identification (one GATT connection at a time) ----

    private fun enqueueIdentify(address: String) {
        if (identified.containsKey(address)) { Log.i(BLE_LOG_TAG, "parent identify skipped: already identified address=$address"); return }
        if (identifyingAddress == address || identifyQueue.contains(address)) { Log.i(BLE_LOG_TAG, "parent identify skipped: already identifying or queued address=$address identifyingAddress=$identifyingAddress queue=${identifyQueue.toList()}"); return }
        identifyQueue.addLast(address)
        Log.i(BLE_LOG_TAG, "parent identify queued: address=$address queue=${identifyQueue.toList()} identifyingAddress=$identifyingAddress")
        pumpIdentify()
    }

    private fun pumpIdentify() {
        if (identifyingAddress != null) { Log.i(BLE_LOG_TAG, "parent identify pump held: already identifying $identifyingAddress queue=${identifyQueue.toList()}"); return }
        val address = identifyQueue.removeFirstOrNull() ?: run { Log.i(BLE_LOG_TAG, "parent identify pump: queue empty, nothing to identify"); return }
        Log.i(BLE_LOG_TAG, "parent identify pump: starting next identification address=$address remainingQueue=${identifyQueue.toList()}")
        startIdentify(address)
    }

    private fun finishIdentify(address: String, reason: String = "identification step finished") {
        if (identifyingAddress != address) { Log.i(BLE_LOG_TAG, "parent identify finish ignored: address=$address is not the current identification (current=$identifyingAddress) reason=$reason"); return }
        Log.i(BLE_LOG_TAG, "parent identify finish: address=$address reason=$reason, disconnecting and closing GATT, then pumping next in queue")
        identifyingAddress = null
        identifyTimeout?.let { mainHandler.removeCallbacks(it) }
        identifyTimeout = null
        val gatt = identifyGatt
        identifyGatt = null
        try { gatt?.disconnect(); gatt?.close() } catch (e: Exception) { Log.e(BLE_LOG_TAG, "parent identify finish: disconnect/close threw address=$address error=${e.message}", e) }
        pumpIdentify()
    }

    private fun startIdentify(address: String) {
        val device = discovered[address] ?: run { Log.e(BLE_LOG_TAG, "parent identify failed: no discovered device for address=$address (it left scan range before we could connect)"); pumpIdentify(); return }
        identifyingAddress = address
        Log.i(BLE_LOG_TAG, "parent connectGatt call (identify): address=$address autoConnect=false transport=TRANSPORT_LE timeoutMs=$PRESENCE_CONNECT_TIMEOUT_MS, calling connectGatt now")
        val timeout = Runnable {
            Log.e(BLE_LOG_TAG, "parent identify failure: connect timeout address=$address after ${PRESENCE_CONNECT_TIMEOUT_MS}ms (no connection/discovery/identity read completed in time)")
            finishIdentify(address, reason = "connect timeout after ${PRESENCE_CONNECT_TIMEOUT_MS}ms")
        }
        identifyTimeout = timeout
        mainHandler.postDelayed(timeout, PRESENCE_CONNECT_TIMEOUT_MS)

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                Log.i(BLE_LOG_TAG, "parent identify onConnectionStateChange: address=$address status=$status newState=$newState (${connectionStateName(newState)})")
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    // Strictly one GATT operation at a time: MTU first, then
                    // (in onMtuChanged) priority, then service discovery.
                    val mtuOk = g.requestMtu(247)
                    Log.i(BLE_LOG_TAG, "parent identify requestMtu(247): address=$address ok=$mtuOk")
                    if (!mtuOk) {
                        Log.e(BLE_LOG_TAG, "parent identify failure: requestMtu(247) returned false, going straight to discovery address=$address")
                        val prioOk = g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED)
                        Log.i(BLE_LOG_TAG, "parent identify requestConnectionPriority(BALANCED): address=$address ok=$prioOk, calling discoverServices now")
                        val discOk = g.discoverServices()
                        Log.i(BLE_LOG_TAG, "parent identify discoverServices call: address=$address ok=$discOk")
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    Log.i(BLE_LOG_TAG, "parent identify disconnected: address=$address status=$status, finishing identification")
                    finishIdentify(address, reason = "disconnected during identification status=$status")
                } else {
                    Log.i(BLE_LOG_TAG, "parent identify connection state (not connected/disconnected): address=$address status=$status newState=$newState (${connectionStateName(newState)}), waiting")
                }
            }

            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
                Log.i(BLE_LOG_TAG, "parent identify onMtuChanged: address=$address mtu=$mtu status=$status success=${status == BluetoothGatt.GATT_SUCCESS}")
                val prioOk = g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED)
                Log.i(BLE_LOG_TAG, "parent identify requestConnectionPriority(BALANCED) after MTU: address=$address ok=$prioOk, calling discoverServices now")
                val discOk = g.discoverServices()
                Log.i(BLE_LOG_TAG, "parent identify discoverServices call: address=$address ok=$discOk")
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                val services = g.services?.map { "${shortUuid(it.uuid)}(${it.characteristics?.size ?: 0} chars)" } ?: emptyList()
                Log.i(BLE_LOG_TAG, "parent identify service discovery result: address=$address status=$status success=${status == BluetoothGatt.GATT_SUCCESS} services=$services")
                if (status != BluetoothGatt.GATT_SUCCESS) { Log.e(BLE_LOG_TAG, "parent identify failure: service discovery failed address=$address status=$status"); finishIdentify(address, reason = "service discovery failed status=$status"); return }
                val service = g.getService(serviceUuid())
                if (service == null) { Log.e(BLE_LOG_TAG, "parent identify failure: our service ${shortUuid(serviceUuid())} not found address=$address discoveredServices=$services"); finishIdentify(address, reason = "presence service not found"); return }
                val identityChar = service.getCharacteristic(identityUuid())
                if (identityChar == null) {
                    Log.e(BLE_LOG_TAG, "parent identify failure: identity characteristic ${shortUuid(identityUuid())} missing address=$address serviceCharacteristics=${service.characteristics?.map { shortUuid(it.uuid) }}")
                    finishIdentify(address, reason = "identity characteristic missing"); return
                }
                Log.i(BLE_LOG_TAG, "parent identify reading identity characteristic: address=$address characteristic=${shortUuid(identityUuid())}, calling readCharacteristic now")
                val readOk = g.readCharacteristic(identityChar)
                Log.i(BLE_LOG_TAG, "parent identify readCharacteristic (identity) call: address=$address ok=$readOk")
                if (!readOk) { Log.e(BLE_LOG_TAG, "parent identify failure: readCharacteristic (identity) returned false address=$address"); finishIdentify(address, reason = "identity readCharacteristic returned false") }
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                @Suppress("DEPRECATION") handleIdentityRead(g, characteristic, characteristic.value, status)
            }

            override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
                handleIdentityRead(g, characteristic, value, status)
            }

            private fun handleIdentityRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray?, status: Int) {
                Log.i(BLE_LOG_TAG, "parent identify onCharacteristicRead: address=$address characteristic=${shortUuid(characteristic.uuid)} status=$status bytes=${value?.size ?: 0}")
                if (characteristic.uuid != identityUuid()) { Log.i(BLE_LOG_TAG, "parent identify read ignored: not the identity characteristic (got ${shortUuid(characteristic.uuid)}) address=$address"); return }
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    Log.e(BLE_LOG_TAG, "parent identify failure: identity read failed address=$address status=$status characteristic=${shortUuid(characteristic.uuid)}")
                    finishIdentify(address, reason = "identity read failed status=$status"); return
                }
                val parsed = Presence.parseIdentity(value)
                val tokenHex = parsed?.token?.let { Hex.encode(it) } ?: "<unparsed>"
                val readName = parsed?.displayName
                Log.i(BLE_LOG_TAG, "parent identify identity read value: address=$address tokenHex=$tokenHex name=$readName valueBytes=${value?.size ?: 0} watchedCount=${watched.size} inviteIdPrefix=${watchedInviteId?.take(8)}")
                val match = Presence.matchIdentity(value, watched, watchedInviteId)
                if (match == null) {
                    Log.i(BLE_LOG_TAG, "parent identify match outcome: MISMATCH address=$address tokenHex=$tokenHex name=$readName (token does not match any watched pending enrollment, or invite filter) keepScanning=true")
                    finishIdentify(address, reason = "identity mismatch tokenHex=$tokenHex"); return
                }
                val name = parsed?.displayName?.trim()?.takeIf { it.isNotEmpty() }
                Log.i(BLE_LOG_TAG, "parent identify match outcome: MATCH address=$address tokenHex=$tokenHex code=${match.code} codeHash=${match.codeHash} name=$name")
                identified[address] = BleSighting(address, discoveredRssi[address] ?: 0, name, match.code, match.codeHash)
                emitSightings()
                finishIdentify(address, reason = "identity matched code=${match.code} codeHash=${match.codeHash}")
            }
        }

        identifyGatt = if (Build.VERSION.SDK_INT >= 23) {
            device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        } else {
            @Suppress("DEPRECATION") device.connectGatt(context, false, callback)
        }
        if (identifyGatt == null) Log.e(BLE_LOG_TAG, "parent identify failure: connectGatt returned null address=$address (could not start GATT connection)")
        else Log.i(BLE_LOG_TAG, "parent identify connectGatt returned a GATT handle: address=$address, waiting for onConnectionStateChange")
    }

    /** Result of one GATT presence exchange: the name read and the joiner's signature. */
    data class ExchangeResult(val joinerName: String?, val signature: ByteArray)

    /**
     * Runs the presence exchange with one identified joiner, retrying
     * quietly (see [ExchangeRetry]) when the radio failed in a way a
     * fresh connection can fix. Each attempt closes its connection before
     * the next one opens. Throws [PresenceExchangeException] with the
     * plain line for the last failure; its detail goes to the log only.
     */
    suspend fun runExchange(address: String, challengeValue: ByteArray, expectedToken: ByteArray? = null): ExchangeResult {
        try {
            return ExchangeRetry.run(
                onRetry = { attempt, failure, waitMs ->
                    Log.w(BLE_LOG_TAG, "parent exchange attempt $attempt failed, retrying quietly in ${waitMs}ms: address=$address kind=${failure.kind} detail=${failure.detail}")
                },
            ) { attempt -> exchangeOnce(address, challengeValue, expectedToken, attempt) }
        } catch (e: PresenceExchangeException) {
            Log.w(BLE_LOG_TAG, "parent exchange gave up: address=$address kind=${e.kind} retryable=${e.kind.retry} detail=${e.detail} shown=\"${e.kind.message}\"")
            throw e
        }
    }

    /**
     * One attempt: connects to the joiner, re-reads IDENTITY and checks
     * it still carries [expectedToken] when given, writes CHALLENGE
     * (nonce || our device pubkey) with write-with-response, then reads
     * RESPONSE as a long read. GATT operations run strictly one at a time,
     * each started from the previous operation's callback. Times out
     * after [PRESENCE_CONNECT_TIMEOUT_MS].
     */
    private suspend fun exchangeOnce(address: String, challengeValue: ByteArray, expectedToken: ByteArray?, attempt: Int): ExchangeResult {
        fun failure(kind: ExchangeFailureKind, detail: String): PresenceExchangeException {
            Log.w(BLE_LOG_TAG, "parent exchange failure: attempt=$attempt address=$address kind=$kind detail=$detail")
            return PresenceExchangeException(kind, "attempt=$attempt $detail")
        }
        Log.i(BLE_LOG_TAG, "parent exchange start requested: attempt=$attempt address=$address challengeBytes=${challengeValue.size} challengePrefix=${hexPrefix(challengeValue)} expectedTokenHex=${expectedToken?.let { Hex.encode(it) }} timeoutMs=$PRESENCE_CONNECT_TIMEOUT_MS")
        val state = bluetoothStateNow()
        Log.i(BLE_LOG_TAG, "parent exchange Bluetooth state: $state address=$address")
        when (state) {
            PresenceBluetoothState.BLUETOOTH_OFF -> throw failure(ExchangeFailureKind.BLUETOOTH_OFF, "Bluetooth is off")
            PresenceBluetoothState.PERMISSION_DENIED -> throw failure(ExchangeFailureKind.NO_PERMISSION, "Bluetooth permission denied")
            PresenceBluetoothState.UNSUPPORTED -> throw failure(ExchangeFailureKind.UNSUPPORTED, "Bluetooth unsupported")
            else -> { }
        }
        val adapter = bluetoothAdapter(context) ?: throw failure(ExchangeFailureKind.UNSUPPORTED, "no Bluetooth adapter")
        val device = try { adapter.getRemoteDevice(address) } catch (e: Exception) {
            throw failure(ExchangeFailureKind.NOT_FOUND, "getRemoteDevice threw ${e.javaClass.simpleName}: ${e.message}")
        }
        Log.i(BLE_LOG_TAG, "parent exchange: got remote device address=$address, starting GATT exchange")
        // Outside the timeout so a timeout can say how far the exchange got.
        val machine = ParentExchangeMachine()
        val result = withTimeoutOrNull(PRESENCE_CONNECT_TIMEOUT_MS) {
            suspendCancellableCoroutine<ExchangeResult> { cont ->
                var gatt: BluetoothGatt? = null
                var identityChar: BluetoothGattCharacteristic? = null
                var challengeChar: BluetoothGattCharacteristic? = null
                var responseChar: BluetoothGattCharacteristic? = null

                fun closeGatt(why: String) {
                    try { gatt?.disconnect(); gatt?.close() } catch (e: Exception) { Log.e(BLE_LOG_TAG, "parent exchange $why: disconnect/close threw address=$address error=${e.message}", e) }
                }
                fun finishOk() {
                    Log.i(BLE_LOG_TAG, "parent exchange success: attempt=$attempt address=$address joinerName=${machine.joinerName} signaturePrefix=${hexPrefix(machine.signature)} signatureBytes=${machine.signature?.size ?: 0}, disconnecting and closing GATT")
                    closeGatt("finish")
                    if (cont.isActive) cont.resume(ExchangeResult(machine.joinerName, machine.signature!!))
                }
                fun finishFail(kind: ExchangeFailureKind, detail: String) {
                    // Closing after a failure can still deliver a late disconnect: the first failure stands.
                    if (machine.step == win.tinyweb.wire.ParentExchangeStep.FAILED || !cont.isActive) { Log.i(BLE_LOG_TAG, "parent exchange late failure ignored: address=$address kind=$kind detail=$detail"); return }
                    val stepAtFailure = machine.step
                    machine.fail(kind.message)
                    closeGatt("failure finish")
                    if (cont.isActive) cont.resumeWith(Result.failure(failure(kind, "$detail step=$stepAtFailure")))
                }
                fun writeChallenge() {
                    val ch = challengeChar ?: run { finishFail(ExchangeFailureKind.NOT_WAITING, "challenge characteristic missing at write"); return }
                    Log.i(BLE_LOG_TAG, "parent exchange challenge write: address=$address characteristic=${shortUuid(ch.uuid)} bytes=${challengeValue.size} challengePrefix=${hexPrefix(challengeValue)} writeType=WRITE_TYPE_DEFAULT (write with response), calling writeCharacteristic now")
                    val ok = if (Build.VERSION.SDK_INT >= 33) {
                        gatt?.writeCharacteristic(ch, challengeValue, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothGatt.GATT_SUCCESS
                    } else {
                        @Suppress("DEPRECATION") ch.value = challengeValue
                        @Suppress("DEPRECATION") (gatt?.writeCharacteristic(ch) ?: false)
                    }
                    Log.i(BLE_LOG_TAG, "parent exchange challenge write call outcome: address=$address ok=$ok characteristic=${shortUuid(ch.uuid)}")
                    if (!ok) finishFail(ExchangeFailureKind.BLUETOOTH_BUSY, "challenge writeCharacteristic would not start")
                }
                fun readResponse() {
                    val rc = responseChar ?: run { finishFail(ExchangeFailureKind.NOT_WAITING, "response characteristic missing at read"); return }
                    Log.i(BLE_LOG_TAG, "parent exchange response read: address=$address characteristic=${shortUuid(rc.uuid)}, enabling notification then calling readCharacteristic now")
                    try { val notifOk = gatt?.setCharacteristicNotification(rc, true) ?: false; Log.i(BLE_LOG_TAG, "parent exchange setCharacteristicNotification (response): address=$address ok=$notifOk") } catch (e: Exception) { Log.e(BLE_LOG_TAG, "parent exchange setCharacteristicNotification threw: address=$address error=${e.message}", e) }
                    val ok = gatt?.readCharacteristic(rc) ?: false
                    Log.i(BLE_LOG_TAG, "parent exchange response readCharacteristic call outcome: address=$address ok=$ok characteristic=${shortUuid(rc.uuid)}")
                    if (!ok) finishFail(ExchangeFailureKind.BLUETOOTH_BUSY, "response readCharacteristic would not start")
                }

                val callback = object : BluetoothGattCallback() {
                    override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                        Log.i(BLE_LOG_TAG, "parent exchange onConnectionStateChange: address=$address status=$status newState=$newState (${connectionStateName(newState)}) step=${machine.step}")
                        if (newState == BluetoothProfile.STATE_CONNECTED) {
                            machine.onConnected()
                            val mtuOk = g.requestMtu(247)
                            Log.i(BLE_LOG_TAG, "parent exchange requestMtu(247): address=$address ok=$mtuOk")
                            if (!mtuOk) {
                                Log.w(BLE_LOG_TAG, "parent exchange: requestMtu(247) returned false, going straight to discovery address=$address")
                                val prioOk = g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED)
                                Log.i(BLE_LOG_TAG, "parent exchange requestConnectionPriority(BALANCED): address=$address ok=$prioOk, calling discoverServices now")
                                if (!g.discoverServices()) finishFail(ExchangeFailureKind.BLUETOOTH_BUSY, "discoverServices would not start (no MTU exchange)")
                            }
                        } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                            Log.i(BLE_LOG_TAG, "parent exchange disconnected: address=$address status=$status step=${machine.step} done=${machine.step == win.tinyweb.wire.ParentExchangeStep.DONE}")
                            if (machine.step != win.tinyweb.wire.ParentExchangeStep.DONE) {
                                finishFail(ExchangeFailures.disconnected(machine.step, status), "disconnected before exchange finished status=$status")
                            }
                        } else {
                            Log.i(BLE_LOG_TAG, "parent exchange connection state (not connected/disconnected): address=$address status=$status newState=$newState (${connectionStateName(newState)}), waiting")
                        }
                    }

                    override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
                        Log.i(BLE_LOG_TAG, "parent exchange onMtuChanged: address=$address mtu=$mtu status=$status success=${status == BluetoothGatt.GATT_SUCCESS}")
                        val prioOk = g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED)
                        Log.i(BLE_LOG_TAG, "parent exchange requestConnectionPriority(BALANCED) after MTU: address=$address ok=$prioOk, calling discoverServices now")
                        val discOk = g.discoverServices()
                        Log.i(BLE_LOG_TAG, "parent exchange discoverServices call: address=$address ok=$discOk")
                        if (!discOk) finishFail(ExchangeFailureKind.BLUETOOTH_BUSY, "discoverServices would not start")
                    }

                    override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                        val services = g.services?.map { "${shortUuid(it.uuid)}(${it.characteristics?.size ?: 0} chars)" } ?: emptyList()
                        Log.i(BLE_LOG_TAG, "parent exchange service discovery result: address=$address status=$status success=${status == BluetoothGatt.GATT_SUCCESS} services=$services")
                        val service = g.getService(serviceUuid())
                        identityChar = service?.getCharacteristic(identityUuid())
                        challengeChar = service?.getCharacteristic(challengeUuid())
                        responseChar = service?.getCharacteristic(responseUuid())
                        Log.i(BLE_LOG_TAG, "parent exchange characteristics found: address=$address servicePresent=${service != null} identity=${identityChar?.let { shortUuid(it.uuid) }} challenge=${challengeChar?.let { shortUuid(it.uuid) }} response=${responseChar?.let { shortUuid(it.uuid) }} serviceCharacteristics=${service?.characteristics?.map { shortUuid(it.uuid) }}")
                        val problem = ExchangeFailures.discovered(status, hasService = service != null, hasChallengeAndResponse = challengeChar != null && responseChar != null)
                        if (problem != null) {
                            finishFail(problem, "service discovery status=$status servicePresent=${service != null} challengePresent=${challengeChar != null} responsePresent=${responseChar != null} services=$services"); return
                        }
                        machine.onDiscovered(hasIdentity = identityChar != null)
                        val ic = identityChar
                        if (ic != null) {
                            Log.i(BLE_LOG_TAG, "parent exchange reading identity characteristic: address=$address characteristic=${shortUuid(ic.uuid)}, calling readCharacteristic now")
                            val readOk = g.readCharacteristic(ic)
                            Log.i(BLE_LOG_TAG, "parent exchange readCharacteristic (identity) call: address=$address ok=$readOk")
                            // The identity check cannot be skipped: without it the
                            // machine never reaches the challenge step.
                            if (!readOk) finishFail(ExchangeFailureKind.BLUETOOTH_BUSY, "identity readCharacteristic would not start")
                        } else { Log.i(BLE_LOG_TAG, "parent exchange: no identity characteristic, skipping identity read and writing challenge directly address=$address"); writeChallenge() }
                    }

                    @Deprecated("Deprecated in API 33")
                    override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                        @Suppress("DEPRECATION") handleRead(characteristic, characteristic.value, status)
                    }

                    override fun onCharacteristicRead(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
                        handleRead(characteristic, value, status)
                    }

                    private fun handleRead(characteristic: BluetoothGattCharacteristic, value: ByteArray?, status: Int) {
                        Log.i(BLE_LOG_TAG, "parent exchange onCharacteristicRead: address=$address characteristic=${shortUuid(characteristic.uuid)} status=$status bytes=${value?.size ?: 0} valuePrefix=${hexPrefix(value)} step=${machine.step}")
                        when (characteristic.uuid) {
                            identityUuid() -> {
                                if (status != BluetoothGatt.GATT_SUCCESS) {
                                    finishFail(ExchangeFailures.operationFailed(status), "identity read failed status=$status"); return
                                }
                                machine.onIdentityRead(value)
                                val tokenHex = machine.identityToken?.let { Hex.encode(it) } ?: "<none>"
                                Log.i(BLE_LOG_TAG, "parent exchange identity read value: address=$address tokenHex=$tokenHex name=${machine.joinerName} expectedTokenHex=${expectedToken?.let { Hex.encode(it) }}")
                                if (expectedToken != null && !(machine.identityToken?.contentEquals(expectedToken) == true)) {
                                    finishFail(ExchangeFailureKind.REQUEST_CHANGED, "identity token changed since sighting tokenHex=$tokenHex expectedTokenHex=${Hex.encode(expectedToken)} name=${machine.joinerName}"); return
                                }
                                Log.i(BLE_LOG_TAG, "parent exchange match outcome: MATCH address=$address tokenHex=$tokenHex name=${machine.joinerName}")
                                val known = identified[address]
                                if (known != null) {
                                    identified[address] = BleSighting(address, known.rssi, machine.joinerName ?: known.name, known.code, known.codeHash)
                                    emitSightings()
                                }
                                writeChallenge()
                            }
                            responseUuid() -> {
                                Log.i(BLE_LOG_TAG, "parent exchange response read value: address=$address status=$status bytes=${value?.size ?: 0} signaturePrefix=${hexPrefix(value)} expectedSignatureBytes=${Presence.SIGNATURE_SIZE}")
                                if (status != BluetoothGatt.GATT_SUCCESS) {
                                    finishFail(ExchangeFailures.operationFailed(status), "response read failed status=$status bytes=${value?.size ?: 0}"); return
                                }
                                if (value != null && machine.onResponse(value)) { Log.i(BLE_LOG_TAG, "parent exchange response read outcome: accepted as signature address=$address signaturePrefix=${hexPrefix(value)}"); finishOk() }
                                else if (value == null || value.size != Presence.SIGNATURE_SIZE) {
                                    // Signature not ready yet: wait for the notification.
                                    Log.i(BLE_LOG_TAG, "parent exchange response read outcome: not a complete signature yet (bytes=${value?.size ?: 0}, want ${Presence.SIGNATURE_SIZE}), waiting for response notification address=$address")
                                } else {
                                    Log.e(BLE_LOG_TAG, "parent exchange: response read was signature-sized but arrived out of order address=$address signaturePrefix=${hexPrefix(value)} step=${machine.step}")
                                }
                            }
                            else -> Log.i(BLE_LOG_TAG, "parent exchange read ignored: unknown characteristic ${shortUuid(characteristic.uuid)} address=$address status=$status")
                        }
                    }

                    override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                        Log.i(BLE_LOG_TAG, "parent exchange onCharacteristicWrite: address=$address characteristic=${shortUuid(characteristic.uuid)} status=$status success=${status == BluetoothGatt.GATT_SUCCESS} step=${machine.step}")
                        if (characteristic.uuid != challengeUuid()) { Log.i(BLE_LOG_TAG, "parent exchange write ignored: not the challenge characteristic (got ${shortUuid(characteristic.uuid)}) address=$address"); return }
                        if (status != BluetoothGatt.GATT_SUCCESS) {
                            finishFail(ExchangeFailures.operationFailed(status), "challenge write failed status=$status"); return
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
                        Log.i(BLE_LOG_TAG, "parent exchange onCharacteristicChanged: address=$address characteristic=${shortUuid(characteristic.uuid)} bytes=${value?.size ?: 0} valuePrefix=${hexPrefix(value)} step=${machine.step}")
                        if (characteristic.uuid != responseUuid()) { Log.i(BLE_LOG_TAG, "parent exchange change ignored: not the response characteristic (got ${shortUuid(characteristic.uuid)}) address=$address"); return }
                        Log.i(BLE_LOG_TAG, "parent exchange response notification value: address=$address bytes=${value?.size ?: 0} signaturePrefix=${hexPrefix(value)}")
                        if (value != null && machine.onResponse(value)) { Log.i(BLE_LOG_TAG, "parent exchange response notification outcome: accepted as signature address=$address signaturePrefix=${hexPrefix(value)}"); finishOk() }
                        else Log.i(BLE_LOG_TAG, "parent exchange response notification outcome: not a complete/accepted signature yet (bytes=${value?.size ?: 0}, want ${Presence.SIGNATURE_SIZE}) address=$address, waiting")
                    }
                }

                machine.begin()
                Log.i(BLE_LOG_TAG, "parent exchange connectGatt call: attempt=$attempt address=$address autoConnect=false transport=TRANSPORT_LE timeoutMs=$PRESENCE_CONNECT_TIMEOUT_MS, calling connectGatt now")
                gatt = if (Build.VERSION.SDK_INT >= 23) {
                    device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
                } else {
                    @Suppress("DEPRECATION") device.connectGatt(context, false, callback)
                }
                if (gatt == null) { finishFail(ExchangeFailureKind.BLUETOOTH_BUSY, "connectGatt returned null"); return@suspendCancellableCoroutine }
                Log.i(BLE_LOG_TAG, "parent exchange connectGatt returned a GATT handle: address=$address, waiting for onConnectionStateChange")
                cont.invokeOnCancellation { Log.i(BLE_LOG_TAG, "parent exchange cancelled or timed out: address=$address step=${machine.step}, disconnecting and closing GATT"); closeGatt("cancel") }
            }
        }
        if (result == null) throw failure(ExchangeFailures.timedOut(machine.step), "timed out after ${PRESENCE_CONNECT_TIMEOUT_MS}ms step=${machine.step}")
        Log.i(BLE_LOG_TAG, "parent exchange finished: attempt=$attempt address=$address joinerName=${result.joinerName} signaturePrefix=${hexPrefix(result.signature)} signatureBytes=${result.signature.size}")
        return result
    }
}
