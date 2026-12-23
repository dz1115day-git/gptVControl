# Build VControl APK in GitHub Actions (no Android Studio required)

This project includes `.github/workflows/build-apk.yml` to compile a debug APK in GitHub's hosted Android build environment.

1. Create a new, empty GitHub repository.
2. Upload the **contents** of this VControl project to the repository (the `.github` directory must be included at the repository root).
3. Open the repository's **Actions** tab and select **Build VControl APK**.
4. Click **Run workflow** (or wait for the first push-triggered build to finish).
5. Open the completed workflow run. Under **Artifacts**, download `VControl-debug-apk`.
6. Unzip the artifact; it contains `app-debug.apk`. Transfer it to the Android 13 phone and install it. If Android blocks installation, allow installation from that file manager/browser.

This workflow produces a **debug-signed test APK**, not a Play Store release. The APK still needs real-device testing on the target handset, especially to confirm that its vendor Bluetooth firmware exposes the HID Device profile.
