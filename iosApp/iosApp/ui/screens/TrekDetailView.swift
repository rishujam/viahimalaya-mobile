import SwiftUI
import CoreLocation
import MapboxMaps
import Shared

/// Android's TrekDetailScreen, phase 3 part: the map with the route and POIs, the
/// back button, the POI card, the trek's notice and the bottom sheet (name, place,
/// stats, View details), Start Hike, Download, the elevation slider and "Add a place".
struct TrekDetailView: View {
    @StateObject private var model: TrekDetailModel
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @ObservedObject private var downloads = Downloads.shared
    @State private var viewport: Viewport = .idle
    @State private var framed = false
    @State private var selectedPoi: TrekPoi?
    @State private var sheetExpanded = true
    @State private var messageClosed = false
    @State private var elevationIndex = 0
    @State private var isScrubbing = false
    /// The sheet and notice together, so the slider ends just above them.
    @State private var bottomHeight: CGFloat = 0
    @State private var mapReady = false
    @State private var glow: Double = 0
    @State private var lastDownloadTap = Date.distantPast
    @State private var localToast: String?
    @State private var showLocationSettings = false
    @StateObject private var addPoi = AddPoiModel()
    /// The camera's centre, kept without redrawing the screen on every frame.
    @State private var lastCenter = CameraCenter()
    /// What the pin is over, published only while it is placed.
    @State private var pinCenter: CLLocationCoordinate2D?
    @State private var infoToast: String?

    init(trekId: String, source: String = "explore") {
        _model = StateObject(wrappedValue: TrekDetailModel(trekId: trekId, source: source))
    }

    private var state: TrekDetailScreenUIState { model.state }
    private var profile: [TrekElevationPoint] { state.routeView?.profile ?? [] }

