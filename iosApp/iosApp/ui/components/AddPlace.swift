import SwiftUI
import PhotosUI
import CoreLocation
import Shared

/// The shared AddPoiViewModel for one trek screen, as Android's TrekDetailScreen
/// holds it. Cleared with the screen.
@MainActor
final class AddPoiModel: ObservableObject {
    @Published private(set) var state: AddPoiUiState
    let viewModel: AddPoiViewModel
    private let scope = ScreenScope()

    init() {
        viewModel = IosApp.shared.addPoiViewModel(scope: scope)
        state = viewModel.state.value
        Task { [weak self] in
            guard let flow = self?.viewModel.state else { return }
            for await next in flow { self?.state = next }
        }
    }

    deinit { scope.clear() }

    /// Location permission as the shared code means it: granted, so the emitter may be asked.
    static var canUseLocation: Bool {
        switch CLLocationManager().authorizationStatus {
        case .authorizedAlways, .authorizedWhenInUse: return true
        default: return false
        }
    }
}

/// The small round button on the trek screen, styled like the back button across from it.
struct AddPlaceButton: View {
    let enabled: Bool
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            Image(systemName: "mappin.and.ellipse")
                .font(.system(size: 20, weight: .semibold))
                .foregroundStyle(enabled ? .black : .gray)
                .frame(width: 48, height: 48)
                .background(.white, in: Circle())
        }
        .disabled(!enabled)
        .accessibilityLabel("Add a place")
    }
}

/// Android's "Location permission required" dialog, for when location was refused:
/// iOS asks only once, so the way back is the app's page in Settings.
extension View {
    func locationSettingsAlert(isPresented: Binding<Bool>) -> some View {
        alert("Location permission required", isPresented: isPresented) {
            Button("Settings") {
                if let url = URL(string: UIApplication.openSettingsURLString) {
                    UIApplication.shared.open(url)
                }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("If you want to navigate a hike, you need to grant location permission.")
        }
    }

    /// Location refused (or restricted): the dialog above is the answer, not a request.
    static var locationRefused: Bool {
        let status = CLLocationManager().authorizationStatus
        return status == .denied || status == .restricted
    }
}

/// The GPS button above "Add a place": back to where the user is. Same style.
struct LocateMeButton: View {
    let enabled: Bool
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            Image(systemName: "location")
                .font(.system(size: 20, weight: .semibold))
                .foregroundStyle(enabled ? .black : .gray)
                .frame(width: 48, height: 48)
                .background(.white, in: Circle())
        }
        .disabled(!enabled)
        .accessibilityLabel("My location")
    }
}

