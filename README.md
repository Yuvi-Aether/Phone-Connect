# Phone Connect

Kotlin Multiplatform app for Android phones and Windows PCs. Phone Connect provides QR pairing,
trusted-device management, two-way file transfers, clipboard text, phone screen mirroring, and phone-to-PC
touchpad and keyboard control, and a phone webcam over an authenticated local connection.

## Build and run

Use JDK 21 and the Android SDK platform configured in `gradle/libs.versions.toml` (currently API 37).
Set `JAVA_HOME` to your JDK and `sdk.dir` in your untracked `local.properties` to the Android SDK.
Use the existing Gradle wrapper; no system Gradle installation is required.
The Windows camera binaries and their license notices are included in the project.
Normal builds and launches do not need Visual Studio, a C++ compiler, PowerShell 7,
OBS, a separate camera installer, or additional runtime downloads. Kotlin owns capture,
consent, networking, UI, and the Windows sender; the bundled native component provides
the Windows camera interface. The packaged Windows app includes its Java runtime.
Optional native-component maintenance is documented in [desktopApp/native/README.md](desktopApp/native/README.md).

On Windows, from the repository root:

```powershell
.\gradlew.bat :androidApp:assembleDebug
.\gradlew.bat :androidApp:installDebug
.\gradlew.bat :desktopApp:run
```

The APK is `androidApp/build/outputs/apk/debug/androidApp-debug.apk`.
For a self-contained Windows application image:

```powershell
.\gradlew.bat :desktopApp:createDistributable --no-configuration-cache
```

The application image is under `desktopApp/build/compose/binaries/main/app/`.
MSI packaging remains configured (`:desktopApp:packageMsi`) and needs the packaging tools
required by Compose/jpackage on Windows. The Windows image includes the EC crypto module for TLS.
Other operating-system packaging entries from the original scaffold are preserved.

On a machine with limited free memory, append `--max-workers=2` and
`'-Pkotlin.compiler.execution.strategy=in-process'` to run fewer build workers.

## Phone webcam (Phase 5)

1. Open Phone Connect on Windows, then pair and connect in **Devices** on the same private Wi-Fi network.
2. **Phone Connect Camera** is prepared automatically for the current Windows account.
   No manual installation or administrator access is needed. It supports both 64-bit and
   32-bit DirectShow calling apps on Windows 10 and 11 while Phone Connect is running.
3. On the phone, open **Webcam**, choose Front or Rear, then **Start webcam** and grant
   Android camera permission. A Windows request also requires **Allow and start camera**
   on the phone. Connecting or reopening either app never starts the camera automatically.
   Front and Rear can be changed while sharing; the webcam session remains connected during
   the brief lens change. **Mirror video** flips the outgoing video and Windows preview.
   The selected lens survives tab changes, activity recreation, and switching between
   Wi-Fi and USB connections. Frame rate is automatic.
4. Open Zoom, Teams, or your browser, and select **Phone Connect Camera**
   as its camera. Keep Phone Connect running on Windows. Use the meeting app's microphone;
   phone microphone streaming is not part of this phase.
5. Stop from either Webcam tab or Android's **Stop webcam** notification. Disconnecting or
   unpairing ends the session. The Windows output clears after Stop, or within roughly
   two seconds without fresh video. Only one phone can own the Windows webcam at a time.

The Windows output is 640 × 480 with a 60 fps target, preserving the phone image's aspect ratio.
The phone automatically targets up to 60 fps when the selected camera advertises a matching
auto-exposure range and sufficient YUV output speed for the selected resolution; otherwise
it targets up to 30 fps. There is no manual frame-rate selector. Android chooses the actual
capture rate within the supported range according to exposure and lighting. Slow processing
or connections drop older frames so video stays current.
Some phones reserve 60 fps for their own camera app and do not expose it to third-party apps.
The Windows preview reports the measured rate of fresh video frames, so a 60 fps output
does not imply that the phone supplied 60 different images each second. Actual capture
rate depends on lighting, the phone, camera, network, and JPEG processing. This is
a DirectShow camera: camera clients that only support physical devices or Media Foundation
may not list it. Windows' own Camera app is not the compatibility test for this component.

