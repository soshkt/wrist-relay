package io.github.ancsprobe.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothStatusCodes
import android.os.Build
import android.os.Handler
import android.os.Looper
import io.github.ancsprobe.logging.AppLogger
import java.util.ArrayDeque

sealed interface GattCallbackEvent {
    val status: Int

    data class ServicesDiscovered(override val status: Int) : GattCallbackEvent

    data class DescriptorWritten(
        val descriptor: BluetoothGattDescriptor,
        override val status: Int,
    ) : GattCallbackEvent

    data class DescriptorRead(
        val descriptor: BluetoothGattDescriptor,
        val value: ByteArray,
        override val status: Int,
    ) : GattCallbackEvent

    data class CharacteristicWritten(
        val characteristic: BluetoothGattCharacteristic,
        override val status: Int,
    ) : GattCallbackEvent

    data class CharacteristicRead(
        val characteristic: BluetoothGattCharacteristic,
        override val status: Int,
    ) : GattCallbackEvent

    data class MtuChanged(val mtu: Int, override val status: Int) : GattCallbackEvent
}

sealed class GattOperation(
    val description: String,
    val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
) {
    internal abstract fun start(gatt: BluetoothGatt): StartResult
    internal abstract fun matches(event: GattCallbackEvent): Boolean

    data object DiscoverServices : GattOperation("discoverServices") {
        @SuppressLint("MissingPermission")
        override fun start(gatt: BluetoothGatt): StartResult =
            if (gatt.discoverServices()) StartResult.Started else StartResult.Rejected

        override fun matches(event: GattCallbackEvent) = event is GattCallbackEvent.ServicesDiscovered
    }

    class EnableNotification(
        private val characteristic: BluetoothGattCharacteristic,
        private val enable: Boolean,
    ) : GattOperation("setCharacteristicNotification(${characteristic.uuid}, enable=$enable)") {
        @SuppressLint("MissingPermission")
        override fun start(gatt: BluetoothGatt): StartResult =
            if (gatt.setCharacteristicNotification(characteristic, enable)) {
                StartResult.CompletedSynchronously
            } else {
                StartResult.Rejected
            }

        override fun matches(event: GattCallbackEvent) = false
    }

    class WriteDescriptor(
        val descriptor: BluetoothGattDescriptor,
        private val value: ByteArray,
        timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    ) : GattOperation("writeDescriptor(${descriptor.uuid})", timeoutMillis) {
        @SuppressLint("MissingPermission")
        @Suppress("DEPRECATION")
        override fun start(gatt: BluetoothGatt): StartResult {
            val accepted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
            } else {
                descriptor.value = value
                gatt.writeDescriptor(descriptor)
            }
            return if (accepted) StartResult.Started else StartResult.Rejected
        }

        override fun matches(event: GattCallbackEvent): Boolean =
            event is GattCallbackEvent.DescriptorWritten &&
                event.descriptor.uuid == descriptor.uuid &&
                event.descriptor.characteristic.uuid == descriptor.characteristic.uuid
    }

    class ReadDescriptor(
        val descriptor: BluetoothGattDescriptor,
        private val valueIsHealthy: (ByteArray) -> Boolean,
    ) : GattOperation("readDescriptor(${descriptor.uuid})") {
        @SuppressLint("MissingPermission")
        override fun start(gatt: BluetoothGatt): StartResult =
            if (gatt.readDescriptor(descriptor)) StartResult.Started else StartResult.Rejected

        override fun matches(event: GattCallbackEvent): Boolean =
            event is GattCallbackEvent.DescriptorRead &&
                event.descriptor.uuid == descriptor.uuid &&
                event.descriptor.characteristic.uuid == descriptor.characteristic.uuid

        internal fun validationError(value: ByteArray): String? =
            if (valueIsHealthy(value)) null else "descriptor value failed health validation"
    }

    class WriteCharacteristic(
        val characteristic: BluetoothGattCharacteristic,
        private val value: ByteArray,
        private val writeType: Int = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT,
    ) : GattOperation("writeCharacteristic(${characteristic.uuid})") {
        @SuppressLint("MissingPermission")
        @Suppress("DEPRECATION")
        override fun start(gatt: BluetoothGatt): StartResult {
            val accepted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(characteristic, value, writeType) == BluetoothStatusCodes.SUCCESS
            } else {
                characteristic.value = value
                characteristic.writeType = writeType
                gatt.writeCharacteristic(characteristic)
            }
            return if (accepted) StartResult.Started else StartResult.Rejected
        }

        override fun matches(event: GattCallbackEvent): Boolean =
            event is GattCallbackEvent.CharacteristicWritten &&
                event.characteristic.uuid == characteristic.uuid
    }

    class ReadCharacteristic(
        val characteristic: BluetoothGattCharacteristic,
    ) : GattOperation("readCharacteristic(${characteristic.uuid})") {
        @SuppressLint("MissingPermission")
        override fun start(gatt: BluetoothGatt): StartResult =
            if (gatt.readCharacteristic(characteristic)) StartResult.Started else StartResult.Rejected

        override fun matches(event: GattCallbackEvent): Boolean =
            event is GattCallbackEvent.CharacteristicRead &&
                event.characteristic.uuid == characteristic.uuid
    }

    class RequestMtu(val mtu: Int) : GattOperation("requestMtu($mtu)") {
        @SuppressLint("MissingPermission")
        override fun start(gatt: BluetoothGatt): StartResult =
            if (gatt.requestMtu(mtu)) StartResult.Started else StartResult.Rejected

        override fun matches(event: GattCallbackEvent) = event is GattCallbackEvent.MtuChanged
    }

    internal enum class StartResult { Started, CompletedSynchronously, Rejected }

    private companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 15_000L
    }
}

