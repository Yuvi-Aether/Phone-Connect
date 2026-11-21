# Phone Connect

Kotlin Multiplatform app for Android phones and Windows PCs. Phone Connect provides QR pairing,
trusted-device management, and two-way file transfers over an authenticated local connection.

## Build and run

Use JDK 21 and the Android SDK platform configured in `gradle/libs.versions.toml` (currently API 37).
Set `JAVA_HOME` to your JDK and `sdk.dir` in your untracked `local.properties` to the Android SDK.
Use the existing Gradle wrapper; no system Gradle installation is required.

On Windows, from the repository root:

```powershell
.\gradlew.bat :androidApp:assembleDebug
.\gradlew.bat :androidApp:installDebug
.\gradlew.bat :desktopApp:run
```

The APK is `androidApp/build/outputs/apk/debug/androidApp-debug.apk`.
For a self-contained Windows application image:

```powershell
.\gradlew.bat :desktopApp:createDistributable
```

The application image is under `desktopApp/build/compose/binaries/main/app/`.
MSI packaging remains configured (`:desktopApp:packageMsi`) and needs the packaging tools
required by Compose/jpackage on Windows. The Windows image includes the EC crypto module for TLS.
Other operating-system packaging entries from the original scaffold are preserved.

On a machine with limited free memory, append `--max-workers=2` and
`'-Pkotlin.compiler.execution.strategy=in-process'` to run fewer build workers.

## Pair the phone and PC

1. Connect both devices to the same private local network. A phone hotspot also works if clients can reach each other.
2. Open Phone Connect on Windows. Select the PC's Wi-Fi IPv4 address, then **Create pairing code**.
3. On Android, tap **Scan PC QR code** or **Enter pairing code** and type the 12 characters shown on the PC.
   Review the PC name and identity, then tap **Confirm pairing**.
4. On Android 17 or later, allow local-network access when requested.
5. On the PC, verify the phone identity and tap **Trust phone**.
6. Both devices show an authenticated Local Wi-Fi connection. Saved devices survive app restarts;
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

## Connection troubleshooting

- The app uses TCP **47589** for connections and UDP **47589** for short-code discovery.
  Allow the application through Windows Firewall on **private networks**.
  The app does not change firewall settings itself.
- Choose the actual Wi-Fi address, rather than a VPN, Bluetooth, or unused adapter.
  Public IPs, hostnames, and IPv6 endpoints are rejected by the Phase 1 QR format.
- Guest-network client isolation can block local connections even when both devices use the same Wi-Fi name.
- Keep the Android app open for this phase; background services and automatic reconnection are not implemented.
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
  QR generation, heartbeat lifecycle, consent-gated file streaming, and controller implementation.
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
.\gradlew.bat :shared:jvmTest :shared:testAndroidHostTest
```

Common tests validate QR parsing, expiry, local endpoint restrictions, Unicode identities, and transfer model bounds.
JVM integration tests use real loopback TLS sockets to check consent, persistence, reconnection, identity updates,
certificate pinning, wrong tokens, used-code replay, untrusted keys, revocation, and file transfer consent
in both directions. Android host tests run the
shared common suite plus installation persistence on the Android variant.
These automated socket tests complement testing between a physical phone and PC.

Protocol notes and validation results are recorded in `PHASE_1_STATUS.md`.
