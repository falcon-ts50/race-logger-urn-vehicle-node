import CoreBluetooth
import SharedUi
import UIKit

/// One foreground BLE session. Both the shared controller and CoreBluetooth use the main queue.
final class VLinkerBle: NSObject, AdapterTransport, CBCentralManagerDelegate, CBPeripheralDelegate {
    private let serviceId = CBUUID(string: "18F0")
    private let writeId = CBUUID(string: "2AF1")
    private let notifyId = CBUUID(string: "2AF0")
    private var central: CBCentralManager?
    private var devices: [String: CBPeripheral] = [:]
    private var selected: CBPeripheral?
    private var output: CBCharacteristic?
    private var input: CBCharacteristic?
    private var subscribed = false
    private var writeType = CBCharacteristicWriteType.withResponse
    private var waitingForAck = false
    private var pending: Data?
    private var sink: AdapterSink?
    private var background: NSObjectProtocol?

    func scan(sink: AdapterSink) {
        stop()
        self.sink = sink
        background = NotificationCenter.default.addObserver(forName: UIApplication.didEnterBackgroundNotification,
            object: nil, queue: .main) { [weak self] _ in
            self?.fail("Работа с vLinker MS остановлена при сворачивании приложения.")
        }
        // A fresh manager separates late callbacks from successive scans, even of the same adapter.
        central = CBCentralManager(delegate: self, queue: .main,
                                   options: [CBCentralManagerOptionShowPowerAlertKey: false])
    }

    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        guard central === self.central else { return }
        switch central.state {
        case .poweredOn:
            // An adapter may omit the service UUID in its advertisement. Validate it after selection.
            if selected == nil && !central.isScanning { central.scanForPeripherals(withServices: nil) }
        case .unknown: break
        case .unauthorized: fail("Разрешите Race Logger URN доступ к Bluetooth в настройках iPhone.")
        case .poweredOff: fail("Включите Bluetooth и повторите поиск.")
        case .resetting: fail("Bluetooth перезапускается. Повторите поиск.")
        case .unsupported: fail("Устройство не поддерживает Bluetooth LE.")
        @unknown default: fail("Bluetooth недоступен.")
        }
    }

    func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral,
                        advertisementData: [String: Any], rssi RSSI: NSNumber) {
        let id = peripheral.identifier.uuidString
        guard central === self.central, selected == nil, devices[id] == nil else { return }
        let advertised = advertisementData[CBAdvertisementDataLocalNameKey] as? String
        for case let name? in [advertised, peripheral.name] where !name.isEmpty {
            if sink?.found(id: id, name: name) == true {
                devices[id] = peripheral
                return
            }
        }
    }

    func connect(id: String) {
        guard let central, central.state == .poweredOn, selected == nil, let device = devices[id] else {
            return fail("Адаптер недоступен. Повторите поиск.")
        }
        central.stopScan()
        selected = device
        devices.removeAll()
        central.connect(device)
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        guard central === self.central, peripheral === selected else { return }
        fail("Не удалось подключиться к vLinker MS.")
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        guard central === self.central, peripheral === selected else { return }
        fail("Связь с vLinker MS потеряна.")
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        guard central === self.central, peripheral === selected else { return }
        peripheral.delegate = self
        peripheral.discoverServices([serviceId])
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard peripheral === selected else { return }
        guard error == nil, let service = peripheral.services?.first(where: { $0.uuid == serviceId }) else {
            return fail("Сервис vLinker MS (18F0) недоступен.")
        }
        peripheral.discoverCharacteristics([writeId, notifyId], for: service)
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard peripheral === selected, service.uuid == serviceId else { return }
        guard error == nil, let characteristics = service.characteristics,
              let tx = characteristics.first(where: { $0.uuid == writeId }),
              tx.properties.contains(.writeWithoutResponse) || tx.properties.contains(.write),
              let rx = characteristics.first(where: { $0.uuid == notifyId }),
              rx.properties.contains(.notify) || rx.properties.contains(.indicate) else {
            return fail("Каналы обмена vLinker MS (2AF1 и 2AF0) недоступны.")
        }
        output = tx
        input = rx
        writeType = tx.properties.contains(.writeWithoutResponse) ? .withoutResponse : .withResponse
        peripheral.setNotifyValue(true, for: rx)
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateNotificationStateFor characteristic: CBCharacteristic,
                    error: Error?) {
        guard peripheral === selected, characteristic === input else { return }
        guard error == nil, characteristic.isNotifying else {
            return fail("Не удалось включить уведомления vLinker MS.")
        }
        guard !subscribed else { return }
        subscribed = true
        sink?.ready()
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard peripheral === selected, characteristic === input, subscribed else { return }
        guard error == nil, let data = characteristic.value, let value = String(data: data, encoding: .ascii) else {
            return fail("Не удалось прочитать ответ vLinker MS.")
        }
        sink?.received(value: value)
    }

    func write(value: String) -> Bool {
        guard subscribed, let device = selected, device.state == .connected, pending == nil,
              let data = value.data(using: .ascii), !data.isEmpty,
              data.count <= device.maximumWriteValueLength(for: writeType) else { return false }
        pending = data
        flushWrite()
        return true
    }

    // The ELM prompt can precede a GATT write acknowledgement. Hold at most one next command.
    private func flushWrite() {
        guard let device = selected, let output, let data = pending, !waitingForAck else { return }
        if writeType == .withoutResponse && !device.canSendWriteWithoutResponse { return }
        pending = nil
        waitingForAck = writeType == .withResponse
        device.writeValue(data, for: output, type: writeType)
    }

    func peripheralIsReady(toSendWriteWithoutResponse peripheral: CBPeripheral) {
        if peripheral === selected { flushWrite() }
    }

    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        guard peripheral === selected, characteristic === output, waitingForAck else { return }
        guard error == nil else { return fail("Не удалось отправить команду vLinker MS.") }
        waitingForAck = false
        flushWrite()
    }

    private func fail(_ message: String) {
        let callback = sink
        stop()
        callback?.failed(message: message)
    }

    func stop() {
        if let background { NotificationCenter.default.removeObserver(background) }
        background = nil
        sink = nil
        central?.delegate = nil
        if let central, central.state == .poweredOn {
            if central.isScanning { central.stopScan() }
            if let selected, selected.state != .disconnected {
                if selected.state == .connected, let input, input.isNotifying {
                    selected.setNotifyValue(false, for: input)
                }
                central.cancelPeripheralConnection(selected)
            }
        }
        selected?.delegate = nil
        central = nil
        devices.removeAll()
        selected = nil
        input = nil
        output = nil
        subscribed = false
        pending = nil
        waitingForAck = false
    }
}
