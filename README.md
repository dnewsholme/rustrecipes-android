<div align="center">

# RustRecipes Android

**Native Android companion app for [RustRecipes](https://github.com/dnewsholme/rustrecipes)** — bring your self-hosted recipes, meal planner, shopping list, and **Combustion Predictive Thermometer** into a fast native shell with pure Android BLE, background cook tracking, offline sync, and biometric sign-in.

[![Latest Release](https://img.shields.io/github/v/release/dnewsholme/rustrecipes-android?style=flat-square&color=f59e0b)](https://github.com/dnewsholme/rustrecipes-android/releases/latest)
[![Android CI](https://img.shields.io/github/actions/workflow/status/dnewsholme/rustrecipes-android/build-apk.yml?style=flat-square&label=Build%20APK)](https://github.com/dnewsholme/rustrecipes-android/actions)
[![Companion Server](https://img.shields.io/badge/Companion-dnewsholme%2Frustrecipes-10b981?style=flat-square)](https://github.com/dnewsholme/rustrecipes)
![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%E2%80%9336)-3ddc84?style=flat-square)

</div>

---

## Companion to RustRecipes

This app is the official Android companion to the **[RustRecipes](https://github.com/dnewsholme/rustrecipes)** self-hosted recipe manager. On first launch it prompts for your server's HTTPS URL, and loads your live instance directly so UI, recipe, and decoder updates roll out automatically without waiting for an APK update.

## Why It Exists

On Android 17 (`CP4A.261205.008.B2`), Chromium's Android Web Bluetooth wrapper (reproduced across Chrome, Brave, and Chrome Beta) hangs on `readValue()` / `startNotifications()` with a `NullPointerException` in `BluetoothGattCharacteristicWrapper.a`. **RustRecipes Android** replaces Chromium's Web Bluetooth layer with **pure native Android `BluetoothGatt` / `BluetoothLeScanner`**, while unlocking native Android features that PWAs can't access.

---

## Features

### Native Combustion Probe & Cook Tracking
- **Pure Native BLE & GATT:** Passive advertisement scanning, MeatNet device discovery, direct GATT connections, and UART log sync via `window.RustRecipesNativeBle`.
- **Android 16/17 Live Updates:** Foreground cook service (`connectedDevice`) using `Notification.ProgressStyle` multi-segment progress (`Cook` → `Rest`), live status bar chip, lock screen ETA, **Mark Pulled** / **Stop** controls, and Wear OS notification actions.
- **Looping Cook & Timer Alarms:** High-priority `USAGE_ALARM` notifications with looping alert sound, vibration, **Snooze 2m**, **Mute**, and **Cancel** actions.
- **Home Screen Cook Widget:** 2×1 widget displaying live core temp, target temp, and remaining ETA.

### Cooking Timers & Kitchen UX
- **Screen-Off Cooking Timers:** Backed by Android `AlarmManager` (`setExactAndAllowWhileIdle`) with promoted ongoing countdown notifications, **Cancel** / **Mute** controls, and reload persistence.
- **Hands-Free Cook Mode:** Automatic `Keep Screen On`, optional battery optimization exemption, haptic feedback, and **Volume Up/Down** step navigation.
- **Native Print & PDF Export:** Prints recipes, shopping lists, and Combustion cook report HTML through Android `PrintManager`.
- **Camera & Share Target:** Upload recipe photos directly from the camera (`FileProvider`), and share recipe URLs, Combustion `.csv` logs, or images straight into RustRecipes from Android's Share sheet.

### Offline-First & Background Sync
- **Offline Recipes & Meal Plan:** Caches recipes and meal plans locally and queues offline edits/creates/toggles/deletes in a persistent FIFO queue, with an interactive **Offline Sync Queue** inspector.
- **WorkManager Background Sync:** Periodically refreshes cached recipes and meal plans in the background (`Off` / `1h` / `3h` / `6h` / `12h` configurable in **Settings → Android App**).
- **Offline Fallback:** Automatically switches WebView cache mode when offline and offers an **Open Offline** button on cold-start network errors.

### Authentication, Polish & Updates
- **OIDC, Pocket ID & Google OAuth:** Seamless **Chrome Custom Tab** passkey/SSO flow (`?mobile=1` + one-time `/login/mobile-exchange` code handoff).
- **Biometric Sign-In:** Logout-safe fingerprint/face/PIN sign-in (`BiometricPrompt`) backed by a revocable API token managed in **Settings → Security**.
- **Native Polish:** Android 12+ SplashScreen, edge-to-edge system bar insets, theme-synced status/navigation bar colors, pull-to-refresh, and app shortcuts (**New Recipe**, **Meal Plan**, **Shopping List**, **Combustion Probe**).
- **Auto-Updates & Obtainium:** Built-in `/releases/latest` update checker with in-app APK installer, plus GitHub Releases formatted for **Obtainium**.

---

## Self-Hosting: OIDC / Pocket ID / Google OAuth

Passkey-only identity providers such as **Pocket ID** validate strictly against their configured web `APP_URL` and reject WebView WebAuthn origins (`android:apk-key-hash:...`).

1. Run an up-to-date **[RustRecipes](https://github.com/dnewsholme/rustrecipes)** server (includes `?mobile=1` Custom Tab handoff and `/login/mobile-exchange`).
2. Configure OIDC / Pocket ID / Google OAuth on your RustRecipes server as normal — no extra Android redirect URIs are required on your identity provider.
3. Tapping **Sign in with OIDC** or **Sign in with Google** in the app opens a **Chrome Custom Tab** (with full passkey support) and exchanges a short-lived one-time code back into the WebView via `rustrecipes://auth/callback?code=...`.

---

## JavaScript Bridge (`window.RustRecipesNativeBle`)

<details>
<summary>Expand full bridge contract</summary>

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
  updateLiveCook(json: string): void;
  stopLiveCook(): void;
  setKeepScreenOn(enabled: boolean): void;
  requestBatteryOptimizationExemption(): void;
  triggerCookAlarm(title: string, message: string): void;
  muteCookAlarm(): void;
  vibrate(durationMs: number): void;
  setVolumeNavEnabled(enabled: boolean): void;
  printCurrentPage(jobName: string): void;
  printHtml(html: string, jobName: string): void;
  scheduleTimer(timerId: string, label: string, durationSeconds: number): void;
  cancelTimer(timerId: string): void;
  setSystemBarTheme(bgHex: string, isLight: boolean): void;
  canUseBiometric(): boolean;
  isBiometricLockEnabled(): boolean;
  setBiometricLockEnabled(enabled: boolean): boolean;
  hasSavedBiometricLogin(): boolean;
  promptBiometricLogin(): void;
  setBiometricToken(token: string, tokenId: string): boolean;
  getBiometricTokenId(): string;
  getBackgroundSyncIntervalHours(): number;
  setBackgroundSyncIntervalHours(hours: number): void;
  getLastBackgroundSyncAt(): number;
  triggerBackgroundSyncNow(): void;
  consumeBackgroundSyncSnapshot(): string;
}
```

</details>

---

## CI & Building

Both `.github/workflows/build-apk.yml` and `.forgejo/workflows/build-apk.yml` run unit tests, Android Lint, debug builds on every push/PR, and signed release APKs + GitHub Releases on `v*` tags.

### Optional Signing Secrets
Configure these secrets in your repository settings to produce signed release APKs:
- `ANDROID_KEYSTORE_BASE64` — base64-encoded `.jks` / `.keystore` file
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`
