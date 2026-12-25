import SwiftUI
import MapboxMaps
import Shared

/// Android's TrekMap: satellite style, the paths the route does not use (light blue,
/// rough ones yellow), the route (blue, rough stretches yellow), the camera framed on
/// the trek, POI markers and the user's position.
struct TrekMapView: View {
    let state: TrekDetailScreenUIState
    let routeView: RouteView
    @Binding var viewport: Viewport
    /// While the elevation slider is held: POIs hidden, the trekker shown at this point.
    var scrubPoint: TrekElevationPoint? = nil
    /// The one-time route hint: the lighter paths pulse and a pin stands at this point.
    var routeHint: CLLocationCoordinate2D? = nil
    var onRouteHintGone: () -> Void = {}
    var onMapReady: () -> Void = {}
    /// The camera's centre as the map moves: what "Add a place"'s pin reads.
    var onCameraCenter: (CLLocationCoordinate2D) -> Void = { _ in }
    /// 0 =the usual light line, 1 = fully highlighted (Android's glow).
    var glow: Double = 0
    var onPoiTap: (TrekPoi) -> Void
    var onMapTap: (CLLocationCoordinate2D, Double) -> Void

    private static let trailBlue = UIColor(hex: 0x4285F4)
    private static let roughYellow = UIColor(hex: 0xFFC107)
    /// Ground metres per screen point at zoom 0 on the equator (512-pt tiles).
    private static let metresPerPointAtZoom0 = 78_271.517
    /// How near a path a tap counts as on it: about a fingertip.
    private static let tapTolerancePt = 20.0

    var body: some View {
        let trail = RouteViewKt.lineGeoJson(line: routeView.line)
        let others = RouteViewKt.sectionsGeoJson(sections: routeView.others, rough: false)
        let roughOthers = RouteViewKt.sectionsGeoJson(sections: routeView.others, rough: true)
        let rough = RouteViewKt.sectionsGeoJson(sections: routeView.roughSections)

        MapReader { proxy in
            Map(viewport: $viewport) {
                GeoJSONSource(id: "trek-other-paths-source").data(.string(others))
                GeoJSONSource(id: "trek-rough-other-paths-source").data(.string(roughOthers))
                GeoJSONSource(id: "trek-trail-source").data(.string(trail))
                GeoJSONSource(id: "trek-rough-source").data(.string(rough))

                // Under the trail, so where a path leaves the route the route stays on top.
                LineLayer(id: "trek-other-paths-layer", source: "trek-other-paths-source")
                    .lineColor(Self.trailBlue).lineOpacity(0.45 + 0.55 * glow).lineWidth(3 + 4 * glow)
                    .lineJoin(.round).lineCap(.round)
                LineLayer(id: "trek-rough-other-paths-layer", source: "trek-rough-other-paths-source")
                    .lineColor(Self.roughYellow).lineOpacity(0.45 + 0.55 * glow).lineWidth(3 + 4 * glow)
                    .lineJoin(.round).lineCap(.round)
                LineLayer(id: "trek-trail-line-layer", source: "trek-trail-source")
                    .lineColor(Self.trailBlue).lineWidth(5)
                    .lineJoin(.round).lineCap(.round)
                LineLayer(id: "trek-rough-line-layer", source: "trek-rough-source")
                    .lineColor(Self.roughYellow).lineWidth(5)
                    .lineJoin(.round).lineCap(.round)

                // Faded first, so the route's own POIs draw on top.
                // One group, one map layer; every icon shows even where they touch.
                // Hidden while the elevation slider is held, as on Android.
                PointAnnotationGroup(scrubPoint == nil ? sortedPois : [], id: \.key) { item in
                    PointAnnotation(coordinate: CLLocationCoordinate2D(latitude: item.poi.lat, longitude: item.poi.lon))
                        .image(.init(image: UIImage(named: poiIcon(item.poi.category))!, name: poiIcon(item.poi.category)))
                        .iconOpacity(item.onRoute ? 1 : 0.55)
                        .onTapGesture { _ in
                            onPoiTap(item.poi)
                            return true
                        }
                }
                .iconAllowOverlap(true)
                .iconIgnorePlacement(true)

                if let hint = routeHint {
                    MapViewAnnotation(coordinate: hint) {
                        RouteHintPin(onGone: onRouteHintGone)
                    }
                    .variableAnchors([ViewAnnotationAnchorConfig(anchor: .bottom)])
                    .allowOverlap(true)
                }

                if let point = scrubPoint {
                    PointAnnotation(coordinate: CLLocationCoordinate2D(latitude: point.lat, longitude: point.lon))
                        .image(.init(image: UIImage(named: "IcTrekker")!, name: "IcTrekker"))
                }

                // Taps on bare map (markers take their own first), with how many
                // metres around the tap count as a hit at this zoom.
                TapInteraction { context in
                    let zoom = proxy.map?.cameraState.zoom ?? 13
                    let lat = context.coordinate.latitude
                    let metresPerPoint = Self.metresPerPointAtZoom0 * cos(lat * .pi / 180) / pow(2, zoom)
                    onMapTap(context.coordinate, Self.tapTolerancePt * metresPerPoint)
                    return false
                }

                if state.isNearTrekStart, let loc = state.liveLocation {
                    CircleAnnotation(centerCoordinate: CLLocationCoordinate2D(latitude: loc.lat, longitude: loc.lon))
                        .circleRadius(10)
                        .circleColor(Self.trailBlue)
                        .circleStrokeWidth(3)
                        .circleStrokeColor(.white)
                }
            }
            .mapStyle(MapStyle(uri: StyleURI(rawValue: Constants.Map.shared.STYLE_URI)!))
            // Once: style and tiles drawn, camera settled. The hint waits for it.
            .onMapIdle { _ in onMapReady() }
            .onCameraChanged { event in onCameraCenter(event.cameraState.center) }
        }
    }