/// Android's AddPoiDialog: a photo, a note, where it is, and agreement to the
/// terms. A sheet a stray swipe cannot close, since that would throw away a photo
/// and a typed note. The draft lives in the ViewModel, so the sheet can go while
/// the pin is placed and come back as it was.
struct AddPoiForm: View {
    let state: AddPoiUiState
    let viewModel: AddPoiViewModel
    @Environment(\.openURL) private var openURL
    @State private var pickedItem: PhotosPickerItem?
    @State private var showCamera = false
    @State private var showLibrary = false
    @State private var note = ""
    /// The chosen photo, held here: the temporary file goes while Save runs.
    @State private var preview: UIImage?
    @State private var showLocationSettings = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    photoSection
                    noteField
                    locationSection
                    termsSection
                }
                .padding(20)
            }
            .background(Theme.background)
            .navigationTitle("Add a place")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") {
                        removeTemporary(state.photoUri)
                        viewModel.dismiss()
                    }
                    .disabled(state.isSaving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(state.isSaving ? "Saving…" : "Save") { viewModel.save() }
                        .disabled(!state.canSave)
                }
            }
        }
        .interactiveDismissDisabled(true)
        .locationSettingsAlert(isPresented: $showLocationSettings)
        .onAppear { loadPreview(state.photoUri) }
        .onChange(of: state.photoUri) { loadPreview($0) }
        .photosPicker(isPresented: $showLibrary, selection: $pickedItem, matching: .images)
        .onChange(of: pickedItem) { item in
            guard let item else { return }
            Task {
                // The raw file (often HEIC); the shared PhotoStore redraws it.
                if let data = try? await item.loadTransferable(type: Data.self),
                   let path = writeTemporary(data) {
                    removeTemporary(state.photoUri)
                    viewModel.onPhotoChosen(uri: path)
                }
                pickedItem = nil
            }
        }
        .fullScreenCover(isPresented: $showCamera) {
            CameraPicker { image in
                if let data = image.jpegData(compressionQuality: 0.95), let path = writeTemporary(data) {
                    removeTemporary(state.photoUri)
                    viewModel.onPhotoChosen(uri: path)
                }
            }
            .ignoresSafeArea()
        }
    }

    private var photoSection: some View {
        VStack(spacing: 8) {
            if state.photoUri != nil, let image = preview {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
                    .frame(maxWidth: .infinity, minHeight: 180, maxHeight: 180)
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                    .allowsHitTesting(false)
                    .accessibilityLabel("The photo you chose")
            }
            HStack(spacing: 8) {
                if UIImagePickerController.isSourceTypeAvailable(.camera) {
                    photoButton(state.photoUri == nil ? "Take photo" : "Retake") { showCamera = true }
                }
                photoButton(state.photoUri == nil ? "Choose photo" : "Choose another") { showLibrary = true }
            }
        }
    }

    private func photoButton(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 13, weight: .semibold))
                .lineLimit(1)
                .foregroundStyle(Theme.onSurface)
                .frame(maxWidth: .infinity, minHeight: 40)
                .overlay(Capsule().stroke(Theme.primary, lineWidth: 1.5))
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }

    private var noteField: some View {
        let max = Int(CustomPoiRules.shared.MAX_NOTE_CHARS)
        return VStack(alignment: .trailing, spacing: 4) {
            // Its own text, passed on: reading back the shared state on each key
            // lost letters when typing fast (the state arrives a moment later).
            TextField(
                "What is here? Water, space to camp, a view… (optional)",
                text: $note,
                axis: .vertical
            )
            .onChange(of: note) { value in
                let capped = String(value.prefix(max))
                if capped != value { note = capped }
                viewModel.onNoteChanged(value: capped)
            }
            .onAppear { note = state.note }
            .lineLimit(2...4)
            .textInputAutocapitalization(.sentences)
            .padding(12)
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(Theme.onSurfaceVariant.opacity(0.5)))
            Text("\(note.count)/\(max)")
                .font(.system(size: 12))
                .foregroundStyle(Theme.onSurfaceVariant)
        }
    }

    private var locationSection: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text("Location")
                .font(.system(size: 13, weight: .medium))
                .foregroundStyle(Theme.onSurfaceVariant)
            Text(locationText)
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(Theme.onSurface)
            if let location = state.location {
                Text(describe(location))
                    .font(.system(size: 12))
                    .foregroundStyle(Theme.onSurfaceVariant)
            }
            if let message = state.locationMessage {
                Text(message)
                    .font(.system(size: 12))
                    .foregroundStyle(.red)
                    .padding(.top, 4)
            }
            HStack(spacing: 16) {
                Button("Edit") { viewModel.startPicking() }
                Button("Use current location") {
                    if Self.locationRefused { showLocationSettings = true }
                    viewModel.useCurrentLocation(canUseLocation: AddPoiModel.canUseLocation)
                }
                .disabled(state.isLocating)
            }
            .font(.system(size: 15, weight: .medium))
            .padding(.top, 6)
        }
    }

    private var locationText: String {
        if let location = state.location { return formatCoordinates(location.lat, location.lon) }
        return state.isLocating ? "Getting your location…" : "Not set"
    }

    private func describe(_ location: PoiLocation) -> String {
        guard location.source == LocationSource.shared.GPS else { return "Placed on the map" }
        let accuracy = location.accuracyM.map { " · about \(Int($0.doubleValue.rounded())) m" } ?? ""
        return "Your current location\(accuracy)"
    }

    @ViewBuilder private var termsSection: some View {
        if state.termsAgreedBefore {
            // Agreed on an earlier save: no checkbox, but still say what saving means.
            VStack(alignment: .leading, spacing: 4) {
                Text("By saving you agree ViaHimalaya may show this photo to other users.")
                    .font(.system(size: 12))
                    .foregroundStyle(Theme.onSurfaceVariant)
                termsLink
            }
        } else {
            VStack(alignment: .leading, spacing: 4) {
                Button { viewModel.onTermsChecked(checked: !state.termsChecked) } label: {
                    HStack(alignment: .top, spacing: 10) {
                        Image(systemName: state.termsChecked ? "checkmark.square.fill" : "square")
                            .font(.system(size: 20))
                            .foregroundStyle(state.termsChecked ? Theme.primary : Theme.onSurfaceVariant)
                        Text("I took this photo, or have permission to share it, and I agree ViaHimalaya may show it to other users.")
                            .font(.system(size: 13))
                            .foregroundStyle(Theme.onSurface)
                            .multilineTextAlignment(.leading)
                    }
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(state.termsChecked ? .isSelected : [])
                termsLink.padding(.leading, 30)
            }
        }
    }

    private var termsLink: some View {
        Button {
            if let url = URL(string: CustomPoiRules.shared.CONTENT_TERMS_URL) { openURL(url) }
        } label: {
            Text("Read the Content Terms")
                .font(.system(size: 13, weight: .medium))
                .underline()
                .foregroundStyle(Color(hex: 0x1A73E8))
        }
    }

    private func loadPreview(_ path: String?) {
        guard let path else { preview = nil; return }
        if let image = UIImage(contentsOfFile: path) { preview = image }
    }

    /// A photo replaced or abandoned: its temporary copy is no longer needed.
    private func removeTemporary(_ path: String?) {
        guard let path, path.hasPrefix(FileManager.default.temporaryDirectory.path) else { return }
        try? FileManager.default.removeItem(atPath: path)
    }

    /// The photo goes to the temporary folder; the shared PhotoStore makes the
    /// small copy and removes this one.
    private func writeTemporary(_ data: Data) -> String? {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("poi-\(UUID().uuidString)")
        do { try data.write(to: url); return url.path } catch { return nil }
    }
}

