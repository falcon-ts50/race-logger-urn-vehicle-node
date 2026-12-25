import ExternalAccessory
import Foundation
import SharedUi
import UIKit

/// iOS owns pairing and authentication. Only open a session after the user selects an accessory.
final class VLinkerMFi: NSObject, AdapterTransport {
    private let protocolName = "com.vgatemall"
    private var sink: AdapterSink?
    private var observers: [NSObjectProtocol] = []
    private var discovered: Set<String> = []
    private var selectedID: String?
    private var session: EASession?
    private var streams: MFiStreams?

    func scan(sink: AdapterSink) {
        stop()
        self.sink = sink
        let protocols = Bundle.main.object(forInfoDictionaryKey: "UISupportedExternalAccessoryProtocols") as? [String]
        guard protocols?.contains(protocolName) == true else {
            return fail("В установленной сборке отсутствует протокол MFi com.vgatemall. Проверьте Info.plist после подписи IPA.")
        }
        let manager = EAAccessoryManager.shared()
        let center = NotificationCenter.default
        observers = [
            center.addObserver(forName: .EAAccessoryDidConnect, object: manager, queue: .main) {
                [weak self, weak sink] notification in
                guard let self, let sink, self.sink === sink,
                      let accessory = notification.userInfo?[EAAccessoryKey] as? EAAccessory else { return }
                self.discover(accessory)
            },
            center.addObserver(forName: .EAAccessoryDidDisconnect, object: manager, queue: .main) {
                [weak self, weak sink] notification in
                guard let self, let sink, self.sink === sink,
                      let accessory = notification.userInfo?[EAAccessoryKey] as? EAAccessory else { return }
                let id = String(accessory.connectionID)
                if id == self.selectedID {
                    self.fail("Соединение MFi с vLinker MS потеряно.")
                } else if self.discovered.remove(id) != nil {
                    sink.lost(id: id)
                }
            },
            center.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) {
                [weak self, weak sink] _ in
                guard let self, let sink, self.sink === sink else { return }
                self.fail("Приложение свёрнуто. Соединение MFi закрыто.")
            }
        ]
        manager.registerForLocalNotifications()
        manager.connectedAccessories.forEach(discover)
    }

    private func discover(_ accessory: EAAccessory) {
        // iOS can announce a device before authentication, then announce it again with protocols.
        let id = String(accessory.connectionID)
        guard selectedID == nil, !discovered.contains(id), accessory.isConnected,
              accessory.protocolStrings.contains(protocolName) else { return }
        for name in [accessory.name, accessory.modelNumber] where !name.isEmpty {
            if sink?.found(id: id, name: name) == true {
                discovered.insert(id)
                return
            }
        }
    }

    func connect(id: String) {
        guard selectedID == nil, discovered.contains(id),
              let accessory = EAAccessoryManager.shared().connectedAccessories.first(where: {
                  String($0.connectionID) == id && $0.isConnected && $0.protocolStrings.contains(protocolName)
              }) else {
            return fail("Проверьте подключение vLinker MS в настройках Bluetooth и повторите поиск MFi.")
        }
        selectedID = id
        discovered.removeAll()
        guard let session = EASession(accessory: accessory, forProtocol: protocolName),
              let input = session.inputStream, let output = session.outputStream else {
            return fail("Не удалось открыть com.vgatemall. Закройте другие приложения для адаптера и проверьте режим MFi.")
        }
        self.session = session
        let streams = MFiStreams(input: input, output: output)
        self.streams = streams
        streams.onReady = { [weak self] in self?.sink?.ready() }
        streams.onReceive = { [weak self] in self?.sink?.received(value: $0) }
        streams.onFailure = { [weak self] in self?.fail($0) }
        streams.open()
    }

    func write(value: String) -> Bool {
        streams?.write(value) == true
    }

    private func fail(_ message: String) {
        let callback = sink
        stop()
        callback?.failed(message: message)
    }

    func stop() {
        sink = nil
        if !observers.isEmpty {
            observers.forEach { NotificationCenter.default.removeObserver($0) }
            observers.removeAll()
            EAAccessoryManager.shared().unregisterForLocalNotifications()
        }
        streams?.close()
        streams = nil
        session = nil
        selectedID = nil
        discovered.removeAll()
    }
}

/// One stream pair per EASession. The shared OBD client handles prompts, timeouts and command order.
final class MFiStreams: NSObject, StreamDelegate {
    var onReady: (() -> Void)?
    var onReceive: ((String) -> Void)?
    var onFailure: ((String) -> Void)?
    private let input: InputStream
    private let output: OutputStream
    private var active = false
    private var inputOpen = false
    private var outputOpen = false
    private var pending: [UInt8] = []

    init(input: InputStream, output: OutputStream) {
        self.input = input
        self.output = output
    }

    func open() {
        active = true
        for stream in [input as Stream, output as Stream] {
            stream.delegate = self
            stream.schedule(in: .main, forMode: .common)
            stream.open()
            if !active { return }
        }
    }

    func stream(_ stream: Stream, handle event: Stream.Event) {
        guard active, stream === input || stream === output else { return }
        if event.contains(.errorOccurred) || event.contains(.endEncountered) {
            onFailure?("Связь с vLinker MS по MFi прервана. Проверьте подключение в настройках Bluetooth.")
            return
        }
        if !inputOpen || !outputOpen {
            if stream === input && (event.contains(.openCompleted) || event.contains(.hasBytesAvailable)) {
                inputOpen = true
            }
            if stream === output && (event.contains(.openCompleted) || event.contains(.hasSpaceAvailable)) {
                outputOpen = true
            }
            if inputOpen && outputOpen { onReady?() }
        }
        if stream === output && event.contains(.hasSpaceAvailable) && !flush() {
            onFailure?("Ошибка записи в поток MFi.")
        }
        if stream === input && event.contains(.hasBytesAvailable) {
            var bytes = [UInt8](repeating: 0, count: 512)
            while active && input.hasBytesAvailable {
                let count = input.read(&bytes, maxLength: bytes.count)
                guard count > 0 else {
                    onFailure?("Поток данных MFi закрыт. Проверьте подключение адаптера.")
                    return
                }
                guard let value = String(bytes: bytes.prefix(count), encoding: .ascii) else {
                    onFailure?("Ответ vLinker MS по MFi содержит данные вне ASCII.")
                    return
                }
                onReceive?(value)
            }
        }
    }

    func write(_ value: String) -> Bool {
        guard active, inputOpen, outputOpen, pending.isEmpty, !value.isEmpty,
              value.utf8.allSatisfy({ $0 < 128 }) else { return false }
        pending = Array(value.utf8)
        return flush()
    }

    private func flush() -> Bool {
        while active && !pending.isEmpty && output.hasSpaceAvailable {
            let count = output.write(pending, maxLength: pending.count)
            if count < 0 { return false }
            if count == 0 { break } // Resume on the next space notification, without spinning.
            pending.removeFirst(count)
        }
        return true
    }

    func close() {
        active = false
        pending.removeAll()
        for stream in [input as Stream, output as Stream] {
            stream.delegate = nil
            stream.close()
            stream.remove(from: .main, forMode: .common)
        }
    }
}
