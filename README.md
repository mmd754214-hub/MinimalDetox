# Minimal Detox

A minimal, ad-free, **100% offline** native Android digital detox app built in Kotlin (Min SDK 26, Target SDK 35).

---

## Features (বৈশিষ্ট্য)

- **Strictly Offline & Ad-Free:** No `INTERNET` permission requested.
- **Minimal Dark Setup (`MainActivity`):** Pick hours/minutes (`NumberPicker`) or use quick presets (`30m`, `1h`, `3h`, `6h`), checks `SYSTEM_ALERT_WINDOW` permission before starting.
- **Pure Black AMOLED Lock Screen (`LockActivity`):** Fullscreen immersive mode displaying only:
  1. Live current time
  2. Remaining countdown timer (`HH:MM:SS`)
  3. One **Emergency Call** button (`Intent.ACTION_DIAL`, with a 45s dialer grace period)
- **Persistence & Anti-Bypass:**
  - Target unlock timestamp saved in `SharedPreferences` (survives app kill & reboot).
  - `DetoxService` foreground service brings `LockActivity` back if you press Home or switch apps.
  - `BootReceiver` automatically relaunches the lock screen after device restart if time remains.
- **Hidden Developer Escape Hatch:** Tap the live clock **10 times rapidly** and enter PIN **`1234`** to cancel the detox safely.

---

## Download APK from GitHub (APK ডাউনলোড করবেন যেভাবে)

This repository includes a GitHub Actions workflow (`.github/workflows/build-apk.yml`) that automatically compiles the APK on every push to `main`:

1. Open the **Releases** tab on GitHub.
2. Open **Minimal Detox APK (Latest)** and tap **`MinimalDetox-debug.apk`** to download it directly onto your phone.
3. *(Alternatively)* Open **Actions → Build Android APK → latest run → Artifacts → `MinimalDetox-APK`**.

---

## Samsung One UI Setup (স্যামসাং ফোনের সেটিংস)

After installing `MinimalDetox-debug.apk`:

1. **Appear on top:** `Settings → Apps → Minimal Detox → Appear on top` → **Allow**
2. **Notifications (Android 13+):** `Settings → Apps → Minimal Detox → Notifications` → **Allow**
3. **Battery:** `Settings → Apps → Minimal Detox → Battery` → **Unrestricted**
4. **Never auto sleeping apps:** `Settings → Battery → Background usage limits → Never auto sleeping apps` → **`+`** → add **Minimal Detox**

---

## Build Locally (Android Studio)

1. Open this folder in Android Studio.
2. Let Gradle sync (Gradle 8.9 / AGP 8.7.3 / JDK 17 / Android SDK 35).
3. Run on a connected device or use **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