/// Android's PoiLocationPicker: the pin stays over the middle of the map and the
/// user moves the map under it. Greyed where a place cannot be added.
struct PoiPinPicker: View {
    let center: CLLocationCoordinate2D?
    let boundingBox: [KotlinDouble]
    let onConfirm: (CLLocationCoordinate2D) -> Void
    let onCancel: () -> Void

    private var isInside: Bool {
        guard let c = center else { return false }
        // Kotlin's default padding does not reach Swift: passed as the shared code uses it.
        return TrekArea.shared.contains(lat: c.latitude, lon: c.longitude, boundingBox: boundingBox,
                                        paddingM: TrekArea.shared.PADDING_M)
    }

    var body: some View {
        ZStack(alignment: .bottom) {
            // The tip on the map's centre: the map fills the screen, edges included.
            Image(systemName: "mappin")
                .font(.system(size: 44, weight: .bold))
                .foregroundStyle(isInside ? Color.red : Color.gray)
                .opacity(isInside ? 1 : 0.55)
                .shadow(radius: 2)
                .offset(y: -22)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .ignoresSafeArea()
                .allowsHitTesting(false)
                .accessibilityLabel("Pin")

            VStack(alignment: .leading, spacing: 4) {
                Text("Move the map so the pin is on the place")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(Theme.onSurface)
                Text(caption)
                    .font(.system(size: 13))
                    .foregroundStyle(center != nil && !isInside ? .red : Theme.onSurfaceVariant)
                HStack(spacing: 12) {
                    Button(action: onCancel) {
                        Text("Cancel")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(Theme.onSurface)
                            .frame(maxWidth: .infinity, minHeight: 48)
                            .overlay(Capsule().stroke(Theme.primary, lineWidth: 1.5))
                            .contentShape(Capsule())
                    }
                    Button { if let c = center { onConfirm(c) } } label: {
                        Text("Select")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(.white)
                            .frame(maxWidth: .infinity, minHeight: 48)
                            .background(Theme.primary.opacity(isInside ? 1 : 0.4), in: Capsule())
                            .contentShape(Capsule())
                    }
                    .disabled(!isInside)
                }
                .buttonStyle(.plain)
                .padding(.top, 10)
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 18)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Theme.background, in: RoundedRectangle(cornerRadius: 14))
            .padding(.horizontal, 8)
            .padding(.bottom, 8)
        }
    }

    private var caption: String {
        guard let c = center else { return " " }
        return isInside ? formatCoordinates(c.latitude, c.longitude) : "This spot is outside the trekking area"
    }
}

/// The system camera. No photo library access is needed for it; the camera
/// permission is asked by iOS the first time (NSCameraUsageDescription).
private struct CameraPicker: UIViewControllerRepresentable {
    let onImage: (UIImage) -> Void
    @Environment(\.dismiss) private var dismiss

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ controller: UIImagePickerController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        let parent: CameraPicker
        init(_ parent: CameraPicker) { self.parent = parent }

        func imagePickerController(_ picker: UIImagePickerController,
                                   didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
            if let image = info[.originalImage] as? UIImage { parent.onImage(image) }
            parent.dismiss()
        }

        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) { parent.dismiss() }
    }
}

/// Five decimals is about a metre; a fixed locale, so a comma never stands in for the point.
func formatCoordinates(_ lat: Double, _ lon: Double) -> String {
    String(format: "%.5f, %.5f", locale: Locale(identifier: "en_US_POSIX"), lat, lon)
}
