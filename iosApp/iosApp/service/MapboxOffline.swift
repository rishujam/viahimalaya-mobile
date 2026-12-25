import Foundation
import MapboxMaps
import Shared

/// Mapbox's offline API for the shared IosOfflineMapManager (MapboxMaps is Swift-only,
/// so Kotlin reaches it through this). Same settings as Android's AndroidOfflineMapManager:
/// style pack with ideographs drawn on the phone, never accept expired data, the
/// region's metadata is the trek id. Answers go back on the main thread.
final class MapboxOffline: NSObject, MapboxOfflineBridge {
    private lazy var offlineManager = OfflineManager()
    private let tileStore = TileStore.default

    func loadStylePack(styleUri: String, onProgress: @escaping (KotlinFloat) -> Void,
                       onDone: @escaping (String?) -> Void) -> OfflineTask {
        guard let uri = StyleURI(rawValue: styleUri),
              let options = StylePackLoadOptions(glyphsRasterizationMode: .ideographsRasterizedLocally,
                                                 metadata: ["id": "viahimalaya-style-pack"],
                                                 acceptExpired: false) else {
            onDone("Bad style or options")
            return Task(nil)
        }
        let cancelable = offlineManager.loadStylePack(for: uri, loadOptions: options, progress: { p in
            let value = Float(p.completedResourceCount) / Float(max(p.requiredResourceCount, 1))
            DispatchQueue.main.async { onProgress(KotlinFloat(value: value)) }
        }, completion: { result in
            DispatchQueue.main.async { onDone(Self.error(result)) }
        })
        return Task(cancelable)
    }

    func loadTileRegion(regionId: String, styleUri: String,
                        minLng: Double, minLat: Double, maxLng: Double, maxLat: Double,
                        minZoom: Int32, maxZoom: Int32,
                        onProgress: @escaping (KotlinFloat) -> Void,
                        onDone: @escaping (String?) -> Void) -> OfflineTask {
        guard let uri = StyleURI(rawValue: styleUri) else {
            onDone("Bad style")
            return Task(nil)
        }
        let descriptor = offlineManager.createTilesetDescriptor(
            for: TilesetDescriptorOptions(styleURI: uri, zoomRange: UInt8(minZoom)...UInt8(maxZoom), tilesets: nil))
        let ring = [
            CLLocationCoordinate2D(latitude: minLat, longitude: minLng),
            CLLocationCoordinate2D(latitude: minLat, longitude: maxLng),
            CLLocationCoordinate2D(latitude: maxLat, longitude: maxLng),
            CLLocationCoordinate2D(latitude: maxLat, longitude: minLng),
            CLLocationCoordinate2D(latitude: minLat, longitude: minLng),
        ]
        guard let options = TileRegionLoadOptions(geometry: .polygon(Polygon([ring])),
                                                  descriptors: [descriptor],
                                                  metadata: ["id": regionId],
                                                  acceptExpired: false) else {
            onDone("Bad region options")
            return Task(nil)
        }
        let cancelable = tileStore.loadTileRegion(forId: regionId, loadOptions: options, progress: { p in
            let value = Float(p.completedResourceCount) / Float(max(p.requiredResourceCount, 1))
            DispatchQueue.main.async { onProgress(KotlinFloat(value: value)) }
        }, completion: { result in
            DispatchQueue.main.async { onDone(Self.error(result)) }
        })
        return Task(cancelable)
    }

    func removeTileRegion(regionId: String, onDone: @escaping (String?) -> Void) {
        tileStore.removeRegion(forId: regionId) { result in
            DispatchQueue.main.async { onDone(Self.error(result)) }
        }
    }

    func hasTileRegion(regionId: String, onDone: @escaping (KotlinBoolean) -> Void) {
        tileStore.tileRegion(forId: regionId) { result in
            let present = (try? result.get()) != nil
            DispatchQueue.main.async { onDone(KotlinBoolean(value: present)) }
        }
    }

    func hasStylePack(styleUri: String, onDone: @escaping (KotlinBoolean) -> Void) {
        guard let uri = StyleURI(rawValue: styleUri) else { onDone(KotlinBoolean(value: false)); return }
        offlineManager.stylePack(for: uri) { result in
            let present = (try? result.get()) != nil
            DispatchQueue.main.async { onDone(KotlinBoolean(value: present)) }
        }
    }

    func tileRegionSize(regionId: String, onDone: @escaping (KotlinLong) -> Void) {
        tileStore.tileRegion(forId: regionId) { result in
            let size = (try? result.get())?.completedResourceSize ?? 0
            DispatchQueue.main.async { onDone(KotlinLong(value: Int64(size))) }
        }
    }

    private static func error<T>(_ result: Swift.Result<T, Error>) -> String? {
        if case .failure(let e) = result { return e.localizedDescription }
        return nil
    }

    private final class Task: NSObject, OfflineTask {
        private let cancelable: Cancelable?
        init(_ cancelable: Cancelable?) { self.cancelable = cancelable }
        func cancel() { cancelable?.cancel() }
    }
}
