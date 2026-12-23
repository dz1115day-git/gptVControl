# VControl

VControl is an Android Bluetooth HID Consumer Control remote. It presents itself to a computer as a standard Bluetooth media-control device, so the computer does not need a companion program.

## Features

- Android phone side buttons: Volume Up sends Volume Increment; Volume Down sends Volume Decrement.
- On-screen `−` and `＋` controls for testing.
- Selectable step size: 1x / 2x / 3x / 5x / 10x HID volume pulses per press.
- Saves the selected step size on the phone.
- Shows HID registration and PC connection status.
- Android 9+ API baseline; intended for Android 13 and later.

## Important compatibility note

The phone must expose Android's public `BluetoothHidDevice` profile (HID_DEVICE). Android provides this API from API 28, but availability still depends on the phone vendor's Bluetooth stack/firmware. If VControl reports that HID Device is unsupported, an APK-only workaround is not possible on that handset; a PC companion service using a different Bluetooth transport would be needed.

Keep VControl visible in the foreground while controlling the computer. Android may unregister an HID-device app when it is no longer in the foreground. The app keeps the screen awake while open to reduce interruptions.

## Pairing with Windows 10/11

1. Install and open VControl on the phone.
2. Tap **开始配对** and grant the Nearby devices / Bluetooth permissions.
3. Confirm the phone's discoverability prompt.
4. On Windows open **Settings → Bluetooth & devices → Add device → Bluetooth** and select **VControl**.
5. After pairing, return to VControl and tap **连接已配对电脑**. Select the Windows PC if it is listed.
6. Once the status says **已连接电脑**, press the phone's physical volume keys. The app's on-screen `−` / `＋` buttons can also test the link.

If the PC does not see VControl, keep the app open and tap **开始配对** again. If pairing exists but the connection fails, remove the old VControl pairing on Windows and the phone, then pair again.

## Build an APK

This source project uses Android Gradle Plugin 8.7.3, Gradle 8.9, Java 17, and Android SDK Platform 35.

1. Install Android Studio (including Android SDK Platform 35 and Build Tools 35.x) and JDK 17.
2. Install Gradle 8.9 and make the `gradle` command available in PATH.
3. In the project folder, generate the Gradle wrapper once:

```bash
gradle wrapper --gradle-version 8.9
```

4. Open this `VControl` folder in Android Studio and allow Gradle sync to finish. Choose **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
5. The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

Or build directly from a terminal with Gradle installed:

```bash
gradle :app:assembleDebug
```

The source archive includes the wrapper distribution settings but not the wrapper launcher JAR; run the wrapper-generation command above before relying on `gradlew` / `gradlew.bat`.

The generated debug APK can be installed directly on a test phone. For distribution, create a signed release APK from Android Studio's **Generate Signed Bundle / APK** wizard.


## Build without Android Studio

See [BUILD_APK_GITHUB.md](BUILD_APK_GITHUB.md). The included GitHub Actions workflow builds a debug APK in the cloud and uploads it as a workflow artifact.