For wired video, use a USB data cable and Android's normal **USB tethering** setting.
No Developer options, USB debugging, ADB, or camera driver on Android is required. In
Windows, identify the USB tethering adapter's IPv4 address (the app lists PC addresses).
In Android **Devices**, disconnect the PC, enter that USB address in the trusted device's
**PC network address** field, and reconnect. The
existing certificate and pairing are checked again. Then start Webcam. Video and control
use this selected USB network connection; the apps do not silently switch back to Wi-Fi.
USB tethering availability and simultaneous Wi-Fi depend on the phone and its firmware.
Reconnect to the PC's Wi-Fi address to return to wireless use.

Camera binaries are kept under `%LOCALAPPDATA%/PhoneConnect/camera/<checksum>/` so their
registered paths remain valid when the app image moves. The bundled Softcam MIT notice
and Microsoft Base Classes notice are inside `camera/` in the desktop application JAR.
The app registers the camera automatically at startup and removes its registration on
normal exit. Native development checks are optional and described in the native README.

## Pair the phone and PC

1. Connect both devices to the same private local network. A phone hotspot also works if clients can reach each other.
2. Open Phone Connect on Windows. Select the PC's Wi-Fi IPv4 address, then **Create pairing code**.
3. On Android, tap **Scan PC QR code** or **Enter pairing code** and type the 12 characters shown on the PC.
   Review the PC name and identity, then tap **Confirm pairing**.
4. On Android 17 or later, allow local-network access when requested.
5. On the PC, verify the phone identity and tap **Trust phone**.
6. Both devices show an authenticated local network connection. Saved devices survive app restarts;
   tap **Connect** on the phone to reconnect, or **Revoke pairing** on either device to remove trust.

The short code and QR share a two-minute, single-use invitation. Either method consumes it once a valid phone requests desktop approval.
Rejection, timeout, or an interrupted initial pairing requires a fresh code.
The Google Code Scanner requires Google Play services and may download its scanning module on first use.
No separate camera permission is requested by Phone Connect. If **Find PC** cannot discover your computer,
tap **Enter PC address instead** on Android and enter the address shown on Windows along with the short code.

Settings on both apps provide a locally saved System/Light/Dark theme, device name, and trusted devices.
Updated names reach connected peers on the next heartbeat.

## Send and download files

Update both apps to the Phase 2 build. Once the devices are connected, select **Send file** next to
the receiving device and choose a file. The receiving device shows the sender, filename,
and size and asks whether to **Download** or **Decline**. The sender starts streaming only after
approval. Offers expire after 60 seconds. Keep both apps open until the sender confirms completion.
The connection checks file-transfer support during authentication. A device running Phase 1 can
stay connected, and attempts to send it a file show a message to update both apps.
Both screens show a progress bar, percentage, transferred and total size, current speed, and an
estimated time remaining. After the bytes arrive, the status changes to **Saving** until the
receiving device finishes saving the file. Recent results stay visible until the app closes.
Select **Cancel transfer** on either device while a file is waiting for approval or being
transferred. Partial downloads are removed and the device connection stays available.

On Windows, received files are saved in `Downloads/Phone Connect` in your user folder. On Android 10
and later, find them in `Download/Phone Connect` in the Files app. On older Android versions, the
download message shows the app-specific download folder.

## Share clipboard text

Update both apps to the Phase 3 build and connect your paired devices.

**Windows → Android:** Copy text in another Windows app, then use **Paste** on your connected
phone. Phone Connect can stay minimized on Windows and run in the background on Android.
There is no need to press Send clipboard or open Phone Connect on the receiving phone.

**Sync PC clipboard to phone** is enabled by default in Windows Settings. It sends new copies to
connected, trusted phones. Sync starts with the next copy after connecting or enabling the switch,
so an existing clipboard is not sent on startup or reconnect. Turn the switch off to pause sync.
Text received from a phone or copied through Phone Connect's history is not automatically sent back.
If you copy again while a clipboard delivery is busy, the latest copy is queued for that phone.

**Android → Windows:** Copy text, open Phone Connect, and select **Send clipboard** next to the PC.
Android restricts background clipboard reading, so sending from the phone remains manual. The
**Send clipboard** button is also available on Windows when automatic sync is off.

