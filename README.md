# GhostShot — Auto-Delete Screenshot Manager & Cleaner for Android

[![Latest Release](https://img.shields.io/github/v/release/Ashwin-T-S/GhostShot?style=flat-square&color=E8C8CA)](https://github.com/Ashwin-T-S/GhostShot/releases/latest)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg?style=flat-square)](LICENSE)
[![Android API 26+](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-3DDC84?style=flat-square)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=flat-square)](https://kotlinlang.org)

**GhostShot** is a lightweight, open-source (FOSS) **Android screenshot cleaner and temporary screenshot timer** built with **Kotlin**, **Jetpack Compose**, and **Material 3**.

Take a screenshot, pick an auto-delete countdown from an instant floating pop-up (`1` to `6` customizable timers or **Keep**), and let GhostShot automatically clear expired screenshots from your phone—with **no root required** and **zero background polling**.

---

## Key Features

- **Instant Floating Screenshot Pop-Up:** Automatically detects newly captured screenshots and opens a Material 3 overlay card with a thumbnail preview and quick expiry buttons (`45 minutes`, `5 hours`, `3 days`, or custom durations).
- **1 to 6 Configurable Timer Slots:** Keep a single default expiry timer or enable up to 6 quick-action durations on the pop-up.
- **Zero-Polling, Ultra-Low Battery Architecture:**
  - Uses a kernel-level `FileObserver` (`inotify`) scoped strictly to your chosen Screenshots folder—**0% idle CPU** and **0 wakeups** on Camera photos or messaging downloads.
  - Uses battery-batched `WorkManager` scheduling (survives app kills and device reboots) and never requests Notification Access or reads any of your notifications.
- **Permanent Delete or Safe Bin Mode:**
  - **Permanent Delete ON:** Silences system prompts and permanently erases expired screenshots via Android's **Storage Access Framework (SAF)**.
  - **Permanent Delete OFF (GhostShot Bin):** Hides expired screenshots from your gallery inside an internal bin with **1-tap Restore** and **Empty Bin** controls.
- **Swipe & Sort Gallery Cleaner:** Triage existing screenshots in your folder using fast 4-way swipe gestures (**Delete / Bin**, **Timer 1**, **Timer 2**, **Keep**) with Undo support.
- **Share & Delete + Save as PDF:** Share a temporary screenshot and schedule automatic deletion in 1 hour, or export any screenshot as a crisp single-page PDF in `Downloads/GhostShot`.
- **Adaptive & Monochrome Vector Icon:** Pure XML vector launcher icon supporting Material You / themed monochrome icon packs.

---

## Download & Install (APK)

1. Go to the [**Latest Release**](https://github.com/Ashwin-T-S/GhostShot/releases/latest).
2. Download `GhostShot-v1.0.2.apk` and open it on your Android 8.0+ device.
3. Grant the guided setup permissions in the app:
   - **Screenshots Folder (SAF):** Grants silent delete access *only* to the folder you select (no broad *All Files Access* permission needed).
   - **Display Over Other Apps (Optional — Floating Pop-Up):** Shows the instant floating timer pop-up. *(If Android shows **"App was denied access / Restricted settings"** because the APK was sideloaded from a browser, tap **Open App Info (⋮)** in GhostShot → tap **⋮** top-right → **Allow restricted settings**, or leave Overlay off to use quick notification timer buttons instead.)*
   - **Read Media / Images:** Loads screenshot thumbnails and the Swipe & Sort list.
   - **Battery Optimization (Unrestricted):** Prevents the OS from stopping background detection.
   - **Post Notifications:** Allows the minimal foreground-service indicator and quick notification prompt fallback.

---

## Tech Stack

- **Language & UI:** Kotlin, Jetpack Compose, Material 3
- **Background & Scheduling:** `FileObserver` (`CLOSE_WRITE` / `MOVED_TO`), `WorkManager`
- **Storage & Export:** Storage Access Framework (`DocumentFile` / `DocumentsContract`), SQLite, DataStore Preferences, Android `PdfDocument`

---

## Building from Source

1. Clone the repository:
   ```bash
   git clone https://github.com/Ashwin-T-S/GhostShot.git
   ```
2. Open in **Android Studio** (or build via CLI with **JDK 17 or 21** and Android SDK API 35):
   ```bash
   ./gradlew assembleDebug
   ```
   *(To build an unsigned release APK: `./gradlew assembleRelease`.)*

---

## License

Released under the [MIT License](LICENSE).
