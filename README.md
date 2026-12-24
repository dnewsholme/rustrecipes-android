# RustRecipes Android

Lightweight native Android shell for **RustRecipes** that loads your self-hosted RustRecipes web app in a WebView while replacing Chromium's Android Web Bluetooth layer with **pure native Android `BluetoothGatt` / `BluetoothLeScanner`** and adding **background cook tracking with Android 16+ Live Updates**.

## Why this exists

On Android 17 (`CP4A.261205.008.B2`), Chromium's Android Web Bluetooth wrapper (reproduced across Chrome 159, Brave 159, and Chrome Beta 161) hangs on `readValue()` / `startNotifications()` with a `NullPointerException` in `BluetoothGattCharacteristicWrapper.a`. Native Android `BluetoothGatt` works cleanly on the exact same device and probe.

## Features

- **First-launch server URL prompt:** Point the app at any HTTPS RustRecipes instance (`SharedPreferences`-persisted, changeable anytime via `window.RustRecipesNativeBle.changeServerUrl()`).
- **Web/UI parity:** Because the WebView loads your live server URL directly, all frontend, recipe, chart, API, and decoder updates deploy automatically with zero APK reinstalls.
- **Native BLE bridge (`window.RustRecipesNativeBle`):**
  - Passive BLE scanning (`BluetoothLeScanner`)
  - Direct GATT (`connect`, `disconnect`, `read`, `write`, `startNotifications`, `stopNotifications`)
  - Events emitted to `window.__rrNativeBleEvent(event)`
- **Background cook tracking + Android 16/17 Live Updates:**
  - Foreground service (`foregroundServiceType="connectedDevice"`)
  - Promoted ongoing notification (`POST_PROMOTED_NOTIFICATIONS`, `setRequestPromotedOngoing(true)`, `Notification.ProgressStyle`) showing live core temp & predicted ETA in the status bar pill and lock screen.
- **Android Share menu:** Accepts `text/plain` URLs and `text/csv` files.
- **Automatic APK update checks:** Checks GitHub/Forgejo `/releases/latest` (`UpdateChecker.kt`) and downloads/launches the APK installer via `FileProvider`. Also works seamlessly with **Obtainium**.

## Self-Hosting: OIDC / Pocket ID / Google OAuth Login

Passkey-only identity providers like **Pocket ID** reject WebView WebAuthn origins (`android:apk-key-hash:...`) with `401 Error validating origin` because they strictly validate against their web `APP_URL`.

To make OIDC, Pocket ID, and Google OAuth work seamlessly for **any** self-hosted instance:
1. Run an up-to-date **RustRecipes** server that includes the `?mobile=1` Custom Tab callback handoff (`finish_sso_login_or_mfa` in `src/main.rs`).
2. Configure OIDC / Pocket ID / Google OAuth on your **RustRecipes server** as usual (no extra Android redirect URIs or `assetlinks.json` changes are needed on Pocket ID).
3. Inside the Android app, tapping **Sign in with OIDC** or **Sign in with Google**:
   - Intercepts `/login/oidc` or `/login/google`, appends `?mobile=1`, and opens a **Chrome Custom Tab** so your browser's native passkey support works without errors.
   - After authentication, RustRecipes redirects to `rustrecipes://auth/callback?set_cookie=...`, which the app stores in its WebView `CookieManager` and reloads your instance logged in.
4. *(Alternative)* Local email/password sign-in and one-time access tokens work directly inside the WebView without leaving the app.

## JavaScript Bridge Contract

```ts
interface RustRecipesNativeBle {
  isAvailable(): boolean;
  getVersionName(): string;
  getVersionCode(): number;
  changeServerUrl(): void;
  checkForUpdate(): void;
  ensurePermissions(): void;
  startScan(serviceUuidsJson?: string): void;
  stopScan(): void;
  connect(deviceAddress: string): void;
  disconnect(): void;
  read(serviceUuid: string, charUuid: string): boolean;
  write(serviceUuid: string, charUuid: string, base64Data: string, withResponse: boolean): boolean;
  startNotifications(serviceUuid: string, charUuid: string): boolean;
  stopNotifications(serviceUuid: string, charUuid: string): boolean;
  updateLiveCook(json: string): void; // { title, coreC, surfaceC, ambientC, targetC, startC, etaSeconds, stage }
  stopLiveCook(): void;
}
```

## CI / Building (GitHub Actions & Forgejo Actions)

Both `.github/workflows/build-apk.yml` and `.forgejo/workflows/build-apk.yml` build:
- **Debug APK** on every push/PR to `main`.
- **Signed Release APK** on `v*` tags (or whenever signing secrets are configured).
- **GitHub Release** (automatically published on `v*` tags for Obtainium / `UpdateChecker`).

### Optional Signing Secrets
Configure these repository secrets in GitHub and/or Forgejo to produce signed release APKs:
- `ANDROID_KEYSTORE_BASE64` — base64-encoded `.jks` / `.keystore` file
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

Optional repository variable on Forgejo:
- `UPDATE_RELEASE_API_URL` — e.g. `https://forgejo.example.com/api/v1/repos/<owner>/rustrecipes-android/releases/latest`
