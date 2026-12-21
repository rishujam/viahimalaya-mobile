# iOS app plan

Written 2026-12-22. The iOS app is still the template ("Hello" screen). The shared
module already compiles for iOS (`:shared:compileKotlinIosSimulatorArm64` passes);
what is missing is the platform pieces the shared code asks for, and the app on top.

## 0. Build setup: CocoaPods → Swift Package Manager (first task)

**Done 2026-12-22** (except removing the CocoaPods files, waiting for the user's yes):
the Kotlin CocoaPods plugin is gone; the framework is `Shared` (capital S: SKIE's
generated Swift read a lower-case `shared` as a Kotlin object's `.shared`); a
"Compile Kotlin Framework" Run Script phase runs `embedAndSignAppleFrameworkForXcode`;
Firebase Auth/Analytics/Crashlytics come from SPM (resolved 11.15.0). Fixed on the way
(the iOS build had never actually run): Room `@ConstructedBy` on both databases (KMP
needs it off Android), `Math.toRadians` in `DummyLocationEmitter` (Java-only), the
NSData interop in `FileDownloader.ios.kt`. The app builds for the simulator and shows
the template screen. Bundle id set to `com.via.himalaya`; the CocoaPods files were moved to the Trash (user's yes).

CocoaPods trunk goes read-only in December 2026; Firebase stopped publishing iOS
releases to CocoaPods in October 2026 (Firebase 12 is the last there) and now supports
only SPM or manual install. Mixing CocoaPods and SPM in one target causes build errors.

- Drop the Kotlin CocoaPods plugin from `shared/build.gradle.kts`; declare the iOS
  framework directly (`shared`, static) and use Kotlin's direct Xcode integration
  (a Run Script build phase calling `:shared:embedAndSignAppleFrameworkForXcode`).
- Native Firebase (Auth, Analytics, Crashlytics) via SPM in Xcode. GitLive stays in
  the shared module only: it wraps the native SDK but does not ship it, so the app
  must link the real Firebase. Keep Firebase's major version matched to GitLive's
  (GitLive 2.1.0, Sep 2024 → Firebase iOS 11.x). Upgrade both together later.
- Google Sign-In and Mapbox Maps via SPM when their phases come.
- Removed `Podfile`, `Podfile.lock`, `Pods/`, `iosApp.xcworkspace` (done 2026-12-22)
  to the Trash; open `iosApp.xcodeproj` from now on.

## 1. Shared part: missing on iOS

The shared code asks each platform for these. Android has them; iOS does not, so the
app would fail at start without them.

| # | Piece | Used for | iOS work |
|---|---|---|---|
| 1 | `LocationEmitter` | map position, hike recording, trailhead check | Core Location |
| 2 | `SensorListener` | barometer, motion, compass per hike point; battery | Core Motion, `CMAltimeter`, `UIDevice` |
| 3 | `OfflineMapManager` | download/remove a trek's tiles | Mapbox iOS SDK; written in Swift, handed to Koin |
| 4 | `PhotoStore` | shrink and keep "add a place" photos | UIKit image resize |
| 5 | `NetworkMonitor` | online check before uploads | `NWPathMonitor` |
| 6 | `HikeKeepAlive` | keep recording with the screen off | background location mode (no foreground service on iOS) |
| 7 | `ApiConfig` | API host and key | from Info.plist / xcconfig, like Android's BuildConfig |
| 8 | Permission check | location permission state (`PermissionUtil` is androidMain) | iOS version |
| 9 | Startup wiring | Koin start, ViewModel access | `initKoin` from Swift with the iOS bindings; helpers to get each ViewModel; SKIE already turns Flows into Swift async sequences |
| 10 | Firebase linking | Auth, Analytics, Crashlytics | SPM packages (step 0), `GoogleService-Info.plist`, `FirebaseApp.configure()` |
| 11 | Trek download flow | lives in Android's `TrekDownloadService` | move the steps into shared code so iOS reuses them |
| 12 | Trek upgrade after an app update | Android `TrekUpgradeJobService` | the shared call exists; run it at launch / as a background task |

## 2. iOS-only work (not UI)

- Google Sign-In (GoogleSignIn SDK) → ID token → shared Firebase sign-in; URL scheme.
- Mapbox Maps for iOS: SDK, access token, offline TileStore.
- Info.plist: location usage strings, background location, motion, camera and photos.
- Background hike recording: `allowsBackgroundLocationUpdates`, the blue indicator.
  Later: a Live Activity version of the progress bar on the lock screen.
- Background trek downloads (finish when the user leaves the app).
- App Store: privacy manifest (`PrivacyInfo.xcprivacy`), privacy labels, signing, TestFlight.

## 3. UI (SwiftUI, matching Android)

1. Bottom tabs: Explore, Downloads, Profile.
2. Sign-in.
3. Explore: search bar ("Search treks or filter by place"), trek cards (with the
   "No image" state), request-a-trek banner and dialog.
4. Trek detail: map with the route, yellow rough sections, tappable other paths, POIs,
   route hint, trailhead sheet; elevation slider; download; Start/Stop hike with the
   "not at the trailhead" prompt.
5. Trek plan (camp wheel).
6. Add a place: location picker, camera/photo, form.
7. Downloaded treks.
8. Profile, About, app update prompts.
9. Theme and buttons.

## Order

1. Starts and signs in: step 0, shared items 7, 9, 10, stand-ins for 1–5, Google sign-in.
2. Browse: Explore, Profile, About, real network check.
3. Map: Mapbox, Trek detail (no recording), Trek plan.
4. Offline: download flow into shared, iOS offline maps, background downloads, Downloads screen.
5. Recording: real location and sensors, background location (hike uploads already run from shared code).
6. Add a place: photos, location picker.
7. Ship: privacy manifest and labels, TestFlight; optionally the Live Activity.
