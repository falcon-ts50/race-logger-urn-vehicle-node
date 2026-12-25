package io.github.falconts50.urn.mobile

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import io.github.falconts50.urn.mobile.ui.AdapterSink
import io.github.falconts50.urn.mobile.ui.AdapterTransport
import java.util.UUID

/** A foreground-only GATT client. All session state and sink callbacks belong to the main thread. */
@SuppressLint("MissingPermission")
internal class AndroidBleTransport(private val activity: ComponentActivity) : AdapterTransport {
    private val main = Handler(Looper.getMainLooper())
    private val permissions = if (Build.VERSION.SDK_INT >= 31) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    private var session: Session? = null
    private var permissionPending = false
    private val request = activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (permissionPending) {
            permissionPending = false
            session?.begin()
        }
    }

    private fun permitted() = permissions.all { activity.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    override fun scan(sink: AdapterSink) {
        stop()
        session = Session(sink)
        if (permissionPending) return
        if (permitted()) session?.begin() else {
            permissionPending = true
            request.launch(permissions)
        }
    }

    override fun connect(id: String) { session?.connect(id) }
    override fun write(value: String): Boolean = session?.write(value) == true
    fun onBackground() { session?.fail("Приложение свёрнуто. Работа с Bluetooth остановлена.") }

    override fun stop() {
        val previous = session
        session = null
        previous?.close()
    }

    private inner class Session(private val sink: AdapterSink) : BluetoothGattCallback() {
        private val devices = mutableMapOf<String, BluetoothDevice>()
        private var scanner: BluetoothLeScanner? = null
        private var watchingRadio = false
        private var connection: BluetoothGatt? = null
        private var output: BluetoothGattCharacteristic? = null
        private var input: BluetoothGattCharacteristic? = null
        private var ready = false
        private var writing = false
        private var pending: String? = null

        fun fail(message: String) {
            if (session !== this) return
            stop()
            sink.failed(message)
        }

        private val radio = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
                val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)
                if (state == BluetoothAdapter.STATE_OFF || state == BluetoothAdapter.STATE_TURNING_OFF) {
                    fail("Bluetooth выключен. Включите его и повторите поиск.")
                }
            }
        }

        fun begin() {
            if (!permitted()) {
                return fail(if (Build.VERSION.SDK_INT >= 31) "Разрешите доступ к устройствам поблизости."
                    else "На этой версии Android для поиска BLE нужен доступ к точной геопозиции.")
            }
            if (Build.VERSION.SDK_INT < 31) {
                val location = activity.getSystemService(LocationManager::class.java)
                if (location == null || !LocationManagerCompat.isLocationEnabled(location)) {
                    return fail("На этой версии Android для поиска BLE включите геолокацию.")
                }
            }
            val adapter = activity.getSystemService(BluetoothManager::class.java)?.adapter
                ?: return fail("На устройстве нет Bluetooth.")
            ContextCompat.registerReceiver(activity, radio, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
                ContextCompat.RECEIVER_EXPORTED)
            watchingRadio = true
            val ble = bluetooth { adapter.bluetoothLeScanner }
                ?: return fail("Bluetooth LE недоступен. Проверьте, включён ли Bluetooth.")
            scanner = ble
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            if (bluetooth { ble.startScan(null, settings, scanCallback) } == null) fail("Не удалось начать поиск BLE.")
        }

        private val scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                main.post {
                    if (scanner == null) return@post
                    val device = result.device
                    val id = device.address
                    if (id in devices) return@post
                    val advertised = result.scanRecord?.deviceName
                    if (advertised != null && sink.found(id, advertised)) {
                        devices[id] = device
                    } else {
                        val cached = bluetooth { device.name } ?: return@post
                        if (cached != advertised && sink.found(id, cached)) devices[id] = device
                    }
                }
            }

            override fun onScanFailed(errorCode: Int) {
                main.post { if (scanner != null) fail("Не удалось найти устройства BLE (код $errorCode).") }
            }
        }

        private fun stopScan() {
            val ble = scanner ?: return
            scanner = null
            bluetooth { ble.stopScan(scanCallback) }
            devices.clear()
        }

        @Suppress("DEPRECATION") // Handler overload is available from the app's minimum API level.
        fun connect(id: String) {
            if (scanner == null) return
            val device = devices[id] ?: return fail("Устройство больше недоступно. Повторите поиск.")
            stopScan()
            connection = bluetooth {
                device.connectGatt(activity, false, this, BluetoothDevice.TRANSPORT_LE,
                    BluetoothDevice.PHY_LE_1M_MASK, main)
            } ?: return fail("Не удалось подключиться к vLinker MS.")
        }

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (gatt !== connection) return
            if (status != BluetoothGatt.GATT_SUCCESS) return fail("Ошибка соединения с vLinker MS (код $status).")
            if (newState == BluetoothProfile.STATE_DISCONNECTED) return fail("Связь с vLinker MS потеряна.")
            if (newState == BluetoothProfile.STATE_CONNECTED && bluetooth { gatt.discoverServices() } != true) {
                fail("Не удалось запустить поиск сервисов BLE.")
            }
        }

        @Suppress("DEPRECATION")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (gatt !== connection) return
            if (status != BluetoothGatt.GATT_SUCCESS) return fail("Не удалось получить сервисы BLE (код $status).")
            val service = gatt.getService(SERVICE) ?: return fail("Не найден сервис vLinker MS (18F0).")
            val tx = service.getCharacteristic(WRITE) ?: return fail("Нет канала записи 2AF1.")
            val rx = service.getCharacteristic(NOTIFY) ?: return fail("Нет канала уведомлений 2AF0.")
            if (tx.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or
                BluetoothGattCharacteristic.PROPERTY_WRITE) == 0) return fail("Запись в 2AF1 недоступна.")
            val config = rx.getDescriptor(CCCD) ?: return fail("Нет дескриптора уведомлений 2902.")
            val bytes = when {
                rx.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 ->
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                rx.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0 ->
                    BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                else -> return fail("Уведомления 2AF0 недоступны.")
            }
            input = rx
            output = tx
            val subscribed = bluetooth {
                if (!gatt.setCharacteristicNotification(rx, true)) return@bluetooth false
                if (Build.VERSION.SDK_INT >= 33) {
                    gatt.writeDescriptor(config, bytes) == BluetoothStatusCodes.SUCCESS
                } else {
                    config.setValue(bytes) && gatt.writeDescriptor(config)
                }
            }
            if (subscribed != true) fail("Не удалось подписаться на уведомления vLinker MS.")
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (gatt !== connection || descriptor.uuid != CCCD || descriptor.characteristic !== input || ready) return
            if (status != BluetoothGatt.GATT_SUCCESS) return fail("Ошибка подписки на уведомления (код $status).")
            ready = true
            sink.ready()
        }

        @Suppress("DEPRECATION")
        fun write(value: String): Boolean {
            val gatt = connection ?: return false
            val tx = output ?: return false
            if (!ready || pending != null) return false
            // A single short ASCII command fits the default ATT payload without MTU negotiation.
            if (value.length !in 1..20 || value.any { it.code > 127 }) return false
            // The ELM prompt can arrive just before Android completes the previous GATT write.
            if (writing) {
                pending = value
                return true
            }
            val bytes = value.toByteArray(Charsets.US_ASCII)
            val type = if (tx.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0)
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            writing = bluetooth {
                if (Build.VERSION.SDK_INT >= 33) {
                    gatt.writeCharacteristic(tx, bytes, type) == BluetoothStatusCodes.SUCCESS
                } else {
                    tx.writeType = type
                    tx.setValue(bytes) && gatt.writeCharacteristic(tx)
                }
            } == true
            return writing
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (gatt !== connection || characteristic !== output) return
            if (status != BluetoothGatt.GATT_SUCCESS) return fail("Ошибка записи BLE (код $status).")
            writing = false
            val next = pending ?: return
            pending = null
            if (!write(next)) fail("Не удалось отправить команду vLinker MS.")
        }

        @Suppress("DEPRECATION")
        @Deprecated("Required below API 33")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            receive(gatt, characteristic, characteristic.value ?: return)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray,
        ) = receive(gatt, characteristic, value)

        private fun receive(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            if (gatt !== connection || characteristic !== input || !ready) return
            if (value.any { it < 0 }) return fail("Некорректный ответ vLinker MS.")
            sink.received(value.toString(Charsets.US_ASCII))
        }

        fun close() {
            stopScan()
            if (watchingRadio) activity.unregisterReceiver(radio)
            val gatt = connection ?: return
            connection = null
            bluetooth { gatt.disconnect() }
            bluetooth { gatt.close() }
        }
    }

    // Permission revocation and radio shutdown can race with any operation, including cleanup.
    private inline fun <T> bluetooth(block: () -> T): T? = try {
        block()
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalStateException) {
        null
    }

    private companion object {
        fun uuid(short: String): UUID = UUID.fromString("0000$short-0000-1000-8000-00805f9b34fb")
        val SERVICE = uuid("18f0")
        val WRITE = uuid("2af1")
        val NOTIFY = uuid("2af0")
        val CCCD = uuid("2902")
    }
}
