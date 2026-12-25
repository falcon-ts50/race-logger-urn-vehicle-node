import SwiftUI
import UIKit
import CoreMotion
import CoreLocation
import SharedUi

@main
struct URNMobileApp: App {
    var body: some Scene {
        WindowGroup {
            ComposeHost()
                .ignoresSafeArea(.keyboard)
        }
    }
}

private struct ComposeHost: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController(sensors: DeviceSensors(), ble: VLinkerBle(), mfi: VLinkerMFi())
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

private final class DeviceSensors: NSObject, PhoneSensors, CLLocationManagerDelegate {
    private let motion = CMMotionManager()
    private let altimeter = CMAltimeter()
    private var location: CLLocationManager?
    private var sink: PhoneSink?
    private var background: NSObjectProtocol?

    func environment() -> Int32 {
        guard CMAltimeter.isRelativeAltitudeAvailable() else { return 0 }
        let status = CMAltimeter.authorizationStatus()
        return status == .authorized || status == .notDetermined ? 1 : 0
    }

    func start(location includeLocation: Bool, sink: PhoneSink) -> Bool {
        guard motion.isAccelerometerAvailable, motion.isGyroAvailable else { return false }
        self.sink = sink
        motion.accelerometerUpdateInterval = 0.05
        motion.gyroUpdateInterval = 0.05
        motion.startAccelerometerUpdates(to: .main) { [weak sink] data, _ in
            guard let data else { return }
            let a = data.acceleration
            sink?.acceleration(timeUs: Int64(data.timestamp * 1e6), x: a.x * 9.80665,
                               y: a.y * 9.80665, z: a.z * 9.80665)
        }
        motion.startGyroUpdates(to: .main) { [weak sink] data, _ in
            guard let data else { return }
            let r = data.rotationRate
            sink?.rotation(timeUs: Int64(data.timestamp * 1e6), x: r.x, y: r.y, z: r.z)
        }
        if environment() & 1 != 0 {
            // Relative altitude updates also carry the absolute pressure at the phone.
            altimeter.startRelativeAltitudeUpdates(to: .main) { [weak self, weak sink] data, error in
                guard let self, let sink, self.sink === sink else { return }
                if error != nil {
                    self.altimeter.stopRelativeAltitudeUpdates()
                    return
                }
                guard let data else { return }
                let hPa = data.pressure.doubleValue * 10
                guard hPa.isFinite, hPa > 0 else { return }
                sink.pressure(timeUs: Int64(data.timestamp * 1e6), hPa: hPa)
            }
        }
        background = NotificationCenter.default.addObserver(forName: UIApplication.didEnterBackgroundNotification,
            object: nil, queue: .main) { [weak sink] _ in sink?.background() }
        if includeLocation {
            let manager = CLLocationManager()
            location = manager
            manager.desiredAccuracy = kCLLocationAccuracyBest
            manager.delegate = self
            if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
            else { locationManagerDidChangeAuthorization(manager) }
        }
        return true
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        guard manager === location else { return }
        switch manager.authorizationStatus {
        case .authorizedWhenInUse, .authorizedAlways: manager.startUpdatingLocation()
        case .denied, .restricted: sink?.locationUnavailable()
        default: break
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard manager === location else { return }
        for fix in locations where fix.horizontalAccuracy >= 0 {
            sink?.position(timeUs: Int64(fix.timestamp.timeIntervalSince1970 * 1e6),
                           latitude: fix.coordinate.latitude, longitude: fix.coordinate.longitude,
                           accuracy: fix.horizontalAccuracy, speed: fix.speed)
        }
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        if manager === location { sink?.locationUnavailable() }
    }

    func stop() {
        if let background { NotificationCenter.default.removeObserver(background) }
        background = nil
        motion.stopAccelerometerUpdates()
        motion.stopGyroUpdates()
        altimeter.stopRelativeAltitudeUpdates()
        location?.stopUpdatingLocation()
        location?.delegate = nil
        location = nil
        sink = nil
    }
}