    var body: some View {
        ZStack(alignment: .bottom) {
            if let routeView = state.routeView, state.trek != nil {
                TrekMapView(
                    state: state,
                    routeView: routeView,
                    viewport: $viewport,
                    scrubPoint: isScrubbing ? profile[safe: elevationIndex] : nil,
                    routeHint: showRouteHint ? routeHintCoordinate : nil,
                    onRouteHintGone: { model.send(TrekDetailScreenUIEvent.ClearRouteHint.shared) },
                    onMapReady: { if !mapReady { mapReady = true } },
                    onCameraCenter: { center in
                        lastCenter.value = center
                        if isPicking { pinCenter = center }
                    },
                    glow: showRouteHint ? glow : 0,
                    onPoiTap: { if !isPicking { selectedPoi = $0 } },
                    onMapTap: { coordinate, tolerance in
                        guard !isPicking else { return }
                        selectedPoi = nil
                        if state.routeHint != nil { model.send(TrekDetailScreenUIEvent.ClearRouteHint.shared) }
                        guard !isScrubbing else { return }
                        model.send(TrekDetailScreenUIEvent.OnMapTap(
                            lon: coordinate.longitude, lat: coordinate.latitude, toleranceM: tolerance))
                    }
                )
                .ignoresSafeArea()
            } else {
                Color(white: 0.15).ignoresSafeArea()
                if !state.needsConnection { ProgressView().tint(.white).frame(maxHeight: .infinity) }
            }

            if state.needsConnection {
                Text("Connect to the internet once to update this trek")
                    .font(.system(size: 14))
                    .multilineTextAlignment(.center)
                    .foregroundStyle(Theme.onSurface)
                    .padding(.horizontal, 16).padding(.vertical, 12)
                    .background(Theme.background, in: RoundedRectangle(cornerRadius: 12))
                    .padding(.horizontal, 32)
                    .frame(maxHeight: .infinity)
            }

            if !isPicking {
                VStack(spacing: 8) {
                    if let message = state.network?.routes.message, !messageClosed {
                        TrekMessageBanner(message: message) { messageClosed = true }
                            .padding(.horizontal, 12)
                    }
                    sheet
                }
                .background(GeometryReader { g in
                    Color.clear.preference(key: BottomHeight.self, value: g.size.height)
                })

                // Just above the sheet, on the side the elevation slider is not, with
                // the GPS button above it. Both wait for the trek: without its bounds
                // there is no area to check against.
                VStack(spacing: 12) {
                    LocateMeButton(enabled: state.trek != nil) { locateMe() }
                    AddPlaceButton(enabled: state.trek != nil) { openAddPlace() }
                }
                    .padding(.leading, 16)
                    .padding(.bottom, bottomHeight + 12)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading)
            }

            if isPicking {
                PoiPinPicker(
                    center: pinCenter,
                    boundingBox: addPoi.state.boundingBox,
                    onConfirm: { addPoi.viewModel.onLocationPicked(lat: $0.latitude, lon: $0.longitude) },
                    onCancel: { addPoi.viewModel.cancelPicking() }
                )
            }

            if !profile.isEmpty && !isPicking {
                ElevationSlider(points: profile, index: $elevationIndex, isEngaged: $isScrubbing)
                    .padding(.top, 24)
                    .padding(.trailing, 4)
                    .padding(.bottom, bottomHeight + 8)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .overlay {
            if let choice = state.trailheadChoice {
                TrailheadSheet(
                    canStart: choice.start != nil,
                    canFinish: choice.finish != nil,
                    onStart: { model.send(TrekDetailScreenUIEvent.PickTrailhead(start: true)) },
                    onFinish: { model.send(TrekDetailScreenUIEvent.PickTrailhead(start: false)) },
                    onCancel: { model.send(TrekDetailScreenUIEvent.DismissTrailhead.shared) }
                )
            }
        }
        .animation(.easeInOut(duration: 0.2), value: state.trailheadChoice != nil)
        .task(id: routeHintKey) { await runRouteHint() }
        .onPreferenceChange(BottomHeight.self) { bottomHeight = $0 }
        .onChange(of: isScrubbing) { engaged in if engaged { selectedPoi = nil } }
        .onChange(of: elevationIndex) { i in
            // The camera follows the trekker while the slider is held; zoom and tilt stay.
            guard isScrubbing, let point = profile[safe: i] else { return }
            viewport = .camera(center: CLLocationCoordinate2D(latitude: point.lat, longitude: point.lon))
        }
        .onChange(of: profile.count) { _ in elevationIndex = 0 }
        .sheet(isPresented: Binding(get: { addPoi.state.isDialogVisible }, set: { _ in })) {
            AddPoiForm(state: addPoi.state, viewModel: addPoi.viewModel)
        }
        .onChange(of: isPicking) { picking in
            guard picking else { pinCenter = nil; return }
            selectedPoi = nil
            pinCenter = lastCenter.value
            // Start from where the place already is, close enough to be precise.
            if let start = addPoi.state.location {
                viewport = .camera(center: CLLocationCoordinate2D(latitude: start.lat, longitude: start.lon), zoom: 15)
            }
        }
        .locationSettingsAlert(isPresented: $showLocationSettings)
        .onChange(of: state.recenterOn) { loc in
            // The GPS button, in the trekking area: glide to the user, as close as
            // the map opens at the trailhead.
            guard let loc else { return }
            withViewportAnimation(.easeInOut(duration: 0.8)) {
                viewport = .camera(center: CLLocationCoordinate2D(latitude: loc.lat, longitude: loc.lon),
                                   zoom: 16, bearing: 0, pitch: 45)
            }
            model.send(TrekDetailScreenUIEvent.ClearRecenter.shared)
        }
        .onChange(of: addPoi.state.message) { message in
            guard let message else { return }
            infoToast = message
            addPoi.viewModel.clearMessage()
        }
        .overlay(alignment: .topLeading) { backButton }
        .overlay(alignment: .top) {
            if let poi = selectedPoi {
                PoiDetailCard(
                    poi: poi,
                    onOtherPath: poi.id.map { state.offRoutePoiIds.contains($0) } ?? false,
                    onDismiss: { selectedPoi = nil }
                )
                .padding(.horizontal, 16)
                .padding(.top, 72)
            }
        }
        .overlay(alignment: .top) {
            AreaPrompt(show: state.showAreaPrompt) {
                model.send(TrekDetailScreenUIEvent.ClearAreaPrompt.shared)
            }
            .padding(.top, 80)
            .padding(.horizontal, 16)
        }
        .overlay(alignment: .center) { toast }
        .toolbar(.hidden, for: .navigationBar)
        .toolbar(.hidden, for: .tabBar)
        .onChange(of: state.trek?.id) { _ in frameTrek() }
        .onChange(of: state.isNearTrekStart) { _ in zoomOnUser() }
        .onAppear { frameTrek() }
    }

    // The one-time route hint. Skipped, and kept for next time, when the map opens
    // zoomed in on the user at the trek start: the path it points at may be off
    // screen. Saved as seen only once it shows, as on Android.
    private var zoomedOnUser: Bool {
        state.isNearTrekStart && state.initialLocation is LocationResponse.Location
    }
    private var routeHintCoordinate: CLLocationCoordinate2D? {
        guard let p = state.routeHint, p.count >= 2 else { return nil }
        return CLLocationCoordinate2D(latitude: p[1].doubleValue, longitude: p[0].doubleValue)
    }
    private var showRouteHint: Bool {
        routeHintCoordinate != nil && !zoomedOnUser && mapReady && !isScrubbing
    }
    private var routeHintKey: String { "\(state.routeHint != nil)-\(zoomedOnUser)-\(mapReady)" }

    private func runRouteHint() async {
        guard let hint = routeHintCoordinate else { return }
        if zoomedOnUser {
            model.send(TrekDetailScreenUIEvent.ClearRouteHint.shared)
            return
        }
        guard mapReady else { return }
        // The path may be off screen (Kuari Pass opens near Dhak, its side trips
        // 4 km away): glide over to it, same zoom.
        withViewportAnimation(.easeInOut(duration: 0.8)) {
            viewport = .camera(center: hint)
        }
        model.send(TrekDetailScreenUIEvent.RouteHintShown.shared)
        // The lighter paths pulse 0.4 ↔ 1 and back every 1.2 s while the hint is up.
        // Stepped by hand: map layer values do not take SwiftUI animations.
        let start = Date()
        while !Task.isCancelled && state.routeHint != nil {
            let t = Date().timeIntervalSince(start)
            glow = 0.7 - 0.3 * cos(t * .pi / 0.6)
            try? await Task.sleep(nanoseconds: 33_000_000)
        }
        glow = 0
    }

    private func frameTrek() {
        guard !framed, let box = state.trek?.boundingBox, let camera = trekViewport(box) else { return }
        framed = true
        viewport = camera
        zoomOnUser()
    }

    /// At the trailhead: zoom on the user, as Android does.
    private func zoomOnUser() {
        guard state.isNearTrekStart, let loc = (state.initialLocation as? LocationResponse.Location)?.loc else { return }
        viewport = .camera(center: CLLocationCoordinate2D(latitude: loc.lat, longitude: loc.lon),
                           zoom: 16, bearing: 0, pitch: 45)
    }

    private var isPicking: Bool { addPoi.state.isPicking }

    /// The GPS button. Location permission as Start Hike asks for it.
    private func locateMe() {
        switch CLLocationManager().authorizationStatus {
        case .notDetermined:
            _ = model.viewModel.getInitialLocation()
        case .denied, .restricted:
            showLocationSettings = true
        default:
            model.send(TrekDetailScreenUIEvent.LocateMe.shared)
        }
    }

    private func openAddPlace() {
        guard let trek = state.trek else { return }
        addPoi.viewModel.open(
            trekId: trek.id,
            boundingBox: trek.boundingBox,
            knownLocation: state.liveLocation,
            canUseLocation: AddPoiModel.canUseLocation
        )
    }

    /// Back means "never mind the pin" while it is placed, as on Android.
    private var backButton: some View {
        Button { if isPicking { addPoi.viewModel.cancelPicking() } else { dismiss() } } label: {
            Image(systemName: "arrow.left")
                .font(.system(size: 20, weight: .semibold))
                .foregroundStyle(.black)
                .frame(width: 48, height: 48)
                .background(.white, in: Circle())
        }
        .accessibilityLabel("Back")
        .padding(16)
    }

    private var sheet: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text(state.trek?.name ?? "")
                    .font(.system(size: 24, weight: .bold))
                    .foregroundStyle(Theme.onSurface)
                Spacer()
                Button {
                    withAnimation(.easeInOut(duration: 0.22)) { sheetExpanded.toggle() }
                } label: {
                    Image(systemName: "chevron.down")
                        .rotationEffect(.degrees(sheetExpanded ? 0 : 180))
                        .foregroundStyle(Theme.onSurface)
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel(sheetExpanded ? "Collapse" : "Expand")
            }
            .padding(.top, 20)

            if sheetExpanded {
                VStack(alignment: .leading, spacing: 0) {
                    Text(state.trek?.location ?? "")
                        .font(.system(size: 12))
                        .foregroundStyle(Theme.onSurfaceVariant)
                        .padding(.top, 2)
                    if !stats.isEmpty {
                        Text(stats.joined(separator: "   ·   "))
                            .font(.system(size: 13, weight: .medium))
                            .foregroundStyle(Theme.onSurface)
                            .padding(.top, 10)
                    }
                    if let raw = state.trek?.detailsUrl, !raw.isEmpty, let url = URL(string: raw) {
                        Button { openURL(url) } label: {
                            Text("View details")
                                .font(.system(size: 14, weight: .medium))
                                .underline()
                                .foregroundStyle(Color(hex: 0x1A73E8))
                        }
                        .padding(.top, 8)
                    }
                }
                .transition(.opacity.combined(with: .move(edge: .bottom)))
                hikeButton.padding(.top, 20)
                // As on Android: no Download while the hike records.
                if !state.isTrekking { downloadButton.padding(.top, 16) }
            }
            Spacer().frame(height: 20)
        }
        .padding(.horizontal, 20)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(
            TopRoundedRectangle(radius: 14)
                .fill(Theme.background)
                .ignoresSafeArea(edges: .bottom)
        )
    }

    /// Android's Start Hike / Stop Hike. Start needs location: asked for here the
    /// first time (iOS's own prompt), and a refusal is said plainly, as on Android.
    private var hikeButton: some View {
        Button {
            if state.isTrekking {
                model.send(TrekDetailScreenUIEvent.OnStopHike.shared)
                return
            }
            switch CLLocationManager().authorizationStatus {
            case .notDetermined:
                _ = model.viewModel.getInitialLocation()
            case .denied, .restricted:
                showLocationSettings = true
            default:
                if let id = state.trek?.id {
                    model.send(TrekDetailScreenUIEvent.OnStartHike(trekId: id))
                }
            }
        } label: {
            Text(state.isTrekking ? "Stop Hike" : "Start Hike")
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(.white)
                .frame(maxWidth: .infinity, minHeight: 52)
                .background(Theme.primary, in: Capsule())
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .disabled(state.trek == nil)
    }

    /// Android's Download (the whole row while the planner is off, as on iOS). One
    /// download at a time, app-wide: disabled while any trek downloads; a second
    /// tap within a second is dropped. Start Hike joins it in phase 5.
    private var downloadButton: some View {
        let downloadingThis = state.trek != nil && state.downloadingTrekId == state.trek?.id
        let label = downloadingThis
            ? "Downloading… \(downloads.progress.map { "\($0)%" } ?? "")"
            : "Download"
        return Button {
            let now = Date()
            guard now.timeIntervalSince(lastDownloadTap) >= 1 else { return }
            lastDownloadTap = now
            model.download()
        } label: {
            Text(label)
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(Theme.onSurface)
                .frame(maxWidth: .infinity, minHeight: 52)
                .background(Theme.surface, in: Capsule())
                .overlay(Capsule().stroke(Theme.primary, lineWidth: 1.5))
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .disabled(state.downloadingTrekId != nil || state.trek == nil)
        .opacity(state.downloadingTrekId != nil && !downloadingThis ? 0.4 : 1)
    }

    /// "9.8 km + 2.1 km out · ↑ 1,240 m · Max 3,810 m", as on Android.
    private var stats: [String] {
        guard let view = state.routeView else { return [] }
        var parts = [String(format: "%.1f km", view.km) + (view.outKm > 0 ? String(format: " + %.1f km out", view.outKm) : "")]
        let profile = view.profile
        if profile.count >= 2 { parts.append("↑ \(Int(view.climbM).formatted()) m") }
        if let highest = profile.map({ $0.elevationM }).max() { parts.append("Max \(Int(highest).formatted()) m") }
        return parts
    }

    @ViewBuilder private var toast: some View {
        if let text = infoToast, state.errorToast == nil, localToast == nil {
            Text(text)
                .font(.callout)
                .lineLimit(3)
                .multilineTextAlignment(.center)
                .foregroundStyle(.white)
                .padding(.horizontal, 16).padding(.vertical, 12)
                .background(Color.black.opacity(0.8), in: Capsule())
                .padding(.horizontal, 24)
                .task(id: text) {
                    try? await Task.sleep(nanoseconds: 3_000_000_000)
                    infoToast = nil
                }
        } else if let text = state.errorToast ?? localToast {
            Text(text)
                .font(.callout)
                .lineLimit(3)
                .multilineTextAlignment(.center)
                .foregroundStyle(.white)
                .padding(.horizontal, 16).padding(.vertical, 12)
                .background(Color.red.opacity(0.9), in: Capsule())
                .task(id: text) {
                    try? await Task.sleep(nanoseconds: 3_000_000_000)
                    if state.errorToast != nil {
                        model.send(TrekDetailScreenUIEvent.ClearErrorToast.shared)
                    } else {
                        localToast = nil
                    }
                }
        }
    }
}

/// The trek's notice (routes file `message`): amber for a warning, tan for info.
private struct TrekMessageBanner: View {
    let message: RouteMessage
    let onClose: () -> Void

    var body: some View {
        let warning = message.type.lowercased() == "warning"
        // Dark text on the yellow in both themes, as on Android.
        let content = warning ? Color(hex: 0x3D2E00) : Color(hex: 0x795548)
        HStack(spacing: 10) {
            Image(systemName: warning ? "exclamationmark.triangle.fill" : "info.circle.fill")
                .foregroundStyle(content)
                .accessibilityLabel(warning ? "Warning" : "Info")
            Text(message.value)
                .font(.system(size: 13))
                .foregroundStyle(content)
                .padding(.vertical, 8)
            Spacer(minLength: 0)
            Button(action: onClose) {
                Image(systemName: "xmark").font(.system(size: 13, weight: .semibold)).foregroundStyle(content)
                    .frame(width: 40, height: 40)
            }
            .accessibilityLabel("Close")
        }
        .padding(.leading, 12)
        .padding(.vertical, 4)
        .background(warning ? Color(hex: 0xFFE08A) : Color(hex: 0xFFD180), in: RoundedRectangle(cornerRadius: 12))
    }
}

/// Android's PoiDetailCard: icon, name, kind, where it is on the route, height,
/// the mapper's extra tags.
struct PoiDetailCard: View {
    let poi: TrekPoi
    let onOtherPath: Bool
    let onDismiss: () -> Void

    var body: some View {
        let label = PoiCategory.shared.label(category: poi.category)
        HStack(alignment: .top, spacing: 12) {
            Image(poiIcon(poi.category)).resizable().frame(width: 34, height: 34)
            VStack(alignment: .leading, spacing: 2) {
                Text(poi.name ?? label)
                    .font(.system(size: 17, weight: .bold))
                    .foregroundStyle(Theme.onSurface)
                Text("\(label) · \(poi.readableType())")
                    .font(.system(size: 13)).foregroundStyle(Theme.onSurfaceVariant)
                Text(position)
                    .font(.system(size: 13)).foregroundStyle(Theme.onSurfaceVariant)
                    .padding(.top, 4)
                if let ele = poi.eleM {
                    Text("\(Int(ele.doubleValue)) m").font(.system(size: 13)).foregroundStyle(Theme.onSurfaceVariant)
                }
                let extras = poi.tags.filter { $0.key != "name" && $0.key != "name:en" }.sorted { $0.key < $1.key }
                if !extras.isEmpty {
                    VStack(alignment: .leading, spacing: 0) {
                        ForEach(extras, id: \.key) { key, value in
                            Text("\(key.replacingOccurrences(of: "_", with: " ")): \(value)")
                                .font(.system(size: 12)).foregroundStyle(Theme.onSurfaceVariant)
                        }
                    }
                    .padding(.top, 4)
                }
                if poi.approxCenter {
                    Text("Approximate position").font(.system(size: 11)).foregroundStyle(Theme.onSurfaceVariant)
                        .padding(.top, 4)
                }
            }
            Spacer(minLength: 0)
            Button(action: onDismiss) {
                Text("✕").font(.system(size: 15)).foregroundStyle(Theme.onSurfaceVariant)
                    .frame(width: 28, height: 28)
            }
            .accessibilityLabel("Close")
        }
        .padding(14)
        .background(Theme.background, in: RoundedRectangle(cornerRadius: 14))
    }

    private var position: String {
        if onOtherPath { return "On another path · \(poi.offsetM) m from it" }
        if poi.isOnRoute { return "km \(poi.distAlongKm) along · \(poi.offsetM) m off trail" }
        return "Near the trailhead · \(poi.offsetM) m off trail"
    }
}

/// Rounded top corners only (UnevenRoundedRectangle needs iOS 17; the app supports 16).
private struct TopRoundedRectangle: Shape {
    let radius: CGFloat
    func path(in rect: CGRect) -> Path {
        Path(UIBezierPath(roundedRect: rect, byRoundingCorners: [.topLeft, .topRight],
                          cornerRadii: CGSize(width: radius, height: radius)).cgPath)
    }
}

/// A box for the camera's centre: changing it does not redraw the screen.
private final class CameraCenter {
    var value: CLLocationCoordinate2D?
}

private struct BottomHeight: PreferenceKey {
    static var defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = max(value, nextValue()) }
}

extension Array {
    subscript(safe i: Int) -> Element? { indices.contains(i) ? self[i] : nil }
}
