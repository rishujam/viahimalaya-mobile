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
5. ~~Trek plan (camp wheel).~~ Not on iOS (user, 2026-12-25).
6. Add a place: location picker, camera/photo, form.
7. Downloaded treks.
8. Profile, About, app update prompts.
9. Theme and buttons.

## Order

1. Starts and signs in: step 0, shared items 7, 9, 10, stand-ins for 1–5, Google sign-in.
2. Browse: Explore, Profile, About, real network check.
3. Map: Mapbox, Trek detail (no recording). (Trek plan dropped for iOS, 2026-12-25.)
4. Offline: download flow into shared, iOS offline maps, background downloads, Downloads screen.
5. Recording: real location and sensors, background location (hike uploads already run from shared code).
6. Add a place: photos, location picker.
7. Ship: privacy manifest and labels, TestFlight; optionally the Live Activity.

## Progress log

- **2026-12-22, Firebase + Google sign-in (phase 1):** `GoogleService-Info.plist` in the
  app bundle (gitignored). `iOSApp.swift` runs `FirebaseApp.configure()`, sets
  `GIDConfiguration` from Firebase's client id, then `IosApp.start()` (iosMain
  `com.via.himalaya.ios.IosApp`: starts Koin, hands out ViewModels). GoogleSignIn-iOS
  8.0.0 via SPM; URL scheme = `REVERSED_CLIENT_ID` in Info.plist. `AuthModel.swift`
  mirrors the shared `AuthViewModel` (SKIE flow) and runs Google's sheet; the shared
  sign-in now takes the access token too (iOS gives one; Android passes null).
  `SignInView` / a signed-in stand-in in `ContentView`. Verified up to Google's
  "wants to use google.com" prompt in the simulator; the sign-in itself is the user's.
- Open: the home-screen name is still "iosApp" (CFBundleDisplayName);
  `UIRequiredDeviceCapabilities` still says armv7 (template) - set arm64 before TestFlight.