    private struct PlacedPoi { let key: String; let poi: TrekPoi; let onRoute: Bool }

    private var sortedPois: [PlacedPoi] {
        let order = PoiCategory.shared.DRAW_ORDER
        return state.pois.enumerated().map { index, poi in
            let onRoute = poi.isOnRoute && !(poi.id.map { state.offRoutePoiIds.contains($0) } ?? false)
            return PlacedPoi(key: poi.id ?? "poi-\(index)", poi: poi, onRoute: onRoute)
        }
        .sorted { a, b in
            if a.onRoute != b.onRoute { return !a.onRoute }
            return (order.firstIndex(of: a.poi.category) ?? 0) < (order.firstIndex(of: b.poi.category) ?? 0)
        }
    }
}

/// Android's poiIconRes: the asset for a POI category.
func poiIcon(_ category: String) -> String {
    switch category {
    case "water": return "IcPoiWater"
    case "hot_spring": return "IcPoiHotSpring"
    case "waterfall": return "IcPoiWaterfall"
    case "lake": return "IcPoiLake"
    case "camp_site": return "IcPoiCampSite"
    case "stay": return "IcPoiStay"
    case "shelter": return "IcPoiShelter"
    case "landmark": return "IcPoiLandmark"
    case "water_crossing": return "IcPoiWaterCrossing"
    default: return "IcPoiOther"
    }
}

/// Android's framing: the trek's bounds' centre, a zoom by how big the trek is,
/// tilted 45 degrees.
func trekViewport(_ box: [KotlinDouble]) -> Viewport? {
    guard box.count >= 4 else { return nil }
    let b = box.map { $0.doubleValue }
    let span = max(abs(b[2] - b[0]), abs(b[3] - b[1]))
    let zoom: Double
    switch span {
    case 1...: zoom = 9
    case 0.5..<1: zoom = 10
    case 0.2..<0.5: zoom = 11
    case 0.1..<0.2: zoom = 12
    default: zoom = 13
    }
    return .camera(center: CLLocationCoordinate2D(latitude: (b[1] + b[3]) / 2, longitude: (b[0] + b[2]) / 2),
                   zoom: zoom, bearing: 0, pitch: 45)
}