Received text is automatically placed on the receiving device's clipboard. Use **Paste** or
**Ctrl+V** in your other app. The **Clipboard history** shows the latest five received items,
newest first. Select **Copy** on any item to reuse it, **Remove** to delete one item, or **Clear all**
to empty the history.

Clipboard sharing supports plain text up to 1 MiB per message, including Unicode and multiline text.
The receiver holds up to five received clips in memory. The oldest is removed when a sixth arrives.
History clears when the app restarts and is never saved to disk. Copying an item keeps it in history.
Text travels through the authenticated TLS connection.

**Automatically copy received text** is enabled by default in Settings. Turn it off to receive
text into history without replacing your clipboard. This preference is saved on each device.
Each new receipt is applied once. Changing settings or removing history does not copy old text again.

On Android, connecting starts a background connection service with an ongoing **Phone Connect**
notification. Allow notifications when Android asks so you can see the connection and use its
**Disconnect** action. You can switch to another app or dismiss the Phone Connect screen while
connected. On Windows, keep Phone Connect running or minimized.

Developer Options and USB debugging are not required for clipboard receiving. Android can still
stop the connection if you force-stop the app or restrict its background activity. Reconnect from
the phone after restarting the app or losing the network connection.

Android reads the clipboard when you press **Send clipboard** while the app has input focus.
Windows checks its clipboard change counter while sync is enabled and a compatible phone is connected,
and reads text when a new copy is detected. It also reads text on a manual **Send clipboard** press.
Receiving writes the incoming text when automatic copying is enabled, and the **Copy**
button can copy any saved history item again. [Android clipboard access](https://developer.android.com/develop/ui/views/touch-and-input/copy-paste)

## Control and phone screen mirroring

Update both apps to Phase 4 and connect your paired devices. **Control** contains mouse and keyboard
input; **Screen** is a separate tab for phone screen mirroring and its consent requests.

- In Android **Control**, select **Request PC control**. In Windows **Control**, select **Allow once**
  for this session or **Always allow** for future requests from this paired phone. To remove that
  permission, use **Settings → Trusted devices → Always allow PC control** on Windows; turning it
  off also stops current control. Unpairing removes the saved permission. Reconnecting alone does
  not start control: the phone still explicitly requests a session.
  The phone places a large touchpad above the Left/Middle/Right and **Keyboard** buttons, with
  drag/scroll controls, Ctrl/Alt/Shift, and Esc/Tab/arrows underneath. **More** opens the remaining keys.
  To select PC text, double-tap the touchpad and keep the second press down while moving, then lift
  to release. Or hold **Left** with one finger and move another finger on the touchpad. You can also
  toggle **Drag**, move to select, then toggle it off. Two fingers scroll.
  Focus the target Windows app, tap **Keyboard**, and type in **Type on PC** on the phone. Text appears
  immediately; backspace edits the typed text and Enter sends a Windows Enter key. **Clear** only
  clears the phone's input context. Start a fresh field after moving the PC caret elsewhere.
- In Windows **Screen**, select **Request phone screen**. The request appears in Android **Screen**;
  select **Choose screen to share** and approve Android's screen-sharing dialog. Android can also
  start with **Share phone screen**. Playback opens in its own resizable Windows window, sized
  from the captured phone aspect ratio and available PC display. Rotation updates its size.
  Closing the viewer stops sharing. Each session requires fresh Android consent.
- Use **Stop control** or **Stop mirroring** on either device to end a session. Android also provides
  a screen-sharing notification with a stop action. Disconnecting ends sessions and releases held input.

Only one phone can control a PC at a time. Pending requests expire after 60 seconds. Reconnecting
does not resume control or screen capture automatically. Screen-sharing frame rate is automatic,
up to 60 fps. Capture pacing adjusts to the phone's measured encoding time and increases again
when processing becomes faster. Actual playback also depends on display updates, the PC, and
the connection. Only the latest unsent frame is kept, Windows decodes in memory, and the connection
disables TCP's small-packet delay. There are no Balanced or Low latency profile controls.

For wired mirroring, enable **USB tethering** in Android's network settings. In **Devices**,
disconnect and reconnect the trusted PC using its USB/Ethernet adapter IPv4 address, then share as
usual. USB debugging and ADB are not required. Actual latency depends on the phone, network, and PC;
the app does not claim a measured latency advantage for either path yet. Screen sharing limits the
longest image edge to 960 pixels and includes no audio.
Android-protected content can appear blank. Windows input is subject to normal OS restrictions
for elevated applications and secure desktop prompts.

## Connection troubleshooting

- The app uses TCP **47589** for connections and UDP **47589** for short-code discovery.
  Allow the application through Windows Firewall on **private networks**.
  The app does not change firewall settings itself.
- Choose the actual Wi-Fi address, rather than a VPN, Bluetooth, or unused adapter.
  Public IPs, hostnames, and IPv6 endpoints are rejected by the Phase 1 QR format.
- Guest-network client isolation can block local connections even when both devices use the same Wi-Fi name.
- Android keeps an active connection in the background with an ongoing notification. Automatic
  reconnection is not implemented. Reconnect from the phone after a network interruption.
- If the PC address changes, generate a fresh QR and confirm pairing again to update its saved endpoint.
- If a code is immediately expired, check the clocks on both devices. If the PC identity changes,
  revoke the old pairing and scan a fresh code.
- **Disconnect** closes the channel and preserves trust. **Revoke pairing** removes local trust immediately
  and notifies a connected peer. If the PC revoked while Android was offline, the phone clears the old entry
  and prompts to pair again after its next connection attempt reaches that PC. If the phone revoked while
  Windows was offline, create a new pairing code on Windows and start pairing from the phone.

## Architecture and security

- `androidApp`: Android entry point, Google QR scanner, local-network runtime permission, app-private storage.
- `desktopApp`: desktop entry point and Windows packaging.
- `shared/commonMain`: shared Compose screens, device/pairing/connection/transfer models, strict QR validation,
  controller interface, and presentation state.
- `shared/javaMain`: shared Android/JVM TLS sockets, RSA device authentication, persistent identities/trust,
  QR generation, heartbeat lifecycle, consent-gated file streaming, text clipboard transport, remote session
  consent/input/frame transport, and controller implementation.
- `shared/jvmMain`: PC self-signed certificate creation, TLS server key setup, and owner-only storage permissions.

The QR contains a random 256-bit one-use token, the public PC certificate fingerprint, endpoint, identity,
and expiry. It contains no private key or reusable password. The phone pins the exact certificate before
sending the invitation or identity. TLS 1.2 with ECDHE-RSA/AES-GCM encrypts the control channel.
The PC challenges the phone to prove possession of its persistent RSA private key using SHA-256 signatures.
The signed transcript binds the protocol version, connection mode, device identity, token, and fresh challenge.
Reconnection requires the previously trusted device ID and public key. Both screens require confirmation for initial trust.
Connections are bounded by handshake/read/consent timeouts and a limit of eight simultaneous inbound workers.

Private identity material is stored in Android's `noBackupFilesDir` with app backup disabled, and in an
owner-only `%LOCALAPPDATA%/PhoneConnect` directory on Windows. Keys are local files, not hardware-backed keys;
this phase does not protect against compromise of the signed-in OS account. No application traffic uses a cloud relay.
The initial trust anchor is the QR or random 12-character code shown on the PC. Discovery carries no pairing
credentials. Manual lookup proves knowledge of the code on both sides, binds the proof to the TLS certificate,
and then uses the same pinned pairing flow as the QR.

## Tests

```powershell
.\gradlew.bat :shared:jvmTest :shared:testAndroidHostTest :desktopApp:test
```

Common tests validate QR parsing, expiry, local endpoint restrictions, Unicode identities, and transfer model bounds.
JVM integration tests use real loopback TLS sockets to check consent, persistence, reconnection, identity updates,
certificate pinning, wrong tokens, used-code replay, untrusted keys, revocation, file transfer consent,
clipboard text delivery, remote-control consent and stop/disconnect cleanup, screen-session consent,
payload bounds, and older-peer compatibility. Android host tests run the
shared common suite plus installation persistence on the Android variant.
Desktop sync tests cover new-copy detection, pause/reconnect behavior, bounded latest-copy queuing,
recipient filtering, echo suppression, and the native Windows clipboard metadata APIs. They do not
read or replace the user's clipboard contents.
These automated socket tests complement testing between a physical phone and PC.

Protocol notes and validation results are recorded in `PHASE_1_STATUS.md`.
