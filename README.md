# Minimal Detox (v2)

A minimal, ad-free, **100% offline** native Android digital detox app built in Kotlin (Min SDK 26, Target SDK 35).

---

## What's New in v2

1. **Unbreakable Fullscreen Overlay Lock Screen (`TYPE_APPLICATION_OVERLAY`):**  
   Drawn directly above the Home launcher, Back, and Recents buttons — tapping the middle Home button repeatedly can no longer bypass the lock screen.
2. **Full Control (Accessibility Service):**  
   Built-in toggle on the main screen that blocks the notification shade, Settings, Package Installer, and app switching during detox (while allowing Emergency Call dialer/calls).
3. **Prevent Uninstall (Device Admin):**  
   Optional toggle on the main screen to stop accidental uninstalls while detox is active.
4. **Pre-Lock Warning Confirmation:**  
   Pressing **Start Detox** now shows a **⚠ Start Digital Detox?** warning dialog with the exact duration and unlock time — the phone only locks after you tap **Continue**.
5. **Built-in 0–9 PIN Pad:**  
   Tap the live clock **10 times rapidly** and enter **`1234`** on the built-in dark PIN pad to unlock early safely.

---

## Download APK from GitHub

1. Open the **Releases** tab on GitHub.
2. Open **Minimal Detox APK (Latest)** and tap **`MinimalDetox-debug.apk`** to download directly to your phone.

---

## Samsung One UI Setup (Android 13/14/15)

After installing `MinimalDetox-debug.apk`, open the app and configure the **PROTECTION** section:

1. **Appear on top (Required):** Tap the row → **Allow**.
2. **Full Control (Accessibility):**
   - Tap the row → **Open Accessibility** → **Installed apps** → **Minimal Detox** → turn **ON** → **Allow**.
   - **If greyed out as "Restricted setting" on Samsung:** Go back → tap **App Info (⋮)** → tap the **3 dots (⋮)** at the top-right → **Allow restricted settings** → then enable Accessibility!
3. **Prevent Uninstall (Device Admin) *(Optional)*:** Tap the row → **Activate**.
4. **Battery Settings (recommended):**
   - `Settings → Apps → Minimal Detox → Notifications` → **Allow**
   - `Settings → Apps → Minimal Detox → Battery` → **Unrestricted**
   - `Settings → Battery → Background usage limits → Never auto sleeping apps` → **`+`** → add **Minimal Detox**
