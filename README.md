# GhostShot

An open-source, battery-optimized Android utility that detects new screenshots and pops up an instant auto-delete timer—cleaning up temporary screenshots automatically with zero background polling.

## Features
- **Instant Screenshot Pop-up:** Appears over any app with a preview thumbnail and customizable timer presets (1 to 6 active options, plus **Keep**).
- **Zero-Polling Detection:** Uses a kernel-level `FileObserver` (`inotify`) scoped strictly to your chosen Screenshots folder plus strict `NotificationListenerService` matching—`0%` idle CPU and `0` wakeups on Camera or messaging images.
- **Permanent Delete or Bin Mode:** Choose **Permanent Delete** (erases expired screenshots directly via Storage Access Framework) or toggle it off to hold expired items in **GhostShot Bin** with 1-tap restore.
- **Share & Delete + Save as PDF:** Share a screenshot and schedule its deletion in one tap, or export any screenshot directly to `Downloads/GhostShot` as a PDF.
- **Swipe & Sort:** Triage existing screenshots with 4-way swipe gestures (`Delete/Bin`, `Timer 1`, `Timer 2`, `Keep`) and Undo support.

## Installation
Download the latest APK from the [Releases](../../releases) page and install it on Android 8.0+ (API 26+).

### Required Permissions
- **Screenshots Folder (SAF):** Grants silent delete access strictly to your chosen Screenshots folder (no broad *All Files Access* required).
- **Display Over Other Apps:** Lets GhostShot show the quick timer pop-up right after a screenshot.
- **Read Media / Images:** Loads screenshot previews and the Swipe & Sort gallery.
- **Battery Optimization (Unrestricted):** Prevents the OS from killing background screenshot detection.
- **Notification Access (Optional Backup):** Complements `FileObserver` on system screenshot notifications.

## Building from Source
1. Open the project in **Android Studio** (or build via CLI with **JDK 17 or 21** and Android SDK API 35).
2. Run:
   ```bash
   ./gradlew assembleDebug
   ```
   *(Or `./gradlew assembleRelease` with your own signing config.)*

## License
[MIT](LICENSE)
