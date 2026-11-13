package io.github.ancsprobe.ble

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
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import io.github.ancsprobe.AncsHealthCheckScheduler
import io.github.ancsprobe.R
import io.github.ancsprobe.ancs.AncsAssemblyResult
import io.github.ancsprobe.ancs.AncsControlPointCodec
import io.github.ancsprobe.ancs.AncsDataSourceAssembler
import io.github.ancsprobe.ancs.AncsNotificationEvent
import io.github.ancsprobe.ancs.AncsNotificationEventParser
import io.github.ancsprobe.ancs.AncsSubscriptionHealth
import io.github.ancsprobe.ancs.AncsUuids
import io.github.ancsprobe.ancs.PreExistingNotificationPolicy
import io.github.ancsprobe.data.PeerPreferences
import io.github.ancsprobe.logging.AppLogger
import io.github.ancsprobe.notification.WatchNotificationPublisher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.charset.StandardCharsets
import java.util.ArrayDeque
import java.util.UUID

private data class PendingAncsNotification(
    val event: AncsNotificationEvent,
    val preExistingCutoffMillis: Long?,
)

/**
 * Implements the production-shaped ANCS onboarding path:
 *
 * 1. The watch advertises as a GAP Peripheral, soliciting ANCS and exposing a WristRelay service.
 * 2. The iOS onboarding app is the GAP Central and creates the inbound LE link.
 * 3. The watch requests LE bonding on that exact link.
 * 4. After bonding, the watch attaches a GATT client to the same peer and subscribes to ANCS.
 *
 * It never scans for, ranks, or guesses an iPhone.
 */
