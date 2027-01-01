<div align="center">

# RustRecipes Android

**The official native Android companion app for [RustRecipes](https://github.com/dnewsholme/rustrecipes).**  
Cook hands-free with your self-hosted recipes, meal plans, shopping lists, offline sync, background timers, and **Combustion Predictive Thermometer** support.

[![Latest Release](https://img.shields.io/github/v/release/dnewsholme/rustrecipes-android?style=flat-square&color=f59e0b)](https://github.com/dnewsholme/rustrecipes-android/releases/latest)
[![Android CI](https://img.shields.io/github/actions/workflow/status/dnewsholme/rustrecipes-android/build-apk.yml?style=flat-square&label=Build%20APK)](https://github.com/dnewsholme/rustrecipes-android/actions)
[![Companion Server](https://img.shields.io/badge/Companion-dnewsholme%2Frustrecipes-10b981?style=flat-square)](https://github.com/dnewsholme/rustrecipes)
![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%E2%80%9336)-3ddc84?style=flat-square)

</div>

---

## Screenshots

| Recipes Library | Recipe View | Hands-Free Cook Mode | Combustion Probe |
| :---: | :---: | :---: | :---: |
| ![Recipes Library](docs/screenshots/01-recipes.png) | ![Recipe View](docs/screenshots/03-recipe.png) | ![Cook Mode](docs/screenshots/04-cook-mode.png) | ![Combustion Probe](docs/screenshots/02-probe.png) |

---

## Getting Started

1. **Install the APK** from the [Latest Release](https://github.com/dnewsholme/rustrecipes-android/releases/latest) (or track updates automatically with **[Obtainium](https://obtainium.imranr.dev/)** using this repository URL).
2. **Connect to your server:** On first launch, enter the HTTPS URL of your self-hosted **[RustRecipes](https://github.com/dnewsholme/rustrecipes)** instance.
3. **Sign in:** Log in with your username/password, **Pocket ID / OIDC**, **Google**, or enable **Biometric Sign-In** (fingerprint/face) in **Settings → Security**.

Because the app loads your live RustRecipes server, UI improvements and recipe features appear automatically without needing an APK update.

---

## What It Adds Over the Browser

- **Reliable Native Bluetooth (Combustion Probe):** Uses Android's native `BluetoothLeScanner` and `BluetoothGatt` stack instead of Chromium Web Bluetooth (fixing Android 17 Web Bluetooth GATT hangs), with **best-signal MeatNet Booster/Display roaming** on connect/reconnect and automatic recipe Pull Temp & SafeCook push.
- **Live Cook Tracking & Lock-Screen Controls:** Ongoing foreground service with Android 16/17 Live Update status bar chips, multi-segment `Cook → Rest` progress, **Mark Pulled** (immediately silences alarm and switches to `Resting`) / **Stop** actions, **Combustion Display alarm-silence sync** (`SILENCE_ALARMS`), Wear OS actions, and a **2×1 home screen widget**.
- **Screen-Off Cooking Timers:** `AlarmManager`-backed exact countdowns (`SCHEDULE_EXACT_ALARM` + reboot persistence via `BOOT_COMPLETED`) with themed amber notifications, big at-a-glance timer text, **`+1m`**, **Mute**, and **Cancel** buttons, and looping alarms with **Snooze 2m**.
- **Hands-Free Cook Mode:** Keeps your screen awake, supports **Volume Up / Down** buttons to flip steps, native **SpeechRecognizer** voice commands (`"next"`, `"previous"`, `"repeat"`, `"timer 5 minutes"`), **Text-to-Speech** read-aloud, and haptic feedback.
- **Offline Recipes, Smart Pull-to-Refresh & App Health:** Browse cached recipes, meal plans, and shopping lists offline with a branded recovery screen, smart pull-to-refresh (automatically paused in Cook Mode, forms, and modals), WorkManager background sync, and a one-tap **App Health & Permissions** check in **Settings → Android App**.
- **Biometric & Passkey Login:** Supports passkeys via Chrome Custom Tabs (`?mobile=1`) and logout-safe **Biometric Sign-In** backed by revocable API tokens.
- **Deep-Links, NFC Tags, Share, Camera & Print:** Open `rustrecipes://` links (recipes, timers, shopping list, meal plan, probe) and own-server URLs directly in the app, write/tap **NFC recipe tags**, share recipe URLs / `.csv` probe logs / photos straight into RustRecipes, snap recipe photos with the camera, and print/export PDFs via Android's print dialog.
- **Predictive Back & Built-In Update Checker:** Smooth Android predictive back gestures, plus in-app GitHub Releases update checking and installation.

---

## Self-Hosting: OIDC / Pocket ID / Google Login

Passkey-only identity providers such as **Pocket ID** validate strictly against their configured web `APP_URL` and reject WebView WebAuthn origins.

1. Run an up-to-date **[RustRecipes](https://github.com/dnewsholme/rustrecipes)** server (includes `?mobile=1` Custom Tab handoff and `/login/mobile-exchange`).
2. Configure OIDC / Pocket ID / Google OAuth on your RustRecipes server as normal — no extra Android redirect URIs are required on your identity provider.
3. Tapping **Sign in with OIDC** or **Sign in with Google** in the app opens a **Chrome Custom Tab** (with full passkey support) and hands a short-lived one-time code back into the app via `rustrecipes://auth/callback?code=...`.

---

## Automated Releases & Building

- Pushing changes to app code (`app/`, `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `gradle/`) on `main` automatically runs unit tests + Android Lint, bumps the patch `vX.Y.Z` tag, builds the APK, and publishes a release.
- Documentation-only pushes (such as `README.md`) still run tests and lint without creating a new APK release.

<details>
<summary>Signing secrets &amp; developer bridge reference</summary>

### Optional Signing & App Link Secrets
Configure these secrets in your repository settings to produce signed release APKs and verified HTTPS App Links (requires serving `/.well-known/assetlinks.json` on your domain):
- `ANDROID_KEYSTORE_BASE64` — base64-encoded `.jks` / `.keystore` file
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`
- `ANDROID_APP_LINK_HOST` — hostname for verified HTTPS App Links (e.g. `recipes.example.com`)
- `ANDROID_APP_LINK_PATH_PREFIX` — path prefix for verified HTTPS App Links (defaults to `/recipe/`)

### JavaScript Bridge (`window.RustRecipesNativeBle`)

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
  isGattConnected(): boolean;
  setTargetProbeSerial(serial: string | null): void;
  reconnect(): boolean;
  connect(deviceAddress: string): void;
  disconnect(): void;
  read(serviceUuid: string, charUuid: string): boolean;
  write(serviceUuid: string, charUuid: string, base64Data: string, withResponse: boolean): boolean;
  startNotifications(serviceUuid: string, charUuid: string): boolean;
  stopNotifications(serviceUuid: string, charUuid: string): boolean;
  updateLiveCook(json: string): void;
  stopLiveCook(): void;
  setKeepScreenOn(enabled: boolean): void;
  setScreenSecure(enabled: boolean): void;
  requestBatteryOptimizationExemption(): void;
  triggerCookAlarm(title: string, message: string): void;
  muteCookAlarm(): void;
  vibrate(durationMs: number): void;
  setVolumeNavEnabled(enabled: boolean): void;
  printCurrentPage(jobName: string): void;
  printHtml(html: string, jobName: string): void;
  scheduleTimer(timerId: string, label: string, durationSeconds: number): void;
  cancelTimer(timerId: string): void;
  setTimerMuted(timerId: string, muted: boolean): void;
  canScheduleExactAlarms(): boolean;
  requestExactAlarmPermission(): void;
  isNativeVoiceAvailable(): boolean;
  startVoiceCommands(): boolean;
  stopVoiceCommands(): void;
  speakText(text: string): void;
  stopSpeaking(): void;
  canWriteNfc(): boolean;
  writeNfcUri(uri: string, label: string): void;
  setSystemBarTheme(bgHex: string, isLight: boolean): void;
  canUseBiometric(): boolean;
  isBiometricLockEnabled(): boolean;
  setBiometricLockEnabled(enabled: boolean): boolean;
  hasSavedBiometricLogin(): boolean;
  promptBiometricLogin(): void;
  setBiometricToken(token: string, tokenId: string): boolean;
  getBiometricTokenId(): string;
  shareText(title: string, text: string, url: string): void;
  updateDynamicShortcuts(shortcutsJson: string): void;
  getBackgroundSyncIntervalHours(): number;
  setBackgroundSyncIntervalHours(hours: number): void;
  getLastBackgroundSyncAt(): number;
  triggerBackgroundSyncNow(): void;
  consumeBackgroundSyncSnapshot(): string;
  setPullToRefreshEnabled(enabled: boolean): void;
  getAppHealthJson(): string;
  openAppHealthAction(action: string): void;
}
```

</details>
