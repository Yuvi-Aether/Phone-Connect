# Optional native camera maintenance

Users and judges do not need these tools or commands. Normal Gradle builds package the
ready-to-use DLLs in `desktopApp/src/main/resources/camera`; no native compilation runs.
The Windows app prepares and registers its camera automatically for the current account.

The binaries are built from MIT-licensed [Softcam](https://github.com/tshino/softcam), revision
`d1acde4617782f87a3929d7a7528fa3e524ec56b`, with Microsoft DirectShow Base Classes.
Both license notices ship alongside the binaries. `build-camera.ps1` verifies the source
archive's SHA-256 and applies the Phone Connect name/CLSID, isolated IPC names, stable
640 × 480 / 60 fps format, and black output when sharing stops. The C runtime is linked
statically; the DLLs import only Windows system libraries.

Only maintainers changing this native component need PowerShell 7 and Visual Studio 2022
with Desktop development with C++ and the Windows SDK. To rebuild the bundled DLLs:

```powershell
.\gradlew.bat :desktopApp:rebuildCamera
```

Review and include the resulting DLLs and notices when distributing the source project.

For an optional real DirectShow consumer check, keep the Windows app open, stop Webcam,
and run:

```powershell
pwsh -File desktopApp/native/camera/check-camera.ps1
```

This compiles a diagnostic consumer for both architectures and checks enumeration,
opening with black output, delivery of a synthetic BGR frame, and blackout after Stop.
Add `-Live` to read an already shared phone feed instead. Neither mode joins a meeting,
and the default synthetic check does not open a physical camera.