class WristRelayBleManager(
    context: Context,
    private val logger: AppLogger,
    private val preferences: PeerPreferences,
    private val notificationPublisher: WatchNotificationPublisher,
) : GattOperationListener, AutoCloseable {
    private val appContext = context.applicationContext
    private val bluetoothManager = appContext.getSystemService(BluetoothManager::class.java)
    private val adapter get() = bluetoothManager?.adapter
    private val handler = Handler(Looper.getMainLooper())

    private val mutableSnapshot = MutableStateFlow(BleDebugSnapshot())
    val snapshot: StateFlow<BleDebugSnapshot> = mutableSnapshot.asStateFlow()

    private var gattServer: BluetoothGattServer? = null
    private var bluetoothGatt: BluetoothGatt? = null
    private var operationQueue: GattOperationQueue? = null
    private var targetDevice: BluetoothDevice? = null
    private var advertising = false
    private var serviceChangedAttempted = false
    private var ancsSubscriptionStarted = false
    private var dataSourceSubscriptionStarted = false
    private var onboardingActivated = false
    private var directSavedReconnectInProgress = false
    private var savedPeerReconnectAdvertising = false
    private var automaticReconnectEnabled = false
    private var totalReconnectAttempts = 0
    private val reconnectBackoff = ReconnectBackoff()
    private var healthCheckInProgress = false
    private var serviceDiscoveryInProgress = false
    private var stableSessionNumber: Int? = null
    private var subscriptionReadyElapsedRealtime: Long? = null
    private var pendingPreExistingCutoffMillis: Long? = null
    private var sessionPreExistingCutoffMillis: Long? = null
    private val sessionObservedNotificationUids = mutableSetOf<Long>()
    private var ancsSessionNumber = 0
    private var closed = false
    private val pendingDetailRequests = ArrayDeque<PendingAncsNotification>()
    private val suppressedNotificationUids = mutableSetOf<Long>()
    private val detailRetryCounts = mutableMapOf<Long, Int>()
    private val dataSourceAssembler = AncsDataSourceAssembler()
    private var activeDetailRequest: PendingAncsNotification? = null
    private var activeDetailWriteAcknowledged = false
    private var terminalDataResultBeforeWriteAck: AncsAssemblyResult? = null

    private val automaticReconnectRunnable = Runnable {
        performAutomaticReconnect()
    }

    private val ancsHealthCheckRunnable = Runnable {
        runAncsHealthCheck("awake_handler")
    }

    private val reconnectBackoffResetRunnable = Runnable {
        resetReconnectBackoffIfStable("stability timer")
        stableSessionNumber = null
        subscriptionReadyElapsedRealtime = null
    }

    private val gattConnectTimeout = Runnable {
        if (bluetoothGatt == null || mutableSnapshot.value.connectionState !is BleConnectionState.Connecting) {
            return@Runnable
        }
        val reason = "GATT connect timeout after ${GATT_CONNECT_TIMEOUT_MILLIS}ms"
        val reconnectDevice = targetDevice
        directSavedReconnectInProgress = false
        logger.e(reason)
        val disconnectedAt = System.currentTimeMillis()
        preferences.recordDisconnectTime(pendingPreExistingCutoffMillis ?: disconnectedAt)
        closeGattClient(reason)
        updateSnapshot {
            it.copy(
                connectionState = BleConnectionState.Disconnected(reason),
                gattState = "DISCONNECTED",
                lastError = reason,
                lastDisconnectTimeMillis = disconnectedAt,
            )
        }
        if (automaticReconnectEnabled) {
            reconnectDevice?.let(::startSavedPeerReconnectAdvertisement)
            scheduleAutomaticReconnect(
                reason = reason,
                minimumDelayMillis = if (reconnectDevice == null) 0L else SAVED_RECONNECT_ADVERTISING_MIN_MILLIS,
            )
        }
    }

    private val detailResponseTimeout = Runnable {
        val request = activeDetailRequest ?: return@Runnable
        handleActiveDetailFailure(
            request = request,
            reason = "ANCS attribute response timed out",
        )
    }

    private val pairingTimeout = Runnable {
        if (gattServer != null && (targetDevice == null || savedPeerReconnectAdvertising)) {
            if (savedPeerReconnectAdvertising) {
                logger.i(
                    "Low-power saved-peer reconnect advertisement window expired after " +
                        "${SAVED_RECONNECT_ADVERTISING_WINDOW_MILLIS}ms",
                )
                stopResources("saved-peer reconnect advertising timeout", disconnectPeer = false)
                updateSnapshot {
                    it.copy(
                        connectionState = BleConnectionState.Disconnected(appContext.getString(R.string.reconnect_waiting)),
                        pairingModeActive = false,
                        onboardingServiceReady = false,
                        gattState = "AUTO_RECONNECT_WAIT",
                        lastError = null,
                    )
                }
            } else {
                logger.w("Pairing mode expired after ${PAIRING_WINDOW_MILLIS}ms")
                stopResources("pairing timeout", disconnectPeer = false)
                updateSnapshot {
                    it.copy(
                        connectionState = BleConnectionState.Idle,
                        pairingModeActive = false,
                        lastError = appContext.getString(R.string.pair_timeout),
                    )
                }
            }
        }
    }

    private val bondTimeout = Runnable {
        val device = targetDevice ?: return@Runnable
        if (safeBondState(device) != BluetoothDevice.BOND_BONDED && bluetoothGatt == null) {
            val seconds = (BOND_TIMEOUT_MILLIS / 1_000).toInt()
            fail(appContext.resources.getQuantityString(R.plurals.bond_timeout, seconds, seconds))
        }
    }

    private val onboardingHandshakeTimeout = Runnable {
        if (!onboardingActivated && targetDevice != null && bluetoothGatt == null) {
            val seconds = (ONBOARDING_HANDSHAKE_TIMEOUT_MILLIS / 1_000).toInt()
            fail(appContext.resources.getQuantityString(R.plurals.handshake_timeout, seconds, seconds))
        }
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            handler.post {
                if (closed || gattServer == null) return@post
                advertising = true
                logger.i(
                    "WristRelay advertising started connectable=${settingsInEffect.isConnectable} " +
                        "mode=${settingsInEffect.mode} txPower=${settingsInEffect.txPowerLevel} " +
                        "controllerTimeoutMs=${settingsInEffect.timeout} " +
                        "ancsSolicitation=${AncsUuids.SERVICE} onboardingService=${WristRelayUuids.ONBOARDING_SERVICE}",
                )
                updateSnapshot {
                    it.copy(
                        connectionState = BleConnectionState.Advertising,
                        pairingModeActive = true,
                        onboardingServiceReady = true,
                        gattState = "SERVER_LISTENING",
                        lastError = null,
                    )
                }
            }
        }

        override fun onStartFailure(errorCode: Int) {
            handler.post { fail(appContext.getString(R.string.advertising_failed, errorCode, advertiseFailureName(errorCode))) }
        }
    }

    private val gattServerCallback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            handler.post {
                logger.i(
                    "GATT server onServiceAdded service=${service.uuid} " +
                        "status=$status(${gattStatusName(status)})",
                )
                if (service.uuid != WristRelayUuids.ONBOARDING_SERVICE) return@post
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    fail("WristRelay onboarding service registration failed: $status")
                    return@post
                }
                startAdvertisingAfterServiceRegistration()
            }
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            handler.post { handleInboundConnectionState(device, status, newState) }
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic,
        ) {
            handler.post { handleIdentityRead(device, requestId, offset, characteristic) }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray,
        ) {
            handler.post {
                handlePairingCommandWrite(
                    device = device,
                    requestId = requestId,
                    characteristic = characteristic,
                    preparedWrite = preparedWrite,
                    responseNeeded = responseNeeded,
                    offset = offset,
                    value = value.clone(),
                )
            }
        }
    }

    private val gattClientCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            handler.post { handleGattClientConnectionState(gatt, status, newState) }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            logger.i(
                "ANCS GATT onServicesDiscovered status=$status(${gattStatusName(status)}) " +
                    "serviceCount=${gatt.services.orEmpty().size}",
            )
            operationQueue?.onCallback(GattCallbackEvent.ServicesDiscovered(status))
        }

        override fun onServiceChanged(gatt: BluetoothGatt) {
            handler.post {
                if (gatt !== bluetoothGatt) return@post
                logger.i("iPhone GATT Service Changed received; rediscovering services")
                cancelAncsHealthCheck()
                cancelReconnectBackoffReset()
                ancsSubscriptionStarted = false
                dataSourceSubscriptionStarted = false
                if (mutableSnapshot.value.notificationSourceSubscribed) {
                    pendingPreExistingCutoffMillis = System.currentTimeMillis()
                }
                resetDetailPipeline("remote service changed")
                updateSnapshot {
                    it.copy(
                        connectionState = BleConnectionState.DiscoveringServices,
                        ancsDiscovered = false,
                        notificationSourceSubscribed = false,
                        dataSourceSubscribed = false,
                        subscriptionReadyTimeMillis = null,
                    )
                }
                if (serviceDiscoveryInProgress) {
                    logger.i("Service Changed rediscovery coalesced with the in-flight discovery")
                } else {
                    operationQueue?.clear("remote service changed")
                    requestServiceDiscovery("remote service changed")
                }
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            logger.i(
                "ANCS GATT onDescriptorWrite characteristic=${descriptor.characteristic.uuid} " +
                    "descriptor=${descriptor.uuid} status=$status(${gattStatusName(status)})",
            )
            operationQueue?.onCallback(GattCallbackEvent.DescriptorWritten(descriptor, status))
        }

        @Deprecated("Deprecated in Android 13")
        @Suppress("DEPRECATION")
        override fun onDescriptorRead(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            val value = descriptor.value?.clone() ?: byteArrayOf()
            logger.i(
                "ANCS GATT onDescriptorRead characteristic=${descriptor.characteristic.uuid} " +
                    "descriptor=${descriptor.uuid} status=$status(${gattStatusName(status)}) " +
                    "value=[${value.toHexString()}]",
            )
            operationQueue?.onCallback(GattCallbackEvent.DescriptorRead(descriptor, value, status))
        }

        override fun onDescriptorRead(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
            value: ByteArray,
        ) {
            val copiedValue = value.clone()
            logger.i(
                "ANCS GATT onDescriptorRead characteristic=${descriptor.characteristic.uuid} " +
                    "descriptor=${descriptor.uuid} status=$status(${gattStatusName(status)}) " +
                    "value=[${copiedValue.toHexString()}]",
            )
            operationQueue?.onCallback(GattCallbackEvent.DescriptorRead(descriptor, copiedValue, status))
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            logger.i(
                "ANCS GATT onCharacteristicWrite characteristic=${characteristic.uuid} " +
                    "status=$status(${gattStatusName(status)})",
            )
            operationQueue?.onCallback(GattCallbackEvent.CharacteristicWritten(characteristic, status))
        }

        @Deprecated("Deprecated in Android 13")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            handleCharacteristicValue(characteristic, characteristic.value?.clone() ?: byteArrayOf())
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            handleCharacteristicValue(characteristic, value.clone())
        }
    }

    private val bondReceiver = object : BroadcastReceiver() {
        @SuppressLint("InlinedApi")
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                handleAdapterStateChanged(
                    intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR),
                )
                return
            }
            val device = intent.bluetoothDeviceExtra() ?: return
            if (device.address != targetDevice?.address) return

            when (intent.action) {
                BluetoothDevice.ACTION_PAIRING_REQUEST -> {
                    logger.i(
                        "LE pairing request variant=" +
                            "${intent.getIntExtra(BluetoothDevice.EXTRA_PAIRING_VARIANT, BluetoothDevice.ERROR)} " +
                            "transport=${transportName(intent.getIntExtra(BluetoothDevice.EXTRA_TRANSPORT, BluetoothDevice.TRANSPORT_AUTO))} " +
                            "algorithm=${intent.getIntExtra(EXTRA_PAIRING_ALGORITHM, BluetoothDevice.ERROR)} " +
                            "context=${intent.getIntExtra(EXTRA_PAIRING_CONTEXT, BluetoothDevice.ERROR)}",
                    )
                }

                BluetoothDevice.ACTION_ENCRYPTION_CHANGE -> logger.i(
                    "LE encryption changed enabled=" +
                        "${intent.getBooleanExtra(BluetoothDevice.EXTRA_ENCRYPTION_ENABLED, false)} " +
                        "status=${intent.getIntExtra(BluetoothDevice.EXTRA_ENCRYPTION_STATUS, BluetoothDevice.ERROR)} " +
                        "algorithm=${intent.getIntExtra(BluetoothDevice.EXTRA_ENCRYPTION_ALGORITHM, BluetoothDevice.ERROR)} " +
                        "keySize=${intent.getIntExtra(BluetoothDevice.EXTRA_KEY_SIZE, BluetoothDevice.ERROR)}",
                )

                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> handleBondStateChanged(device, intent)
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_PAIRING_REQUEST)
            if (Build.VERSION.SDK_INT >= 36) addAction(BluetoothDevice.ACTION_ENCRYPTION_CHANGE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(bondReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @SuppressLint("UnspecifiedRegisterReceiverFlag")
            @Suppress("DEPRECATION")
            appContext.registerReceiver(bondReceiver, filter)
        }
        preferences.load()?.let { saved ->
            updateSnapshot { it.copy(targetName = appContext.getString(R.string.last_iphone), targetAddress = saved.address) }
        }
    }

    fun onPermissionsAvailable() {
        handler.post { refreshBondedDevices() }
    }

    fun startPairingMode() {
        handler.post { startPairingModeInternal() }
    }

    fun reconnectSavedPeer() {
        handler.post { reconnectSavedPeerInternal() }
    }

    fun requestHealthCheck(trigger: String = "user") {
        handler.post { runAncsHealthCheck(trigger) }
    }

    fun shouldAutoReconnect(): Boolean = preferences.shouldAutoReconnect()

    fun disconnect() {
        handler.post {
            val disconnectedAt = System.currentTimeMillis()
            if (bluetoothGatt != null) preferences.recordDisconnectTime(disconnectedAt)
            automaticReconnectEnabled = false
            preferences.setAutoReconnect(false)
            cancelAutomaticReconnect(resetBackoff = true)
            stopResources("manual disconnect", disconnectPeer = true)
            updateSnapshot {
                it.copy(
                    connectionState = BleConnectionState.Disconnected(appContext.getString(R.string.manual_disconnect)),
                    pairingModeActive = false,
                    onboardingServiceReady = false,
                    gattState = "DISCONNECTED",
                    lastDisconnectTimeMillis = disconnectedAt,
                    ancsDiscovered = false,
                    serviceChangedSubscribed = false,
                    notificationSourceSubscribed = false,
                    dataSourceSubscribed = false,
                    subscriptionReadyTimeMillis = null,
                )
            }
        }
    }

    fun clearSavedPeer() {
        handler.post {
            automaticReconnectEnabled = false
            cancelAutomaticReconnect(resetBackoff = true)
            stopResources("saved peer cleared", disconnectPeer = true)
            preferences.clear()
            targetDevice = null
            updateSnapshot {
                BleDebugSnapshot(
                    connectionState = BleConnectionState.Idle,
                    bondedDevices = it.bondedDevices,
                )
            }
            logger.w("Saved iPhone reference cleared; Android and iOS system bonds are unchanged")
        }
    }

    @SuppressLint("MissingPermission")
    private fun reconnectSavedPeerInternal(isAutomatic: Boolean = false) {
        if (closed) return
        automaticReconnectEnabled = true
        preferences.setAutoReconnect(true)
        if (!isAutomatic) cancelAutomaticReconnect(resetBackoff = true)
        if (!hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
            fail(appContext.getString(R.string.missing_connect))
            return
        }
        val currentAdapter = adapter
        if (currentAdapter == null || !currentAdapter.isEnabled) {
            fail(appContext.getString(R.string.bluetooth_disabled))
            return
        }
        val saved = preferences.load()
        if (saved == null) {
            automaticReconnectEnabled = false
            cancelAutomaticReconnect(resetBackoff = true)
            updateSnapshot { it.copy(lastError = appContext.getString(R.string.no_saved_iphone)) }
            logger.w("Saved-peer reconnect skipped: no saved iPhone")
            return
        }
        val bondedDevice = runCatching {
            currentAdapter.bondedDevices.firstOrNull { it.address == saved.address }
        }.onFailure { logger.e("Cannot resolve saved bonded iPhone", it) }.getOrNull()
        if (bondedDevice == null || safeBondState(bondedDevice) != BluetoothDevice.BOND_BONDED) {
            automaticReconnectEnabled = false
            preferences.setAutoReconnect(false)
            cancelAutomaticReconnect(resetBackoff = true)
            updateSnapshot {
                it.copy(
                    connectionState = BleConnectionState.Disconnected(appContext.getString(R.string.saved_iphone_unpaired)),
                    targetAddress = saved.address,
                    lastError = appContext.getString(R.string.pair_again),
                )
            }
            logger.w("Saved-peer reconnect rejected: exact bonded address is unavailable address=${saved.address}")
            return
        }

        stopResources("saved-peer reconnect restart", disconnectPeer = true)
        logger.startSession(if (isAutomatic) "automatic_saved_peer_reconnect" else "saved_peer_reconnect")
        targetDevice = bondedDevice
        serviceChangedAttempted = false
        ancsSubscriptionStarted = false
        dataSourceSubscriptionStarted = false
        directSavedReconnectInProgress = true
        savedPeerReconnectAdvertising = false
        updateSnapshot {
            it.copy(
                connectionState = BleConnectionState.Connecting,
                pairingModeActive = false,
                onboardingServiceReady = false,
                targetName = bondedDevice.safeName() ?: "iPhone",
                targetAddress = bondedDevice.address,
                targetBondState = BluetoothDevice.BOND_BONDED,
                gattState = "CLIENT_RECONNECTING_TO_SAVED_BOND",
                lastError = null,
            )
        }
        logger.i("Reconnecting only the exact saved bonded iPhone address=${bondedDevice.address}")
        openAncsGattClient(bondedDevice)
    }

    @SuppressLint("MissingPermission")
    private fun startSavedPeerReconnectAdvertisement(device: BluetoothDevice) {
        if (closed || gattServer != null || bluetoothGatt != null) return
        if (!hasPermission(Manifest.permission.BLUETOOTH_ADVERTISE)) {
            fail(appContext.getString(R.string.missing_advertise))
            return
        }
        val currentAdapter = adapter
        if (currentAdapter == null || !currentAdapter.isEnabled) {
            fail(appContext.getString(R.string.bluetooth_disabled))
            return
        }

        targetDevice = device
        directSavedReconnectInProgress = false
        savedPeerReconnectAdvertising = true
        serviceChangedAttempted = false
        ancsSubscriptionStarted = false
        dataSourceSubscriptionStarted = false
        onboardingActivated = false
        updateSnapshot {
            it.copy(
                connectionState = BleConnectionState.StartingPairingMode,
                pairingModeActive = false,
                onboardingServiceReady = false,
                targetName = device.safeName() ?: "iPhone",
                targetAddress = device.address,
                targetBondState = BluetoothDevice.BOND_BONDED,
                gattState = "WAITING_FOR_SAVED_IPHONE_INBOUND_RECONNECT",
                lastError = null,
            )
        }
        logger.i(
            "Direct GATT reconnect failed; advertising ANCS solicitation for exact saved bonded iPhone " +
                "address=${device.address}",
        )
        gattServer = bluetoothManager?.openGattServer(appContext, gattServerCallback)
        val server = gattServer
        if (server == null) {
            fail("openGattServer() returned null during saved-peer reconnect")
            return
        }
        val service = createOnboardingService()
        val accepted = runCatching { server.addService(service) }
            .onFailure { logger.e("Saved-peer reconnect addService threw", it) }
            .getOrDefault(false)
        logger.i("Saved-peer reconnect GATT service registration accepted=$accepted")
        if (!accepted) fail("Android rejected reconnect GATT service registration")
    }

    override fun close() {
        if (closed) return
        closed = true
        handler.post {
            automaticReconnectEnabled = false
            cancelAutomaticReconnect(resetBackoff = true)
            stopResources("manager closed", disconnectPeer = true)
        }
        runCatching { appContext.unregisterReceiver(bondReceiver) }
    }

    @SuppressLint("MissingPermission")
    private fun startPairingModeInternal() {
        if (closed) return
        automaticReconnectEnabled = false
        preferences.setAutoReconnect(false)
        cancelAutomaticReconnect(resetBackoff = true)
        stopResources("pairing mode restart", disconnectPeer = true)
        targetDevice = null
        directSavedReconnectInProgress = false
        savedPeerReconnectAdvertising = false
        logger.startSession("ios_onboarding_pairing")
        updateSnapshot {
            it.copy(
                connectionState = BleConnectionState.StartingPairingMode,
                pairingModeActive = false,
                onboardingServiceReady = false,
                targetName = null,
                targetAddress = null,
                targetBondState = null,
                gattState = "STARTING_SERVER",
                ancsDiscovered = false,
                serviceChangedSubscribed = false,
                notificationSourceSubscribed = false,
                dataSourceSubscribed = false,
                subscriptionReadyTimeMillis = null,
                lastError = null,
            )
        }

        if (!hasPermission(Manifest.permission.BLUETOOTH_CONNECT) ||
            !hasPermission(Manifest.permission.BLUETOOTH_ADVERTISE)
        ) {
            fail(appContext.getString(R.string.missing_bluetooth_permissions))
            return
        }
        val currentAdapter = adapter
        if (currentAdapter == null || !currentAdapter.isEnabled) {
            fail(appContext.getString(R.string.bluetooth_disabled))
            return
        }
        if (!currentAdapter.isMultipleAdvertisementSupported) {
            fail(appContext.getString(R.string.advertising_unsupported))
            return
        }

        serviceChangedAttempted = false
        ancsSubscriptionStarted = false
        dataSourceSubscriptionStarted = false
        onboardingActivated = false
        gattServer = bluetoothManager?.openGattServer(appContext, gattServerCallback)
        val server = gattServer
        if (server == null) {
            fail("openGattServer() returned null")
            return
        }

        val service = createOnboardingService()
        val accepted = runCatching { server.addService(service) }
            .onFailure { logger.e("GATT server addService threw", it) }
            .getOrDefault(false)
        logger.i("GATT server add onboarding service accepted=$accepted service=${service.uuid}")
        if (!accepted) fail("Android rejected WristRelay onboarding service registration")
    }

    @SuppressLint("MissingPermission")
    private fun startAdvertisingAfterServiceRegistration() {
        if (closed || gattServer == null) return
        val advertiser = adapter?.bluetoothLeAdvertiser
        if (advertiser == null) {
            fail("bluetoothLeAdvertiser is unavailable")
            return
        }
        val reconnectAdvertisement = savedPeerReconnectAdvertising
        val advertisingWindowMillis = if (reconnectAdvertisement) {
            SAVED_RECONNECT_ADVERTISING_WINDOW_MILLIS
        } else {
            PAIRING_WINDOW_MILLIS
        }
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(
                if (reconnectAdvertisement) {
                    AdvertiseSettings.ADVERTISE_MODE_LOW_POWER
                } else {
                    AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY
                },
            )
            .setTxPowerLevel(
                if (reconnectAdvertisement) {
                    AdvertiseSettings.ADVERTISE_TX_POWER_LOW
                } else {
                    AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM
                },
            )
            .setConnectable(true)
            .setTimeout(if (reconnectAdvertisement) advertisingWindowMillis.toInt() else 0)
            .build()
        val advertisement = AdvertiseData.Builder()
            .addServiceSolicitationUuid(ParcelUuid(AncsUuids.SERVICE))
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .build()
        val scanResponse = AdvertiseData.Builder()
            .addServiceUuid(ParcelUuid(WristRelayUuids.ONBOARDING_SERVICE))
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .build()

        logger.i(
            "Starting exact onboarding advertisement primaryBytes=${WristRelayUuids.primaryAdvertisementBytes()} " +
                "scanResponseBytes=${WristRelayUuids.scanResponseBytes()} " +
                "purpose=${if (reconnectAdvertisement) "saved_peer_reconnect" else "initial_pairing"} " +
                "windowMillis=$advertisingWindowMillis",
        )
        advertiser.startAdvertising(settings, advertisement, scanResponse, advertiseCallback)
        handler.removeCallbacks(pairingTimeout)
        handler.postDelayed(pairingTimeout, advertisingWindowMillis)
    }

    @SuppressLint("MissingPermission")
    private fun handleInboundConnectionState(device: BluetoothDevice, status: Int, newState: Int) {
        if (gattServer == null) {
            logger.d("Ignoring stale GATT server callback for ${device.address}")
            return
        }
        logger.i(
            "GATT server inbound link status=$status(${connectionStatusName(status)}) " +
                "newState=${profileStateName(newState)} device=${device.safeDescription()}",
        )
        if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
            val existing = targetDevice
            if (existing != null && existing.address != device.address) {
                logger.w("Rejecting second inbound device ${device.address}; active=${existing.address}")
                runCatching { gattServer?.cancelConnection(device) }
                return
            }
            targetDevice = device
            stopAdvertisingOnly("iPhone connected inbound")
            updateSnapshot {
                it.copy(
                    connectionState = BleConnectionState.IPhoneConnected,
                    pairingModeActive = false,
                    targetName = device.safeName() ?: "iPhone",
                    targetAddress = device.address,
                    targetBondState = safeBondState(device),
                    gattState = "INBOUND_CONNECTED_WAITING_FOR_IOS_HANDSHAKE",
                    lastError = null,
                )
            }
            if (savedPeerReconnectAdvertising &&
                preferences.load()?.address == device.address &&
                safeBondState(device) == BluetoothDevice.BOND_BONDED
            ) {
                savedPeerReconnectAdvertising = false
                directSavedReconnectInProgress = false
                onboardingActivated = true
                handler.removeCallbacks(onboardingHandshakeTimeout)
                updateSnapshot { it.copy(gattState = "TRUSTED_SAVED_INBOUND_CONNECTED") }
                logger.i("Trusted exact saved bonded iPhone reconnected inbound; onboarding handshake not repeated")
                requestInboundBond(device)
                return
            }
            handler.removeCallbacks(onboardingHandshakeTimeout)
            handler.postDelayed(onboardingHandshakeTimeout, ONBOARDING_HANDSHAKE_TIMEOUT_MILLIS)
            logger.i("Waiting for validated iOS onboarding handshake before bonding")
            return
        }
        if (newState == BluetoothProfile.STATE_DISCONNECTED) {
            if (device.address == targetDevice?.address && bluetoothGatt == null) {
                updateSnapshot {
                    it.copy(
                        connectionState = BleConnectionState.Disconnected(appContext.getString(R.string.iphone_disconnected)),
                        gattState = "DISCONNECTED",
                        lastDisconnectTimeMillis = System.currentTimeMillis(),
                    )
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestInboundBond(device: BluetoothDevice) {
        when (safeBondState(device)) {
            BluetoothDevice.BOND_BONDED -> {
                handler.removeCallbacks(bondTimeout)
                logger.i("Inbound iPhone is already bonded; attaching ANCS GATT client")
                openAncsGattClient(device)
            }

            BluetoothDevice.BOND_BONDING -> {
                logger.i("Inbound iPhone bonding already in progress")
                updateSnapshot { it.copy(connectionState = BleConnectionState.Bonding) }
                scheduleBondTimeout()
            }

            else -> {
                updateSnapshot { it.copy(connectionState = BleConnectionState.Bonding) }
                scheduleBondTimeout()
                val accepted = runCatching { device.createBond() }
                    .onFailure { logger.e("createBond on inbound LE link threw", it) }
                    .getOrDefault(false)
                logger.i("Requested bond on exact inbound LE device accepted=$accepted address=${device.address}")
                if (!accepted) {
                    handler.postDelayed({
                        if (targetDevice?.address != device.address) return@postDelayed
                        when (safeBondState(device)) {
                            BluetoothDevice.BOND_BONDED -> openAncsGattClient(device)
                            BluetoothDevice.BOND_BONDING -> Unit
                            else -> fail("Android rejected bonding on the inbound iPhone LE link")
                        }
                    }, BOND_START_GRACE_MILLIS)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun handlePairingCommandWrite(
        device: BluetoothDevice,
        requestId: Int,
        characteristic: BluetoothGattCharacteristic,
        preparedWrite: Boolean,
        responseNeeded: Boolean,
        offset: Int,
        value: ByteArray,
    ) {
        val isTarget = device.address == targetDevice?.address
        val validCommand = characteristic.uuid == WristRelayUuids.PAIRING_COMMAND_CHARACTERISTIC &&
            !preparedWrite &&
            offset == 0 &&
            WristRelayUuids.isValidPairingCommand(value)
        val status = when {
            !isTarget -> BluetoothGatt.GATT_FAILURE
            characteristic.uuid != WristRelayUuids.PAIRING_COMMAND_CHARACTERISTIC ->
                BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED
            preparedWrite || offset != 0 -> BluetoothGatt.GATT_INVALID_OFFSET
            !validCommand -> BluetoothGatt.GATT_FAILURE
            else -> BluetoothGatt.GATT_SUCCESS
        }
        if (responseNeeded) {
            val accepted = gattServer?.sendResponse(device, requestId, status, offset, null)
            logger.i("Onboarding pairing command response status=$status accepted=$accepted")
        }
        if (!validCommand || !isTarget) {
            logger.w(
                "Rejected onboarding pairing command device=${device.address} " +
                    "characteristic=${characteristic.uuid} prepared=$preparedWrite offset=$offset bytes=${value.size}",
            )
            return
        }
        if (onboardingActivated) {
            logger.d("Duplicate valid onboarding pairing command ignored")
            return
        }
        onboardingActivated = true
        automaticReconnectEnabled = true
        cancelAutomaticReconnect(resetBackoff = true)
        preferences.save(device.address)
        handler.removeCallbacks(onboardingHandshakeTimeout)
        logger.i("Validated iOS onboarding handshake received; starting bond on exact inbound peer")
        requestInboundBond(device)
    }

    private fun handleBondStateChanged(device: BluetoothDevice, intent: Intent) {
        val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
        val previous = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.ERROR)
        val lossReason = intent.getIntExtra(EXTRA_BOND_LOSS_REASON, BluetoothDevice.ERROR)
        logger.i(
            "LE bond state ${bondStateName(previous)} -> ${bondStateName(state)} " +
                "address=${device.address} bondLossReason=$lossReason",
        )
        updateSnapshot { it.copy(targetBondState = state) }
        when (state) {
            BluetoothDevice.BOND_BONDING -> updateSnapshot {
                it.copy(connectionState = BleConnectionState.Bonding, lastError = null)
            }

            BluetoothDevice.BOND_BONDED -> {
                handler.removeCallbacks(bondTimeout)
                refreshBondedDevices()
                openAncsGattClient(device)
            }

            BluetoothDevice.BOND_NONE -> if (previous == BluetoothDevice.BOND_BONDING) {
                handler.removeCallbacks(bondTimeout)
                fail("iPhone LE pairing failed: bondLossReason=$lossReason")
            }
        }
    }

    private fun scheduleBondTimeout() {
        handler.removeCallbacks(bondTimeout)
        handler.postDelayed(bondTimeout, BOND_TIMEOUT_MILLIS)
    }

    @SuppressLint("MissingPermission")
    private fun openAncsGattClient(device: BluetoothDevice) {
        if (closed || targetDevice?.address != device.address) return
        if (bluetoothGatt != null) {
            logger.d("ANCS GATT client already exists; duplicate open ignored")
            return
        }
        updateSnapshot {
            it.copy(
                connectionState = BleConnectionState.Connecting,
                gattState = "CLIENT_CONNECTING_ON_INBOUND_ACL",
                lastError = null,
            )
        }
        logger.i("Attaching GATT client to bonded inbound LE peer address=${device.address}")
        bluetoothGatt = runCatching {
            device.connectGatt(appContext, false, gattClientCallback, BluetoothDevice.TRANSPORT_LE)
        }.onFailure { logger.e("connectGatt on inbound peer threw", it) }.getOrNull()
        if (bluetoothGatt == null) {
            fail("connectGatt() returned null for inbound iPhone")
        } else {
            handler.removeCallbacks(gattConnectTimeout)
            handler.postDelayed(gattConnectTimeout, GATT_CONNECT_TIMEOUT_MILLIS)
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleGattClientConnectionState(gatt: BluetoothGatt, status: Int, newState: Int) {
        if (gatt !== bluetoothGatt) {
            logger.w("Closing stale GATT client callback status=$status newState=$newState")
            runCatching { gatt.close() }
            return
        }
        handler.removeCallbacks(gattConnectTimeout)
        logger.i(
            "ANCS GATT client state status=$status(${connectionStatusName(status)}) " +
                "newState=${profileStateName(newState)}",
        )
        if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
            directSavedReconnectInProgress = false
            if (preferences.load()?.address == targetDevice?.address) automaticReconnectEnabled = true
            pendingPreExistingCutoffMillis = preferences.consumeDisconnectTime()
            sessionPreExistingCutoffMillis = null
            sessionObservedNotificationUids.clear()
            healthCheckInProgress = false
            serviceDiscoveryInProgress = false
            cancelAutomaticReconnect(resetBackoff = false)
            updateSnapshot {
                it.copy(
                    connectionState = BleConnectionState.DiscoveringServices,
                    gattState = "CLIENT_CONNECTED",
                    lastError = null,
                )
            }
            operationQueue = GattOperationQueue(gatt, logger, this)
            logger.i(
                "New GATT connection will start a fresh ANCS session " +
                    "preExistingCutoffMillis=${pendingPreExistingCutoffMillis ?: "none"}",
            )
            requestServiceDiscovery("GATT connected")
            return
        }
        if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
            val reason = "status=$status(${connectionStatusName(status)}) state=${profileStateName(newState)}"
            val savedReconnectDevice = targetDevice.takeIf { directSavedReconnectInProgress }
            directSavedReconnectInProgress = false
            val disconnectedAt = System.currentTimeMillis()
            preferences.recordDisconnectTime(pendingPreExistingCutoffMillis ?: disconnectedAt)
            resetReconnectBackoffIfStable("GATT disconnected")
            closeGattClient(reason)
            updateSnapshot {
                it.copy(
                    connectionState = BleConnectionState.Disconnected(reason),
                    gattState = "DISCONNECTED",
                    lastError = if (status == BluetoothGatt.GATT_SUCCESS) it.lastError else reason,
                    lastDisconnectTimeMillis = disconnectedAt,
                    ancsDiscovered = false,
                    serviceChangedSubscribed = false,
                    notificationSourceSubscribed = false,
                    dataSourceSubscribed = false,
                    subscriptionReadyTimeMillis = null,
                )
            }
            if (automaticReconnectEnabled) {
                savedReconnectDevice?.let(::startSavedPeerReconnectAdvertisement)
                scheduleAutomaticReconnect(
                    reason = reason,
                    minimumDelayMillis = if (savedReconnectDevice == null) {
                        0L
                    } else {
                        SAVED_RECONNECT_ADVERTISING_MIN_MILLIS
                    },
                )
            }
        }
    }

    private fun requestServiceDiscovery(reason: String) {
        if (serviceDiscoveryInProgress) {
            logger.i("Service discovery request coalesced reason=$reason")
            return
        }
        val queue = operationQueue
        if (bluetoothGatt == null || queue == null) {
            fail("Service discovery requested without an active GATT client: $reason")
            return
        }
        serviceDiscoveryInProgress = true
        logger.i("Service discovery requested reason=$reason")
        queue.enqueue(GattOperation.DiscoverServices)
    }

    private fun handleServicesDiscovered() {
        val gatt = bluetoothGatt ?: return
        val services = gatt.services.orEmpty()
        logger.i("iPhone GATT service inventory: ${services.joinToString { it.uuid.toString() }}")
        val hasAncs = gatt.getService(AncsUuids.SERVICE) != null
        updateSnapshot { it.copy(ancsDiscovered = hasAncs) }
        if (!serviceChangedAttempted) {
            subscribeServiceChanged(gatt)
        } else {
            continueAfterServiceChangedSetup()
        }
    }

    private fun subscribeServiceChanged(gatt: BluetoothGatt) {
        serviceChangedAttempted = true
        val characteristic = gatt.getService(GENERIC_ATTRIBUTE_SERVICE)
            ?.getCharacteristic(SERVICE_CHANGED_CHARACTERISTIC)
        val cccd = characteristic?.getDescriptor(AncsUuids.CLIENT_CHARACTERISTIC_CONFIGURATION)
        if (characteristic == null || cccd == null) {
            logger.w("iPhone GATT Service Changed characteristic/CCCD not available; continuing with current inventory")
            continueAfterServiceChangedSetup()
            return
        }
        logger.i("Subscribing to iPhone GATT Service Changed before ANCS")
        operationQueue?.enqueue(
            listOf(
                GattOperation.EnableNotification(characteristic, true),
                GattOperation.WriteDescriptor(
                    cccd,
                    BluetoothGattDescriptor.ENABLE_INDICATION_VALUE.clone(),
                ),
            ),
        )
    }

    private fun continueAfterServiceChangedSetup() {
        val gatt = bluetoothGatt ?: return
        if (gatt.getService(AncsUuids.SERVICE) == null) {
            logger.w("ANCS is not currently published; waiting for Service Changed")
            updateSnapshot {
                it.copy(
                    connectionState = BleConnectionState.WaitingForAncs,
                    ancsDiscovered = false,
                    lastError = null,
                )
            }
            return
        }
        subscribeNotificationSource()
    }

    private fun subscribeNotificationSource() {
        if (ancsSubscriptionStarted) return
        val gatt = bluetoothGatt ?: return
        val service = gatt.getService(AncsUuids.SERVICE) ?: return
        val characteristic = service.getCharacteristic(AncsUuids.NOTIFICATION_SOURCE)
        val cccd = characteristic?.getDescriptor(AncsUuids.CLIENT_CHARACTERISTIC_CONFIGURATION)
        if (characteristic == null || cccd == null) {
            fail("ANCS Notification Source or CCCD is missing")
            return
        }
        ancsSubscriptionStarted = true
        updateSnapshot {
            it.copy(
                connectionState = BleConnectionState.Subscribing,
                ancsDiscovered = true,
                lastError = null,
            )
        }
        logger.i("ANCS discovered on bonded link; subscribing Notification Source")
        operationQueue?.enqueue(
            listOf(
                GattOperation.EnableNotification(characteristic, true),
                GattOperation.WriteDescriptor(
                    cccd,
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE.clone(),
                    timeoutMillis = ANCS_DESCRIPTOR_TIMEOUT_MILLIS,
                ),
            ),
        )
    }

    private fun subscribeDataSourceIfPresent() {
        if (dataSourceSubscriptionStarted) return
        val gatt = bluetoothGatt ?: return
        val characteristic = gatt.getService(AncsUuids.SERVICE)
            ?.getCharacteristic(AncsUuids.DATA_SOURCE)
        val cccd = characteristic?.getDescriptor(AncsUuids.CLIENT_CHARACTERISTIC_CONFIGURATION)
        if (characteristic == null || cccd == null) {
            fail("ANCS Data Source or CCCD is missing; notification details cannot be relayed")
            return
        }
        dataSourceSubscriptionStarted = true
        logger.i("Subscribing to ANCS Data Source")
        operationQueue?.enqueue(
            listOf(
                GattOperation.EnableNotification(characteristic, true),
                GattOperation.WriteDescriptor(
                    cccd,
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE.clone(),
                    timeoutMillis = ANCS_DESCRIPTOR_TIMEOUT_MILLIS,
                ),
            ),
        )
    }

    private fun handleCharacteristicValue(characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        handler.post {
            when (characteristic.uuid) {
                AncsUuids.NOTIFICATION_SOURCE -> {
                    val hex = value.toHexString()
                    logger.i("ANCS Notification Source raw[$hex] length=${value.size}")
                    AncsNotificationEventParser.parse(value)
                        .onSuccess { event ->
                            updateSnapshot {
                                it.copy(
                                    lastNotificationUid = event.notificationUid,
                                    lastRawEventHex = hex,
                                    lastAncsEventTimeMillis = System.currentTimeMillis(),
                                    lastError = null,
                                )
                            }
                            logger.i(
                                "ANCS event eventId=${event.eventId} flags=0x${event.eventFlags.toString(16)} " +
                                    "category=${event.categoryId} count=${event.categoryCount} uid=${event.notificationUid}",
                            )
                            handleNotificationSourceEvent(event)
                        }
                        .onFailure { logger.e("Malformed ANCS Notification Source packet raw=$hex", it) }
                }

                AncsUuids.DATA_SOURCE -> handleDataSourceChunk(value)

                SERVICE_CHANGED_CHARACTERISTIC -> logger.i(
                    "GATT Service Changed value[${value.toHexString()}]",
                )
            }
        }
    }

    override fun onOperationSucceeded(operation: GattOperation) {
        when (operation) {
            GattOperation.DiscoverServices -> {
                serviceDiscoveryInProgress = false
                handleServicesDiscovered()
            }
            is GattOperation.WriteDescriptor -> {
                val characteristicUuid = operation.descriptor.characteristic.uuid
                if (healthCheckInProgress && characteristicUuid == AncsUuids.DATA_SOURCE) {
                    completeAncsHealthCheck()
                    return
                }
                if (healthCheckInProgress && characteristicUuid == AncsUuids.NOTIFICATION_SOURCE) {
                    return
                }
                when (characteristicUuid) {
                    SERVICE_CHANGED_CHARACTERISTIC -> {
                        logger.i("iPhone GATT Service Changed subscribed")
                        updateSnapshot { it.copy(serviceChangedSubscribed = true) }
                        continueAfterServiceChangedSetup()
                    }

                    AncsUuids.NOTIFICATION_SOURCE -> {
                        ancsSessionNumber += 1
                        sessionPreExistingCutoffMillis = pendingPreExistingCutoffMillis
                        pendingPreExistingCutoffMillis = null
                        sessionObservedNotificationUids.clear()
                        val clearedRelayNotifications = notificationPublisher.clearRelayedNotifications()
                        val sessionStartedAt = System.currentTimeMillis()
                        logger.i("ANCS Notification Source subscribed successfully")
                        logger.i(
                            "ANCS session started number=$ancsSessionNumber " +
                                "preExistingCutoffMillis=${sessionPreExistingCutoffMillis ?: "none"} " +
                                "clearedExpiredRelayNotifications=$clearedRelayNotifications",
                        )
                        updateSnapshot {
                            it.copy(
                                connectionState = BleConnectionState.Subscribing,
                                notificationSourceSubscribed = true,
                                dataSourceSubscribed = false,
                                ancsSessionNumber = ancsSessionNumber,
                                ancsSessionStartTimeMillis = sessionStartedAt,
                                subscriptionReadyTimeMillis = null,
                                lastHealthCheckTimeMillis = null,
                                lastHealthCheckTrigger = null,
                                lastError = null,
                            )
                        }
                        subscribeDataSourceIfPresent()
                    }

                    AncsUuids.DATA_SOURCE -> {
                        logger.i("ANCS Data Source subscribed successfully")
                        val readyAt = System.currentTimeMillis()
                        updateSnapshot {
                            it.copy(
                                connectionState = BleConnectionState.Subscribed,
                                dataSourceSubscribed = true,
                                subscriptionReadyTimeMillis = readyAt,
                                lastError = null,
                            )
                        }
                        scheduleAncsHealthCheck()
                        scheduleReconnectBackoffReset()
                        startNextDetailRequestIfIdle()
                    }

                    else -> Unit
                }
            }

            is GattOperation.ReadDescriptor -> {
                if (healthCheckInProgress &&
                    operation.descriptor.characteristic.uuid == AncsUuids.DATA_SOURCE
                ) {
                    completeAncsHealthCheck()
                }
            }

            is GattOperation.WriteCharacteristic -> {
                if (operation.characteristic.uuid == AncsUuids.CONTROL_POINT && activeDetailRequest != null) {
                    activeDetailWriteAcknowledged = true
                    val earlyResult = terminalDataResultBeforeWriteAck
                    if (earlyResult != null) {
                        terminalDataResultBeforeWriteAck = null
                        finishDataSourceResult(earlyResult)
                    } else {
                        handler.removeCallbacks(detailResponseTimeout)
                        handler.postDelayed(detailResponseTimeout, ANCS_DATA_RESPONSE_TIMEOUT_MILLIS)
                    }
                }
            }

            else -> Unit
        }
    }

    override fun onOperationFailed(operation: GattOperation, status: Int?, reason: String) {
        if (operation == GattOperation.DiscoverServices) serviceDiscoveryInProgress = false
        if (operation is GattOperation.WriteCharacteristic &&
            operation.characteristic.uuid == AncsUuids.CONTROL_POINT
        ) {
            val request = activeDetailRequest
            logger.e(
                "ANCS attribute request write failed uid=${request?.event?.notificationUid} " +
                    "reason=$reason status=$status",
            )
            handler.removeCallbacks(detailResponseTimeout)
            val earlyResult = terminalDataResultBeforeWriteAck
            if (earlyResult is AncsAssemblyResult.Complete) {
                terminalDataResultBeforeWriteAck = null
                finishDataSourceResult(earlyResult)
                return
            }
            if (request != null) {
                handleActiveDetailFailure(
                    request = request,
                    reason = "Control Point write failed: $reason status=$status",
                )
            }
            return
        }
        val characteristicUuid = when (operation) {
            is GattOperation.WriteDescriptor -> operation.descriptor.characteristic.uuid
            is GattOperation.ReadDescriptor -> operation.descriptor.characteristic.uuid
            else -> null
        }
        when (characteristicUuid) {
            SERVICE_CHANGED_CHARACTERISTIC -> {
                logger.w("Service Changed subscription failed; continuing current ANCS inventory: $reason status=$status")
                continueAfterServiceChangedSetup()
            }

            AncsUuids.DATA_SOURCE -> fail(
                "ANCS Data Source is not healthy: $reason" +
                    status?.let { " status=$it(${gattStatusName(it)})" }.orEmpty(),
            )

            else -> fail(
                "${operation.description} failed: $reason" +
                    status?.let { " status=$it(${gattStatusName(it)})" }.orEmpty(),
            )
        }
    }

    private fun handleNotificationSourceEvent(event: AncsNotificationEvent) {
        when (event.eventId) {
            AncsNotificationEvent.EVENT_REMOVED -> {
                suppressedNotificationUids += event.notificationUid
                detailRetryCounts.remove(event.notificationUid)
                pendingDetailRequests.removeAll { it.event.notificationUid == event.notificationUid }
                notificationPublisher.cancel(event.notificationUid)
                updatePendingDetailCount()
                logger.i("Removed relayed watch notification uid=${event.notificationUid}")
            }

            AncsNotificationEvent.EVENT_ADDED,
            AncsNotificationEvent.EVENT_MODIFIED,
            -> {
                val alreadyObservedInSession = !sessionObservedNotificationUids.add(event.notificationUid)
                if (event.isPreExisting && alreadyObservedInSession) {
                    logger.i(
                        "Skipping duplicate pre-existing notification inside ANCS session " +
                            "number=$ancsSessionNumber uid=${event.notificationUid}",
                    )
                    return
                }
                val cutoff = sessionPreExistingCutoffMillis
                if (event.isPreExisting && cutoff == null) {
                    logger.i(
                        "Skipping pre-existing notification without a reliable disconnect boundary " +
                            "session=$ancsSessionNumber uid=${event.notificationUid}",
                    )
                    return
                }
                if (event.isPreExisting) {
                    logger.i(
                        "Fetching pre-existing notification date before deciding relay " +
                            "session=$ancsSessionNumber uid=${event.notificationUid} cutoffMillis=$cutoff",
                    )
                }
                suppressedNotificationUids -= event.notificationUid
                detailRetryCounts.remove(event.notificationUid)
                pendingDetailRequests.removeAll { it.event.notificationUid == event.notificationUid }
                pendingDetailRequests.addLast(
                    PendingAncsNotification(
                        event = event,
                        preExistingCutoffMillis = cutoff.takeIf { event.isPreExisting },
                    ),
                )
                updatePendingDetailCount()
                startNextDetailRequestIfIdle()
            }

            else -> logger.w("Ignoring unknown ANCS eventId=${event.eventId} uid=${event.notificationUid}")
        }
    }

    private fun startNextDetailRequestIfIdle() {
        if (activeDetailRequest != null || pendingDetailRequests.isEmpty()) return
        if (!mutableSnapshot.value.dataSourceSubscribed) return
        val controlPoint = bluetoothGatt
            ?.getService(AncsUuids.SERVICE)
            ?.getCharacteristic(AncsUuids.CONTROL_POINT)
        if (controlPoint == null) {
            val pending = pendingDetailRequests.toList()
            pendingDetailRequests.clear()
            pending.forEach { request ->
                if (!request.event.isPreExisting) {
                    notificationPublisher.publishFallback(
                        request.event.notificationUid,
                        request.event.categoryId,
                    )
                }
            }
            updatePendingDetailCount()
            fail("ANCS Control Point is unavailable; published fallback notifications")
            return
        }

        val pending = pendingDetailRequests.removeFirst()
        val event = pending.event
        activeDetailRequest = pending
        activeDetailWriteAcknowledged = false
        terminalDataResultBeforeWriteAck = null
        dataSourceAssembler.begin(event.notificationUid)
        updatePendingDetailCount()
        val request = AncsControlPointCodec.getNotificationAttributesRequest(event.notificationUid)
        logger.i(
            "Requesting ANCS attributes uid=${event.notificationUid} bytes=${request.size} " +
                "remaining=${pendingDetailRequests.size}",
        )
        operationQueue?.enqueue(
            GattOperation.WriteCharacteristic(
                characteristic = controlPoint,
                value = request,
                writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
            ),
        )
    }

    private fun handleDataSourceChunk(value: ByteArray) {
        logger.d("ANCS Data Source chunk length=${value.size}")
        when (val result = dataSourceAssembler.append(value)) {
            AncsAssemblyResult.Incomplete -> Unit
            is AncsAssemblyResult.Invalid,
            is AncsAssemblyResult.Complete,
            -> {
                if (activeDetailWriteAcknowledged) {
                    finishDataSourceResult(result)
                } else {
                    terminalDataResultBeforeWriteAck = result
                    logger.d("ANCS Data Source completed before Control Point write callback; deferring next request")
                }
            }
        }
    }

    private fun finishDataSourceResult(result: AncsAssemblyResult) {
        handler.removeCallbacks(detailResponseTimeout)
        val activeRequest = activeDetailRequest
        if (result is AncsAssemblyResult.Invalid && activeRequest != null) {
            handleActiveDetailFailure(
                request = activeRequest,
                reason = "Invalid ANCS Data Source response: ${result.reason}",
            )
            return
        }
        val activeUid = activeRequest?.event?.notificationUid
        activeDetailRequest = null
        activeDetailWriteAcknowledged = false
        terminalDataResultBeforeWriteAck = null

        when (result) {
            AncsAssemblyResult.Incomplete -> error("Incomplete ANCS result cannot finish a request")
            is AncsAssemblyResult.Invalid -> Unit
            is AncsAssemblyResult.Complete -> {
                val details = result.details
                if (activeUid != details.notificationUid) {
                    activeRequest?.let {
                        handleActiveDetailFailure(
                            request = it,
                            reason = "ANCS detail UID mismatch response=${details.notificationUid}",
                        )
                    }
                    return
                } else if (suppressedNotificationUids.remove(details.notificationUid)) {
                    detailRetryCounts.remove(details.notificationUid)
                    logger.i("Not publishing removed iPhone notification uid=${details.notificationUid}")
                } else {
                    detailRetryCounts.remove(details.notificationUid)
                    val preExistingDecision = activeRequest
                        ?.takeIf { it.event.isPreExisting }
                        ?.let {
                            PreExistingNotificationPolicy.evaluate(
                                notificationDate = details.date,
                                disconnectedAtMillis = it.preExistingCutoffMillis,
                                nowMillis = System.currentTimeMillis(),
                            )
                        }
                    if (preExistingDecision != null && !preExistingDecision.shouldRelay) {
                        logger.i(
                            "Skipped pre-existing notification after date validation " +
                                "session=$ancsSessionNumber uid=${details.notificationUid} " +
                                "date=${details.date ?: "missing"} reason=${preExistingDecision.reason}",
                        )
                        updatePendingDetailCount()
                        startNextDetailRequestIfIdle()
                        return
                    }
                    if (preExistingDecision?.shouldRelay == true) {
                        logger.i(
                            "Relaying notification from a verified short offline gap " +
                                "session=$ancsSessionNumber uid=${details.notificationUid} " +
                                "date=${details.date} reason=${preExistingDecision.reason}",
                        )
                    }
                    val postedAt = System.currentTimeMillis()
                    val posted = notificationPublisher.publish(details)
                    val title = details.title?.takeIf(String::isNotBlank)
                        ?: details.appIdentifier
                        ?: appContext.getString(R.string.iphone_notification)
                    updateSnapshot {
                        it.copy(
                            lastNotificationUid = details.notificationUid,
                            lastNotificationTitle = title,
                            lastNotificationPostedTimeMillis = if (posted) {
                                postedAt
                            } else {
                                it.lastNotificationPostedTimeMillis
                            },
                            lastError = if (posted) null else appContext.getString(R.string.notification_post_failed),
                        )
                    }
                    logger.i(
                        "ANCS details complete uid=${details.notificationUid} app=${details.appIdentifier} " +
                            "messageBytes=${details.message?.toByteArray()?.size ?: 0} " +
                            "watchNotificationPosted=$posted",
                    )
                }
            }
        }
        updatePendingDetailCount()
        startNextDetailRequestIfIdle()
    }

    private fun handleActiveDetailFailure(request: PendingAncsNotification, reason: String) {
        val event = request.event
        handler.removeCallbacks(detailResponseTimeout)
        activeDetailRequest = null
        activeDetailWriteAcknowledged = false
        terminalDataResultBeforeWriteAck = null
        dataSourceAssembler.reset()

        if (suppressedNotificationUids.contains(event.notificationUid)) {
            detailRetryCounts.remove(event.notificationUid)
            logger.i("Dropping failed detail request for removed notification uid=${event.notificationUid}")
            updatePendingDetailCount()
            startNextDetailRequestIfIdle()
            return
        }

        val retriesUsed = detailRetryCounts[event.notificationUid] ?: 0
        if (retriesUsed < MAX_DETAIL_RETRY_ATTEMPTS) {
            val nextRetry = retriesUsed + 1
            detailRetryCounts[event.notificationUid] = nextRetry
            pendingDetailRequests.removeAll { it.event.notificationUid == event.notificationUid }
            pendingDetailRequests.addFirst(request)
            logger.w(
                "$reason uid=${event.notificationUid}; retry=$nextRetry/$MAX_DETAIL_RETRY_ATTEMPTS",
            )
            updatePendingDetailCount()
            handler.postDelayed(
                { startNextDetailRequestIfIdle() },
                DETAIL_RETRY_DELAY_MILLIS,
            )
            return
        }

        detailRetryCounts.remove(event.notificationUid)
        val fallbackPosted = if (event.isPreExisting) {
            false
        } else {
            notificationPublisher.publishFallback(event.notificationUid, event.categoryId)
        }
        logger.e(
            "$reason uid=${event.notificationUid}; retries exhausted, " +
                "preExisting=${event.isPreExisting} fallbackPosted=$fallbackPosted and ANCS link will be rebuilt",
        )
        fail("ANCS notification details became unresponsive; rebuilding the connection")
    }

    private fun updatePendingDetailCount() {
        updateSnapshot {
            it.copy(pendingDetailRequests = pendingDetailRequests.size + if (activeDetailRequest == null) 0 else 1)
        }
    }

    private fun resetDetailPipeline(reason: String) {
        handler.removeCallbacks(detailResponseTimeout)
        val dropped = pendingDetailRequests.size + if (activeDetailRequest == null) 0 else 1
        pendingDetailRequests.clear()
        suppressedNotificationUids.clear()
        detailRetryCounts.clear()
        activeDetailRequest = null
        activeDetailWriteAcknowledged = false
        terminalDataResultBeforeWriteAck = null
        dataSourceAssembler.reset()
        updatePendingDetailCount()
        if (dropped > 0) logger.w("ANCS detail pipeline reset reason=$reason dropped=$dropped")
    }

    @SuppressLint("MissingPermission")
    private fun handleIdentityRead(
        device: BluetoothDevice,
        requestId: Int,
        offset: Int,
        characteristic: BluetoothGattCharacteristic,
    ) {
        if (characteristic.uuid != WristRelayUuids.IDENTITY_CHARACTERISTIC) {
            gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED, offset, null)
            return
        }
        val value = WristRelayUuids.IDENTITY_VALUE.toByteArray(StandardCharsets.UTF_8)
        if (offset !in 0..value.size) {
            gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null)
            return
        }
        val response = value.copyOfRange(offset, value.size)
        val sent = gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, response)
        logger.i("Onboarding identity read offset=$offset bytes=${response.size} responseAccepted=$sent")
    }

    @Suppress("DEPRECATION")
    private fun createOnboardingService(): BluetoothGattService {
        val service = BluetoothGattService(
            WristRelayUuids.ONBOARDING_SERVICE,
            BluetoothGattService.SERVICE_TYPE_PRIMARY,
        )
        val identity = BluetoothGattCharacteristic(
            WristRelayUuids.IDENTITY_CHARACTERISTIC,
            BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ,
        )
        check(service.addCharacteristic(identity)) { "Unable to add onboarding identity characteristic" }
        val pairingCommand = BluetoothGattCharacteristic(
            WristRelayUuids.PAIRING_COMMAND_CHARACTERISTIC,
            BluetoothGattCharacteristic.PROPERTY_WRITE,
            BluetoothGattCharacteristic.PERMISSION_WRITE,
        )
        check(service.addCharacteristic(pairingCommand)) { "Unable to add onboarding pairing command characteristic" }
        return service
    }

    @SuppressLint("MissingPermission")
    private fun stopAdvertisingOnly(reason: String) {
        handler.removeCallbacks(pairingTimeout)
        if (hasPermission(Manifest.permission.BLUETOOTH_ADVERTISE)) {
            runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertising(advertiseCallback) }
                .onFailure { logger.w("Stopping advertising failed: ${it.javaClass.simpleName}") }
        }
        if (advertising) logger.i("WristRelay advertising stopped reason=$reason")
        advertising = false
        updateSnapshot { it.copy(pairingModeActive = false) }
    }

    @SuppressLint("MissingPermission")
    private fun stopResources(reason: String, disconnectPeer: Boolean) {
        stopAdvertisingOnly(reason)
        handler.removeCallbacks(onboardingHandshakeTimeout)
        handler.removeCallbacks(bondTimeout)
        cancelAncsHealthCheck()
        closeGattClient(reason)
        val server = gattServer
        gattServer = null
        if (server != null) {
            if (disconnectPeer) {
                targetDevice?.let { device -> runCatching { server.cancelConnection(device) } }
            }
            runCatching { server.clearServices() }
            runCatching { server.close() }
            logger.i("GATT server closed reason=$reason")
        }
        serviceChangedAttempted = false
        ancsSubscriptionStarted = false
        dataSourceSubscriptionStarted = false
        onboardingActivated = false
        directSavedReconnectInProgress = false
        savedPeerReconnectAdvertising = false
    }

    @SuppressLint("MissingPermission")
    private fun closeGattClient(reason: String) {
        handler.removeCallbacks(gattConnectTimeout)
        cancelAncsHealthCheck()
        cancelReconnectBackoffReset()
        serviceDiscoveryInProgress = false
        resetDetailPipeline(reason)
        operationQueue?.clear(reason)
        operationQueue = null
        sessionObservedNotificationUids.clear()
        sessionPreExistingCutoffMillis = null
        val oldGatt = bluetoothGatt
        bluetoothGatt = null
        if (oldGatt != null) {
            runCatching { oldGatt.disconnect() }
            runCatching { oldGatt.close() }
            logger.i("ANCS GATT client closed reason=$reason")
        }
    }

    private fun scheduleAncsHealthCheck() {
        handler.removeCallbacks(ancsHealthCheckRunnable)
        handler.postDelayed(ancsHealthCheckRunnable, ANCS_HEALTH_CHECK_INTERVAL_MILLIS)
        val now = System.currentTimeMillis()
        val nextAwakeCheck = now + ANCS_HEALTH_CHECK_INTERVAL_MILLIS
        val nextIdleWatchdog = AncsHealthCheckScheduler.schedule(appContext)
        updateSnapshot {
            it.copy(
                nextHealthCheckTimeMillis = nextAwakeCheck,
                nextIdleWatchdogTimeMillis = nextIdleWatchdog,
            )
        }
        logger.d(
            "ANCS health checks scheduled awakeTimeMillis=$nextAwakeCheck " +
                "idleWatchdogTimeMillis=$nextIdleWatchdog",
        )
    }

    private fun cancelAncsHealthCheck() {
        handler.removeCallbacks(ancsHealthCheckRunnable)
        AncsHealthCheckScheduler.cancel(appContext)
        healthCheckInProgress = false
        updateSnapshot {
            it.copy(
                nextHealthCheckTimeMillis = null,
                nextIdleWatchdogTimeMillis = null,
            )
        }
    }

    private fun runAncsHealthCheck(trigger: String) {
        if (closed ||
            mutableSnapshot.value.connectionState !is BleConnectionState.Subscribed ||
            !mutableSnapshot.value.notificationSourceSubscribed ||
            !mutableSnapshot.value.dataSourceSubscribed
        ) {
            logger.i(
                "ANCS health check skipped trigger=$trigger " +
                    "state=${mutableSnapshot.value.connectionState::class.simpleName}",
            )
            return
        }
        if (healthCheckInProgress) {
            logger.w("ANCS health check skipped trigger=$trigger because the previous check is still pending")
            scheduleAncsHealthCheck()
            return
        }
        val service = bluetoothGatt?.getService(AncsUuids.SERVICE)
        val serviceNotificationSource = service?.getCharacteristic(AncsUuids.NOTIFICATION_SOURCE)
        val serviceDataSource = service?.getCharacteristic(AncsUuids.DATA_SOURCE)
        val notificationCccd = serviceNotificationSource
            ?.getDescriptor(AncsUuids.CLIENT_CHARACTERISTIC_CONFIGURATION)
        val dataCccd = serviceDataSource
            ?.getDescriptor(AncsUuids.CLIENT_CHARACTERISTIC_CONFIGURATION)
        if (serviceNotificationSource == null || serviceDataSource == null ||
            notificationCccd == null || dataCccd == null
        ) {
            fail("ANCS health check could not resolve Notification/Data Source CCCDs")
            return
        }

        healthCheckInProgress = true
        logger.i("ANCS subscription health check started trigger=$trigger")
        updateSnapshot {
            it.copy(
                lastHealthCheckTrigger = trigger,
                nextHealthCheckTimeMillis = null,
            )
        }
        operationQueue?.enqueue(
            listOf(
                GattOperation.ReadDescriptor(
                    descriptor = notificationCccd,
                    valueIsHealthy = AncsSubscriptionHealth::isNotificationCccdEnabled,
                ),
                GattOperation.ReadDescriptor(
                    descriptor = dataCccd,
                    valueIsHealthy = AncsSubscriptionHealth::isNotificationCccdEnabled,
                ),
            ),
        ) ?: fail("ANCS health check found no active GATT operation queue")
        scheduleAncsHealthCheck()
    }

    private fun completeAncsHealthCheck() {
        healthCheckInProgress = false
        val now = System.currentTimeMillis()
        logger.i("ANCS subscription health check passed without redundant CCCD writes")
        updateSnapshot {
            it.copy(
                lastHealthCheckTimeMillis = now,
                healthCheckCount = it.healthCheckCount + 1,
                lastError = null,
            )
        }
    }

    private fun scheduleReconnectBackoffReset() {
        handler.removeCallbacks(reconnectBackoffResetRunnable)
        stableSessionNumber = ancsSessionNumber
        subscriptionReadyElapsedRealtime = SystemClock.elapsedRealtime()
        handler.postDelayed(reconnectBackoffResetRunnable, ReconnectStabilityPolicy.REQUIRED_STABILITY_MILLIS)
        logger.d(
            "Reconnect backoff reset deferred until ANCS remains stable " +
                "session=$ancsSessionNumber " +
                "stabilityMillis=${ReconnectStabilityPolicy.REQUIRED_STABILITY_MILLIS}",
        )
    }

    private fun resetReconnectBackoffIfStable(trigger: String): Boolean {
        val expectedSession = stableSessionNumber
        val readyElapsed = subscriptionReadyElapsedRealtime
        val stableForMillis = readyElapsed?.let { SystemClock.elapsedRealtime() - it }
        val shouldReset = ReconnectStabilityPolicy.shouldResetBackoff(
            expectedSession = expectedSession,
            currentSession = ancsSessionNumber,
            stableForMillis = stableForMillis,
            subscribed = mutableSnapshot.value.connectionState is BleConnectionState.Subscribed,
        )
        if (shouldReset) {
            reconnectBackoff.reset()
            logger.i(
                "ANCS session remained stable; reconnect backoff reset " +
                    "trigger=$trigger session=$expectedSession stableForMillis=$stableForMillis",
            )
        } else {
            logger.d(
                "Reconnect backoff preserved for unstable ANCS session " +
                    "trigger=$trigger expectedSession=$expectedSession currentSession=$ancsSessionNumber " +
                    "stableForMillis=${stableForMillis ?: "none"}",
            )
        }
        return shouldReset
    }

    private fun cancelReconnectBackoffReset() {
        handler.removeCallbacks(reconnectBackoffResetRunnable)
        stableSessionNumber = null
        subscriptionReadyElapsedRealtime = null
    }

    private fun scheduleAutomaticReconnect(
        reason: String,
        forceImmediate: Boolean = false,
        minimumDelayMillis: Long = 0L,
    ) {
        if (closed || !automaticReconnectEnabled || preferences.load() == null) return
        if (!hasPermission(Manifest.permission.BLUETOOTH_CONNECT) ||
            !hasPermission(Manifest.permission.BLUETOOTH_ADVERTISE)
        ) {
            automaticReconnectEnabled = false
            logger.e("Automatic reconnect disabled because Bluetooth permissions are missing")
            return
        }

        handler.removeCallbacks(automaticReconnectRunnable)
        val schedule = reconnectBackoff.next(forceImmediate)
        val delayMillis = maxOf(schedule.delayMillis, minimumDelayMillis)
        val nextTime = System.currentTimeMillis() + delayMillis
        updateSnapshot {
            it.copy(
                nextReconnectTimeMillis = nextTime,
                gattState = if (delayMillis == 0L) {
                    "AUTO_RECONNECT_IMMEDIATE"
                } else {
                    "AUTO_RECONNECT_WAIT_${delayMillis}MS"
                },
            )
        }
        logger.i(
            "Automatic reconnect scheduled cycleAttempt=${schedule.attemptInCycle} " +
                "baseDelayMillis=${schedule.delayMillis} effectiveDelayMillis=$delayMillis reason=$reason",
        )
        handler.postDelayed(automaticReconnectRunnable, delayMillis)
    }

    private fun performAutomaticReconnect() {
        if (closed || !automaticReconnectEnabled) return
        if (bluetoothGatt != null &&
            mutableSnapshot.value.connectionState !is BleConnectionState.Disconnected &&
            mutableSnapshot.value.connectionState !is BleConnectionState.Failed
        ) {
            logger.d("Automatic reconnect skipped because a GATT client is already active")
            return
        }
        if (adapter?.isEnabled != true) {
            logger.i("Automatic reconnect deferred because watch Bluetooth is disabled")
            scheduleAutomaticReconnect("watch Bluetooth disabled")
            return
        }

        totalReconnectAttempts += 1
        updateSnapshot {
            it.copy(
                reconnectAttemptCount = totalReconnectAttempts,
                nextReconnectTimeMillis = null,
            )
        }
        logger.i("Automatic reconnect attempt total=$totalReconnectAttempts")
        reconnectSavedPeerInternal(isAutomatic = true)
    }

    private fun cancelAutomaticReconnect(resetBackoff: Boolean) {
        handler.removeCallbacks(automaticReconnectRunnable)
        if (resetBackoff) reconnectBackoff.reset()
        updateSnapshot { it.copy(nextReconnectTimeMillis = null) }
    }

    private fun handleAdapterStateChanged(state: Int) {
        logger.i("Watch Bluetooth adapter state changed state=${adapterStateName(state)}")
        when (state) {
            BluetoothAdapter.STATE_ON -> if (automaticReconnectEnabled) {
                scheduleAutomaticReconnect("watch Bluetooth enabled", forceImmediate = true)
            }

            BluetoothAdapter.STATE_TURNING_OFF,
            BluetoothAdapter.STATE_OFF,
            -> {
                val disconnectedAt = System.currentTimeMillis()
                if (bluetoothGatt != null) preferences.recordDisconnectTime(disconnectedAt)
                handler.removeCallbacks(automaticReconnectRunnable)
                updateSnapshot {
                    it.copy(
                        connectionState = BleConnectionState.Disconnected(appContext.getString(R.string.watch_bluetooth_off)),
                        nextReconnectTimeMillis = null,
                        lastDisconnectTimeMillis = disconnectedAt,
                        ancsDiscovered = false,
                        serviceChangedSubscribed = false,
                        notificationSourceSubscribed = false,
                        dataSourceSubscribed = false,
                        subscriptionReadyTimeMillis = null,
                    )
                }
            }
        }
    }

    private fun fail(message: String) {
        logger.e("WristRelay BLE failed: $message")
        val disconnectedAt = System.currentTimeMillis()
        if (bluetoothGatt != null) {
            preferences.recordDisconnectTime(pendingPreExistingCutoffMillis ?: disconnectedAt)
            resetReconnectBackoffIfStable("ANCS failure")
        }
        stopResources("failure", disconnectPeer = true)
        updateSnapshot {
            it.copy(
                connectionState = BleConnectionState.Failed(message),
                pairingModeActive = false,
                onboardingServiceReady = false,
                gattState = "DISCONNECTED",
                lastError = message,
                ancsDiscovered = false,
                serviceChangedSubscribed = false,
                notificationSourceSubscribed = false,
                dataSourceSubscribed = false,
                subscriptionReadyTimeMillis = null,
                lastDisconnectTimeMillis = disconnectedAt,
            )
        }
        if (automaticReconnectEnabled) scheduleAutomaticReconnect("failure: $message")
    }

    @SuppressLint("MissingPermission")
    private fun refreshBondedDevices() {
        val bonded = runCatching {
            adapter?.bondedDevices.orEmpty().map { device ->
                "${device.safeName() ?: appContext.getString(R.string.unnamed_device)} (${device.address})"
            }.sorted()
        }.onFailure { logger.e("Cannot read bonded devices", it) }.getOrDefault(emptyList())
        updateSnapshot { it.copy(bondedDevices = bonded) }
    }

    private fun hasPermission(permission: String): Boolean =
        appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun safeBondState(device: BluetoothDevice): Int =
        runCatching { device.bondState }.getOrDefault(BluetoothDevice.ERROR)

    @SuppressLint("MissingPermission")
    private fun BluetoothDevice.safeName(): String? = runCatching { name }.getOrNull()

    @SuppressLint("MissingPermission")
    private fun BluetoothDevice.safeDescription(): String = runCatching {
        "${name ?: "unnamed"}[$address] bond=${bondStateName(bondState)} type=$type"
    }.getOrElse { "unavailable(${it.javaClass.simpleName})" }

    private fun updateSnapshot(transform: (BleDebugSnapshot) -> BleDebugSnapshot) {
        mutableSnapshot.value = transform(mutableSnapshot.value)
    }

    private fun Intent.bluetoothDeviceExtra(): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

    companion object {
        private const val PAIRING_WINDOW_MILLIS = 5 * 60_000L
        private const val BOND_START_GRACE_MILLIS = 1_000L
        private const val BOND_TIMEOUT_MILLIS = 60_000L
        private const val ONBOARDING_HANDSHAKE_TIMEOUT_MILLIS = 30_000L
        private const val ANCS_DESCRIPTOR_TIMEOUT_MILLIS = 30_000L
        private const val ANCS_DATA_RESPONSE_TIMEOUT_MILLIS = 15_000L
        private const val DETAIL_RETRY_DELAY_MILLIS = 1_500L
        private const val MAX_DETAIL_RETRY_ATTEMPTS = 1
        private const val ANCS_HEALTH_CHECK_INTERVAL_MILLIS = 10 * 60_000L
        private const val SAVED_RECONNECT_ADVERTISING_MIN_MILLIS = 30_000L
        private const val SAVED_RECONNECT_ADVERTISING_WINDOW_MILLIS = 3 * 60_000L
        private const val GATT_CONNECT_TIMEOUT_MILLIS = 20_000L
        private const val EXTRA_BOND_LOSS_REASON = "android.bluetooth.device.extra.BOND_LOSS_REASON"
        private const val EXTRA_PAIRING_ALGORITHM = "android.bluetooth.device.extra.PAIRING_ALGORITHM"
        private const val EXTRA_PAIRING_CONTEXT = "android.bluetooth.device.extra.PAIRING_CONTEXT"

        private val GENERIC_ATTRIBUTE_SERVICE: UUID =
            UUID.fromString("00001801-0000-1000-8000-00805F9B34FB")
        private val SERVICE_CHANGED_CHARACTERISTIC: UUID =
            UUID.fromString("00002A05-0000-1000-8000-00805F9B34FB")

        fun bondStateName(state: Int): String = when (state) {
            BluetoothDevice.BOND_NONE -> "BOND_NONE"
            BluetoothDevice.BOND_BONDING -> "BOND_BONDING"
            BluetoothDevice.BOND_BONDED -> "BOND_BONDED"
            else -> "BOND_UNKNOWN($state)"
        }

        fun profileStateName(state: Int): String = when (state) {
            BluetoothProfile.STATE_DISCONNECTED -> "DISCONNECTED"
            BluetoothProfile.STATE_CONNECTING -> "CONNECTING"
            BluetoothProfile.STATE_CONNECTED -> "CONNECTED"
            BluetoothProfile.STATE_DISCONNECTING -> "DISCONNECTING"
            else -> "UNKNOWN($state)"
        }

        fun transportName(transport: Int): String = when (transport) {
            BluetoothDevice.TRANSPORT_AUTO -> "AUTO"
            BluetoothDevice.TRANSPORT_BREDR -> "BREDR"
            BluetoothDevice.TRANSPORT_LE -> "LE"
            else -> "UNKNOWN($transport)"
        }

        fun adapterStateName(state: Int): String = when (state) {
            BluetoothAdapter.STATE_OFF -> "OFF"
            BluetoothAdapter.STATE_TURNING_ON -> "TURNING_ON"
            BluetoothAdapter.STATE_ON -> "ON"
            BluetoothAdapter.STATE_TURNING_OFF -> "TURNING_OFF"
            else -> "UNKNOWN($state)"
        }

        /** Connection callbacks use controller/HCI status values, not ATT operation errors. */
        fun connectionStatusName(status: Int): String = when (status) {
            0 -> "SUCCESS"
            8 -> "CONNECTION_TIMEOUT"
            19 -> "REMOTE_USER_TERMINATED_CONNECTION"
            22 -> "LOCAL_HOST_TERMINATED_CONNECTION"
            34 -> "LL_RESPONSE_TIMEOUT"
            62 -> "CONNECTION_FAILED_TO_ESTABLISH"
            133 -> "ANDROID_GATT_ERROR"
            147 -> "ANDROID_GATT_CONNECTION_TIMEOUT"
            else -> "CONNECTION_STATUS_UNKNOWN"
        }

        fun gattStatusName(status: Int): String = when (status) {
            BluetoothGatt.GATT_SUCCESS -> "GATT_SUCCESS"
            BluetoothGatt.GATT_READ_NOT_PERMITTED -> "GATT_READ_NOT_PERMITTED"
            BluetoothGatt.GATT_WRITE_NOT_PERMITTED -> "GATT_WRITE_NOT_PERMITTED"
            BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION -> "GATT_INSUFFICIENT_AUTHENTICATION"
            BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED -> "GATT_REQUEST_NOT_SUPPORTED"
            BluetoothGatt.GATT_INVALID_OFFSET -> "GATT_INVALID_OFFSET"
            BluetoothGatt.GATT_INSUFFICIENT_AUTHORIZATION -> "GATT_INSUFFICIENT_AUTHORIZATION"
            BluetoothGatt.GATT_INVALID_ATTRIBUTE_LENGTH -> "GATT_INVALID_ATTRIBUTE_LENGTH"
            BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION -> "GATT_INSUFFICIENT_ENCRYPTION"
            19 -> "REMOTE_USER_TERMINATED_CONNECTION"
            22 -> "LOCAL_HOST_TERMINATED_CONNECTION"
            62 -> "CONNECTION_FAILED_TO_ESTABLISH"
            133 -> "GATT_ERROR"
            BluetoothGatt.GATT_CONNECTION_TIMEOUT -> "GATT_CONNECTION_TIMEOUT"
            BluetoothGatt.GATT_FAILURE -> "GATT_FAILURE"
            else -> "UNKNOWN_STATUS"
        }

        internal fun advertiseFailureName(code: Int): String = when (code) {
            AdvertiseCallback.ADVERTISE_FAILED_DATA_TOO_LARGE -> "DATA_TOO_LARGE"
            AdvertiseCallback.ADVERTISE_FAILED_TOO_MANY_ADVERTISERS -> "TOO_MANY_ADVERTISERS"
            AdvertiseCallback.ADVERTISE_FAILED_ALREADY_STARTED -> "ALREADY_STARTED"
            AdvertiseCallback.ADVERTISE_FAILED_INTERNAL_ERROR -> "INTERNAL_ERROR"
            AdvertiseCallback.ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> "FEATURE_UNSUPPORTED"
            else -> "UNKNOWN"
        }
    }
}

private fun ByteArray.toHexString(): String = joinToString(separator = " ") { byte -> "%02X".format(byte) }
