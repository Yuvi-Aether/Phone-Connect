# Phone Connect

<p align="center">
  <img src="docs/assets/Logo.png" alt="Phone Connect logo" width="112" />
</p>

<div align="center">

[![Kotlin Multiplatform](https://img.shields.io/badge/Kotlin-Multiplatform-7F52FF?style=for-the-badge&logo=kotlin)](https://kotlinlang.org/docs/multiplatform.html)
![Android](https://img.shields.io/badge/Android-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Windows](https://img.shields.io/badge/Windows-0078D4?style=for-the-badge)
![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg?style=for-the-badge)
</div>

**Your Android phone and Windows PC, connected locally.**

Move files and clipboard text between devices, control your PC from your phone, mirror your phone's
screen, or use it as a webcam and game controller on Windows. Phone Connect uses Kotlin Multiplatform and
Compose Multiplatform, with encrypted connections over your local network and no account or cloud relay.

[Features](#features) · [Screenshots](#screenshots) · [Quick start](#quick-start) ·
[Build from source](#build-from-source) · [Architecture](#architecture) · [Troubleshooting](#troubleshooting)

## Features

| Feature | What you can do |
| --- | --- |
| **Home and devices** | See connected devices, send files or clipboard text, and manage trusted pairings. |
| **File sharing** | Send one file or a batch in either direction, with recipient approval, progress, speed, ETA, and cancellation. |
| **Clipboard** | Automatically sync new PC copies to Android; manually send phone text back to Windows. |
| **PC control** | Use your phone as a touchpad and keyboard, with mouse buttons, dragging, scrolling, and modifier keys. |
| **Screen mirroring** | View your phone in a resizable Windows window, with Android consent for every sharing session. |
| **Webcam** | Use your front or rear phone camera as **Phone Connect Camera** in compatible Windows applications. |
| **GameMode** | Play with Xbox, PlayStation-style, or Custom touch layouts, analog controls, saved profiles, and supported motion input. |
| **Settings** | Choose System, Light, or Dark appearance; rename devices and manage clipboard and control permissions. |

Wi-Fi and USB tethering carry the same authenticated connection. GameMode requires the Windows
controller setup described [below](#gamemode).

## Screenshots

### Devices and PC control

| Connected devices and sharing | Touchpad and keyboard |
| :---: | :---: |
| <img src="docs/assets/ScreenShots/Home.jpg" alt="Android connected-device screen with file and clipboard sharing" width="260" /> | <img src="docs/assets/ScreenShots/Control.jpg" alt="Android touchpad, mouse buttons, keyboard, and modifier controls" width="260" /> |

### Controller layouts

**Xbox layout**

<img src="docs/assets/ScreenShots/xbox%20style.jpg" alt="Landscape Xbox-style controller with sticks, D-pad, buttons, and independent triggers" width="760" />

<details>
<summary>PlayStation-style layout</summary>

<img src="docs/assets/ScreenShots/playstation%20style.jpg" alt="Landscape PlayStation-style controller with a touchpad and analog controls" width="760" />

</details>

## Quick start

### What you need

| Device | Requirements |
| --- | --- |
| **Phone** | Android 7.0 / API 24 or newer. QR scanning requires Google Play services; manual pairing is also available. |
| **PC** | Windows 10 or 11, x64, with Phone Connect running. The packaged Windows application includes its Java runtime. |
| **Connection** | The same local Wi-Fi network, a hotspot that allows device-to-device traffic, or Android USB tethering. |
| **Optional features** | Camera permission for Webcam, Android screen-sharing consent for mirroring, and ViGEmBus setup for GameMode. |

### Before installation

Use matching Android and Windows packages from this project's trusted distribution, or create them
using [Build from source](#build-from-source). The current Windows build script does not code-sign
the application or installers, so Windows may warn about an unknown publisher or block an
unrecognized executable. Being unsigned explains a possible block; it does not prove a file is safe.

#### If Windows Smart App Control blocks installation

**Smart App Control is a Windows 11 feature. Turning it off is not required on every PC.**
It can block unknown or unsigned applications, including the installer or a native DLL loaded by
Phone Connect. See [Microsoft's Smart App Control overview](https://learn.microsoft.com/en-us/windows/security/application-security/application-control/smart-app-control).

If the message specifically names **Smart App Control**, and you trust the package and choose to
accept the reduced protection:

1. Open **Windows Security > App & browser control > Smart App Control settings**.
2. Read the warning on your PC, then select **Off** if you decide to proceed.
3. Reopen the Phone Connect installer. This changes protection for all applications, not just Phone Connect.

Turning Smart App Control off removes an additional layer of protection. Whether you can turn it
back on depends on your Windows build and updates; some builds require a Windows reset or
reinstallation. Do not assume you can temporarily turn it off and immediately restore it. Read the
current Windows warning and [Microsoft's settings guidance](https://support.microsoft.com/en-us/windows/security/windows-security/app-browser-control-in-the-windows-security-app)
before changing it. Re-enabling it can also block the same unsigned application components again.

**SmartScreen is different:** a **Windows protected your PC** reputation warning may offer
**More info > Run anyway**. Use that option only after checking that you trust the file and its
source; it does not bypass a Smart App Control block. Leave Microsoft Defender Antivirus and
Windows Firewall enabled.

For future public releases, the preferred distribution improvement is trusted code signing of
the installer, application, and native binaries, as described in the Microsoft overview above.

#### Install the packages

1. On Windows, run either `Phone-Connect-Setup-<version>-x64.exe` or
   `Phone-Connect-<version>-x64.msi`, complete setup, and open Phone Connect. Choose one installer format.
2. On Android, open `Phone-Connect.apk` and follow the installation prompts. If Android asks, allow
   installation from the trusted app you used to open that APK. The current packaged APK is a debug build.
3. Keep both apps open and follow the pairing steps below. No separate Java installation is needed
   for the packaged Windows app.

### Pair your devices

1. Open **Devices** on both apps. If devices are already paired, expand **Show pairing options**.
2. On Windows, choose a listed local IPv4 address and select **Create pairing code**.
3. On Android, select **Scan PC QR code**, or **Enter pairing code** and enter the 12-character code.
4. Review the PC name and identity on your phone, then select **Confirm pairing**.
5. On Windows, verify the phone and select **Trust phone**. Allow Android local-network access
   and connection notifications when prompted.
6. Return to **Home** to see the connected device and its sharing actions.

Pairing invitations expire after two minutes and are single-use. Saved trust survives app restarts.
After restarting or losing the network, select **Connect** on the phone's paired-device card.
**Disconnect** preserves trust; **Revoke pairing** removes it.

If automatic discovery fails, use **Enter PC address instead** with the address shown on Windows.
Google's QR-scanner module may need an initial download; the short-code flow provides an alternative.

### Connect over USB

Connect a USB data cable and enable Android's **USB tethering** setting. On Windows, identify the
USB adapter's IPv4 address from the addresses shown in **Devices**. Disconnect the existing phone
connection, enter that address in the phone's **PC network address** field, and reconnect.

Sharing and control then use that USB network connection. Return to the PC's Wi-Fi address to switch
back. Normal USB use does not require Developer options, USB debugging, or ADB; tethering support
depends on your phone and carrier.

## Using Phone Connect

### Files

From **Home** or **Devices**, select **Send files** and choose one or more files. The receiver
reviews the sender, names, and sizes, then selects **Download** or **Download all**. A batch gets
one approval and transfers its files sequentially. Approval requests expire after 60 seconds.

Transfer cards show progress, speed, remaining time, and the final result. **Cancel transfer**
stops a queued or active transfer and removes its partial download. **Saving** means the received
file is being written to its destination.

- **Windows:** `Downloads/Phone Connect` in your user folder.
- **Android 10+:** `Download/Phone Connect` in the Files app.
- **Older Android:** the app-specific location shown after saving.

### Clipboard

- **PC → phone:** copy text in another Windows app, then paste on the connected phone.
  **Sync PC clipboard to phone** is enabled by default; Windows may stay minimized.
- **Phone → PC:** copy text, open Phone Connect, and select **Send clipboard**. Sending from Android
  is manual because Android restricts background clipboard access.
- **History:** the latest five received items remain in memory until removed or the app restarts.
  Use **Copy**, **Remove**, or **Clear all**. Disable **Automatically copy received text** in Settings
  to receive into history without replacing your clipboard.

Only plain text up to 1 MiB is supported. Sync starts with the next new PC copy after connecting or
enabling it; reconnecting does not send the existing clipboard, and received text is not echoed back.

### Touchpad and keyboard

Open **Control** on Android and select **Request PC control**. Approve it in Windows **Control**
with **Allow once** or **Always allow**.

Move or tap on the touchpad, scroll with two fingers, and use the mouse-button and modifier controls.
To drag, hold **Left** while moving another finger, double-tap and hold, or use **Drag**. Select
**Keyboard** and type in **Type on PC**; focus the target Windows app first.

**Stop control**, disconnecting, or revoking permission releases held input. Only one phone can
control the PC at a time. Manage persistent approval in **Settings → Paired devices → Always allow PC control**.

### Screen mirroring

On Android **Screen**, select **Share phone screen** and approve Android's sharing dialog.
Alternatively, request the phone screen from Windows, then select **Choose screen to share** on Android.

Playback opens in a separate, resizable Windows window and follows phone rotation. Close that window,
use **Stop mirroring**, or stop from Android's sharing notification to end the session.
Every new session requires fresh Android consent.

Frame rate adapts automatically, up to 60 fps. The longest image edge is limited to 960 pixels.
Screen audio is not streamed, and Android-protected content may appear blank.

### Webcam

1. Connect your devices and open **Webcam** on the phone.
2. Choose **Front** or **Rear**, select **Start webcam**, and grant camera permission.
   A PC-initiated request also requires confirmation on the phone.
3. In a compatible Windows camera application, choose **Phone Connect Camera**.
4. Switch lenses or use **Mirror video** while sharing. Select **Stop webcam** on either device
   or in the Android notification when finished.

Windows prepares the bundled camera component for the current user automatically, without a separate
camera installer or administrator prompt. Keep the Windows app running while using the camera.

The virtual camera supports 32-bit and 64-bit DirectShow clients and outputs 640 × 480 with a 60 fps
target. Phone capture is automatic, up to 60 fps where the camera API supports it; actual fresh-frame
rate depends on the device, lighting, processing, and network. Clients requiring a physical or
Media Foundation camera may not list it. Microphone streaming is not implemented.
Webcam orientation follows screen rotation while the phone is awake and keeps its last orientation
while the screen is off.

### GameMode

**Windows setup:** open **Game mode** and select **Set up GameMode** if needed. This installs the
bundled signed ViGEmBus 1.22.0 driver after your approval of the Windows administrator prompt.
A compatible existing installation is reused.

1. Pair and connect normally in **Devices**.
2. On Android, open **Game mode → Open GameMode**, then use the controller's **⋮ → Connect PC**.
3. Approve the phone in Windows **Game mode** with **Allow once** or **Allow always**.
4. Choose **Xbox**, **PlayStation**, or **Custom** from the controller menu. Xbox is the default.
   All layouts send virtual Xbox 360 controller input to Windows.
5. Use **Edit profile** to move, resize, show or hide controls and tune sensitivity, dead zone,
   response curve, and motion range. Select **Save profile** to keep edits for that layout.

Controls include two analog sticks, stick clicks, D-pad, face and shoulder buttons, Guide, and
independent analog triggers. The PlayStation-style touchpad drives the right stick; tapping it sends View.

Where sensors are available, choose **Tilt steering** or **Gyro aiming**, hold the phone in your
playing position, and select **Recenter**. Touch input temporarily overrides the corresponding
motion-driven control. Touch-only play remains available without supported sensors.

Up to four approved phones can connect, subject to available Windows XInput slots. Switching apps
releases inputs while retaining the controller session; **Disconnect** or **Exit GameMode** removes
the phone's controller. Leaving GameMode restores the previous screen orientation.

Controller input uses an authenticated UDP channel with a 250 Hz target. Windows shows the actual
received update rate; this is not a measurement of total game-response latency.

**ViGEmBus is retired.** Game compatibility varies. Driver-free XInput support, broader compatibility
testing, and end-to-end latency benchmarks remain follow-up work. See the
[native gamepad notes](desktopApp/native/gamepad/README.md) for backend details.

## Architecture

Phone Connect shares its Compose screens, models, controller state, profiles, and connection logic.
Android handles permissions, foreground services, capture, sensors, and downloads. Windows adds
native clipboard/input integration, video playback, virtual-camera registration, and gamepad output.

```mermaid
flowchart LR
    Phone["Android phone"] <-->|"TLS: files, clipboard, video and PC control"| PC["Windows PC"]
    Phone -->|"AES-GCM UDP: GameMode input"| PC
```

```text
androidApp/                 Android entry point and platform integrations
desktopApp/                 Windows app, packaging, and native bridges
shared/src/
  commonMain/               Compose UI, AppState, models, profiles, input logic
  javaMain/                 TLS/UDP networking, pairing, transfers, local storage
  androidMain/              Android-specific shared implementations
  jvmMain/                  Desktop TLS setup and platform implementations
  commonTest/               Shared model, layout, navigation, and input tests
  jvmTest/                  Socket integration, protocol, and persistence tests
  androidHostTest/          Android storage and shared-suite host tests
docs/assets/                Logo and screenshots
config/detekt/              Maintainability and safety analysis rules
```

## Technologies used

- Kotlin and Kotlin Multiplatform
- Compose Multiplatform and Material 3
- AndroidX and Lifecycle
- Kotlin Coroutines and StateFlow
- Java/JVM and JDK 21
- C++
- TCP/TLS 1.2, UDP, and AES-GCM
- Android APIs: Camera2, MediaProjection, foreground services, sensors, clipboard, and MediaStore
- SharedPreferences and properties files
- JNA and Win32 APIs
- DirectShow and Softcam
- ViGEmClient, ViGEmBus, and XInput
- Skiko and Skia
- ZXing and Google Code Scanner
- Gradle Kotlin DSL and Android Gradle Plugin
- jpackage and Inno Setup 7
- PowerShell, Visual Studio C++, and Windows SDK
- Kotlin Test, JUnit 4, and Android test infrastructure
- ktlint and Detekt

## Build from source

### Prerequisites

- **JDK 21**, with `JAVA_HOME` pointing to it.
- **Android SDK platform 37**, platform tools, and `sdk.dir` configured in your untracked
  `local.properties` for Android builds.
- **Windows x64** for the desktop integrations.
- **PowerShell 7 (`pwsh`)**, Visual Studio C++ desktop build tools, and **Windows SDK 10.0.26100**
  for a clean Windows build: Gradle compiles and packages the GameMode bridge.
- Internet access for initial Gradle dependencies and the pinned native gamepad source/driver downloads.

The camera DLLs are already bundled; rebuilding them is optional. People running a packaged Windows
application do not need the JDK or C++ build tools. Its optional GameMode driver setup is separate
from these developer requirements.

Clone the repository and use its Gradle wrapper:

```powershell
git clone https://github.com/Yuvi-Aether/Phone-Connect.git
cd Phone-Connect

# Build the Android APK
.\gradlew.bat :androidApp:assembleDebug

# Install on a device or emulator connected through ADB
.\gradlew.bat :androidApp:installDebug

# Run the Windows app from source
.\gradlew.bat :desktopApp:run

# Create a Windows application image with its Java runtime
.\gradlew.bat :desktopApp:createDistributable
```

| Output | Location |
| --- | --- |
| Android APK | `androidApp/build/outputs/apk/debug/androidApp-debug.apk` |
| Windows application image | `desktopApp/build/compose/binaries/main/app/phoneconnect/` |
| Windows launcher | `phoneconnect.exe` inside that image |

Keep the complete Windows image together. To build the Windows EXE and MSI installers and
collect the Android debug APK, install [Inno Setup 7](https://jrsoftware.org/inno-setup/downloads)
and the Visual Studio C++ desktop tools with the Windows SDK, close the development Windows
app, and run:

```powershell
.\Packaging\build-release.ps1
```

Outputs are `artifacts/Phone-Connect-Setup-<version>-x64.exe`,
`artifacts/Phone-Connect-<version>-x64.msi`, and `artifacts/Phone-Connect.apk`.
Android release signing is not configured. Both Windows installers use the Windows folder
picker and the bundled Java runtime. The EXE uses a per-user application folder and supports
light/dark Windows appearance. After interactive uninstall, a completion message explains how
to manually remove app data, cached camera files, received files, and the shared ViGEmBus driver.
Uninstall leaves these items in place. Silent uninstall and upgrades do not show this message.
Packaging sources live in `Packaging/`; generated files in
`artifacts/` remain ignored by Git. Gradle keeps its normal `clean` behavior.

For a memory-constrained machine, append `--max-workers=2` and
`'-Pkotlin.compiler.execution.strategy=in-process'` to the Gradle command.
Optional native maintenance is documented for the
[camera](desktopApp/native/camera/README.md) and [gamepad](desktopApp/native/gamepad/README.md).

## Testing and code quality

Run the automated suites on Windows:

```powershell
.\gradlew.bat :shared:jvmTest :shared:testAndroidHostTest :androidApp:testDebugUnitTest :desktopApp:test
```

Tests cover pairing and revocation, persistence, file and batch approval/cancellation, clipboard
delivery and echo suppression, remote-session consent and cleanup, controller mapping and UDP
validation, capture lifecycle, and video-frame handling. Hardware and game compatibility still
require checks on real devices.

```powershell
# Formatting and source/type-aware analysis across modules
.\gradlew.bat codeQuality --continue

# Full verification, including quality gates and tests
.\gradlew.bat check --continue
```

ktlint and Detekt versions are pinned in the version catalog. [`.editorconfig`](.editorconfig)
owns formatting and Compose naming; [`config/detekt/detekt.yml`](config/detekt/detekt.yml) owns
complexity, resource use, exception handling, and coroutine safety. Generated/build files are excluded,
and Detekt's formatting wrapper is not used.

Reports are written to each module's `build/reports/ktlint` and `build/reports/detekt` directories.
Violations fail the checks. Format only changed files; review findings instead of adding blanket
suppressions or running a repository-wide formatter.

## Privacy and security

- Pairing requires confirmation on both devices. The QR pins the PC certificate and carries a
  short-lived, single-use invitation; reconnection checks saved device identity and trust.
- TLS 1.2 encrypts the normal connection. GameMode's UDP packets use per-session AES-GCM keys,
  sequence checks, and timeout-based input neutralization.
- File downloads require recipient approval. PC control and GameMode require approval on Windows;
  screen capture and camera access require approval on Android.
- Device identities and trust are stored locally. Android backup is disabled for app data; Windows
  uses an owner-only `%LOCALAPPDATA%/PhoneConnect` directory. Keys are files, not hardware-backed keys.
- No account or cloud relay is used for sharing. Google's QR scanner is a separate Play services
  dependency and may download its module. Avoid sharing pairing codes or private identity files.

## Troubleshooting

| Problem | What to check |
| --- | --- |
| Windows blocks installation or startup | Check whether the message names Smart App Control or SmartScreen, then read [Before installation](#before-installation). Current Windows builds are unsigned. |
| PC cannot be found | Use the PC's listed local IPv4 address with the pairing code. VPNs and isolated guest networks can block discovery. |
| Connection is blocked | Permit Phone Connect on your private network in Windows Firewall. Default connection/discovery ports are TCP/UDP **47589**; GameMode also negotiates a UDP input port. |
| Connection drops | Keep Windows running or minimized and allow Android connection notifications/background activity. Reconnect from the phone after a network interruption. |
| Pairing invitation expired | Create a fresh invitation. Codes expire after two minutes; check both device clocks if a new code expires immediately. |
| PC identity changed | Revoke the old pairing and pair again. Never accept an unexpected identity change. |
| An option is unavailable | Update both apps to matching builds, reconnect, and check the feature's permission prompts. |
| Camera is missing in another app | Keep Phone Connect running, start Webcam, and choose **Phone Connect Camera** in a DirectShow-compatible client. |
| GameMode is unavailable | Complete **Set up GameMode**, reconnect, and check that XInput slots are available. |

## License and acknowledgements

Phone Connect's source is licensed under [Apache License 2.0](LICENSE). Third-party components keep
their own licenses and notices.

### Libraries, native components, and assets

The table covers the main dependency families and separately bundled native components/assets.
Repository links point to committed notices; upstream links identify licenses or terms for dependencies
whose license text is not stored as a separate source file here. Additional transitive dependencies
retain their own licenses and notices.

| Component | Use | License or terms | License file or upstream path |
| --- | --- | --- | --- |
| Kotlin standard library and Kotlin Test | Runtime and Kotlin tests | Apache 2.0 | [Kotlin `license/LICENSE.txt`](https://github.com/JetBrains/kotlin/blob/master/license/LICENSE.txt) |
| Compose Multiplatform and Material 3 | Shared Android/Windows UI | Apache 2.0 | [Compose `LICENSE.txt`](https://github.com/JetBrains/compose-multiplatform/blob/master/LICENSE.txt) |
| AndroidX and JetBrains AndroidX Lifecycle ports | Android integration, lifecycle, and UI state | Apache 2.0 | [AndroidX `LICENSE.txt`](https://android.googlesource.com/platform/frameworks/support/+/androidx-main/LICENSE.txt) |
| kotlinx.coroutines, including Swing integration | Background work and StateFlow | Apache 2.0 | [Coroutines `LICENSE.txt`](https://github.com/Kotlin/kotlinx.coroutines/blob/master/LICENSE.txt) |
| ZXing Core | Pairing QR generation | Apache 2.0 | [ZXing 3.5.3 `LICENSE`](https://github.com/zxing/zxing/blob/zxing-3.5.3/LICENSE) |
| Bouncy Castle PKIX and supporting providers | Desktop certificate generation | Bouncy Castle License (MIT-style) | [Bouncy Castle license text](https://www.bouncycastle.org/licence.html) |
| JNA and JNA Platform | Windows native calls | Apache 2.0 OR LGPL 2.1-or-later | [JNA 5.18.1 `LICENSE`](https://github.com/java-native-access/jna/blob/5.18.1/LICENSE) |
| Google Code Scanner / Play services | Android QR scanning | ML Kit Terms of Service, incorporating Google APIs Terms of Service | [Google ML Kit terms](https://developers.google.com/ml-kit/terms) |
| Skiko / Skia | Compose desktop graphics | Apache 2.0 / BSD 3-Clause, plus bundled third-party notices | [Skiko `LICENSE`](https://github.com/JetBrains/skiko/blob/master/LICENSE), [Skia `LICENSE`](https://skia.googlesource.com/skia/+/main/LICENSE) |
| Softcam | Windows virtual-camera DLLs | MIT | [`SOFTCAM-LICENSE.txt`](desktopApp/src/main/resources/camera/SOFTCAM-LICENSE.txt) |
| Microsoft DirectShow Base Classes | Native camera filter support | MIT | [`MICROSOFT-LICENSE.txt`](desktopApp/src/main/resources/camera/MICROSOFT-LICENSE.txt) |
| ViGEmClient | Native virtual-gamepad bridge | MIT | [Pinned ViGEmClient `LICENSE`](https://github.com/nefarius/ViGEmClient/blob/b66d02d57e32cc8595369c53418b843e958649b4/LICENSE) |
| ViGEmBus 1.22.0 | Optional bundled Windows gamepad driver | BSD 3-Clause | [ViGEmBus 1.22.0 `LICENSE`](https://github.com/nefarius/ViGEmBus/blob/v1.22.0/LICENSE) |
| GitHub mark from Primer Octicons | Settings profile credit | MIT; GitHub marks retain their trademark terms | [`octicons-LICENSE.txt`](shared/src/commonMain/composeResources/files/octicons-LICENSE.txt), [GitHub logo guidance](https://brand.github.com/foundations/logo) |
| JUnit 4 | JVM unit and integration tests | EPL 1.0 | [JUnit 4.13.2 `LICENSE-junit.txt`](https://github.com/junit-team/junit4/blob/r4.13.2/LICENSE-junit.txt) |
| Bundled Java runtime | Runs the Windows application | GPLv2 with Classpath Exception where applicable; additional third-party licenses | `runtime/legal/` in the Windows application image; see the paths below. |

### Build and quality tools

| Tool | Use | License | Upstream license path |
| --- | --- | --- | --- |
| Gradle | Build automation | Apache 2.0 | [Gradle `LICENSE`](https://github.com/gradle/gradle/blob/master/LICENSE) |
| ktlint | Kotlin formatting checks | MIT | [ktlint `LICENSE`](https://github.com/ktlint/ktlint/blob/master/LICENSE) |
| Detekt | Kotlin static analysis | Apache 2.0 | [Detekt `LICENSE`](https://github.com/detekt/detekt/blob/main/LICENSE) |
| Inno Setup | Windows EXE installer generation | Inno Setup License | [Inno Setup license text](https://jrsoftware.org/files/is/license.txt) |

### License paths in build outputs

- The GameMode build copies `ViGEmClient-LICENSE.txt` and `ViGEmBus-LICENSE.txt` into
  `desktopApp/build/vigem-deps/resources/gamepad/x64/` and packages them with the native bridge
  and driver installer. These are generated files, not source files to commit. See the
  [build script](desktopApp/native/gamepad/vigem/build-runtime.ps1).
- The Windows image includes `runtime/legal/java.base/LICENSE`,
  `runtime/legal/java.base/ADDITIONAL_LICENSE_INFO`, `runtime/legal/java.base/ASSEMBLY_EXCEPTION`,
  and the other modules' notices under `runtime/legal/`. In a development build, that directory is
  `desktopApp/build/compose/binaries/main/app/phoneconnect/runtime/legal/`.
- Keep the license and notice files supplied in dependency archives and native resources when
  redistributing a build. The project's Apache 2.0 license does not replace third-party terms.