- **2026-12-22, phase 2 (browse):** home-screen name "ViaHimalaya"; device capability
  arm64. API key: `iosApp/Configuration/Secrets.xcconfig` (gitignored; one line
  `VIAHIMALAYA_API_KEY = …`, same key as local.properties) → `Config.xcconfig` (base
  config of the target) → Info.plist `ViaHimalayaApiKey` → `IosApp.start(baseUrl, apiKey,
  networkMonitor)`. `IosNetworkMonitor` (NWPathMonitor) is the real network check.
  `UnavailableOfflineMapManager` (iosMain) stands in until phase 4: Koin cannot build
  TrekRepositoryImpl without one. App config refreshed once at start. Screens: tabs
  (Explore, Profile), Explore (search with 1 s wait, paging, banner + request dialog,
  toasts), TrekCard ("No image" state), Profile (stats, About, Sign out), About (credits
  verbatim). Not yet: tapping a card (trek detail, phase 3), "Downloaded Treks" row
  (phase 4), app update prompts (the server's versions are Android version codes).
- **2026-12-24:** sign-in screen matches Android (photo + logo badge, "Continue with
  Google", terms line; `Theme.swift` holds Android's colours). Explore cards match
  Android's carousel: focused card full width, others inset 16 pt, blurred 8, 60 %
  opacity; snap per card (iOS 17+); names wrap to 2 lines. Photos sit in overlays so a
  crop can't widen the layout (the cause of cut names and square corners). Debug-only
  launch argument `-previewWithoutSignIn` opens the tabs without signing in (simulator
  checks). Google sign-in verified on a real iPhone. Open: Sign in with Apple (App Store
  guideline 4.8; needs the paid developer account).
- **2026-12-24, phase 3 step 1 (map):** Mapbox Maps iOS 11.37.1 via SPM (public download,
  no secret token; resolve with `-packageAuthorizationProvider netrc`, the keychain
  lookup hangs). `MAPBOX_ACCESS_TOKEN` (the Android pk. token) in Secrets.xcconfig →
  Info.plist `MBXAccessToken`. iosMain: `IosLocationEmitter` (Core Location, asks
  when-in-use permission itself, 10 m filter), stand-ins `BatteryOnlySensorListener` and
  `NoKeepAlive` (phase 5), `ScreenScope` (a ViewModelStore per Swift screen, cleared on
  dismiss) and `IosApp.trekDetailViewModel`. POI and trekker icons converted from the
  Android vectors to SVG assets. Swift: `TrekDetailView` (map, back, POI card, trek
  notice, bottom sheet with name/place/stats/View details), `TrekMapView` (satellite
  style, other paths, route, rough sections, POIs, user dot, tap → OnMapTap). Next:
  elevation slider, route hint + trailhead sheet + area prompt, then Trek plan.
  Start Hike / Download / Add a place wait for phases 4–6.
- **2026-12-24, phase 3 step 2 (elevation slider):** `ElevationSlider.swift`, a port of
  Android's: vertical profile on the right (trailhead at the bottom), walked part in
  primary, readout + thumb follow the finger. While held: POIs hidden, trekker icon at
  the point, camera follows it, map taps ignored. Ends just above the notice + sheet
  (measured with a preference). VoiceOver: swipe up/down moves it in 5 % steps.
- **2026-12-25, phase 3 step 3 (route hint + trailhead sheet):** `RouteHint.swift`:
  `RouteHintPin` (bubble + pin, fade in, 3 s, fade out → ClearRouteHint) as a Mapbox
  view annotation, and `TrailheadSheet` (Use this route as / Start route / End route /
  Cancel). The hint waits for the map's first idle, glides to the pin (0.8 s), sends
  RouteHintShown, and pulses the lighter paths (opacity and width stepped by hand,
  0.4 ↔ 1 every 0.6 s). Skipped (kept for next time) when the map opens on the user at
  the trailhead. Checked on Kuari Pass: hint shows, tapping the Pangarchulla path adds
  it (20.9 → 27.0 km). Trailhead sheet built but not yet seen on a trek in the simulator.
- **2026-12-25, phase 3 step 4 (area prompt):** `AreaPrompt.swift`, orange "You are not in
  the trekking area" 80 pt from the top; shows each time `showAreaPrompt` turns true,
  fades after 3 s or swipes away either side, then ClearAreaPrompt. Checked in the
  simulator with the location set to Delhi. Next: Trek plan screen (camp wheel).
  Fix (same day): the prompt came seconds late on a real iPhone. The one-shot fix asked
  Core Location for its best accuracy, so it waited for GPS. Now `IosLocationEmitter`
  uses the phone's last fix when it is ≤ 2 min old and ≤ 100 m, else asks at 100 m
  accuracy. The live stream (user dot, recording) still asks for the best.
- **2026-12-25:** phase 3 closed. The user verified each step on a real iPhone. The Trek
  plan screen is not needed on iOS (user's decision). Next: phase 4, offline downloads.
- **2026-12-25, phase 4 (offline downloads):**
  - Shared: `domain/TrekDownloader` is one run of Download (fetch, routes + style + tiles,
    download_complete / failed / cancelled events, a 0-100 `progress` flow).
    Android's `TrekDownloadService` now calls it and only adds the notification; the
    gate stays claimed in onStartCommand there. `runExclusive` claims the gate itself (iOS).
  - iosMain: `IosOfflineMapManager` (same bounds + 0.002° buffer and zooms as Android)
    over `MapboxOfflineBridge`, which Swift implements (`MapboxOffline.swift`, MapboxMaps
    is Swift-only). `IosApp.start` takes it; also runs `refreshDownloadedTreks()` at
    launch when online (Android's upgrade job). `UnavailableOfflineMapManager` gone.
  - Swift: `Downloads` (runs `IosApp.download` in the app scope, background-task time,
    a local notification at the end, shown in the foreground too), Download button on
    the trek sheet ("Downloading… N%", disabled while any trek downloads, 1 s
    debounce), `DownloadsView` (Profile → Downloaded Treks; delete button; opens the
    trek with source "downloads").
  - Checked in the simulator: Friendship Peak downloaded (85 MB of map data), listed,
    reopened from Downloads. Shared unit tests and the Android build pass.
  - Limit: iOS gives a backgrounded app a few minutes at most; a longer download
    pauses until the app is opened again. Not yet tried with no signal on a phone.
- **2026-12-25, decision:** download progress stays on the Download button + a
  notification at the end (iOS notifications cannot show a live progress bar). The
  Live Activity (widget extension, iOS 16.1+) waits for phase 5: the hike's ongoing
  notification (distance, progress bar, lock screen) needs it; download progress can
  reuse it then.
- **2026-12-25, offline fixes (user's iPhone):** (1) with no internet, Explore showed
  iOS's raw NSURLError as a giant toast: `downloadFailureReason` now knows iOS's
  wording (-1009 offline, -1003/-1004/-1005), so it becomes "No internet connection.
  Connect and try again." (also fixes the iOS `reason` in download_failed); the toast
  is capped at 3 lines. (2) Offline at launch opens on Profile, as on Android.
  `IosNetworkMonitor` is now one shared instance that waits (≤ 0.5 s) for its first
  answer; before, a check at launch always said online.
- **2026-12-25, phase 5 (hike recording), simulator:** Start Hike / Stop Hike on the
  trek sheet (Download hidden while recording, as on Android); location asked on the
  first tap, a refusal said in a toast. Recording runs with the screen off: background
  location (`UIBackgroundModes` location, fitness type, no auto-pause), sensors
  (`IosSensorListener`: accelerometer, gyro, magnetometer, barometer height, battery).
  Android's ongoing notification is a Live Activity (`HikeActivity` widget extension,
  iOS 16.1+): trek name, "X of Y km" / "Off trail", progress bar, Stop (iOS 17+), Dynamic
  Island; a tap opens the trek (viahimalaya://trek/<id>). Upload is the shared sync that
  runs when Explore opens, as on Android.
  - Bug found and fixed: the live location stream's delegate was freed after the first
    fix (Core Location keeps delegates weakly), so only one point was saved. Now held
    while the stream runs. Checked: 61 points over 3 km, phone locked, then Stop from
    the lock screen; the app showed Start Hike again.
  - Simulator has no motion sensors or barometer, so `rawSensors` was empty there;
    needs a check on the iPhone.
  - Limits: iOS ends a Live Activity after 8 hours (recording carries on); Stop on the
    lock screen needs iOS 17.

### Local test trek on the iPhone (2026-12-25)
"Test Trail (local)" (`testtrail_0`, the same 8 Pune points and row as on the Pixel) written into
the app's own storage on the iPhone 12 mini, not the database: a TrekDetail row added to
`Documents/trek_db` (WAL checkpointed, `-wal`/`-shm` replaced by empty files) and
`Documents/testtrail_0_routes.json`, both via `xcrun devicectl device copy to --domain-type
appDataContainer --domain-identifier com.via.himalaya`. Backup of the phone's original trek_db
(+wal/shm) in the session scratchpad (`iosdevicedb/backup`). Deleting or reinstalling the app
removes it.

Phase 5 verified on the iPhone 12 mini (2026-12-25): hike recording on Test Trail (local), tested by the user.

- **2026-12-25, phase 6 (add a place), simulator:** `IosPhotoStore` (iosMain): UIImage redrawn
  at <= 1,600 px (orientation applied, no EXIF GPS or camera model), JPEG 0.85 -> 0.55 until
  <= 1 MB, in `Documents/custom_poi_photos/<id>.jpg`; the path stored is relative to Documents
  (the app folder moves on updates); the temporary source is removed. Bound in IosApp, plus
  `addPoiViewModel(scope)` and `syncAddedPlaces()` (called on every scenePhase .active, as
  Android's onStart). `AddPlace.swift`: round button above the sheet (bottom left); the form
  as a sheet that a swipe cannot close (photo: PhotosPicker, no permission; camera:
  UIImagePickerController, `NSCameraUsageDescription` added); note with its own text state
  (reading the shared state back per key lost letters); location with Edit / Use current
  location; terms checkbox (or the one-line notice once agreed) and link; Save / Cancel.
  `PoiPinPicker`: fixed pin over the map centre, read from `onCameraChanged` (kept in a box,
  published only while picking), greyed outside the area, Select / Cancel; map taps and the
  POI card off while picking. Simulator checks: GPS fill (about 5 m), "outside the trekking
  area", photo chosen, pin placed, saved (CustomPoi row: trek, map, note, terms version;
  photo 1,600 x 1,063, 386 KB, no GPS), terms remembered on the second save. Not checked
  in the simulator: the camera, the upload (preview mode has no signed-in user).

- **2026-12-25, GPS button (iOS and Android):** shared `LocateMe` event (fresh fix; in the area -> `recenterOn`, the screen glides there at zoom 16, pitch 45, then `ClearRecenter`; outside -> the existing area prompt, also while a hike records; no fix -> toast; Android's settings dialog on SettingDisabled). Round button above "Add a place" on both (`LocateMeButton`; Android `ic_my_location.xml`, iOS SF Symbol `location`), permission handled as Start Hike. Simulator: prompt outside Sar Pass, recentre inside. Android built, not run.

- **2026-12-25, parity pass before phase 7:** iOS gained (1) update prompts from app_config `app_update_ios` (served as `app_update` for `?platform=ios`; the app acts on it only when the reply says `platform: ios`, so the old server's Android row can't lock iOS out; Update opens the App Store updates page until `appStoreId` in ContentView.swift is set); `banner_ios` likewise; (2) Android's "Location permission required" dialog with Settings (Start Hike, GPS button, Use current location); (3) `app_started` + Analytics user id at launch; (4) Crashlytics dSYM upload build step (Release only, never fails a build). Server change in viahimalaya-web `src/app/api/app-config/route.ts`, not deployed.

- **2026-12-25, iOS folders like Android's packages:** `iosApp/iosApp/` now has auth/, navigation/ (MainTabs, split from ContentView), service/ (Live Activity, offline maps), ui/ (Theme), ui/components/ (incl. AppUpdatePrompts, split from ContentView), ui/screens/ (each screen with its model), util/. Moved on disk and in the Xcode project together; HikeActivityAttributes still in both targets. Server app-config change deployed and both iOS rows added (user, 2026-12-25).

- **2026-12-25, phase 7 started:** app icon (Android's ic_logo redrawn at 1024, single-size AppIcon); PrivacyInfo.xcprivacy (app's collected data as the privacy policy lists it, no tracking; required-reason APIs from the Shared framework: FileTimestamp C617.1, DiskSpace E174.1, SystemBootTime 35F9.1, UserDefaults CA92.1); ITSAppUsesNonExemptEncryption false; iPhone only (user); version 1.0 build 1 (user). Release device build compiles. Open for App Store (not internal TestFlight): Sign in with Apple, in-app account deletion, iOS wording in the privacy policy.

- **2026-12-25, Sign in with Apple (iOS only):** shared `signInWithApple` (OAuthProvider apple.com + raw nonce; same Firebase user as Google; Apple's first-time name saved with updateProfile; one-account-per-email collision -> "This email already uses Google sign-in…"), `onAppleIdToken`; AuthModel nonce (SHA-256) + SignInWithAppleButton(.continue) above Google; `iosApp/iosApp.entitlements` (applesignin Default); sign_in_failed gets `provider`. Apple provider enabled in Firebase (user). Privacy policy names Apple sign-in and Hide My Email (not deployed). Not yet tried on a device.
- **2026-12-25, in-app account deletion (iPhone):** Profile → Delete account → confirm → a fresh sign-in with the account's provider (Apple if apple.com is linked, else Google) → shared `AuthRepository.deleteAccountWith{Google,Apple}` re-authenticates and deletes the Firebase user only. Server data (hikes, custom places, reviews, feedback) is kept on purpose (user's decision); the privacy policy 5.2/5.3 says so. Apple users: `Auth.auth().revokeToken(withAuthorizationCode:)` before deleting; a failure is sent as `account_delete_failed` step apple_revoke and the deletion goes on. Revocation needs the Apple key (Key ID, private key, Team ID) in Firebase → Authentication → Apple. Events: `account_deleted` (provider), `account_delete_failed` (step). Android: not yet; it needs only a button calling the same AuthViewModel functions. When custom places become public, show a deleted user's places as anonymous.
- **2026-12-25, account deletion verified on the user's iPhone:** account deleted, gone from Firebase Users and from the Apple ID's Sign in with Apple list (revocation works). Firebase Apple provider: Services ID `com.via.himalaya.signin` (return URL viahimalaya-d673d.firebaseapp.com/__/auth/handler), Team ID 7A62M8DUW6, key kept by the user outside the repos. Privacy policy 5.2/5.3 deployed.
- **2026-12-25:** App Store Connect app created; App Store ID 6852180285 set in AppUpdatePrompts.swift.
- **2026-12-26:** build 1.0 (1) uploaded from Xcode Organizer and installed on the user's iPhone through TestFlight (internal testing). Upload log's 6 "Upload Symbols Failed" lines are the prebuilt frameworks without dSYMs (harmless). Export option manageAppVersionAndBuildNumber is on, so Xcode raises the build number on later uploads.
- **2026-12-26:** Test Trail (local) added again to the TestFlight install on the iPhone 12 mini (same method; devicectl can reach the TestFlight app's container). Backup of the phone's trek_db before the change: scratchpad iosdevicedb2/backup.
- **2026-12-26:** 1.0 (1) submitted for App Review, manual release. Availability: India, Indonesia, Malaysia, Nepal, Pakistan (no EU, so no DSA trader setup; no China, so its compliance rows are ignored). Free. Sign-in required left unticked (no demo account; notes explain Sign in with Apple). Listing text in APP_STORE_LISTING.md; screenshots in ../appstore-screenshots (6.3in copies uploaded).
