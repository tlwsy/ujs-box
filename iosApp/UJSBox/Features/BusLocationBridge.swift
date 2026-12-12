import CoreLocation
@preconcurrency import UJSBoxShared

// CLLocationManager sends delegate callbacks on the run loop on which it was created (main).
@MainActor
final class BusLocationBridge: NSObject, @preconcurrency CLLocationManagerDelegate {
    private var manager: CLLocationManager?
    private var request: BusLocationRequest?
    private var viewModel: BusViewModel?
    private var waitingForFix = false

    func update(_ request: BusLocationRequest?, viewModel: BusViewModel) {
        cancel()
        guard let request else { return }
        let manager = CLLocationManager()
        self.manager = manager
        self.request = request
        self.viewModel = viewModel
        manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
        manager.delegate = self
        // Core Location reports the initial authorization state to the new delegate.
    }

    func cancel() {
        manager?.delegate = nil
        manager?.stopUpdatingLocation()
        manager = nil
        request = nil
        viewModel = nil
        waitingForFix = false
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        guard manager === self.manager, let request else { return }
        switch manager.authorizationStatus {
        case .notDetermined where request.askPermission:
            manager.requestWhenInUseAuthorization()
        case .authorizedAlways, .authorizedWhenInUse:
            guard !waitingForFix else { return }
            waitingForFix = true
            manager.requestLocation()
        case .denied, .restricted, .notDetermined:
            fail(.denied)
        @unknown default:
            fail(.unavailable)
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard manager === self.manager, let request else { return }
        guard let fix = locations.last, fix.horizontalAccuracy >= 0,
              CLLocationCoordinate2DIsValid(fix.coordinate) else {
            fail(.unavailable)
            return
        }
        // Core Location is WGS84. Only map rendering uses the MapKit coordinate conversion.
        finish(BusUiEventLocationFix(requestId: request.requestId, latitude: fix.coordinate.latitude,
                                    longitude: fix.coordinate.longitude, accuracyMeters: fix.horizontalAccuracy,
                                    ageSeconds: -fix.timestamp.timeIntervalSinceNow))
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: any Error) {
        guard manager === self.manager else { return }
        fail((error as? CLError)?.code == .denied ? .denied : .unavailable)
    }

    private func fail(_ issue: BusLocationIssue) {
        guard let request else { return }
        finish(BusUiEventLocationFailed(requestId: request.requestId, issue: issue))
    }

    private func finish(_ event: any BusUiEvent) {
        let target = viewModel
        cancel()
        target?.onEvent(event: event)
    }
}