interface GattOperationListener {
    fun onOperationSucceeded(operation: GattOperation)
    fun onOperationFailed(operation: GattOperation, status: Int?, reason: String)
}

/**
 * Serializes Android GATT operations. Completion is driven only by BluetoothGattCallback events;
 * the timeout is a failure guard and is never treated as a successful completion.
 */
class GattOperationQueue(
    private val gatt: BluetoothGatt,
    private val logger: AppLogger,
    private val listener: GattOperationListener,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val pending = ArrayDeque<GattOperation>()
    private var current: GattOperation? = null
    private var timeoutRunnable: Runnable? = null

    fun enqueue(operation: GattOperation) {
        handler.post {
            pending.addLast(operation)
            logger.d("GATT queued ${operation.description}; pending=${pending.size}")
            startNextIfIdle()
        }
    }

    fun enqueue(operations: List<GattOperation>) {
        handler.post {
            operations.forEach(pending::addLast)
            logger.d("GATT queued ${operations.size} operations; pending=${pending.size}")
            startNextIfIdle()
        }
    }

    fun onCallback(event: GattCallbackEvent) {
        handler.post {
            val operation = current
            if (operation == null || !operation.matches(event)) {
                logger.w("GATT unexpected callback=${event.javaClass.simpleName} status=${event.status} current=${operation?.description}")
                return@post
            }

            cancelTimeout()
            current = null
            val validationError = if (event.status == BluetoothGatt.GATT_SUCCESS &&
                operation is GattOperation.ReadDescriptor &&
                event is GattCallbackEvent.DescriptorRead
            ) {
                operation.validationError(event.value)
            } else {
                null
            }
            if (event.status == BluetoothGatt.GATT_SUCCESS && validationError == null) {
                logger.i("GATT completed ${operation.description} status=${event.status}")
                listener.onOperationSucceeded(operation)
                startNextIfIdle()
            } else {
                val reason = validationError ?: "callback failed status=${event.status}"
                logger.e("GATT ${operation.description} $reason")
                pending.clear()
                listener.onOperationFailed(operation, event.status, reason)
            }
        }
    }

    fun clear(reason: String) {
        handler.post {
            val dropped = pending.size + if (current == null) 0 else 1
            cancelTimeout()
            current = null
            pending.clear()
            if (dropped > 0) logger.w("GATT queue cleared reason=$reason dropped=$dropped")
        }
    }

    @SuppressLint("MissingPermission")
    private fun startNextIfIdle() {
        while (current == null && pending.isNotEmpty()) {
            val operation = pending.removeFirst()
            logger.i("GATT starting ${operation.description}")
            val result = try {
                operation.start(gatt)
            } catch (error: SecurityException) {
                logger.e("GATT permission denied for ${operation.description}", error)
                GattOperation.StartResult.Rejected
            } catch (error: RuntimeException) {
                logger.e("GATT API threw for ${operation.description}", error)
                GattOperation.StartResult.Rejected
            }

            when (result) {
                GattOperation.StartResult.Started -> {
                    current = operation
                    scheduleTimeout(operation)
                }
                GattOperation.StartResult.CompletedSynchronously -> {
                    logger.i("GATT completed local operation ${operation.description}")
                    listener.onOperationSucceeded(operation)
                }
                GattOperation.StartResult.Rejected -> {
                    val reason = "Android GATT API rejected operation start"
                    pending.clear()
                    listener.onOperationFailed(operation, null, reason)
                    return
                }
            }
        }
    }

    private fun scheduleTimeout(operation: GattOperation) {
        val runnable = Runnable {
            if (current !== operation) return@Runnable
            current = null
            pending.clear()
            val reason = "timeout after ${operation.timeoutMillis}ms"
            logger.e("GATT ${operation.description} $reason")
            listener.onOperationFailed(operation, null, reason)
        }
        timeoutRunnable = runnable
        handler.postDelayed(runnable, operation.timeoutMillis)
    }

    private fun cancelTimeout() {
        timeoutRunnable?.let(handler::removeCallbacks)
        timeoutRunnable = null
    }
}
